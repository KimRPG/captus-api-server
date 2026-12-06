package com.captus.api.domain.channelmonitor.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class ChannelMonitorMigrationTest {

    @Container
    private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>("postgres:17-alpine");

    @Test
    void preservesSubscriptionsAndVideoJobsWithoutReenablingDisconnectedChannels() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).target("41").load().migrate();
        var jdbc = new JdbcTemplate(source);
        UUID jobId = UUID.randomUUID();
        jdbc.update("""
                insert into users (id, email, nickname, role) values (1, 'owner@example.com', 'Owner', 'USER'),
                    (2, 'other@example.com', 'Other', 'USER')
                """);
        for (int id = 1; id <= 4; id++) {
            jdbc.update("insert into channels (id, platform, platform_channel_id, channel_name) values (?, 'CHZZK', ?, 'Channel')",
                    id, "channel-" + id);
            jdbc.update("insert into oauth_accounts (id, user_id, provider, provider_id) values (?, ?, 'CHZZK', ?)",
                    id, id == 4 ? 2 : 1, "channel-" + id);
            if (id != 3) {
                jdbc.update("insert into channel_ownerships (id, channel_id, oauth_account_id, verified_at) values (?, ?, ?, now())",
                        id, id, id);
            }
            // 1: active, 2: paused, 3: disconnected but login retained, 4: ownership belongs to another user.
            jdbc.update("""
                    insert into channel_monitors (id, channel_id, user_id, ownership_id, enabled,
                        started_at, next_poll_at, scan_page, lease_token, lease_expires_at)
                    values (?, ?, 1, ?, ?, '2026-11-06T01:00:00Z', '2026-11-06T02:00:00Z', 2, ?, now() + interval '2 minutes')
                    """, id, id, id == 3 ? null : id, id != 2, UUID.randomUUID());
        }
        jdbc.update("""
                insert into collection_jobs (id, type, platform, target_id, target_url, status, job_kind)
                values (?, 'VOD', 'CHZZK', 'video-1', 'https://chzzk.naver.com/video/1', 'SUCCESS', 'CLIP')
                """, jobId);
        jdbc.update("""
                insert into channel_monitor_videos (id, monitor_id, platform_video_id, title, video_url,
                    published_at, discovered_at, ready, collection_job_id, request_attempts, next_request_at)
                values (1, 1, 'video-1', 'Video', 'https://chzzk.naver.com/video/1', now(), now(), true, ?, 2, now())
                """, jobId);

        Flyway.configure().dataSource(source).load().migrate();

        assertThat(jdbc.queryForList("select enabled from channel_monitors order by id", Boolean.class))
                .containsExactly(true, false, false, false);
        assertThat(jdbc.queryForList("select scan_page from channel_monitors order by id", Integer.class))
                .containsExactly(2, 2, 2, 2);
        assertThat(jdbc.queryForObject("select started_at from channel_monitors where id = 1", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.parse("2026-11-06T01:00:00Z"));
        assertThat(jdbc.queryForObject("select next_poll_at from channel_monitors where id = 1", OffsetDateTime.class))
                .isEqualTo(OffsetDateTime.parse("2026-11-06T02:00:00Z"));
        assertThat(jdbc.queryForObject("select count(*) from channel_monitors where id in (3, 4) and lease_token is null and lease_expires_at is null", Long.class))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select collection_job_id from channel_monitor_videos where id = 1", UUID.class))
                .isEqualTo(jobId);
        assertThat(jdbc.queryForObject("select request_attempts from channel_monitor_videos where id = 1", Integer.class))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select adult from channel_monitor_videos where id = 1", Boolean.class))
                .isNull();
        assertThat(jdbc.queryForObject("select count(*) from oauth_accounts", Long.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from information_schema.tables where table_schema = 'public' and table_name = 'channel_ownerships'", Long.class))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = 'public' and table_name = 'channel_monitors' and column_name = 'ownership_id'", Long.class))
                .isZero();
    }
}
