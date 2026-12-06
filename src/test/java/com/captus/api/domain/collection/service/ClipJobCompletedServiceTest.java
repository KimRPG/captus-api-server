package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.dto.PipelineClipCompletedEvent;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class ClipJobCompletedServiceTest {

    @Mock private CollectionJobEventService eventService;
    @Mock private CollectionNotificationCoordinator notificationCoordinator;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ClipJobCompletedService service;

    @BeforeEach
    void setUp() {
        service =
                new ClipJobCompletedService(
                        eventService, objectMapper, notificationCoordinator);
    }

    @Test
    void convertsCompletedEventAndDelegatesAtomicPersistence() throws Exception {
        UUID jobId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        CollectionJobEventMessage message =
                new CollectionJobEventMessage(
                        eventId,
                        "clip.job.completed",
                        Instant.parse("2026-08-06T01:02:03Z"),
                        jobId,
                        objectMapper.readTree(
                                """
                                {
                                  "event_id":"%s",
                                  "event_type":"clip.job.completed",
                                  "schema_version":1,
                                  "occurred_at":"2026-08-06T01:02:03Z",
                                  "job_id":"%s",
                                  "content_mode":"VOD",
                                  "video_url":"https://chzzk.naver.com/video/14344493",
                                  "clips":[{
                                    "clip_id":"spike_10",
                                    "spike_sec":10,
                                    "start_sec":5,
                                    "end_sec":30,
                                    "title":"늙어서 틀챔스에 눈물",
                                    "summary":"직장에서 은어로 텃세를 겪은 이야기",
                                    "score":8,
                                    "s3_uri":"s3://captus/clips/spike_10.mp4",
                                    "edit_s3_uri":"s3://captus/clips/spike_10.edit.json",
                                    "thumbnail_s3_uri":"s3://captus/clips/spike_10.jpg"
                                  }],
                                  "clip_count":1,
                                  "platform":"chzzk",
                                  "collected_at":"2026-08-06T01:02:00Z",
                                  "broadcast":null
                                }
                                """
                                        .formatted(eventId, jobId)));
        when(eventService.completeClip(
                        eq(message), any(PipelineClipCompletedEvent.class)))
                .thenReturn(true);

        service.complete(message);

        ArgumentCaptor<PipelineClipCompletedEvent> eventCaptor =
                ArgumentCaptor.forClass(PipelineClipCompletedEvent.class);
        verify(eventService).completeClip(eq(message), eventCaptor.capture());
        PipelineClipCompletedEvent completed = eventCaptor.getValue();
        assertThat(completed.clipCount()).isEqualTo(1);
        assertThat(completed.clips().getFirst().clipId())
                .isEqualTo("spike_10");
        assertThat(completed.clips().getFirst().title())
                .isEqualTo("늙어서 틀챔스에 눈물");
        assertThat(completed.clips().getFirst().summary())
                .isEqualTo("직장에서 은어로 텃세를 겪은 이야기");
        assertThat(completed.clips().getFirst().score()).isEqualTo(8);
        assertThat(completed.clips().getFirst().editS3Uri())
                .isEqualTo("s3://captus/clips/spike_10.edit.json");
        assertThat(completed.clips().getFirst().thumbnailS3Uri())
                .isEqualTo("s3://captus/clips/spike_10.jpg");
        verify(notificationCoordinator).completed(jobId, null);
    }
}
