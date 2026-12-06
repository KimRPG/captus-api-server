package com.captus.api.domain.collection.repository;

import com.captus.api.domain.collection.dto.CollectionJobClipChatCount;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CollectionJobClipRepository
        extends JpaRepository<CollectionJobClip, UUID> {

    List<CollectionJobClip> findAllByCollectionJobIdOrderBySpikeSecAsc(
            UUID collectionJobId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select clip
            from CollectionJobClip clip
            where clip.collectionJob.id = :collectionJobId
            order by clip.id
            """)
    List<CollectionJobClip> findAllByCollectionJobIdForUpdate(
            @Param("collectionJobId") UUID collectionJobId);

    void deleteAllByCollectionJobId(UUID collectionJobId);

    @Query("""
            select clip as clip, bucket.messageCount as chatCount
            from CollectionJobClip clip
            join clip.collectionJob job
            left join ChatMetricBucket bucket
                on bucket.analysisJob.id = job.analysisJobId
                and bucket.windowSeconds = :windowSeconds
                and bucket.bucketOffsetSeconds =
                    floor(clip.spikeSec / :windowSeconds) * :windowSeconds
            where job.id = :collectionJobId
            order by bucket.messageCount desc nulls last, clip.spikeSec asc, clip.clipId asc
            """)
    List<CollectionJobClipChatCount> findAllWithChatCount(
            @Param("collectionJobId") UUID collectionJobId,
            @Param("windowSeconds") int windowSeconds);

    Optional<CollectionJobClip> findByCollectionJobIdAndClipId(
            UUID collectionJobId, String clipId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            """
            select clip
            from CollectionJobClip clip
            where clip.collectionJob.id = :collectionJobId
              and clip.clipId = :clipId
            """)
    Optional<CollectionJobClip> findByCollectionJobIdAndClipIdForUpdate(
            @Param("collectionJobId") UUID collectionJobId,
            @Param("clipId") String clipId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select clip from CollectionJobClip clip where clip.id = :id")
    Optional<CollectionJobClip> findByIdForUpdate(@Param("id") UUID id);
}
