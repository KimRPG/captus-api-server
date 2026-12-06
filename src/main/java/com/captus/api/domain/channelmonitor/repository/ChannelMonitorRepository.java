package com.captus.api.domain.channelmonitor.repository;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorResponse;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorVideoResponse;
import com.captus.api.domain.channelmonitor.service.ChannelVideoPage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ChannelMonitorRepository {

    private static final String LOGIN_ACCOUNT_EXISTS = """
            exists (select 1 from oauth_accounts a where a.user_id = m.user_id
                and a.provider = c.platform and a.provider_id = c.platform_channel_id)
            """;
    private static final String MONITOR_SELECT = """
            select m.*, c.platform, c.platform_channel_id, c.channel_name, %s as account_linked
            from channel_monitors m join channels c on c.id = m.channel_id
            """.formatted(LOGIN_ACCOUNT_EXISTS);
    private final JdbcTemplate jdbc;
    @Value("${app.channel-monitor.enabled:true}")
    private boolean schedulerEnabled;

    public Long register(Long channelId, Long userId, Instant now) {
        return jdbc.queryForObject("""
                insert into channel_monitors (channel_id, user_id, started_at, next_poll_at)
                values (?, ?, ?, ?)
                on conflict (user_id, channel_id) do update set
                    started_at = case when channel_monitors.enabled then channel_monitors.started_at
                        else excluded.started_at end,
                    scan_page = case when channel_monitors.enabled then channel_monitors.scan_page else 0 end,
                    enabled = true, next_poll_at = excluded.next_poll_at,
                    lease_token = null, lease_expires_at = null
                returning id
                """, Long.class, channelId, userId, timestamp(now), timestamp(now));
    }

    public boolean hasLoginAccount(Long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select %s from channel_monitors m join channels c on c.id = m.channel_id where m.id = ?
                """.formatted(LOGIN_ACCOUNT_EXISTS), Boolean.class, id));
    }

    public Optional<ChannelMonitorResponse> find(Long id, boolean lock) {
        return jdbc.query(MONITOR_SELECT + " where m.id = ?" + (lock ? " for update of m" : ""),
                this::monitor, id).stream().findFirst();
    }

    public List<ChannelMonitorResponse> list(Long userId) {
        return jdbc.query(MONITOR_SELECT + " where m.user_id = ? order by m.id", this::monitor, userId);
    }

    public void setEnabled(Long id, boolean enabled, Instant now) {
        jdbc.update("""
                update channel_monitors set
                    started_at = case when ? and not enabled then ? else started_at end,
                    scan_page = case when ? and not enabled then 0 else scan_page end,
                    enabled = ?, next_poll_at = ?,
                    lease_token = null, lease_expires_at = null where id = ?
                """, enabled, timestamp(now), enabled, enabled, timestamp(now), id);
    }

    public Optional<ChannelMonitorResponse> claim(Instant now, Instant expiresAt, UUID token) {
        List<Long> ids = jdbc.query("""
                update channel_monitors set lease_token = ?, lease_expires_at = ?
                where id = (select m.id from channel_monitors m
                    join channels c on c.id = m.channel_id
                    where m.enabled = true and %s and m.next_poll_at <= ?
                      and (m.lease_expires_at is null or m.lease_expires_at <= ?)
                    order by m.next_poll_at, m.id limit 1 for update of m skip locked)
                returning id
                """.formatted(LOGIN_ACCOUNT_EXISTS), (rs, row) -> rs.getLong(1),
                token, timestamp(expiresAt), timestamp(now), timestamp(now));
        return ids.isEmpty() ? Optional.empty() : find(ids.getFirst(), false);
    }

    public void saveVideo(Long monitorId, ChannelVideoPage.Video video, Instant now, boolean allowDiscovery) {
        jdbc.update("""
                insert into channel_monitor_videos
                    (monitor_id, platform_video_id, title, video_url, published_at,
                     discovered_at, ready, next_request_at, adult)
                select ?, ?, ?, ?, ?, ?, ?, ?, ?
                where ? or exists (select 1 from channel_monitor_videos
                    where monitor_id = ? and platform_video_id = ?)
                on conflict (monitor_id, platform_video_id) do update set
                    title = excluded.title, ready = excluded.ready,
                    adult = coalesce(excluded.adult, channel_monitor_videos.adult)
                where channel_monitor_videos.collection_job_id is null
                """, monitorId, video.id(), video.title(), video.url(), timestamp(video.publishedAt()),
                timestamp(now), video.ready(), timestamp(now), video.adult(), allowDiscovery, monitorId, video.id());
    }

    public boolean hasUnsubmittedVideosAtOrBefore(Long monitorId, Instant publishedAt) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (select 1 from channel_monitor_videos
                    where monitor_id = ? and collection_job_id is null and published_at <= ?)
                """, Boolean.class, monitorId, timestamp(publishedAt)));
    }

    public void finishPage(Long id, int nextPage, Instant now, Instant nextPollAt) {
        jdbc.update("""
                update channel_monitors set scan_page = ?, last_polled_at = ?, next_poll_at = ?,
                    lease_token = null, lease_expires_at = null, last_error = null where id = ?
                """, nextPage, timestamp(now), timestamp(nextPollAt), id);
    }

    public void pollFailed(Long id, UUID token, Instant nextPollAt) {
        jdbc.update("""
                update channel_monitors set next_poll_at = ?, last_error = 'video_list_unavailable',
                    lease_token = null, lease_expires_at = null where id = ? and lease_token = ?
                """, timestamp(nextPollAt), id, token);
    }

    public List<Long> pendingVideos(Instant now, int maxAttempts, int limit) {
        return jdbc.query("""
                select v.id from channel_monitor_videos v
                join channel_monitors m on m.id = v.monitor_id
                join channels c on c.id = m.channel_id
                where v.ready = true and v.collection_job_id is null and v.request_attempts < ?
                  and v.adult is not true and v.next_request_at <= ? and m.enabled = true and %s
                order by v.next_request_at, v.id limit ?
                """.formatted(LOGIN_ACCOUNT_EXISTS), (rs, row) -> rs.getLong(1), maxAttempts, timestamp(now), limit);
    }

    public Optional<PendingVideo> video(Long id, boolean lock) {
        return jdbc.query("select * from channel_monitor_videos where id = ?" + (lock ? " for update" : ""),
                (rs, row) -> new PendingVideo(rs.getLong("id"), rs.getLong("monitor_id"),
                        rs.getString("platform_video_id"), rs.getString("video_url"), rs.getBoolean("ready"),
                        rs.getObject("collection_job_id", UUID.class), rs.getInt("request_attempts"),
                        instant(rs, "next_request_at"), rs.getObject("adult", Boolean.class)), id).stream().findFirst();
    }

    public void lockDispatch() {
        // All instances serialize the short admission transaction, not video processing.
        jdbc.execute("select pg_advisory_xact_lock(13057, 1)");
    }

    public long outstandingJobs() {
        return jdbc.queryForObject("""
                select count(*) from collection_jobs
                where automatically_requested = true and status not in ('SUCCESS', 'FAILED')
                """, Long.class);
    }

    public void attach(Long videoId, UUID jobId) {
        jdbc.update("update channel_monitor_videos set collection_job_id = ?, last_error = null where id = ?",
                jobId, videoId);
    }

    public void defer(Long videoId, Instant nextRequestAt) {
        jdbc.update("update channel_monitor_videos set next_request_at = ? where id = ? and collection_job_id is null",
                timestamp(nextRequestAt), videoId);
    }

    public void requestFailed(Long videoId, Instant nextRequestAt) {
        jdbc.update("""
                update channel_monitor_videos set request_attempts = request_attempts + 1,
                    next_request_at = ?, last_error = 'analysis_request_failed'
                where id = ? and collection_job_id is null
                """, timestamp(nextRequestAt), videoId);
    }

    public List<ChannelMonitorVideoResponse> videos(Long monitorId, Long beforeId, int maxAttempts, int limit) {
        return jdbc.query("""
                select v.*, j.status as job_status, j.error_code as job_error
                from channel_monitor_videos v join channel_monitors m on m.id = v.monitor_id
                left join collection_jobs j on j.id = v.collection_job_id
                where v.monitor_id = ? and v.id < ? and
                    (v.collection_job_id is null or exists (select 1 from collection_job_requesters r
                     where r.collection_job_id = v.collection_job_id and r.user_id = m.user_id))
                order by v.id desc limit ?
                """, (rs, row) -> {
                    String status = rs.getString("job_status");
                    if (status == null) status = Boolean.TRUE.equals(rs.getObject("adult", Boolean.class)) ? "SKIPPED_ADULT"
                            : rs.getInt("request_attempts") >= maxAttempts ? "REQUEST_FAILED"
                            : rs.getBoolean("ready") ? "PENDING" : "WAITING_VIDEO";
                    return new ChannelMonitorVideoResponse(rs.getLong("id"), rs.getString("platform_video_id"),
                            rs.getString("title"), rs.getString("video_url"), instant(rs, "published_at"),
                            status, rs.getObject("collection_job_id", UUID.class),
                            rs.getString("job_error") == null ? rs.getString("last_error") : rs.getString("job_error"),
                            rs.getObject("adult", Boolean.class));
                }, monitorId, beforeId == null ? Long.MAX_VALUE : beforeId, limit);
    }

    private ChannelMonitorResponse monitor(ResultSet rs, int row) throws SQLException {
        return new ChannelMonitorResponse(rs.getLong("id"), rs.getLong("channel_id"), rs.getLong("user_id"),
                StreamingPlatform.valueOf(rs.getString("platform")), rs.getString("platform_channel_id"),
                rs.getString("channel_name"), rs.getBoolean("enabled") && rs.getBoolean("account_linked"), schedulerEnabled,
                instant(rs, "started_at"), instant(rs, "last_polled_at"), instant(rs, "next_poll_at"),
                rs.getInt("scan_page"), rs.getString("last_error"), rs.getObject("lease_token", UUID.class),
                instant(rs, "lease_expires_at"));
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private OffsetDateTime timestamp(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    public record PendingVideo(Long id, Long monitorId, String platformVideoId, String url,
            boolean ready, UUID jobId, int attempts, Instant nextRequestAt, Boolean adult) {}
}
