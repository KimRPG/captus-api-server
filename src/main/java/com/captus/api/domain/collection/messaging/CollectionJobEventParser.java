package com.captus.api.domain.collection.messaging;

import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.amqp.core.Message;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class CollectionJobEventParser {

    private static final int SCHEMA_VERSION = 1;

    private final ObjectMapper objectMapper;

    public CollectionJobEventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public CollectionJobEventMessage parse(Message message) {
        JsonNode payload = readPayload(new String(message.getBody(), StandardCharsets.UTF_8));
        require(payload.isObject(), "collection job event must be a JSON object");
        require(
                requiredInt(payload, "schema_version") == SCHEMA_VERSION,
                "unsupported collection job event schema version");
        UUID jobId = requiredUuid(payload, "job_id");
        require(
                jobId.toString().equals(message.getMessageProperties().getCorrelationId()),
                "correlation_id must match payload job_id");
        return new CollectionJobEventMessage(
                requiredUuid(payload, "event_id"),
                requiredText(payload, "event_type"),
                requiredInstant(payload, "occurred_at"),
                jobId,
                payload);
    }

    private JsonNode readPayload(String value) {
        try {
            return objectMapper.readTree(value);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "collection job event JSON parsing failed", exception);
        }
    }

    private String requiredText(JsonNode payload, String name) {
        JsonNode value = payload.get(name);
        require(
                value != null && value.isTextual() && !value.asString().isBlank(),
                name + " is required");
        return value.asString();
    }

    private int requiredInt(JsonNode payload, String name) {
        JsonNode value = payload.get(name);
        require(value != null && value.isIntegralNumber(), name + " is required");
        return value.asInt();
    }

    private UUID requiredUuid(JsonNode payload, String name) {
        try {
            return UUID.fromString(requiredText(payload, name));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(name + " must be a UUID", exception);
        }
    }

    private Instant requiredInstant(JsonNode payload, String name) {
        try {
            return Instant.parse(requiredText(payload, name));
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException(name + " must be an ISO-8601 instant", exception);
        }
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
