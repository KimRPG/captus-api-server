package com.captus.api.domain.collection.service;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.config.ClipWorkerSecurityConfig;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.dto.ClipJobClaimRequest;
import com.captus.api.domain.collection.dto.ClipJobHeartbeatRequest;
import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.messaging.CollectionJobEventFailureRecoverer;
import com.captus.api.domain.collection.messaging.CollectionJobRequestPublisher;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import com.captus.api.domain.collection.notification.WebexCollectionNotifier;
import com.captus.api.domain.collection.repository.CollectionJobEventInboxRepository;
import com.captus.api.domain.collection.repository.CollectionJobExecutionRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.AmqpNackReceivedException;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///clip_recovery?TC_DAEMON=true",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "app.notification.webex.webhook-url=",
        "app.collection.worker.internal-token=clip-recovery-test-token-000000000000",
        "app.collection.worker.recovery-enabled=true",
        "app.collection.worker.lease-duration=90s",
        "app.collection.worker.max-execution-attempts=2"
})
@AutoConfigureMockMvc
class ClipJobRecoveryIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-09-18T00:00:00Z");
    private static final String TOKEN = "clip-recovery-test-token-000000000000";

    @Autowired private ClipJobExecutionService executions;
    @Autowired private CollectionJobEventService events;
    @Autowired private ClipJobCompletedService completion;
    @Autowired private CollectionAnalysisCoordinator analysis;
    @Autowired private CollectionJobStateService state;
    @Autowired private CollectionJobRequestDispatcher dispatcher;
    @Autowired private CollectionJobEventFailureRecoverer failureRecoverer;
    @Autowired private CollectionJobRepository jobs;
    @Autowired private CollectionJobExecutionRepository executionRepository;
    @Autowired private CollectionJobEventInboxRepository inbox;
    @Autowired private CollectionMessagingProperties properties;
    @Autowired private ObjectMapper mapper;
    @Autowired private MockMvc mvc;
    @MockitoBean private WebexCollectionNotifier notifier;
    @MockitoBean private Clock clock;
    @MockitoBean private CollectionJobReconciler reconciler;
    @MockitoBean private CollectionJobRequestPublisher publisher;
    @MockitoBean private CollectionNotificationCoordinator notifications;
    @MockitoBean private RabbitTemplate rabbitTemplate;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
    }

    @Test
    void ignoresOldAndMissingAttemptEventsAfterTakeover() {
        UUID jobId = job().getId();
        UUID oldAttempt = claim(jobId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));
        UUID currentAttempt = claim(jobId);

        for (UUID attempt : new UUID[] {oldAttempt, null}) {
            events.applyLifecycle(event(jobId, attempt, "clip.job.failed"));
            events.applyLifecycle(event(jobId, attempt, "clip.job.stage"));
            completion.complete(completed(jobId, attempt));
            assertThat(events.beginClipChatAnalysis(event(jobId, attempt, "clip.job.chat-ready")))
                    .isFalse();
        }
        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.ACCEPTED);
        assertThat(executions.findExecution(jobId, currentAttempt).status())
                .isEqualTo(CollectionJobExecutionStatus.RUNNING);
        assertThat(inbox.existsByCollectionJobIdAndEventType(jobId, "clip.job.completed")).isFalse();
    }

    @Test
    void expiredCompletionCannotWinBeforeReconcilerRuns() {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));
        completion.complete(completed(jobId, attemptId));
        assertThat(executions.findExecution(jobId, attemptId).status())
                .isEqualTo(CollectionJobExecutionStatus.EXPIRED);
        assertThat(inbox.existsByCollectionJobIdAndEventType(jobId, "clip.job.completed")).isFalse();
    }

    @Test
    void completionIsAcknowledgedWhileChatAnalysisIsStillPending() throws Exception {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        CollectionJobEventMessage message = completed(jobId, attemptId);
        completion.complete(message);
        completion.complete(message);

        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.ANALYZING);
        assertThat(executions.findExecution(jobId, attemptId).status())
                .isEqualTo(CollectionJobExecutionStatus.SUCCEEDED);
        assertThat(inbox.findById(message.eventId()).orElseThrow().getAttemptId()).isEqualTo(attemptId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(3600));
        assertThat(state.reserveDispatchAttempt(jobId, properties)).isNull();
        assertThat(jobs.findRecoverableClipJobs(clock.instant(), clock.instant().minusSeconds(900)))
                .extracting(CollectionJob::getId).doesNotContain(jobId);
        assertThat(jobs.findAllStaleVodJobs(clock.instant().minusSeconds(900)))
                .extracting(CollectionJob::getId).doesNotContain(jobId);
        mvc.perform(get("/internal/clip-jobs/" + jobId + "/attempts/" + attemptId)
                        .header(ClipWorkerSecurityConfig.TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk()).andExpect(jsonPath("status").value("SUCCEEDED"));
        mvc.perform(get("/internal/clip-jobs/" + UUID.randomUUID() + "/attempts/" + attemptId)
                        .header(ClipWorkerSecurityConfig.TOKEN_HEADER, TOKEN))
                .andExpect(status().isNotFound());
        mvc.perform(get("/internal/clip-jobs/" + jobId + "/attempts/" + attemptId))
                .andExpect(status().isUnauthorized());
        assertThat(events.beginClipChatAnalysis(event(jobId, attemptId, "clip.job.chat-ready"))).isTrue();
        assertThat(analysis.succeedVod(jobId, attemptId)).isTrue();
    }

    @Test
    void lateFailureAfterWorkerCompletionDoesNotFailTheJob() {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        completion.complete(completed(jobId, attemptId));
        events.applyLifecycle(event(jobId, attemptId, "clip.job.failed"));
        events.failEventHandling(jobId, attemptId, "clip.job.completed", "old DLT");
        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.ANALYZING);
    }

    @Test
    void currentFailureFinishesTheExecution() {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        events.applyLifecycle(event(jobId, attemptId, "clip.job.failed"));
        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.FAILED);
        assertThat(executions.findExecution(jobId, attemptId).status())
                .isEqualTo(CollectionJobExecutionStatus.FAILED);
    }

    @Test
    void oldAnalysisCannotPrepareSaveOrCompleteAfterTakeover() {
        UUID jobId = job().getId();
        UUID first = claim(jobId);
        assertThat(events.beginClipChatAnalysis(event(jobId, first, "clip.job.chat-ready"))).isTrue();
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));
        UUID second = claim(jobId);
        AtomicBoolean prepared = new AtomicBoolean();
        AtomicBoolean saved = new AtomicBoolean();
        assertThat(analysis.prepareVod(jobId, first, () -> {
            prepared.set(true);
            return UUID.randomUUID();
        })).isNull();
        analysis.saveVodAnalysis(jobId, first, () -> saved.set(true));
        assertThat(analysis.succeedVod(jobId, first)).isFalse();
        assertThat(prepared).isFalse();
        assertThat(saved).isFalse();
        assertThat(jobs.findById(jobId).orElseThrow().getChatAnalysisCompletedAt()).isNull();
        assertThat(jobs.findById(jobId).orElseThrow().getCurrentAttemptId()).isEqualTo(second);
    }

    @Test
    void currentAnalysisCanSaveAfterClipExecutionHasCompleted() {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        completion.complete(completed(jobId, attemptId));
        when(clock.instant()).thenReturn(NOW.plusSeconds(3600));
        AtomicBoolean saved = new AtomicBoolean();
        analysis.saveVodAnalysis(jobId, attemptId, () -> saved.set(true));
        assertThat(saved).isTrue();
        assertThat(analysis.succeedVod(jobId, attemptId)).isTrue();
    }

    @Test
    void expiredExecutionIsQueuedAndReservedOnlyOnce() throws Exception {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, SECONDS);
                return state.reserveDispatchAttempt(jobId, properties);
            });
            var second = executor.submit(() -> {
                barrier.await(5, SECONDS);
                return state.reserveDispatchAttempt(jobId, properties);
            });
            var reservations = Stream.of(first.get(10, SECONDS), second.get(10, SECONDS))
                    .filter(Objects::nonNull).toList();
            assertThat(reservations).hasSize(1);
        }
        assertThat(executionRepository.findById(attemptId).orElseThrow().getStatus())
                .isEqualTo(CollectionJobExecutionStatus.EXPIRED);
        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.QUEUED);
    }

    @Test
    void renewedLeaseIsNotRecoveredUsingOldExpiry() {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(89));
        executions.heartbeat(jobId, new ClipJobHeartbeatRequest("worker", attemptId));
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));
        assertThat(state.reserveDispatchAttempt(jobId, properties)).isNull();
        assertThat(executions.findExecution(jobId, attemptId).status())
                .isEqualTo(CollectionJobExecutionStatus.RUNNING);
    }

    @Test
    void latePublicationCallbackCannotOverwriteNewReservationOrClaim() {
        UUID jobId = job().getId();
        CollectionJobDispatchReservation first = state.reserveDispatchAttempt(jobId, properties);
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        CollectionJobDispatchReservation second = state.reserveDispatchAttempt(jobId, properties);
        state.markRequestPublished(jobId, first.reservationId(), properties);
        assertThat(jobs.findById(jobId).orElseThrow().getRequestPublishedAt()).isNull();
        claim(jobId);
        state.markRequestPublished(jobId, second.reservationId(), properties);
        assertThat(jobs.findById(jobId).orElseThrow().getRequestPublishedAt()).isNull();
    }

    @Test
    void workerClaimBeforeBrokerConfirmStillEmitsPublicationWithoutOverwritingClaim() {
        var job = job();
        var brokerConfirmed = new CompletableFuture<Void>();
        when(publisher.publish(any())).thenReturn(brokerConfirmed);
        dispatcher.dispatch(job);
        UUID attemptId = claim(job.getId());

        brokerConfirmed.complete(null);
        brokerConfirmed.complete(null);

        var saved = jobs.findById(job.getId()).orElseThrow();
        assertThat(saved.getRequestPublishedAt()).isNull();
        assertThat(saved.getStatus()).isEqualTo(CollectionJobStatus.ACCEPTED);
        assertThat(executions.findExecution(job.getId(), attemptId).status())
                .isEqualTo(CollectionJobExecutionStatus.RUNNING);
        verify(notifier, timeout(5000)).published(argThat(
                event -> event.jobId().equals(job.getId()) && !event.republished()));
    }

    @Test
    void recoveryPublicationRemainsRepublishedAfterExpiryAndAnotherClaim() {
        var job = job();
        when(publisher.publish(any())).thenReturn(CompletableFuture.completedFuture(null));
        dispatcher.dispatch(job);
        verify(notifier, timeout(5000)).published(argThat(
                event -> event.jobId().equals(job.getId()) && !event.republished()));
        claim(job.getId());
        when(clock.instant()).thenReturn(NOW.plusSeconds(901));
        var brokerConfirmed = new CompletableFuture<Void>();
        when(publisher.publish(any())).thenReturn(brokerConfirmed);
        dispatcher.dispatch(jobs.findById(job.getId()).orElseThrow());
        assertThat(jobs.findById(job.getId()).orElseThrow().getRequestPublishedAt()).isNull();
        claim(job.getId());
        brokerConfirmed.complete(null);

        verify(notifier, timeout(5000)).published(argThat(
                event -> event.jobId().equals(job.getId()) && event.republished()));
        assertThat(jobs.findById(job.getId()).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.ACCEPTED);
    }

    @Test
    void republishingUnclaimedJobsDoesNotConsumeExecutionBudget() {
        UUID jobId = job().getId();
        for (int index = 0; index < 12; index++) {
            when(clock.instant()).thenReturn(NOW.plusSeconds(900L * index));
            var reservation = state.reserveDispatchAttempt(jobId, properties);
            assertThat(reservation).isNotNull();
            state.markRequestPublished(jobId, reservation.reservationId(), properties);
            assertThat(state.reserveDispatchAttempt(jobId, properties)).isNull();
        }
        CollectionJob job = jobs.findById(jobId).orElseThrow();
        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.QUEUED);
        assertThat(job.getExecutionAttempts()).isZero();
        assertThat(job.getDispatchAttempts()).isZero();
        when(clock.instant()).thenReturn(NOW.plusSeconds(900L * 12));
        assertThat(jobs.findRecoverableClipJobs(clock.instant(), clock.instant().minusSeconds(900)))
                .extracting(CollectionJob::getId).contains(jobId);
    }

    @Test
    void executionRetryBudgetStopsRepeatedWorkerCrashes() {
        UUID jobId = job().getId();
        claim(jobId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));
        UUID second = claim(jobId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(180));
        assertThat(state.reserveDispatchAttempt(jobId, properties)).isNull();
        assertThat(jobs.findById(jobId).orElseThrow().getErrorCode())
                .isEqualTo("execution_attempts_exhausted");
        assertThat(executions.findExecution(jobId, second).status())
                .isEqualTo(CollectionJobExecutionStatus.EXPIRED);
    }

    @Test
    void repeatedPublicationFailuresExhaustOnlyPublicationBudget() {
        UUID jobId = job().getId();
        for (int index = 0; index < properties.maxDispatchAttempts(); index++) {
            when(clock.instant()).thenReturn(NOW.plusSeconds(60L * index));
            assertThat(state.reserveDispatchAttempt(jobId, properties)).isNotNull();
        }
        when(clock.instant()).thenReturn(NOW.plusSeconds(60L * properties.maxDispatchAttempts()));
        assertThat(state.reserveDispatchAttempt(jobId, properties)).isNull();
        CollectionJob failed = jobs.findById(jobId).orElseThrow();
        assertThat(failed.getErrorCode()).isEqualTo("dispatch_attempts_exhausted");
        assertThat(failed.getExecutionAttempts()).isZero();
    }

    @Test
    void publicationFailureWaitsBeforeRetrying() {
        CollectionJob job = job();
        when(publisher.publish(any())).thenReturn(CompletableFuture.failedFuture(new RuntimeException("offline")));
        dispatcher.dispatch(job);
        dispatcher.dispatch(job);
        verify(publisher).publish(any());
        assertThat(jobs.findById(job.getId()).orElseThrow().getRequestPublishedAt()).isNull();
    }

    @Test
    void oldDltEventDoesNotFailCurrentAttempt() {
        UUID jobId = job().getId();
        UUID first = claim(jobId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));
        UUID second = claim(jobId);
        org.mockito.Mockito.doAnswer(invocation -> invocation.getArgument(3, CorrelationData.class)
                        .getFuture().complete(new CorrelationData.Confirm(true, null)))
                .when(rabbitTemplate).send(any(String.class), any(String.class), any(Message.class),
                        any(CorrelationData.class));
        CollectionJobEventMessage old = completed(jobId, first);
        failureRecoverer.recover(MessageBuilder.withBody(old.payload().toString().getBytes(StandardCharsets.UTF_8))
                .setCorrelationId(jobId.toString()).build(), new RuntimeException("late failure"));
        verify(rabbitTemplate).send(any(String.class), any(String.class), any(Message.class),
                any(CorrelationData.class));
        assertThat(executions.findExecution(jobId, second).status()).isEqualTo(CollectionJobExecutionStatus.RUNNING);
        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.ACCEPTED);
    }

    @Test
    void dlqNackRollsBackFailureSoRedeliveredCompletionCanBeProcessed() {
        UUID jobId = job().getId();
        UUID attemptId = claim(jobId);
        CollectionJobEventMessage event = completed(jobId, attemptId);
        Message message = MessageBuilder.withBody(event.payload().toString().getBytes(StandardCharsets.UTF_8))
                .setCorrelationId(jobId.toString()).build();
        org.mockito.Mockito.doAnswer(invocation -> invocation.getArgument(3, CorrelationData.class)
                        .getFuture().complete(new CorrelationData.Confirm(false, "publish failed")))
                .when(rabbitTemplate).send(any(String.class), any(String.class), any(Message.class),
                        any(CorrelationData.class));

        assertThatThrownBy(() -> failureRecoverer.recover(message, new IllegalStateException("handling failed")))
                .isInstanceOf(AmqpNackReceivedException.class);

        assertThat(jobs.findById(jobId).orElseThrow().getStatus()).isEqualTo(CollectionJobStatus.ACCEPTED);
        completion.complete(event);
        assertThat(inbox.existsById(event.eventId())).isTrue();
    }

    private UUID claim(UUID jobId) {
        return executions.claim(jobId, new ClipJobClaimRequest("worker", UUID.randomUUID())).attemptId();
    }

    private CollectionJob job() {
        String target = UUID.randomUUID().toString();
        return jobs.saveAndFlush(CollectionJob.builder().jobKind(CollectionJobKind.CLIP)
                .type(CollectionType.VOD).platform(StreamingPlatform.CHZZK)
                .targetId(target).targetUrl("https://chzzk.naver.com/video/" + target).build());
    }

    private CollectionJobEventMessage event(UUID jobId, UUID attemptId, String type) {
        ObjectNode payload = mapper.createObjectNode();
        if (attemptId != null) {
            payload.put("attempt_id", attemptId.toString());
        }
        payload.put("error_code", "worker_failed");
        payload.put("message", "failure");
        return new CollectionJobEventMessage(UUID.randomUUID(), type, clock.instant(), jobId, payload);
    }

    private CollectionJobEventMessage completed(UUID jobId, UUID attemptId) {
        CollectionJobEventMessage event = event(jobId, attemptId, "clip.job.completed");
        ObjectNode payload = (ObjectNode) event.payload();
        payload.remove("error_code");
        payload.remove("message");
        payload.put("event_id", event.eventId().toString());
        payload.put("event_type", event.eventType());
        payload.put("schema_version", 1);
        payload.put("occurred_at", clock.instant().toString());
        payload.put("job_id", jobId.toString());
        payload.put("platform", "chzzk");
        payload.put("collected_at", clock.instant().toString());
        payload.put("clip_count", 0);
        payload.putArray("clips");
        return event;
    }
}
