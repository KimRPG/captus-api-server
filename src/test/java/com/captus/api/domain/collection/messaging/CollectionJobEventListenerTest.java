package com.captus.api.domain.collection.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.service.ChatJobCompletedService;
import com.captus.api.domain.collection.service.ClipJobCompletedService;
import com.captus.api.domain.collection.service.CollectionJobEventService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class CollectionJobEventListenerTest {

    @Mock private CollectionJobEventParser parser;
    @Mock private CollectionJobEventService eventService;
    @Mock private ChatJobCompletedService chatCompletedService;
    @Mock private ClipJobCompletedService clipCompletedService;
    @Mock private CollectionMetrics collectionMetrics;
    @Mock private CollectionMessagingProperties properties;
    @Mock private ConfirmedQueuePublisher publisher;
    private CollectionJobEventListener listener;

    @BeforeEach
    void setUp() {
        listener =
                new CollectionJobEventListener(
                        parser,
                        eventService,
                        chatCompletedService,
                        clipCompletedService,
                        collectionMetrics, properties, publisher);
    }

    @Test
    void routesClipCompletedEvent() {
        Message message = message();
        CollectionJobEventMessage event = event("clip.job.completed");
        when(parser.parse(message)).thenReturn(event);

        listener.consume(message);

        verify(clipCompletedService).complete(event);
        verify(collectionMetrics)
                .recordMessagingEvent("clip.job.completed", "SUCCESS");
        verifyNoInteractions(eventService, chatCompletedService);
    }

    @Test
    void completesChatWithoutArtifactOnLifecycleConsumer() {
        Message message = message();
        CollectionJobEventMessage event = event("chat.job.completed");
        when(parser.parse(message)).thenReturn(event);

        listener.consume(message);

        verify(chatCompletedService).complete(event);
        verify(collectionMetrics)
                .recordMessagingEvent("chat.job.completed", "SUCCESS");
        verifyNoInteractions(eventService, clipCompletedService);
    }

    @Test
    void handlesClipChatReadyOnAnalysisConsumer() {
        Message message = message();
        CollectionJobEventMessage event = event("clip.job.chat-ready");
        when(parser.parse(message)).thenReturn(event);

        listener.consumeAnalysis(message);

        verify(chatCompletedService).completeClipChat(event);
        verify(collectionMetrics)
                .recordMessagingEvent("clip.job.chat-ready", "SUCCESS");
        verifyNoInteractions(eventService, clipCompletedService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"chat.job.completed", "clip.job.chat-ready"})
    void forwardsPersistentAnalysisEventWithoutRunningAnalysis(String type) {
        Message source = message();
        var payload = new ObjectMapper().createObjectNode().put("s3_uri", "s3://bucket/chat");
        payload.putObject("broadcast");
        var event = new CollectionJobEventMessage(UUID.randomUUID(), type, Instant.now(), UUID.randomUUID(), payload);
        when(parser.parse(source)).thenReturn(event);
        when(properties.queues()).thenReturn(new CollectionMessagingProperties.Queues(
                "chat-request", "chat-event", "clip-request", "clip-event", "analysis", "dlq"));
        when(publisher.send(eq("analysis"), any())).thenReturn(CompletableFuture.completedFuture(null));

        listener.consume(source);

        var task = ArgumentCaptor.forClass(Message.class);
        verify(publisher).send(eq("analysis"), task.capture());
        assertThat(task.getValue().getBody()).containsExactly(source.getBody());
        assertThat(task.getValue().getMessageProperties().getCorrelationId())
                .isEqualTo(source.getMessageProperties().getCorrelationId());
        assertThat(task.getValue().getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        verifyNoInteractions(chatCompletedService, collectionMetrics);
    }

    @Test
    void ignoresUnknownFutureEventType() {
        Message message = message();
        when(parser.parse(message)).thenReturn(event("clip.job.previewed"));

        listener.consume(message);

        verifyNoInteractions(
                eventService,
                chatCompletedService,
                clipCompletedService,
                collectionMetrics);
    }

    private Message message() {
        return MessageBuilder.withBody("{}".getBytes(StandardCharsets.UTF_8))
                .setCorrelationId(UUID.randomUUID().toString())
                .build();
    }

    private CollectionJobEventMessage event(String eventType) {
        return new CollectionJobEventMessage(
                UUID.randomUUID(),
                eventType,
                Instant.parse("2026-08-06T01:02:03Z"),
                UUID.randomUUID(),
                new ObjectMapper().createObjectNode());
    }
}
