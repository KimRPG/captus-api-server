package com.captus.api.domain.collection.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.dto.PipelineJobRequest;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class PipelineJobRequestFactoryTest {

    private final PipelineJobRequestFactory factory =
            new PipelineJobRequestFactory();

    @Test
    void createsChatRequestFromPersistedJob() {
        UUID jobId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant createdAt = Instant.parse("2026-08-06T01:35:10Z");
        CollectionJob job = mock(CollectionJob.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getRequestEventId()).thenReturn(eventId);
        when(job.getCreatedAt()).thenReturn(createdAt);
        when(job.getJobKind()).thenReturn(CollectionJobKind.CHAT);
        when(job.getType()).thenReturn(CollectionType.VOD);
        when(job.getPlatform()).thenReturn(StreamingPlatform.CHZZK);
        when(job.getTargetUrl())
                .thenReturn("https://chzzk.naver.com/video/14537708");

        PipelineJobRequest request = factory.create(job);

        assertThat(request.eventId()).isEqualTo(eventId);
        assertThat(request.eventType()).isEqualTo("chat.job.request");
        assertThat(request.schemaVersion()).isEqualTo(1);
        assertThat(request.occurredAt()).isEqualTo(createdAt.toString());
        assertThat(request.jobId()).isEqualTo(jobId);
        assertThat(request.platform()).isEqualTo("chzzk");
        assertThat(request.contentMode()).isEqualTo("VOD");
        assertThat(request.options()).containsEntry("chat_format", "parquet");
    }

    @Test
    void createsClipRequestWithoutOverridingPipelineOptions() throws Exception {
        CollectionJob job = mock(CollectionJob.class);
        when(job.getId()).thenReturn(UUID.randomUUID());
        when(job.getRequestEventId()).thenReturn(UUID.randomUUID());
        when(job.getCreatedAt())
                .thenReturn(Instant.parse("2026-08-06T01:35:10Z"));
        when(job.getJobKind()).thenReturn(CollectionJobKind.CLIP);
        when(job.getType()).thenReturn(CollectionType.VOD);
        when(job.getPlatform()).thenReturn(StreamingPlatform.CHZZK);
        when(job.getTargetUrl())
                .thenReturn("https://chzzk.naver.com/video/14537708");

        PipelineJobRequest request = factory.create(job);
        ObjectMapper objectMapper = new ObjectMapper();
        JsonNode json =
                objectMapper.readTree(objectMapper.writeValueAsString(request));

        assertThat(request.eventType()).isEqualTo("clip.job.request");
        assertThat(request.options()).isEmpty();
        assertThat(json.has("options")).isFalse();
    }

    @Test
    void serializesRequestAsSnakeCaseJson() throws Exception {
        PipelineJobRequest request =
                new PipelineJobRequest(
                        UUID.randomUUID(),
                        "chat.job.request",
                        1,
                        "2026-08-06T01:35:10Z",
                        UUID.randomUUID(),
                        "chzzk",
                        "VOD",
                        "https://chzzk.naver.com/video/14537708",
                        Map.of("chat_format", "parquet"));
        ObjectMapper objectMapper = new ObjectMapper();

        JsonNode json =
                objectMapper.readTree(objectMapper.writeValueAsString(request));

        assertThat(json.get("event_id").asString())
                .isEqualTo(request.eventId().toString());
        assertThat(json.get("event_type").asString())
                .isEqualTo("chat.job.request");
        assertThat(json.get("schema_version").asInt()).isEqualTo(1);
        assertThat(json.get("occurred_at").asString())
                .isEqualTo("2026-08-06T01:35:10Z");
        assertThat(json.get("job_id").asString())
                .isEqualTo(request.jobId().toString());
        assertThat(json.get("content_mode").asString()).isEqualTo("VOD");
        assertThat(json.get("video_url").asString())
                .isEqualTo("https://chzzk.naver.com/video/14537708");
        assertThat(json.get("options").get("chat_format").asString())
                .isEqualTo("parquet");
    }
}
