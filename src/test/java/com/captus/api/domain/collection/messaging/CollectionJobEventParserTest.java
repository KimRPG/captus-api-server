package com.captus.api.domain.collection.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import tools.jackson.databind.ObjectMapper;

class CollectionJobEventParserTest {

    private static final UUID JOB_ID =
            UUID.fromString("4a029276-d582-4bea-b900-bfdddfa24a92");

    private final CollectionJobEventParser parser =
            new CollectionJobEventParser(new ObjectMapper());

    @Test
    void parsesVersionOneEventWhenCorrelationIdMatchesJobId() {
        CollectionJobEventMessage event =
                parser.parse(message(JOB_ID.toString(), "chat.job.accepted", 1));

        assertThat(event.jobId()).isEqualTo(JOB_ID);
        assertThat(event.eventType()).isEqualTo("chat.job.accepted");
        assertThat(event.occurredAt())
                .isEqualTo(Instant.parse("2026-08-06T01:02:03Z"));
    }

    @Test
    void rejectsEventWhenCorrelationIdDoesNotMatchJobId() {
        assertThatThrownBy(
                        () ->
                                parser.parse(
                                        message(
                                                UUID.randomUUID().toString(),
                                                "chat.job.accepted",
                                                1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("correlation_id must match payload job_id");
    }

    @Test
    void rejectsUnsupportedSchemaVersion() {
        assertThatThrownBy(
                        () ->
                                parser.parse(
                                        message(
                                                JOB_ID.toString(),
                                                "chat.job.accepted",
                                                2)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("unsupported collection job event schema version");
    }

    private Message message(
            String correlationId, String eventType, int schemaVersion) {
        String payload =
                """
                {
                  "event_id": "bd596370-6964-4bc2-bbfd-bcb393706231",
                  "event_type": "%s",
                  "schema_version": %d,
                  "occurred_at": "2026-08-06T01:02:03Z",
                  "job_id": "%s"
                }
                """
                        .formatted(eventType, schemaVersion, JOB_ID);
        return MessageBuilder.withBody(payload.getBytes(StandardCharsets.UTF_8))
                .setCorrelationId(correlationId)
                .build();
    }
}
