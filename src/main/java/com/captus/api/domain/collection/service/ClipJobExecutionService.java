package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.config.ClipWorkerProperties;
import com.captus.api.domain.collection.dto.ClipJobClaimRequest;
import com.captus.api.domain.collection.dto.ClipJobExecutionResponse;
import com.captus.api.domain.collection.dto.ClipJobHeartbeatRequest;
import com.captus.api.domain.collection.dto.ClipJobLeaseResponse;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobExecution;
import com.captus.api.domain.collection.exception.ClipJobClaimConflictException;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobExecutionRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import jakarta.persistence.EntityNotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ClipJobExecutionService {

    private final CollectionJobRepository jobRepository;
    private final CollectionJobExecutionRepository executionRepository;
    private final CollectionJobClipRepository clipRepository;
    private final ClipWorkerProperties properties;
    private final Clock clock;

    @Transactional
    public ClipJobLeaseResponse claim(UUID jobId, ClipJobClaimRequest request) {
        validateWorker(request.workerId());
        if (request.claimRequestId() == null) {
            throw new IllegalArgumentException("claimRequestId is required");
        }
        CollectionJob job = lockJob(jobId);
        Instant now = clock.instant();
        CollectionJobExecution previousRequest = executionRepository
                .findByCollectionJobIdAndClaimRequestId(jobId, request.claimRequestId())
                .orElse(null);
        if (previousRequest != null) {
            requireOwner(job, previousRequest, request.workerId(), now);
            return response(previousRequest);
        }
        if (job.getExecutionAttempts() >= properties.maxExecutionAttempts()) {
            throw new ClipJobClaimConflictException();
        }
        if (job.getCurrentAttemptId() != null) {
            CollectionJobExecution current = currentExecution(job);
            if (current.isActiveAt(now)
                    || current.getStatus() == CollectionJobExecutionStatus.SUCCEEDED
                    || current.getStatus() == CollectionJobExecutionStatus.FAILED) {
                throw new ClipJobClaimConflictException();
            }
            current.expire();
            // 완료 이벤트는 클립을 덮어쓸 뿐 지우지 않으므로, 이전 시도가 진행 중에 남긴
            // 클립이 새 시도의 결과와 섞이지 않게 여기서 비운다.
            clipRepository.deleteAllByCollectionJobId(jobId);
        } else if (job.getStatus() != CollectionJobStatus.QUEUED) {
            // A legacy worker may already own this job without a lease.
            throw new ClipJobClaimConflictException();
        }
        CollectionJobExecution execution = executionRepository.save(
                CollectionJobExecution.start(jobId, request.claimRequestId(), request.workerId(),
                        now, now.plus(properties.leaseDuration())));
        job.assignExecution(execution);
        return response(execution);
    }

    @Transactional
    public ClipJobLeaseResponse heartbeat(UUID jobId, ClipJobHeartbeatRequest request) {
        validateWorker(request.workerId());
        if (request.attemptId() == null) {
            throw new IllegalArgumentException("attemptId is required");
        }
        CollectionJob job = lockJob(jobId);
        if (!request.attemptId().equals(job.getCurrentAttemptId())) {
            throw new ClipJobClaimConflictException();
        }
        CollectionJobExecution execution = currentExecution(job);
        Instant now = clock.instant();
        requireOwner(job, execution, request.workerId(), now);
        execution.renew(now, now.plus(properties.leaseDuration()));
        return response(execution);
    }

    @Transactional(readOnly = true)
    public ClipJobExecutionResponse findExecution(UUID jobId, UUID attemptId) {
        CollectionJobExecution execution = executionRepository.findById(attemptId)
                .filter(value -> value.getCollectionJobId().equals(jobId))
                .orElseThrow(() -> new EntityNotFoundException("Execution not found"));
        CollectionJobExecutionStatus status = execution.getStatus();
        if (status == CollectionJobExecutionStatus.RUNNING && !execution.isActiveAt(clock.instant())) {
            status = CollectionJobExecutionStatus.EXPIRED;
        }
        return new ClipJobExecutionResponse(attemptId, status, execution.getLeaseExpiresAt(),
                status == CollectionJobExecutionStatus.EXPIRED
                        ? execution.getLeaseExpiresAt() : execution.getFinishedAt());
    }

    private CollectionJob lockJob(UUID jobId) {
        CollectionJob job = jobRepository.findByIdForUpdate(jobId)
                .orElseThrow(() -> new EntityNotFoundException("Collection job not found"));
        if (job.getJobKind() != CollectionJobKind.CLIP || job.getType() != CollectionType.VOD) {
            throw new IllegalArgumentException("Only CLIP VOD jobs support worker leases");
        }
        if (job.isTerminal()) {
            throw new ClipJobClaimConflictException();
        }
        return job;
    }

    private CollectionJobExecution currentExecution(CollectionJob job) {
        return executionRepository.findById(job.getCurrentAttemptId()).orElseThrow();
    }

    private void requireOwner(
            CollectionJob job, CollectionJobExecution execution, String workerId, Instant now) {
        if (!execution.getAttemptId().equals(job.getCurrentAttemptId())
                || !execution.getWorkerId().equals(workerId)
                || !execution.isActiveAt(now)) {
            throw new ClipJobClaimConflictException();
        }
    }

    private void validateWorker(String workerId) {
        if (workerId == null || workerId.isBlank() || workerId.length() > 200) {
            throw new IllegalArgumentException("workerId must contain 1-200 characters");
        }
    }

    private ClipJobLeaseResponse response(CollectionJobExecution execution) {
        return new ClipJobLeaseResponse(execution.getAttemptId(), execution.getLeaseExpiresAt());
    }
}
