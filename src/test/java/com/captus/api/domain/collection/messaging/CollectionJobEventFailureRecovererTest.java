package com.captus.api.domain.collection.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.service.CollectionJobEventService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import tools.jackson.databind.ObjectMapper;

class CollectionJobEventFailureRecovererTest {

    private static final UUID JOB_ID =
            UUID.fromString("4a029276-d582-4bea-b900-bfdddfa24a92");

    private final CollectionJobEventService eventService =
            mock(CollectionJobEventService.class);
    private final CollectionMetrics collectionMetrics =
            mock(CollectionMetrics.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);

    private CollectionJobEventFailureRecoverer recoverer;

    @BeforeEach
    void setUp() {
        doAnswer(
                        invocation -> {
                            invocation
                                    .getArgument(3, CorrelationData.class)
                                    .getFuture()
                                    .complete(new CorrelationData.Confirm(true, null));
                            return null;
                        })
                .when(rabbitTemplate)
                .send(any(String.class), any(String.class), any(Message.class), any(CorrelationData.class));
        recoverer =
                new CollectionJobEventFailureRecoverer(
                        eventService,
                        properties(),
                        rabbitTemplate,
                        new ObjectMapper(),
                        collectionMetrics);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "chat.job.accepted",
                "chat.job.stage",
                "clip.job.accepted",
                "clip.job.stage"
            })
    void observationalEventFailureDoesNotFailCollectionJob(String eventType) {
        recoverer.recover(message(eventType), new IllegalArgumentException("invalid stage"));

        verify(eventService, never()).failEventHandling(any(), any(), any(), any());
        verifyMovedToDeadLetterQueue();
        verify(collectionMetrics).recordMessagingEvent(eventType, "DLQ");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "chat.job.completed",
                "chat.job.failed",
                "clip.job.chat-ready",
                "clip.job.completed",
                "clip.job.failed"
            })
    void terminalEventFailureFailsCollectionJob(String eventType) {
        recoverer.recover(message(eventType), new IllegalArgumentException("invalid result"));

        verify(eventService)
                .failEventHandling(
                        eq(JOB_ID),
                        org.mockito.ArgumentMatchers.isNull(),
                        eq(eventType),
                        contains("RabbitMQ event handling failed after retries"));
        verifyMovedToDeadLetterQueue();
        verify(collectionMetrics).recordMessagingEvent(eventType, "DLQ");
    }

    private void verifyMovedToDeadLetterQueue() {
        verify(rabbitTemplate)
                .send(
                        eq(""),
                        eq("collection.job.event.dlq"),
                        any(Message.class),
                        any(CorrelationData.class));
    }

    private Message message(String eventType) {
        String payload =
                """
                {"event_type":"%s"}
                """
                        .formatted(eventType);
        return MessageBuilder.withBody(payload.getBytes(StandardCharsets.UTF_8))
                .setCorrelationId(JOB_ID.toString())
                .build();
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
