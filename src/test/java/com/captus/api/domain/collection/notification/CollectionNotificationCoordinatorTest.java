package com.captus.api.domain.collection.notification;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.dto.PipelineBroadcastPayload;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.service.CollectionRequestResult;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import com.captus.api.domain.stream.service.StreamQueryService;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import com.captus.api.global.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.scheduling.TaskScheduler;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class CollectionNotificationCoordinatorTest {

    private static final Instant NOW = Instant.parse("2026-08-18T01:02:03Z");
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    @Mock private WebexCollectionNotifier notifier;
    @Mock private CollectionJobRepository jobRepository;
    @Mock private StreamQueryService streamQueryService;
    @Mock private TaskScheduler taskScheduler;
    @Mock private ScheduledFuture<?> scheduledFuture;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private CollectionNotificationCoordinator coordinator;

    @BeforeEach
    void setUp() {
        coordinator =
                new CollectionNotificationCoordinator(
                        notifier,
                        new WebexNotificationProperties(
                                "https://example.com/webhook", TIMEOUT),
                        jobRepository,
                        streamQueryService,
                        taskScheduler,
                        Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void tracksCompletionWithoutSendingRequestAndCancelsTimeout() {
        CollectionJob job = job(CollectionJobStatus.QUEUED);
        ArgumentCaptor<Runnable> timeoutTask =
                ArgumentCaptor.forClass(Runnable.class);
        doReturn(scheduledFuture)
                .when(taskScheduler)
                .schedule(timeoutTask.capture(), eq(NOW.plus(TIMEOUT)));

        coordinator.requested(user(), new CollectionRequestResult(job, false));
        verifyNoInteractions(notifier);
        coordinator.completed(job.getId(), broadcast());

        CollectionNotificationContext expected = CollectionNotificationContext.from(
                user(), new CollectionRequestResult(job, false));
        verify(scheduledFuture).cancel(false);
        verify(notifier)
                .notifyCompleted(
                        eq(expected),
                        org.mockito.ArgumentMatchers.argThat(
                                details ->
                                        details.channelName().equals("채널명")
                                                && details.title().equals("방송 제목")));

        timeoutTask.getValue().run();
        verify(notifier, never())
                .notifyTimedOut(any(), any(), any());
    }

    @Test
    void sendsRedFailureNotificationAfterTimeout() {
        CollectionJob queuedJob = job(CollectionJobStatus.QUEUED);
        CollectionJob failedJob = job(queuedJob.getId(), CollectionJobStatus.FAILED);
        ArgumentCaptor<Runnable> timeoutTask =
                ArgumentCaptor.forClass(Runnable.class);
        doReturn(scheduledFuture)
                .when(taskScheduler)
                .schedule(timeoutTask.capture(), eq(NOW.plus(TIMEOUT)));
        when(jobRepository.findById(queuedJob.getId()))
                .thenReturn(Optional.of(failedJob));

        coordinator.requested(
                user(), new CollectionRequestResult(queuedJob, false));
        timeoutTask.getValue().run();

        verify(notifier)
                .notifyTimedOut(
                        any(CollectionNotificationContext.class),
                        eq(failedJob),
                        eq(TIMEOUT));

        coordinator.completed(queuedJob.getId(), broadcast());
        verify(notifier, never())
                .notifyCompleted(any(), any());
    }

    @Test
    void immediatelyCompletesReusedSuccessfulJobWithStoredBroadcast() {
        CollectionJob successfulJob = job(CollectionJobStatus.SUCCESS);
        BroadcastInfoResponse broadcastInfo = broadcastInfo();
        when(streamQueryService.findBroadcastInfo(
                        StreamingPlatform.CHZZK, successfulJob.getTargetId()))
                .thenReturn(Optional.of(broadcastInfo));

        coordinator.requested(
                user(), new CollectionRequestResult(successfulJob, true));

        verify(notifier)
                .notifyCompleted(
                        any(CollectionNotificationContext.class),
                        org.mockito.ArgumentMatchers.argThat(
                                details ->
                                        details.channelName().equals("성공 채널")
                                                && details.title().equals("성공한 방송")));
        verifyNoInteractions(taskScheduler);
    }

    private AuthenticatedUser user() {
        return new AuthenticatedUser(
                1L,
                "user@example.com",
                "요청자",
                UserRole.USER,
                null,
                null,
                null);
    }

    private CollectionJob job(CollectionJobStatus status) {
        return job(UUID.randomUUID(), status);
    }

    private CollectionJob job(UUID id, CollectionJobStatus status) {
        return CollectionJob.builder()
                .id(id)
                .jobKind(CollectionJobKind.CHAT)
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14344493")
                .targetUrl("https://chzzk.naver.com/video/14344493")
                .status(status)
                .errorCode(status == CollectionJobStatus.FAILED ? "pipeline_error" : null)
                .errorMessage(status == CollectionJobStatus.FAILED ? "collector failed" : null)
                .build();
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

    private BroadcastInfoResponse broadcastInfo() {
        return new BroadcastInfoResponse(
                StreamingPlatform.CHZZK,
                "14344493",
                "성공한 방송",
                "success-channel-id",
                "성공 채널",
                "게임",
                NOW.minusSeconds(120).toEpochMilli(),
                120L,
                null,
                "https://chzzk.naver.com/video/14344493");
    }
}
