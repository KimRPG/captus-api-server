package com.captus.api.domain.collection.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonIgnoreProperties("attempt_id")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PipelineClipChatReadyEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        UUID jobId,
        String contentMode,
        String videoUrl,
        String platform,
        String collectedAt,
        PipelineBroadcastPayload broadcast,
        Long messageCount,
        String s3Uri) {

    public PipelineClipChatReadyEvent {
        if (!"clip.job.chat-ready".equals(eventType)) {
            throw new IllegalArgumentException(
                    "event_type must be clip.job.chat-ready");
        }
        if (schemaVersion != 1) {
            throw new IllegalArgumentException("schema_version must be 1");
        }
        if (platform == null || platform.isBlank()) {
            throw new IllegalArgumentException(
                    "clip chat-ready platform must not be blank");
        }
        if (collectedAt == null || collectedAt.isBlank()) {
            throw new IllegalArgumentException(
                    "clip chat-ready collected_at must not be blank");
        }
        if (broadcast == null) {
            throw new IllegalArgumentException(
                    "clip chat-ready broadcast must not be null");
        }
        if (s3Uri == null || s3Uri.isBlank()) {
            throw new IllegalArgumentException(
                    "clip chat-ready s3_uri must not be blank");
        }
    }
}
