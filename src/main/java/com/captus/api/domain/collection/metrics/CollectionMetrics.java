package com.captus.api.domain.collection.metrics;

import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class CollectionMetrics {

    private static final List<CollectionJobStatus> ACTIVE_STATUSES =
            List.of(
                    CollectionJobStatus.QUEUED,
                    CollectionJobStatus.ACCEPTED,
                    CollectionJobStatus.COLLECTING,
                    CollectionJobStatus.ANALYZING);
    private static final Set<String> KNOWN_EVENT_TYPES =
            Set.of(
                    "chat.job.accepted",
                    "chat.job.stage",
                    "chat.job.completed",
                    "chat.job.failed",
                    "clip.job.accepted",
                    "clip.job.stage",
                    "clip.job.chat-ready",
                    "clip.job.completed",
                    "clip.job.failed");

    private final MeterRegistry meterRegistry;

    public CollectionMetrics(
            MeterRegistry meterRegistry,
            CollectionJobRepository jobRepository) {
        this.meterRegistry = meterRegistry;
        registerCurrentJobGauges(jobRepository);
    }

    public void recordRequest(CollectionJobKind jobKind) {
        meterRegistry
                .counter(
                        "captus.api.collection.requests",
                        "kind",
                        jobKind.name())
                .increment();
    }

    public void recordTerminalTransition(
            CollectionJob job, CollectionJobStatus previousStatus) {
        if (isTerminal(previousStatus) || !isTerminal(job.getStatus())) {
            return;
        }

        TerminalJobMetric metric =
                new TerminalJobMetric(
                        job.getJobKind(),
                        job.getStatus(),
                        duration(job));
        recordAfterCommit(() -> recordTerminalJob(metric));
    }

    public void recordMessagingEvent(String eventType, String result) {
        meterRegistry
                .counter(
                        "captus.api.messaging.events",
                        "event_type",
                        normalizedEventType(eventType),
                        "result",
                        result)
                .increment();
    }

    public void recordDispatchFailure(CollectionJobKind jobKind) {
        meterRegistry
                .counter(
                        "captus.api.dispatch.failures",
                        "kind",
                        jobKind.name())
                .increment();
    }

    private void registerCurrentJobGauges(
            CollectionJobRepository jobRepository) {
        for (CollectionJobKind jobKind : CollectionJobKind.values()) {
            for (CollectionJobStatus status : ACTIVE_STATUSES) {
                Gauge.builder(
                                "captus.api.jobs.current",
                                jobRepository,
                                repository ->
                                        repository.countByJobKindAndStatus(
                                                jobKind, status))
                        .tag("kind", jobKind.name())
                        .tag("status", status.name())
                        .register(meterRegistry);
            }
        }
    }

    private void recordTerminalJob(TerminalJobMetric metric) {
        meterRegistry
                .counter(
                        "captus.api.jobs.completed",
                        "kind",
                        metric.jobKind().name(),
                        "result",
                        metric.status().name())
                .increment();

        if (metric.duration() != null) {
            meterRegistry
                    .timer(
                            "captus.api.job.duration",
                            "kind",
                            metric.jobKind().name(),
                            "result",
                            metric.status().name())
                    .record(metric.duration());
        }
    }

    private Duration duration(CollectionJob job) {
        Instant startedAt =
                job.getStartedAt() == null
                        ? job.getCreatedAt()
                        : job.getStartedAt();
        Instant finishedAt = job.getFinishedAt();
        if (startedAt == null
                || finishedAt == null
                || finishedAt.isBefore(startedAt)) {
            return null;
        }
        return Duration.between(startedAt, finishedAt);
    }

    private void recordAfterCommit(Runnable recorder) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            recorder.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        recorder.run();
                    }
                });
    }

    private String normalizedEventType(String eventType) {
        return KNOWN_EVENT_TYPES.contains(eventType) ? eventType : "unknown";
    }

    private boolean isTerminal(CollectionJobStatus status) {
        return status == CollectionJobStatus.SUCCESS
                || status == CollectionJobStatus.FAILED;
    }

    private record TerminalJobMetric(
            CollectionJobKind jobKind,
            CollectionJobStatus status,
            Duration duration) {}
}
