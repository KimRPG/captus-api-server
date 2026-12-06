package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.dto.PipelineBroadcastPayload;
import com.captus.api.domain.collection.dto.PipelineChatCompletedEvent;
import com.captus.api.domain.collection.dto.PipelineClipCompletedEvent;
import com.captus.api.domain.collection.dto.PipelineClipPayload;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobProgressStage;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.collection.repository.CollectionJobEventInboxRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.stream.service.VodStreamProvisioner;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class CollectionJobEventServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-06T01:02:03Z");

    @Mock private CollectionJobRepository jobRepository;
    @Mock private CollectionJobEventInboxRepository inboxRepository;
    @Mock private CollectionJobClipService clipService;
    @Mock private VodStreamProvisioner streamProvisioner;
    @Mock private CollectionMetrics collectionMetrics;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private CollectionJobEventService service;
    private CollectionJob job;

    @BeforeEach
    void setUp() {
        service =
                new CollectionJobEventService(
                        jobRepository,
                        inboxRepository,
                        clipService,
                        streamProvisioner,
                        objectMapper,
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        collectionMetrics);
        job =
                CollectionJob.builder()
                        .id(UUID.randomUUID())
                        .type(CollectionType.VOD)
                        .platform(StreamingPlatform.CHZZK)
                        .targetId("14344493")
                        .targetUrl("https://chzzk.naver.com/video/14344493")
                        .deduplicationKey("CHAT:VOD:CHZZK:14344493")
                        .build();
    }

    @Test
    void appliesAcceptedAndCollectingProgressEvents() throws Exception {
        CollectionJobEventMessage accepted =
                event("chat.job.accepted", "{}");
        CollectionJobEventMessage stage =
                event(
                        "chat.job.stage",
                        """
                        {"stage":"COLLECTING","done":30,"total":120}
                        """);
        when(jobRepository.findByIdForUpdate(job.getId()))
                .thenReturn(Optional.of(job));

        service.applyLifecycle(accepted);
        service.applyLifecycle(stage);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.COLLECTING);
        assertThat(job.getProgressStage())
                .isEqualTo(CollectionJobProgressStage.COLLECTING);
        assertThat(job.getProgressDone()).isEqualTo(30);
        assertThat(job.getProgressTotal()).isEqualTo(120);
        assertThat(job.getStartedAt()).isEqualTo(NOW);
        assertThat(job.getLastEventAt()).isEqualTo(NOW);
        verify(inboxRepository).save(
                org.mockito.ArgumentMatchers.argThat(
                        inbox -> inbox.getEventId().equals(accepted.eventId())));
        verify(inboxRepository).save(
                org.mockito.ArgumentMatchers.argThat(
                        inbox -> inbox.getEventId().equals(stage.eventId())));
    }

    @Test
    void ignoresAlreadyProcessedEvent() throws Exception {
        CollectionJobEventMessage event = event("chat.job.accepted", "{}");
        when(inboxRepository.existsById(event.eventId())).thenReturn(true);

        service.applyLifecycle(event);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.QUEUED);
        verify(jobRepository, never()).findByIdForUpdate(job.getId());
    }

    @Test
    void recordsPipelineFailureAndReleasesDeduplicationKey() throws Exception {
        CollectionJobEventMessage event =
                event(
                        "chat.job.failed",
                        """
                        {"error_code":"pipeline_error","message":"collector failed"}
                        """);
        when(jobRepository.findByIdForUpdate(job.getId()))
                .thenReturn(Optional.of(job));

        service.applyLifecycle(event);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.FAILED);
        assertThat(job.getErrorCode()).isEqualTo("pipeline_error");
        assertThat(job.getErrorMessage()).isEqualTo("collector failed");
        assertThat(job.getDeduplicationKey()).isNull();
        verify(collectionMetrics)
                .recordTerminalTransition(job, CollectionJobStatus.QUEUED);
    }

    @Test
    void upsertsCompletedClipFromProcessingStage() throws Exception {
        job = clipJob();
        CollectionJobEventMessage event =
                event(
                        "clip.job.stage",
                        """
                        {
                          "stage":"PROCESSING",
                          "done":1,
                          "total":2,
                          "clip":{
                            "clip_id":"spike_10",
                            "spike_sec":10,
                            "start_sec":5,
                            "end_sec":30,
                            "title":"늙어서 틀챔스에 눈물",
                            "score":8,
                            "s3_uri":"s3://captus/clips/spike_10.mp4"
                          }
                        }
                        """);
        when(jobRepository.findByIdForUpdate(job.getId()))
                .thenReturn(Optional.of(job));

        service.applyLifecycle(event);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.ANALYZING);
        assertThat(job.getProgressStage())
                .isEqualTo(CollectionJobProgressStage.PROCESSING);
        verify(clipService)
                .upsert(
                        org.mockito.ArgumentMatchers.eq(job),
                        org.mockito.ArgumentMatchers.argThat(
                                clips ->
                                        clips.size() == 1
                                                && clips.getFirst()
                                                        .clipId()
                                                        .equals("spike_10")
                                                && clips.getFirst()
                                                        .title()
                                                        .equals("늙어서 틀챔스에 눈물")));
    }

    @Test
    void completesClipJobAndPersistsFinalResults() throws Exception {
        job = clipJobWithCompletedChatAnalysis();
        CollectionJobEventMessage message =
                event("clip.job.completed", "{}");
        List<PipelineClipPayload> clips =
                List.of(
                        new PipelineClipPayload(
                                "spike_10",
                                10.0,
                                5.0,
                                30.0,
                                "늙어서 틀챔스에 눈물",
                                "클립 요약",
                                8,
                                "s3://captus/clips/spike_10.mp4",
                                "s3://captus/clips/spike_10.edit.json",
                                "s3://captus/clips/spike_10.jpg"));
        PipelineClipCompletedEvent completed =
                new PipelineClipCompletedEvent(
                        message.eventId(),
                        message.eventType(),
                        1,
                        NOW.toString(),
                        job.getId(),
                        "VOD",
                        job.getTargetUrl(),
                        clips,
                        1,
                        "chzzk",
                        NOW.toString(),
                        broadcast());
        when(jobRepository.findByIdForUpdate(job.getId()))
                .thenReturn(Optional.of(job));

        service.completeClip(message, completed);

        verify(clipService).upsert(job, clips);
        verify(streamProvisioner)
                .provision(
                        org.mockito.ArgumentMatchers.eq(StreamingPlatform.CHZZK),
                        org.mockito.ArgumentMatchers.eq("14344493"),
                        org.mockito.ArgumentMatchers.argThat(
                                metadata ->
                                        metadata.channelId().equals("channel-id")
                                                && metadata.durationSeconds() == 121L));
        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.SUCCESS);
        assertThat(job.getFinishedAt()).isEqualTo(NOW);
        assertThat(job.getLastEventAt()).isEqualTo(NOW);
        verify(collectionMetrics)
                .recordTerminalTransition(job, CollectionJobStatus.QUEUED);
        verify(inboxRepository)
                .save(
                        org.mockito.ArgumentMatchers.argThat(
                                inbox ->
                                        inbox.getEventId()
                                                .equals(message.eventId())));
    }

    @Test
    void keepsClipJobAnalyzingUntilChatAnalysisCompletes() throws Exception {
        job = clipJob();
        CollectionJobEventMessage message =
                event("clip.job.completed", "{}");
        PipelineClipCompletedEvent completed =
                new PipelineClipCompletedEvent(
                        message.eventId(),
                        message.eventType(),
                        1,
                        NOW.toString(),
                        job.getId(),
                        "VOD",
                        job.getTargetUrl(),
                        List.of(),
                        0,
                        "chzzk",
                        NOW.toString(),
                        broadcast());
        when(jobRepository.findByIdForUpdate(job.getId()))
                .thenReturn(Optional.of(job));

        service.completeClip(message, completed);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.ANALYZING);
        assertThat(job.getFinishedAt()).isNull();
        verify(inboxRepository)
                .save(
                        org.mockito.ArgumentMatchers.argThat(
                                inbox -> inbox.getEventId().equals(message.eventId())));
    }

    @Test
    void completesChatJobWithoutAnalysisAndRecordsEvent() throws Exception {
        CollectionJobEventMessage message =
                event("chat.job.completed", "{}");
        when(jobRepository.findByIdForUpdate(job.getId()))
                .thenReturn(Optional.of(job));

        PipelineChatCompletedEvent completed =
                new PipelineChatCompletedEvent(
                        message.eventId(),
                        message.eventType(),
                        1,
                        NOW.toString(),
                        job.getId(),
                        "VOD",
                        job.getTargetUrl(),
                        null,
                        null,
                        "chzzk",
                        NOW.toString(),
                        broadcast());

        service.completeChatWithoutAnalysis(message, completed);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.SUCCESS);
        assertThat(job.getFinishedAt()).isEqualTo(NOW);
        assertThat(job.getLastEventAt()).isEqualTo(NOW);
        verify(collectionMetrics)
                .recordTerminalTransition(job, CollectionJobStatus.QUEUED);
        verify(streamProvisioner)
                .provision(
                        org.mockito.ArgumentMatchers.eq(StreamingPlatform.CHZZK),
                        org.mockito.ArgumentMatchers.eq("14344493"),
                        org.mockito.ArgumentMatchers.argThat(
                                metadata -> metadata.title().equals("방송 제목")));
        verify(inboxRepository)
                .save(
                        org.mockito.ArgumentMatchers.argThat(
                                inbox ->
                                        inbox.getEventId()
                                                .equals(message.eventId())));
    }

    private CollectionJobEventMessage event(String eventType, String fields)
            throws Exception {
        JsonNode payload = objectMapper.readTree(fields);
        return new CollectionJobEventMessage(
                UUID.randomUUID(), eventType, NOW, job.getId(), payload);
    }

    private PipelineBroadcastPayload broadcast() {
        return new PipelineBroadcastPayload(
                "방송 제목",
                "채널명",
                "channel-id",
                objectMapper.valueToTree(14344493),
                "게임",
                null,
                1_785_974_400_000L,
                120.2,
                "https://example.com/thumbnail.jpg");
    }

    private CollectionJob clipJob() {
        return CollectionJob.builder()
                .id(UUID.randomUUID())
                .jobKind(CollectionJobKind.CLIP)
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14344493")
                .targetUrl("https://chzzk.naver.com/video/14344493")
                .deduplicationKey("CLIP:VOD:CHZZK:14344493")
                .build();
    }

    private CollectionJob clipJobWithCompletedChatAnalysis() {
        CollectionJob completedJob =
                CollectionJob.builder()
                .id(UUID.randomUUID())
                .jobKind(CollectionJobKind.CLIP)
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14344493")
                .targetUrl("https://chzzk.naver.com/video/14344493")
                .deduplicationKey("CLIP:VOD:CHZZK:14344493")
                .analysisJobId(UUID.randomUUID())
                .build();
        completedJob.completeChatAnalysis(NOW);
        return completedJob;
    }
}
