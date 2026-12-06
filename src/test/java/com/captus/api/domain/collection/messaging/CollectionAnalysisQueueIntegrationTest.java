package com.captus.api.domain.collection.messaging;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.service.ChatJobCompletedService;
import com.captus.api.domain.collection.service.ClipJobCompletedService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DirtiesContext
@SpringBootTest(properties = "spring.rabbitmq.listener.simple.auto-startup=true")
class CollectionAnalysisQueueIntegrationTest {

    @Container
    static final RabbitMQContainer broker = new RabbitMQContainer("rabbitmq:4.1-management-alpine");

    @DynamicPropertySource
    static void isolatedBroker(DynamicPropertyRegistry properties) {
        properties.add("spring.rabbitmq.host", broker::getHost);
        properties.add("spring.rabbitmq.port", broker::getAmqpPort);
        properties.add("spring.rabbitmq.username", broker::getAdminUsername);
        properties.add("spring.rabbitmq.password", broker::getAdminPassword);
    }

    @Autowired private RabbitListenerEndpointRegistry listeners;
    @Autowired private RabbitTemplate template;
    @Autowired private AmqpAdmin admin;
    @Autowired private CollectionMessagingProperties properties;
    @Autowired @Qualifier("collectionChatAnalysisQueue") private Queue analysisQueue;
    @MockitoSpyBean private ConfirmedQueuePublisher publisher;
    @MockitoBean private ChatJobCompletedService chat;
    @MockitoBean private ClipJobCompletedService clips;

    @Test
    void redeliversUntilAnalysisCanBeQueuedAndConsumesCompletionsDuringAnalysis() throws Exception {
        var analysisListener = listeners.getListenerContainer("collectionChatAnalysis");
        analysisListener.stop();
        assertThat(admin.deleteQueue(analysisQueue.getName())).isTrue();
        UUID analysisJob = UUID.randomUUID();
        template.send(properties.queues().clipEvent(), event("clip.job.chat-ready", analysisJob));

        // 리스너 내부 재시도 두 번을 소진한 뒤 원본 큐에서 재전달된다.
        verify(publisher, timeout(15_000).atLeast(4)).send(eq(analysisQueue.getName()), any());
        admin.declareQueue(analysisQueue);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(admin.getQueueInfo(analysisQueue.getName()).getMessageCount()).isOne());

        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(invocation -> {
            started.countDown();
            if (!release.await(15, SECONDS)) {
                throw new IllegalStateException("analysis was not released");
            }
            return null;
        }).when(chat).completeClipChat(argThat(event -> event.jobId().equals(analysisJob)));
        analysisListener.start();
        try {
            assertThat(started.await(10, SECONDS)).isTrue();
            UUID otherJob = UUID.randomUUID();
            template.send(properties.queues().clipEvent(), event("clip.job.completed", otherJob));
            verify(clips, timeout(5000)).complete(argThat(event -> event.jobId().equals(otherJob)));
        } finally {
            release.countDown();
        }
        assertThat(template.receive(properties.queues().eventDlq())).isNull();
    }

    private Message event(String type, UUID jobId) {
        String body = """
                {"schema_version":1,"event_id":"%s","event_type":"%s",
                 "occurred_at":"2026-08-06T01:02:03Z","job_id":"%s"}
                """.formatted(UUID.randomUUID(), type, jobId);
        return MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                .setCorrelationId(jobId.toString()).build();
    }
}
