package com.captus.api.domain.collection.config;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.captus.api.domain.collection.messaging.CollectionJobEventFailureRecoverer;
import com.captus.api.domain.collection.messaging.CollectionJobEventListener;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.service.CollectionJobEventService;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerEndpoint;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.boot.amqp.autoconfigure.RabbitProperties;
import org.springframework.boot.amqp.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.dao.DataAccessResourceFailureException;
import org.testcontainers.containers.RabbitMQContainer;
import tools.jackson.databind.ObjectMapper;

class CollectionJobEventListenerConfigTest {

    private static final UUID JOB_ID =
            UUID.fromString("4a029276-d582-4bea-b900-bfdddfa24a92");

    @Test
    void listenerUsesChatAndClipEventQueuesWithRetryFactory() throws Exception {
        Method method = CollectionJobEventListener.class.getMethod("consume", Message.class);
        RabbitListener listener = method.getAnnotation(RabbitListener.class);

        assertThat(listener.queues())
                .containsExactly(
                        "${app.collection.messaging.queues.chat-event}",
                        "${app.collection.messaging.queues.clip-event}");
        assertThat(listener.containerFactory())
                .isEqualTo(CollectionJobEventListenerConfig.FACTORY_BEAN_NAME);
    }

    private enum RecoveryFailure { NONE, DATABASE_UNAVAILABLE, DLQ_UNROUTABLE }

    @ParameterizedTest
    @EnumSource(RecoveryFailure.class)
    void sourceIsRedeliveredUntilRecoverySucceeds(RecoveryFailure failure) throws InterruptedException {
        try (var broker = new RabbitMQContainer("rabbitmq:4.1-management-alpine")) {
            broker.start();
            var connectionFactory =
                    new CachingConnectionFactory(broker.getHost(), broker.getAmqpPort());
            connectionFactory.setUsername(broker.getAdminUsername());
            connectionFactory.setPassword(broker.getAdminPassword());
            connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
            connectionFactory.setPublisherReturns(true);
            try {
                var admin = new RabbitAdmin(connectionFactory);
                admin.declareQueue(QueueBuilder.durable("clip.job.event").build());
                var deadLetterQueue = QueueBuilder.durable("collection.job.event.dlq").build();
                if (failure != RecoveryFailure.DLQ_UNROUTABLE) {
                    admin.declareQueue(deadLetterQueue);
                }
                var template = new RabbitTemplate(connectionFactory);
                template.setMandatory(true);
                var eventService = mock(CollectionJobEventService.class);
                if (failure == RecoveryFailure.DATABASE_UNAVAILABLE) {
                    doThrow(new DataAccessResourceFailureException("database unavailable"))
                            .doNothing().when(eventService).failEventHandling(
                                    eq(JOB_ID), isNull(), eq("clip.job.completed"),
                                    contains("RabbitMQ event handling failed"));
                }
                var recoverer =
                        new CollectionJobEventFailureRecoverer(
                                eventService,
                                properties(),
                                template,
                                new ObjectMapper(),
                                mock(CollectionMetrics.class));
                var factory =
                        new CollectionJobEventListenerConfig()
                                .collectionJobEventRabbitListenerContainerFactory(
                                        new SimpleRabbitListenerContainerFactoryConfigurer(
                                                new RabbitProperties()),
                                        connectionFactory,
                                        recoverer);
                var attempts = new AtomicInteger();
                var redelivery = new CountDownLatch(failure == RecoveryFailure.NONE ? 0 : 1);
                var endpoint = new SimpleRabbitListenerEndpoint();
                endpoint.setId("collection-job-event-retry-test");
                endpoint.setQueueNames("clip.job.event");
                endpoint.setMessageListener(
                        message -> {
                            if (message.getMessageProperties().isRedelivered() && redelivery.getCount() > 0) {
                                if (failure == RecoveryFailure.DLQ_UNROUTABLE) {
                                    admin.declareQueue(deadLetterQueue);
                                }
                                redelivery.countDown();
                            }
                            attempts.incrementAndGet();
                            throw new IllegalStateException("handling failed");
                        });
                SimpleMessageListenerContainer container =
                        factory.createListenerContainer(endpoint);
                container.start();
                try {
                    template.send(
                            "",
                            "clip.job.event",
                            MessageBuilder.withBody(
                                            "{\"event_type\":\"clip.job.completed\"}"
                                                    .getBytes(StandardCharsets.UTF_8))
                                    .setCorrelationId(JOB_ID.toString())
                                    .build());

                    assertThat(redelivery.await(15, SECONDS)).isTrue();
                    Message deadLetter = template.receive("collection.job.event.dlq", 15_000);

                    assertThat(deadLetter).isNotNull();
                    assertThat(deadLetter.getMessageProperties().getCorrelationId())
                            .isEqualTo(JOB_ID.toString());
                    boolean redelivered = failure != RecoveryFailure.NONE;
                    assertThat(attempts).hasValue(redelivered ? 6 : 3);
                    verify(eventService, times(redelivered ? 2 : 1))
                            .failEventHandling(
                                    eq(JOB_ID),
                                    isNull(),
                                    eq("clip.job.completed"),
                                    contains("RabbitMQ event handling failed after retries"));
                    assertThat(template.receive("clip.job.event", 500)).isNull();
                } finally {
                    container.stop();
                }
            } finally {
                connectionFactory.destroy();
            }
        }
    }

    private CollectionMessagingProperties properties() {
        return new CollectionMessagingProperties(
                new CollectionMessagingProperties.Queues(
                        "chat.job.request",
                        "chat.job.event",
                        "clip.job.request",
                        "clip.job.event",
                        "collection.chat.analysis",
                        "collection.job.event.dlq"),
                Duration.ofSeconds(30),
                Duration.ofMinutes(1),
                Duration.ofMinutes(15),
                10);
    }
}
