package com.captus.api.domain.collection.repository;

import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CollectionJobRepository extends JpaRepository<CollectionJob, UUID> {

    Optional<CollectionJob> findByDeduplicationKey(String deduplicationKey);

    long countByJobKindAndStatus(
            CollectionJobKind jobKind, CollectionJobStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from CollectionJob job where job.deduplicationKey = :deduplicationKey")
    Optional<CollectionJob> findByDeduplicationKeyForUpdate(
            @Param("deduplicationKey") String deduplicationKey);

    @Query(
            """
            select job from CollectionJob job
            where job.type = com.captus.api.domain.collection.type.CollectionType.VOD
              and job.status = com.captus.api.domain.collection.type.CollectionJobStatus.QUEUED
              and job.requestPublishedAt is null
            order by job.createdAt asc
            """)
    List<CollectionJob> findAllVodJobsReadyForDispatch();

    @Query(
            """
            select job from CollectionJob job
            where job.type = com.captus.api.domain.collection.type.CollectionType.VOD
              and job.currentExecution is null
              and job.status in (
                com.captus.api.domain.collection.type.CollectionJobStatus.ACCEPTED,
                com.captus.api.domain.collection.type.CollectionJobStatus.COLLECTING,
                com.captus.api.domain.collection.type.CollectionJobStatus.ANALYZING
              )
              and job.requestPublishedAt < :inactiveBefore
              and (job.lastEventAt is null or job.lastEventAt < :inactiveBefore)
            order by job.createdAt asc
            """)
    List<CollectionJob> findAllStaleVodJobs(
            @Param("inactiveBefore") Instant inactiveBefore);

    @Query(
            """
            select job from CollectionJob job
            left join job.currentExecution execution
            where job.type = com.captus.api.domain.collection.type.CollectionType.VOD
              and job.jobKind = com.captus.api.domain.collection.type.CollectionJobKind.CLIP
              and job.status not in (
                com.captus.api.domain.collection.type.CollectionJobStatus.SUCCESS,
                com.captus.api.domain.collection.type.CollectionJobStatus.FAILED
              )
              and (job.nextDispatchAt is null or job.nextDispatchAt <= :now)
              and (
                (execution.status in (
                    com.captus.api.domain.collection.type.CollectionJobExecutionStatus.RUNNING,
                    com.captus.api.domain.collection.type.CollectionJobExecutionStatus.EXPIRED
                 ) and execution.leaseExpiresAt <= :now)
                or (execution is null
                    and job.status = com.captus.api.domain.collection.type.CollectionJobStatus.QUEUED
                    and job.requestPublishedAt <= :unclaimedBefore)
              )
            order by job.createdAt asc
            """)
    List<CollectionJob> findRecoverableClipJobs(
            @Param("now") Instant now, @Param("unclaimedBefore") Instant unclaimedBefore);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from CollectionJob job where job.id = :id")
    Optional<CollectionJob> findByIdForUpdate(@Param("id") UUID id);

    List<CollectionJob> findAllByIdIn(Collection<UUID> ids);
}
