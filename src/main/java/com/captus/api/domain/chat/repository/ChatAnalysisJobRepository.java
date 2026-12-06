package com.captus.api.domain.chat.repository;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatAnalysisJobRepository extends JpaRepository<ChatAnalysisJob, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select job from ChatAnalysisJob job where job.id = :id")
    Optional<ChatAnalysisJob> findByIdForUpdate(@Param("id") UUID id);

    Optional<ChatAnalysisJob> findFirstByStreamIdAndAnalysisVersionAndStatusInOrderByCreatedAtDesc(
            Long streamId,
            String analysisVersion,
            Collection<ChatAnalysisStatus> statuses);

    Optional<ChatAnalysisJob> findFirstByStreamIdAndAnalysisVersionAndStatusOrderByCreatedAtDesc(
            Long streamId, String analysisVersion, ChatAnalysisStatus status);

    Optional<ChatAnalysisJob> findFirstByStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
            Long streamId, String analysisVersion);

    @EntityGraph(attributePaths = {"stream", "stream.channel"})
    Optional<ChatAnalysisJob>
            findFirstByStreamChannelPlatformAndStreamPlatformStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
                    StreamingPlatform platform, String platformStreamId, String analysisVersion);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ChatAnalysisJob>
            findTopByStreamChannelPlatformAndStreamPlatformStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
                    StreamingPlatform platform, String platformStreamId, String analysisVersion);

    @EntityGraph(attributePaths = {"stream", "stream.channel"})
    Optional<ChatAnalysisJob>
            findFirstByStreamChannelPlatformAndStreamPlatformStreamIdAndAnalysisVersionAndStatusInOrderByCreatedAtDesc(
                    StreamingPlatform platform,
                    String platformStreamId,
                    String analysisVersion,
                    Collection<ChatAnalysisStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<ChatAnalysisJob>
            findTopByStreamChannelPlatformAndStreamPlatformStreamIdAndAnalysisVersionAndStatusInOrderByCreatedAtDesc(
                    StreamingPlatform platform,
                    String platformStreamId,
                    String analysisVersion,
                    Collection<ChatAnalysisStatus> statuses);
}
