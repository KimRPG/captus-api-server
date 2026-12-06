package com.captus.api.domain.collection.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PipelineJobRequest(
        UUID eventId,
        String eventType,
        int schemaVersion,
        String occurredAt,
        UUID jobId,
        String platform,
        String contentMode,
        String videoUrl,
        @JsonInclude(JsonInclude.Include.NON_EMPTY)
        Map<String, Object> options) {}
