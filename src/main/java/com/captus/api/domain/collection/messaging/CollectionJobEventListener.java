package com.captus.api.domain.collection.messaging;

import com.captus.api.domain.collection.config.CollectionJobEventListenerConfig;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.service.ChatJobCompletedService;
import com.captus.api.domain.collection.service.ClipJobCompletedService;
import com.captus.api.domain.collection.service.CollectionJobEventService;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
public class CollectionJobEventListener {

    private final CollectionJobEventParser parser;
    private final CollectionJobEventService eventService;
    private final ChatJobCompletedService chatCompletedService;
    private final ClipJobCompletedService clipCompletedService;
    private final CollectionMetrics collectionMetrics;
    private final CollectionMessagingProperties properties;
    private final ConfirmedQueuePublisher publisher;

    @RabbitListener(
            queues = {
                "${app.collection.messaging.queues.chat-event}",
                "${app.collection.messaging.queues.clip-event}"
            },
            containerFactory = CollectionJobEventListenerConfig.FACTORY_BEAN_NAME)
    public void consume(Message message) {
        CollectionJobEventMessage event = parser.parse(message);
        switch (event.eventType()) {
            case "chat.job.accepted", "chat.job.stage", "chat.job.failed",
                            "clip.job.accepted", "clip.job.stage", "clip.job.failed" ->
                    eventService.applyLifecycle(event);
            case "chat.job.completed" -> {
                if (event.payload().hasNonNull("s3_uri") && event.payload().hasNonNull("broadcast")) {
                    enqueueAnalysis(message);
                    return;
                }
                chatCompletedService.complete(event);
            }
            case "clip.job.chat-ready" -> {
                enqueueAnalysis(message);
                return;
            }
            case "clip.job.completed" -> clipCompletedService.complete(event);
            default -> {
                log.warn(
                        "Ignoring unknown collection job event type {}",
                        event.eventType());
                return;
            }
        }
        collectionMetrics.recordMessagingEvent(event.eventType(), "SUCCESS");
    }

    private void enqueueAnalysis(Message source) {
        Message task = MessageBuilder.withBody(source.getBody())
                .setCorrelationId(source.getMessageProperties().getCorrelationId())
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        try {
            publisher.send(properties.queues().chatAnalysis(), task)
                    .orTimeout(10, TimeUnit.SECONDS).join();
        } catch (RuntimeException exception) {
            throw new ImmediateRequeueAmqpException("Analysis queue publish was not confirmed", exception);
        }
    }

    @RabbitListener(
            id = "collectionChatAnalysis",
            queues = "${app.collection.messaging.queues.chat-analysis}",
            containerFactory = CollectionJobEventListenerConfig.FACTORY_BEAN_NAME)
    public void consumeAnalysis(Message message) {
        CollectionJobEventMessage event = parser.parse(message);
        switch (event.eventType()) {
            case "chat.job.completed" -> chatCompletedService.complete(event);
            case "clip.job.chat-ready" -> chatCompletedService.completeClipChat(event);
            default -> throw new IllegalArgumentException("Unexpected analysis event: " + event.eventType());
        }
        collectionMetrics.recordMessagingEvent(event.eventType(), "SUCCESS");
    }
}
