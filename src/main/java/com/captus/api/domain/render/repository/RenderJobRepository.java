package com.captus.api.domain.render.repository;

import com.captus.api.domain.render.entity.RenderJob;
import com.captus.api.domain.render.type.RenderJobStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RenderJobRepository extends JpaRepository<RenderJob, UUID> {

    @EntityGraph(attributePaths = "clip")
    Optional<RenderJob> findByIdAndUserId(UUID id, Long userId);

    Optional<RenderJob> findFirstByUserIdAndStatusIn(
            Long userId, Collection<RenderJobStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from RenderJob job where job.id = :id and job.userId = :userId")
    Optional<RenderJob> findForUpdate(@Param("id") UUID id, @Param("userId") Long userId);

    @Query(
            """
            select job from RenderJob job join fetch job.clip
            where job.userId = :userId
              and (:collectionJobId is null or job.clip.collectionJob.id = :collectionJobId)
              and (:clipId is null or job.clip.clipId = :clipId)
            order by job.createdAt desc, job.id desc
            """)
    List<RenderJob> findHistory(
            @Param("userId") Long userId,
            @Param("collectionJobId") UUID collectionJobId,
            @Param("clipId") String clipId,
            Pageable pageable);

    List<RenderJob> findByStatusInOrderByLastCheckedAtAsc(
            Collection<RenderJobStatus> statuses, Pageable pageable);

    @Modifying
    @Query("update RenderJob job set job.lastCheckedAt = :now where job.id = :id")
    void markChecked(@Param("id") UUID id, @Param("now") Instant now);
}
