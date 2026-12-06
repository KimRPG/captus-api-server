package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.service.analysis.vod.VodChatAnalysisRequest;
import com.captus.api.domain.chat.service.analysis.vod.VodChatAnalysisService;
import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.dto.PipelineChatCompletedEvent;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class ChatJobCompletedServiceTest {

    @Mock private CollectionJobEventService eventService;
    @Mock private VodChatAnalysisService analysisService;
    @Mock private CollectionAnalysisCoordinator analysisCoordinator;
    @Mock private CollectionNotificationCoordinator notificationCoordinator;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ChatJobCompletedService service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(analysisCoordinator.prepareVod(any(), any(), any()))
                .thenAnswer(invocation -> invocation.<Supplier<UUID>>getArgument(2).get());
        service =
                new ChatJobCompletedService(
                        eventService,
                        analysisService,
                        analysisCoordinator,
                        objectMapper,
                        notificationCoordinator);
    }

    @Test
    void convertsCompletedEventAndStartsAnalysisForCollectionJob() throws Exception {
        UUID jobId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        CollectionJobEventMessage message =
                new CollectionJobEventMessage(
                        eventId,
                        "chat.job.completed",
                        Instant.parse("2026-08-06T01:02:03Z"),
                        jobId,
                        objectMapper.readTree(
                                """
                                {
                                  "event_id":"%s",
                                  "event_type":"chat.job.completed",
                                  "schema_version":1,
                                  "occurred_at":"2026-08-06T01:02:03Z",
                                  "job_id":"%s",
                                  "content_mode":"VOD",
                                  "video_url":"https://chzzk.naver.com/video/14344493",
                                  "message_count":100,
                                  "s3_uri":"s3://captus/chat/14344493_chzzk.parquet",
                                  "platform":"chzzk",
                                  "collected_at":"2026-08-06T01:02:00Z",
                                  "broadcast":{
                                    "title":"방송 제목",
                                    "channel_name":"채널명",
                                    "channel_id":"channel-id",
                                    "video_id":"14344493",
                                    "category":"게임",
                                    "concurrent_user_count":null,
                                    "open_date_ms":1785978000000,
                                    "duration":120.2,
                                    "thumbnail_url":"https://example.com/image.jpg"
                                  }
                                }
                                """
                                        .formatted(eventId, jobId)));
        when(eventService.beginChatCompletion(message)).thenReturn(true);
        UUID analysisJobId = UUID.randomUUID();
        when(analysisService.prepare(any(VodChatAnalysisRequest.class)))
                .thenReturn(analysisJobId);
        when(analysisCoordinator.succeedVod(jobId, null)).thenReturn(true);

        service.complete(message);

        ArgumentCaptor<VodChatAnalysisRequest> eventCaptor =
                ArgumentCaptor.forClass(VodChatAnalysisRequest.class);
        verify(analysisService).analyze(eq(analysisJobId), eventCaptor.capture(), any());
        VodChatAnalysisRequest analysisEvent = eventCaptor.getValue();
        assertThat(analysisEvent.platform()).isEqualTo(StreamingPlatform.CHZZK);
        assertThat(analysisEvent.videoId()).isEqualTo("14344493");
        assertThat(analysisEvent.broadcast().duration()).isEqualTo(121L);
        assertThat(analysisEvent.parquetUri())
                .isEqualTo("s3://captus/chat/14344493_chzzk.parquet");
        verify(analysisCoordinator).prepareVod(eq(jobId), org.mockito.ArgumentMatchers.isNull(), any());
        verify(analysisCoordinator).succeedVod(jobId, null);
        verify(notificationCoordinator)
                .completed(
                        eq(jobId),
                        argThat(
                                broadcast ->
                                        broadcast.title().equals("방송 제목")
                                                && broadcast.channelName().equals("채널명")));
        verify(eventService).recordProcessed(message);
    }

    @Test
    void completesCollectionWithoutAnalysisWhenArtifactIsUnavailable()
            throws Exception {
        UUID jobId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        CollectionJobEventMessage message =
                new CollectionJobEventMessage(
                        eventId,
                        "chat.job.completed",
                        Instant.parse("2026-08-06T01:02:03Z"),
                        jobId,
                        objectMapper.readTree(
                                """
                                {
                                  "event_id":"%s",
                                  "event_type":"chat.job.completed",
                                  "schema_version":1,
                                  "occurred_at":"2026-08-06T01:02:03Z",
                                  "job_id":"%s",
                                  "content_mode":"VOD",
                                  "video_url":"https://chzzk.naver.com/video/14344493",
                                  "message_count":null,
                                  "s3_uri":null,
                                  "platform":"chzzk",
                                  "collected_at":"2026-08-06T01:02:00Z",
                                  "broadcast":{
                                    "title":"방송 제목",
                                    "channel_name":"채널명",
                                    "channel_id":"channel-id",
                                    "video_id":"14344493",
                                    "category":"게임",
                                    "concurrent_user_count":null,
                                    "open_date_ms":1785978000000,
                                    "duration":120.2,
                                    "thumbnail_url":"https://example.com/image.jpg"
                                  }
                                }
                                """
                                        .formatted(eventId, jobId)));

        service.complete(message);

        verify(eventService)
                .completeChatWithoutAnalysis(
                        eq(message),
                        argThat(
                                event ->
                                        event.broadcast() != null
                                                && event.broadcast()
                                                        .channelId()
                                                        .equals("channel-id")));
        verify(eventService, never()).beginChatCompletion(message);
        verifyNoInteractions(analysisService);
        verify(notificationCoordinator)
                .completed(
                        eq(jobId),
                        argThat(
                                broadcast ->
                                        broadcast.title().equals("방송 제목")
                                                && broadcast.channelName().equals("채널명")));
    }

    @Test
    void propagatesAnalysisFailureToListenerForRetry()
            throws Exception {
        UUID jobId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        CollectionJobEventMessage message =
                new CollectionJobEventMessage(
                        eventId,
                        "chat.job.completed",
                        Instant.parse("2026-08-06T01:02:03Z"),
                        jobId,
                        objectMapper.readTree(
                                """
                                {
                                  "event_id":"%s",
                                  "event_type":"chat.job.completed",
                                  "schema_version":1,
                                  "occurred_at":"2026-08-06T01:02:03Z",
                                  "job_id":"%s",
                                  "content_mode":"VOD",
                                  "video_url":"https://chzzk.naver.com/video/14344493",
                                  "message_count":100,
                                  "s3_uri":"s3://captus/chat/14344493_chzzk.parquet",
                                  "platform":"chzzk",
                                  "collected_at":"2026-08-06T01:02:00Z",
                                  "broadcast":{
                                    "title":"방송 제목",
                                    "channel_name":"채널명",
                                    "channel_id":"channel-id",
                                    "video_id":"14344493",
                                    "category":"게임",
                                    "concurrent_user_count":null,
                                    "open_date_ms":1785978000000,
                                    "duration":120.2,
                                    "thumbnail_url":"https://example.com/image.jpg"
                                  }
                                }
                                """
                                        .formatted(eventId, jobId)));
        IllegalStateException failure =
                new IllegalStateException("analysis failed");
        when(eventService.beginChatCompletion(message)).thenReturn(true);
        UUID analysisJobId = UUID.randomUUID();
        when(analysisService.prepare(any(VodChatAnalysisRequest.class)))
                .thenReturn(analysisJobId);
        doThrow(failure)
                .when(analysisService)
                .analyze(eq(analysisJobId), any(VodChatAnalysisRequest.class), any());

        assertThatThrownBy(() -> service.complete(message)).isSameAs(failure);

        verify(analysisService)
                .analyze(eq(analysisJobId), any(VodChatAnalysisRequest.class), any());
        verify(analysisCoordinator).prepareVod(eq(jobId), org.mockito.ArgumentMatchers.isNull(), any());
        verify(analysisCoordinator, never()).succeedVod(jobId, null);
        verify(eventService, never()).recordProcessed(message);
    }

    @Test
    void analyzesClipChatReadyEventWithoutCompletingClipJob() throws Exception {
        UUID jobId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        CollectionJobEventMessage message =
                new CollectionJobEventMessage(
                        eventId,
                        "clip.job.chat-ready",
                        Instant.parse("2026-08-07T12:21:03Z"),
                        jobId,
                        objectMapper.readTree(
                                """
                                {
                                  "event_id":"%s",
                                  "event_type":"clip.job.chat-ready",
                                  "schema_version":1,
                                  "occurred_at":"2026-08-07T12:21:03Z",
                                  "job_id":"%s",
                                  "content_mode":"VOD",
                                  "video_url":"https://chzzk.naver.com/video/14468386",
                                  "platform":"chzzk",
                                  "collected_at":"2026-08-07T12:21:03.561Z",
                                  "broadcast":{
                                    "title":"방송 제목",
                                    "channel_name":"아호밍 AHOMING",
                                    "channel_id":"df0553bcb31247eaad8292166d0e421b",
                                    "video_id":14468386,
                                    "category":"음악/노래",
                                    "concurrent_user_count":null,
                                    "open_date_ms":1785508708861,
                                    "duration":17082,
                                    "thumbnail_url":"https://example.com/thumbnail.jpg"
                                  },
                                  "message_count":1310,
                                  "s3_uri":"s3://captus/chat/14468386_chzzk.parquet"
                                }
                                """
                                        .formatted(eventId, jobId)));
        when(eventService.beginClipChatAnalysis(message)).thenReturn(true);
        UUID analysisJobId = UUID.randomUUID();
        when(analysisService.prepare(any(VodChatAnalysisRequest.class)))
                .thenReturn(analysisJobId);

        service.completeClipChat(message);

        ArgumentCaptor<VodChatAnalysisRequest> requestCaptor =
                ArgumentCaptor.forClass(VodChatAnalysisRequest.class);
        verify(analysisService).analyze(eq(analysisJobId), requestCaptor.capture(), any());
        assertThat(requestCaptor.getValue().platform())
                .isEqualTo(StreamingPlatform.CHZZK);
        assertThat(requestCaptor.getValue().videoId()).isEqualTo("14468386");
        assertThat(requestCaptor.getValue().broadcast().channelName())
                .isEqualTo("아호밍 AHOMING");
        assertThat(requestCaptor.getValue().parquetUri())
                .isEqualTo("s3://captus/chat/14468386_chzzk.parquet");
        verify(analysisCoordinator).prepareVod(eq(jobId), org.mockito.ArgumentMatchers.isNull(), any());
        verify(analysisCoordinator).succeedVod(jobId, null);
        verify(notificationCoordinator, never())
                .completed(eq(jobId), any());
        verify(eventService).recordProcessed(message);
        verify(eventService, never())
                .completeChatWithoutAnalysis(
                        eq(message), any(PipelineChatCompletedEvent.class));
    }
}
