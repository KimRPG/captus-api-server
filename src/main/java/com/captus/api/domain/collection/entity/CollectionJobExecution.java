package com.captus.api.domain.collection.entity;

import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "collection_job_executions")
public class CollectionJobExecution {

    @Id
    @Column(name = "attempt_id")
    private UUID attemptId;

    @Column(name = "collection_job_id", nullable = false)
    private UUID collectionJobId;

    @Column(name = "claim_request_id", nullable = false)
    private UUID claimRequestId;

    @Column(name = "worker_id", nullable = false, length = 200)
    private String workerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CollectionJobExecutionStatus status;

    @Column(name = "lease_expires_at", nullable = false)
    private Instant leaseExpiresAt;

    @Column(name = "last_heartbeat_at", nullable = false)
    private Instant lastHeartbeatAt;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    public static CollectionJobExecution start(
            UUID collectionJobId, UUID claimRequestId, String workerId,
            Instant now, Instant leaseExpiresAt) {
        CollectionJobExecution execution = new CollectionJobExecution();
        execution.attemptId = UUID.randomUUID();
        execution.collectionJobId = collectionJobId;
        execution.claimRequestId = claimRequestId;
        execution.workerId = workerId;
        execution.status = CollectionJobExecutionStatus.RUNNING;
        execution.startedAt = now;
        execution.lastHeartbeatAt = now;
        execution.leaseExpiresAt = leaseExpiresAt;
        return execution;
    }

    public boolean isActiveAt(Instant now) {
        return status == CollectionJobExecutionStatus.RUNNING && leaseExpiresAt.isAfter(now);
    }

    public void renew(Instant now, Instant expiresAt) {
        lastHeartbeatAt = now;
        leaseExpiresAt = expiresAt;
    }

    public void succeed(Instant now) {
        status = CollectionJobExecutionStatus.SUCCEEDED;
        finishedAt = now;
    }

    public void fail(Instant now) {
        status = CollectionJobExecutionStatus.FAILED;
        finishedAt = now;
    }

    public void expire() {
        status = CollectionJobExecutionStatus.EXPIRED;
        finishedAt = leaseExpiresAt;
    }
}
