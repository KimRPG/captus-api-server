package com.captus.api.domain.collection.dto;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record CollectionJobEventMessage(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        UUID jobId,
        JsonNode payload) {

    public UUID attemptId() {
        JsonNode value = payload.get("attempt_id");
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("attempt_id must be a UUID");
        }
        return UUID.fromString(value.asString());
    }
}
