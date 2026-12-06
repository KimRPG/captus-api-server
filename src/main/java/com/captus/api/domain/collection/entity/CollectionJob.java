package com.captus.api.domain.collection.entity;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobProgressStage;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Table(name = "collection_jobs")
public class CollectionJob extends BaseTimeEntity {

    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(name = "job_kind", nullable = false, length = 50)
    private CollectionJobKind jobKind = CollectionJobKind.CHAT;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private CollectionType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private StreamingPlatform platform;

    @Column(name = "target_id", nullable = false)
    private String targetId;

    @Column(name = "target_url", nullable = false, length = 2000)
    private String targetUrl;

    @Column(name = "automatically_requested", nullable = false)
    private boolean automaticallyRequested;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private CollectionJobStatus status = CollectionJobStatus.QUEUED;

    @Column(name = "deduplication_key", unique = true, length = 512)
    private String deduplicationKey;

    @Builder.Default
    @Column(name = "request_event_id")
    private UUID requestEventId = UUID.randomUUID();

    @Column(name = "request_published_at")
    private Instant requestPublishedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "current_attempt_id")
    private CollectionJobExecution currentExecution;

    @Builder.Default
    @Column(name = "execution_attempts", nullable = false)
    private int executionAttempts = 0;

    @Column(name = "dispatch_reservation_id")
    private UUID dispatchReservationId;

    @Column(name = "next_dispatch_at")
    private Instant nextDispatchAt;

    @Column(name = "last_event_at")
    private Instant lastEventAt;

    @Builder.Default
    @Column(name = "dispatch_attempts", nullable = false)
    private Integer dispatchAttempts = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "progress_stage", length = 50)
    private CollectionJobProgressStage progressStage;

    @Column(name = "progress_done")
    private Integer progressDone;

    @Column(name = "progress_total")
    private Integer progressTotal;

    @Column(name = "error_code", length = 100)
    private String errorCode;

    @Column(name = "analysis_job_id")
    private UUID analysisJobId;

    @Column(name = "chat_analysis_completed_at")
    private Instant chatAnalysisCompletedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    public void recordDispatchAttempt() {
        dispatchAttempts++;
    }

    public UUID getCurrentAttemptId() {
        return currentExecution == null ? null : currentExecution.getAttemptId();
    }

    public void assignExecution(CollectionJobExecution execution) {
        currentExecution = execution;
        executionAttempts++;
        status = CollectionJobStatus.ACCEPTED;
        progressStage = null;
        progressDone = null;
        progressTotal = null;
        analysisJobId = null;
        chatAnalysisCompletedAt = null;
        errorCode = null;
        errorMessage = null;
        lastEventAt = null;
        finishedAt = null;
        dispatchReservationId = null;
        nextDispatchAt = null;
        dispatchAttempts = 0;
        markStarted(execution.getStartedAt());
    }

    public boolean acceptsAttempt(UUID attemptId, Instant now, boolean allowCompleted) {
        if (currentExecution == null) {
            return attemptId == null;
        }
        return !isTerminal()
                && currentExecution.getAttemptId().equals(attemptId)
                && (currentExecution.isActiveAt(now)
                    || (allowCompleted
                        && currentExecution.getStatus() == CollectionJobExecutionStatus.SUCCEEDED));
    }

    public void reserveDispatch(UUID reservationId, Instant retryAt) {
        dispatchReservationId = reservationId;
        nextDispatchAt = retryAt;
        recordDispatchAttempt();
    }

    public void confirmDispatch(Instant publishedAt, Instant retryAt, boolean resetAttempts) {
        markRequestPublished(publishedAt);
        nextDispatchAt = retryAt;
        dispatchReservationId = null;
        if (resetAttempts) {
            dispatchAttempts = 0;
        }
    }

    public void queueExpiredExecution() {
        currentExecution.expire();
        status = CollectionJobStatus.QUEUED;
        requestPublishedAt = null;
    }

    public void markRequestPublished(Instant publishedAt) {
        requestPublishedAt = publishedAt;
    }

    public void accept(Instant eventAt) {
        if (isTerminal()) {
            return;
        }
        markStarted(eventAt);
        updateLastEventAt(eventAt);
        if (status == CollectionJobStatus.QUEUED) {
            status = CollectionJobStatus.ACCEPTED;
        }
    }

    public void progress(
            CollectionJobProgressStage stage,
            int done,
            int total,
            Instant eventAt) {
        if (isTerminal()) {
            return;
        }
        markStarted(eventAt);
        updateLastEventAt(eventAt);
        if (progressStage != null && stage.ordinal() < progressStage.ordinal()) {
            return;
        }
        if (progressStage == stage) {
            progressDone = Math.max(progressDone == null ? 0 : progressDone, done);
            progressTotal = Math.max(progressTotal == null ? 0 : progressTotal, total);
        } else if (progressStage == null || stage.ordinal() > progressStage.ordinal()) {
            progressStage = stage;
            progressDone = done;
            progressTotal = total;
        }
        status =
                stage == CollectionJobProgressStage.COLLECTING
                        ? CollectionJobStatus.COLLECTING
                        : CollectionJobStatus.ANALYZING;
    }

    public void beginAnalysis(Instant eventAt) {
        if (isTerminal()) {
            return;
        }
        markStarted(eventAt);
        updateLastEventAt(eventAt);
        status = CollectionJobStatus.ANALYZING;
    }

    public void startAnalysis(UUID analysisJobId) {
        if (status == CollectionJobStatus.FAILED) {
            throw new IllegalStateException("Failed collection job cannot start analysis");
        }
        linkAnalysis(analysisJobId);
        if (status != CollectionJobStatus.SUCCESS) {
            status = CollectionJobStatus.ANALYZING;
        }
    }

    public void linkAnalysis(UUID analysisJobId) {
        this.analysisJobId = analysisJobId;
    }

    public void completeChatAnalysis(Instant completedAt) {
        if (chatAnalysisCompletedAt == null) {
            chatAnalysisCompletedAt = completedAt;
        }
    }

    public boolean hasCompletedChatAnalysis() {
        return chatAnalysisCompletedAt != null;
    }

    public void succeed(Instant finishedAt) {
        if (status == CollectionJobStatus.FAILED) {
            throw new IllegalStateException("Failed collection job cannot succeed");
        }
        status = CollectionJobStatus.SUCCESS;
        this.finishedAt = finishedAt;
        errorMessage = null;
    }

    public void completeEvent(Instant eventAt) {
        updateLastEventAt(eventAt);
        succeed(eventAt);
    }

    public void fail(String errorMessage, Instant finishedAt) {
        fail(null, errorMessage, finishedAt);
    }

    public void fail(String errorCode, String errorMessage, Instant finishedAt) {
        status = CollectionJobStatus.FAILED;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.finishedAt = finishedAt;
        deduplicationKey = null;
    }

    public boolean isTerminal() {
        return status == CollectionJobStatus.SUCCESS
                || status == CollectionJobStatus.FAILED;
    }

    private void updateLastEventAt(Instant eventAt) {
        if (lastEventAt == null || eventAt.isAfter(lastEventAt)) {
            lastEventAt = eventAt;
        }
    }

    private void markStarted(Instant eventAt) {
        if (startedAt == null) {
            startedAt = eventAt;
        }
    }
}
