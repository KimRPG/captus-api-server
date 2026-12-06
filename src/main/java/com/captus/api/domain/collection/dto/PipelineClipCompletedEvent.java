package com.captus.api.domain.collection.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonIgnoreProperties("attempt_id")
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PipelineClipCompletedEvent(
        UUID eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        UUID jobId,
        String contentMode,
        String videoUrl,
        List<PipelineClipPayload> clips,
        int clipCount,
        String platform,
        String collectedAt,
        PipelineBroadcastPayload broadcast) {

    public PipelineClipCompletedEvent {
        if (!"clip.job.completed".equals(eventType)) {
            throw new IllegalArgumentException("event_type must be clip.job.completed");
        }
        if (schemaVersion != 1) {
            throw new IllegalArgumentException("schema_version must be 1");
        }
        if (clips == null || clips.size() != clipCount) {
            throw new IllegalArgumentException("clip_count must match clips size");
        }
        if (platform == null || platform.isBlank()) {
            throw new IllegalArgumentException(
                    "clip completed platform must not be blank");
        }
        if (collectedAt == null || collectedAt.isBlank()) {
            throw new IllegalArgumentException(
                    "clip completed collected_at must not be blank");
        }
    }
}
