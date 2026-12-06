package com.captus.api.domain.collection.messaging;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.service.CollectionJobEventService;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory.ConfirmType;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecovererWithConfirms;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
public class CollectionJobEventFailureRecoverer implements MessageRecoverer {

    private final CollectionJobEventService eventService;
    private final MessageRecoverer deadLetterRecoverer;
    private final ObjectMapper objectMapper;
    private final CollectionMetrics collectionMetrics;

    public CollectionJobEventFailureRecoverer(
            CollectionJobEventService eventService,
            CollectionMessagingProperties properties,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            CollectionMetrics collectionMetrics) {
        this.eventService = eventService;
        this.objectMapper = objectMapper;
        this.collectionMetrics = collectionMetrics;
        this.deadLetterRecoverer =
                new RepublishMessageRecovererWithConfirms(
                        rabbitTemplate, "", properties.queues().eventDlq(), ConfirmType.CORRELATED);
    }

    @Override
    @Transactional
    public void recover(Message message, Throwable cause) {
        for (Throwable failure = cause; failure != null; failure = failure.getCause()) {
            if (failure instanceof ImmediateRequeueAmqpException requeue) {
                throw requeue;
            }
        }
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        String eventType = eventType(payload);
        if (isCriticalEvent(eventType)) {
            failCollectionJob(message.getMessageProperties().getCorrelationId(), payload, cause);
        }
        deadLetterRecoverer.recover(message, cause);
        collectionMetrics.recordMessagingEvent(eventType, "DLQ");
        log.error(
                "Collection job event moved to DLQ from queue {} with job key {}",
                message.getMessageProperties().getConsumerQueue(),
                message.getMessageProperties().getCorrelationId(),
                cause);
    }

    private String eventType(String payload) {
        try {
            JsonNode event = objectMapper.readTree(payload);
            if (event == null) {
                return null;
            }
            JsonNode eventType = event.get("event_type");
            return eventType != null && eventType.isTextual()
                    ? eventType.asString()
                    : null;
        } catch (JacksonException exception) {
            return null;
        }
    }

    private boolean isCriticalEvent(String eventType) {
        return "chat.job.completed".equals(eventType)
                || "chat.job.failed".equals(eventType)
                || "clip.job.chat-ready".equals(eventType)
                || "clip.job.completed".equals(eventType)
                || "clip.job.failed".equals(eventType);
    }

    private void failCollectionJob(String key, String payload, Throwable cause) {
        if (key == null) {
            return;
        }
        UUID jobId;
        UUID attemptId;
        try {
            jobId = UUID.fromString(key);
            JsonNode event = objectMapper.readTree(payload);
            JsonNode attempt = event.get("attempt_id");
            attemptId = attempt == null || attempt.isNull()
                    ? null : UUID.fromString(attempt.asString());
        } catch (IllegalArgumentException | JacksonException ignored) {
            log.warn("Cannot associate failed collection event with job key {}", key);
            return;
        }
        eventService.failEventHandling(jobId, attemptId, eventType(payload), errorMessage(cause));
    }

    private String errorMessage(Throwable cause) {
        String detail = cause.getMessage();
        if (detail == null || detail.isBlank()) {
            detail = cause.getClass().getSimpleName();
        }
        return "RabbitMQ event handling failed after retries: " + detail;
    }
}
