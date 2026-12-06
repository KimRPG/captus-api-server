package com.captus.api.domain.chat.repository;

import com.captus.api.domain.chat.entity.ChatMetricBucket;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatMetricBucketRepository extends JpaRepository<ChatMetricBucket, Long> {

    Optional<ChatMetricBucket> findByAnalysisJobIdAndWindowSecondsAndBucketOffsetSeconds(
            UUID analysisJobId, int windowSeconds, int bucketOffsetSeconds);

    @Query(
            "select coalesce(sum(bucket.messageCount), 0) from ChatMetricBucket bucket "
                    + "where bucket.analysisJob.id = :analysisJobId")
    long sumMessageCountByAnalysisJobId(@Param("analysisJobId") UUID analysisJobId);

    List<ChatMetricBucket> findByAnalysisJobIdAndBucketOffsetSecondsBetweenOrderByBucketOffsetSeconds(
            UUID analysisJobId, int from, int to);

    List<ChatMetricBucket> findByAnalysisJobIdOrderByBucketOffsetSeconds(UUID analysisJobId);

    @Modifying
    @Query("delete from ChatMetricBucket bucket where bucket.analysisJob.id = :analysisJobId")
    void deleteByAnalysisJobId(@Param("analysisJobId") UUID analysisJobId);
}
