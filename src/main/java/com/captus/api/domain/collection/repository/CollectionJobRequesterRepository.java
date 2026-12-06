package com.captus.api.domain.collection.repository;

import com.captus.api.domain.channel.type.StreamingPlatform;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class CollectionJobRequesterRepository {

    private final JdbcTemplate jdbcTemplate;

    public List<Long> findUserIds(UUID jobId) {
        return jdbcTemplate.query("""
                select user_id from collection_job_requesters
                where collection_job_id = ? order by requested_at, user_id
                """, (rs, row) -> rs.getLong("user_id"), jobId);
    }

    public void add(UUID collectionJobId, Long userId) {
        jdbcTemplate.update(
                """
                insert into collection_job_requesters (collection_job_id, user_id)
                values (?, ?)
                on conflict (collection_job_id, user_id) do update set manual_requested = true
                """,
                collectionJobId,
                userId);
    }

    public void addAutomatic(UUID collectionJobId, Long userId) {
        jdbcTemplate.update("""
                insert into collection_job_requesters (collection_job_id, user_id, manual_requested)
                values (?, ?, false) on conflict do nothing
                """, collectionJobId, userId);
    }

    public boolean isManuallyRequested(UUID collectionJobId, Long userId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                select exists (select 1 from collection_job_requesters
                    where collection_job_id = ? and user_id = ? and manual_requested = true)
                """, Boolean.class, collectionJobId, userId));
    }

    public boolean exists(UUID collectionJobId, Long userId) {
        return Boolean.TRUE.equals(
                jdbcTemplate.queryForObject(
                        """
                        select exists (
                            select 1
                            from collection_job_requesters
                            where collection_job_id = ? and user_id = ?
                        )
                        """,
                        Boolean.class,
                        collectionJobId,
                        userId));
    }

    public int delete(UUID collectionJobId, Long userId) {
        return jdbcTemplate.update(
                """
                delete from collection_job_requesters
                where collection_job_id = ? and user_id = ?
                """,
                collectionJobId,
                userId);
    }

    public int countActiveJobsByUserId(Long userId) {
        return jdbcTemplate.queryForObject(
                """
                select count(*)
                from collection_job_requesters requester
                join collection_jobs job on job.id = requester.collection_job_id
                where requester.user_id = ?
                  and requester.manual_requested = true
                  and job.status not in ('SUCCESS', 'FAILED')
                """,
                Integer.class,
                userId);
    }

    public List<CollectionJobRequestPosition> findJobPositionsByUserId(
            Long userId,
            Instant requestedBefore,
            UUID collectionJobIdBefore,
            int limit) {
        if (requestedBefore == null) {
            return jdbcTemplate.query(
                    """
                    select collection_job_id, requested_at
                    from collection_job_requesters
                    where user_id = ?
                    order by requested_at desc, collection_job_id desc
                    limit ?
                    """,
                    (resultSet, rowNumber) ->
                            new CollectionJobRequestPosition(
                                    resultSet.getObject(
                                            "collection_job_id", UUID.class),
                                    resultSet.getObject(
                                                    "requested_at",
                                                    OffsetDateTime.class)
                                            .toInstant()),
                    userId,
                    limit);
        }
        return jdbcTemplate.query(
                """
                select collection_job_id, requested_at
                from collection_job_requesters
                where user_id = ?
                  and (
                    requested_at < ?
                    or (requested_at = ? and collection_job_id < ?)
                  )
                order by requested_at desc, collection_job_id desc
                limit ?
                """,
                (resultSet, rowNumber) ->
                        new CollectionJobRequestPosition(
                                resultSet.getObject(
                                        "collection_job_id", UUID.class),
                                resultSet.getObject(
                                                "requested_at", OffsetDateTime.class)
                                        .toInstant()),
                userId,
                requestedBefore.atOffset(ZoneOffset.UTC),
                requestedBefore.atOffset(ZoneOffset.UTC),
                collectionJobIdBefore,
                limit);
    }

    public boolean existsByStreamId(Long streamId, Long userId) {
        return exists(
                """
                select exists (
                    select 1
                    from chat_analysis_jobs analysis_job
                    join collection_jobs collection_job
                      on collection_job.analysis_job_id = analysis_job.id
                    join collection_job_requesters requester
                      on requester.collection_job_id = collection_job.id
                    where analysis_job.stream_id = ? and requester.user_id = ?
                )
                """,
                streamId,
                userId);
    }

    public boolean existsByStreamIdentifier(
            StreamingPlatform platform, String videoId, Long userId) {
        return exists(
                """
                select exists (
                    select 1
                    from streams stream
                    join channels channel on channel.id = stream.channel_id
                    join chat_analysis_jobs analysis_job on analysis_job.stream_id = stream.id
                    join collection_jobs collection_job
                      on collection_job.analysis_job_id = analysis_job.id
                    join collection_job_requesters requester
                      on requester.collection_job_id = collection_job.id
                    where channel.platform = ?
                      and stream.platform_stream_id = ?
                      and requester.user_id = ?
                )
                """,
                platform.name(),
                videoId,
                userId);
    }

    public boolean existsByAnalysisRunId(UUID analysisRunId, Long userId) {
        return exists(
                """
                select exists (
                    select 1
                    from chat_analysis_jobs requested_analysis_job
                    join chat_analysis_jobs linked_analysis_job
                      on linked_analysis_job.stream_id = requested_analysis_job.stream_id
                    join collection_jobs collection_job
                      on collection_job.analysis_job_id = linked_analysis_job.id
                    join collection_job_requesters requester
                      on requester.collection_job_id = collection_job.id
                    where requested_analysis_job.id = ? and requester.user_id = ?
                )
                """,
                analysisRunId,
                userId);
    }

    private boolean exists(String sql, Object... arguments) {
        return Boolean.TRUE.equals(
                jdbcTemplate.queryForObject(sql, Boolean.class, arguments));
    }
}
