package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.exception.CollectionActiveJobLimitExceededException;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.user.service.UserLockService;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CollectionJobRegistrationService {

    private static final int MAX_ACTIVE_JOBS_PER_USER = 2;

    private final CollectionJobRepository jobRepository;
    private final CollectionJobRequesterRepository requesterRepository;
    private final UserLockService userLockService;

    @Transactional
    public CollectionRequestResult register(CollectionTarget target, Long userId) {
        return register(target, CollectionJobKind.CHAT, userId);
    }

    @Transactional
    public CollectionRequestResult register(
            CollectionTarget target, CollectionJobKind jobKind, Long userId) {
        return register(target, jobKind, userId, false);
    }

    @Transactional
    public CollectionRequestResult registerAutomatic(CollectionTarget target, CollectionJobKind jobKind, Long userId) {
        return register(target, jobKind, userId, true);
    }

    private CollectionRequestResult register(
            CollectionTarget target, CollectionJobKind jobKind, Long userId, boolean automatic) {
        userLockService.lock(userId);
        String deduplicationKey = deduplicationKey(target, jobKind);
        Optional<CollectionJob> reusableJob =
                jobRepository.findByDeduplicationKey(deduplicationKey);
        if (reusableJob.isPresent()) {
            if (!automatic) checkActiveJobLimit(reusableJob.get(), userId);
            addRequester(reusableJob.get(), userId, automatic);
            return new CollectionRequestResult(reusableJob.get(), true);
        }

        if (!automatic) checkActiveJobLimit(userId);
        CollectionJob job =
                CollectionJob.builder()
                        .jobKind(jobKind)
                        .type(target.type())
                        .platform(target.platform())
                        .targetId(target.targetId())
                        .targetUrl(target.url())
                        .automaticallyRequested(automatic)
                        .deduplicationKey(deduplicationKey)
                        .build();
        CollectionJob savedJob = jobRepository.saveAndFlush(job);
        addRequester(savedJob, userId, automatic);
        return new CollectionRequestResult(savedJob, false);
    }

    @Transactional
    public Optional<CollectionRequestResult> findReusable(
            CollectionTarget target, Long userId) {
        return findReusable(target, CollectionJobKind.CHAT, userId);
    }

    @Transactional
    public Optional<CollectionRequestResult> findReusable(
            CollectionTarget target, CollectionJobKind jobKind, Long userId) {
        return findReusable(target, jobKind, userId, false);
    }

    @Transactional
    public Optional<CollectionRequestResult> findReusableAutomatic(
            CollectionTarget target, CollectionJobKind jobKind, Long userId) {
        return findReusable(target, jobKind, userId, true);
    }

    private Optional<CollectionRequestResult> findReusable(
            CollectionTarget target, CollectionJobKind jobKind, Long userId, boolean automatic) {
        userLockService.lock(userId);
        return jobRepository
                .findByDeduplicationKey(deduplicationKey(target, jobKind))
                .map(
                        job -> {
                            if (!automatic) checkActiveJobLimit(job, userId);
                            addRequester(job, userId, automatic);
                            return new CollectionRequestResult(job, true);
                        });
    }

    private void checkActiveJobLimit(CollectionJob reusableJob, Long userId) {
        if (reusableJob.isTerminal()
                || requesterRepository.isManuallyRequested(reusableJob.getId(), userId)) {
            return;
        }
        checkActiveJobLimit(userId);
    }

    private void addRequester(CollectionJob job, Long userId, boolean automatic) {
        if (automatic) {
            requesterRepository.addAutomatic(job.getId(), userId);
        } else {
            requesterRepository.add(job.getId(), userId);
        }
    }

    private void checkActiveJobLimit(Long userId) {
        if (requesterRepository.countActiveJobsByUserId(userId)
                >= MAX_ACTIVE_JOBS_PER_USER) {
            throw new CollectionActiveJobLimitExceededException();
        }
    }

    private String deduplicationKey(
            CollectionTarget target, CollectionJobKind jobKind) {
        return jobKind
                + ":"
                + target.type()
                + ":"
                + target.platform()
                + ":"
                + target.targetId();
    }
}
