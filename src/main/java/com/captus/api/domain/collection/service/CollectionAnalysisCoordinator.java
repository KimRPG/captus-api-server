package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.repository.CollectionJobEventInboxRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import jakarta.persistence.EntityNotFoundException;
import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CollectionAnalysisCoordinator {

    private static final String CLIP_COMPLETED_EVENT_TYPE = "clip.job.completed";

    private final CollectionJobRepository collectionJobRepository;
    private final CollectionJobEventInboxRepository inboxRepository;
    private final Clock clock;
    private final CollectionMetrics collectionMetrics;

    @Transactional
    public UUID prepareVod(UUID collectionJobId, UUID attemptId, Supplier<UUID> preparation) {
        CollectionJob job = collectionJobByIdForUpdate(collectionJobId);
        requireVod(job);
        if (!job.acceptsAttempt(attemptId, clock.instant(), true)) {
            return null;
        }
        UUID analysisJobId = preparation.get();
        job.startAnalysis(analysisJobId);
        return analysisJobId;
    }

    @Transactional
    public void saveVodAnalysis(UUID collectionJobId, UUID attemptId, Runnable saveResult) {
        CollectionJob job = collectionJobByIdForUpdate(collectionJobId);
        requireVod(job);
        if (job.acceptsAttempt(attemptId, clock.instant(), true)) {
            saveResult.run();
        }
    }

    @Transactional
    public boolean succeedVod(UUID collectionJobId, UUID attemptId) {
        CollectionJob job = collectionJobByIdForUpdate(collectionJobId);
        requireVod(job);
        if (!job.acceptsAttempt(attemptId, clock.instant(), true)) {
            return false;
        }
        CollectionJobStatus previousStatus = job.getStatus();
        job.completeChatAnalysis(clock.instant());
        if (job.getJobKind() == CollectionJobKind.CHAT
                || (job.getCurrentExecution() != null
                    ? job.getCurrentExecution().getStatus() == CollectionJobExecutionStatus.SUCCEEDED
                    : inboxRepository.existsByCollectionJobIdAndEventType(
                            collectionJobId, CLIP_COMPLETED_EVENT_TYPE))) {
            job.succeed(clock.instant());
        }
        collectionMetrics.recordTerminalTransition(job, previousStatus);
        return job.getStatus() == CollectionJobStatus.SUCCESS;
    }

    private CollectionJob collectionJobByIdForUpdate(UUID collectionJobId) {
        return collectionJobRepository
                .findByIdForUpdate(collectionJobId)
                .orElseThrow(
                        () ->
                                new EntityNotFoundException(
                                        "Collection job not found: " + collectionJobId));
    }

    private void requireVod(CollectionJob job) {
        if (job.getType() != CollectionType.VOD) {
            throw new IllegalArgumentException("Collection job must be VOD");
        }
    }
}
