package com.captus.api.domain.collection.dto;

import java.util.UUID;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PipelineChatCompletedEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        UUID jobId,
        String contentMode,
        String videoUrl,
        Long messageCount,
        String s3Uri,
        String platform,
        String collectedAt,
        PipelineBroadcastPayload broadcast) {

    public PipelineChatCompletedEvent {
        if (!"chat.job.completed".equals(eventType)) {
            throw new IllegalArgumentException("event_type must be chat.job.completed");
        }
        if (schemaVersion != 1) {
            throw new IllegalArgumentException("schema_version must be 1");
        }
        if (s3Uri != null && s3Uri.isBlank()) {
            throw new IllegalArgumentException(
                    "chat completed s3_uri must not be blank when present");
        }
        if (platform == null || platform.isBlank()) {
            throw new IllegalArgumentException(
                    "chat completed platform must not be blank");
        }
    }
}
