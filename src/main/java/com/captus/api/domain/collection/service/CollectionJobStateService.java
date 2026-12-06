package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.config.ClipWorkerProperties;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.exception.CollectionJobInProgressException;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequestPosition;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import jakarta.persistence.EntityNotFoundException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CollectionJobStateService {

    private final CollectionJobRepository jobRepository;
    private final CollectionJobRequesterRepository requesterRepository;
    private final Clock clock;
    private final CollectionMetrics collectionMetrics;
    private final ClipWorkerProperties workerProperties;

    @Transactional
    public CollectionJobDispatchReservation reserveDispatchAttempt(
            UUID jobId, CollectionMessagingProperties properties) {
        CollectionJob job = collectionJobForUpdate(jobId);
        Instant now = clock.instant();
        if (job.isTerminal() || job.getType() != CollectionType.VOD
                || (job.getNextDispatchAt() != null && job.getNextDispatchAt().isAfter(now))) {
            return null;
        }
        if (job.getCurrentExecution() != null) {
            var execution = job.getCurrentExecution();
            if (!workerProperties.recoveryEnabled() || execution.isActiveAt(now)
                    || execution.getStatus() == CollectionJobExecutionStatus.SUCCEEDED
                    || execution.getStatus() == CollectionJobExecutionStatus.FAILED) {
                return null;
            }
            if (job.getExecutionAttempts() >= workerProperties.maxExecutionAttempts()) {
                execution.expire();
                failDispatch(job, "execution_attempts_exhausted", now);
                return null;
            }
            if (execution.getStatus() != CollectionJobExecutionStatus.EXPIRED) {
                job.queueExpiredExecution();
            }
        } else if (job.getStatus() != CollectionJobStatus.QUEUED) {
            Instant inactiveBefore = now.minus(properties.staleJobAfter());
            if (job.getRequestPublishedAt() == null
                    || job.getRequestPublishedAt().isAfter(inactiveBefore)
                    || (job.getLastEventAt() != null && job.getLastEventAt().isAfter(inactiveBefore))) {
                return null;
            }
        }
        if (job.getStatus() == CollectionJobStatus.QUEUED && job.getRequestPublishedAt() != null) {
            if (job.getJobKind() != CollectionJobKind.CLIP || !workerProperties.recoveryEnabled()
                    || job.getRequestPublishedAt().plus(properties.staleJobAfter()).isAfter(now)) {
                return null;
            }
        }
        if (job.getDispatchAttempts() >= properties.maxDispatchAttempts()) {
            failDispatch(job, "dispatch_attempts_exhausted", now);
            return null;
        }
        UUID reservationId = UUID.randomUUID();
        boolean republished = job.getRequestPublishedAt() != null || job.getExecutionAttempts() > 0;
        job.reserveDispatch(reservationId, now.plus(properties.publishRetryAfter()));
        return new CollectionJobDispatchReservation(job, reservationId, republished);
    }

    @Transactional
    public void markRequestPublished(
            UUID jobId, UUID reservationId, CollectionMessagingProperties properties) {
        CollectionJob job = collectionJobForUpdate(jobId);
        if (!reservationId.equals(job.getDispatchReservationId()) || job.isTerminal()) {
            return;
        }
        Instant now = clock.instant();
        job.confirmDispatch(now, now.plus(properties.staleJobAfter()),
                job.getJobKind() == CollectionJobKind.CLIP && workerProperties.recoveryEnabled());
    }

    private void failDispatch(CollectionJob job, String code, Instant now) {
        CollectionJobStatus previousStatus = job.getStatus();
        job.fail(code, "Collection job retry limit exhausted", now);
        collectionMetrics.recordTerminalTransition(job, previousStatus);
    }

    @Transactional(readOnly = true)
    public CollectionJob find(UUID jobId, Long userId) {
        if (!requesterRepository.exists(jobId, userId)) {
            throw new EntityNotFoundException("Collection job not found");
        }
        return jobRepository
                .findById(jobId)
                .orElseThrow(() -> new EntityNotFoundException("Collection job not found"));
    }

    @Transactional
    public void deleteHistory(UUID jobId, Long userId) {
        if (!requesterRepository.exists(jobId, userId)) {
            throw new EntityNotFoundException("Collection job not found");
        }
        CollectionJob job = collectionJobForUpdate(jobId);
        if (!job.isTerminal()) {
            throw new CollectionJobInProgressException();
        }
        if (requesterRepository.delete(jobId, userId) == 0) {
            throw new EntityNotFoundException("Collection job not found");
        }
    }

    @Transactional(readOnly = true)
    public CollectionJobSlice findByRequester(
            Long userId,
            Instant requestedBefore,
            UUID collectionJobIdBefore,
            int size) {
        List<CollectionJobRequestPosition> positions =
                requesterRepository.findJobPositionsByUserId(
                        userId, requestedBefore, collectionJobIdBefore, size + 1);
        boolean hasNext = positions.size() > size;
        List<CollectionJobRequestPosition> selectedPositions =
                positions.subList(0, Math.min(size, positions.size()));
        if (selectedPositions.isEmpty()) {
            return new CollectionJobSlice(List.of(), null, null, false);
        }
        Map<UUID, CollectionJob> jobsById =
                jobRepository.findAllByIdIn(
                                selectedPositions.stream()
                                        .map(CollectionJobRequestPosition::collectionJobId)
                                        .toList())
                        .stream()
                        .collect(Collectors.toMap(CollectionJob::getId, job -> job));
        List<CollectionJob> jobs =
                selectedPositions.stream()
                        .map(CollectionJobRequestPosition::collectionJobId)
                        .map(jobsById::get)
                        .filter(Objects::nonNull)
                        .toList();
        CollectionJobRequestPosition lastPosition =
                selectedPositions.get(selectedPositions.size() - 1);
        return new CollectionJobSlice(
                jobs,
                hasNext ? lastPosition.requestedAt() : null,
                hasNext ? lastPosition.collectionJobId() : null,
                hasNext);
    }

    private CollectionJob collectionJobForUpdate(UUID jobId) {
        return jobRepository
                .findByIdForUpdate(jobId)
                .orElseThrow(() -> new EntityNotFoundException("Collection job not found"));
    }
}
