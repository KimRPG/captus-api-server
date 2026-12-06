package com.captus.api.domain.social.service.upload;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// Database-backed work queue. SKIP LOCKED lets several API instances claim without double work,
// and an expired lease hands a crashed instance's upload to the next claimer.
@Component
@RequiredArgsConstructor
public class SocialUploadQueue {
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @Transactional
    public List<Long> claim(int limit, Duration lease) {
        if (limit <= 0) return List.of();
        Instant now = clock.instant();
        return jdbc.queryForList("""
                update social_uploads
                set status = 'UPLOADING', lease_until = ?, attempts = attempts + 1, updated_at = ?
                where id in (
                    select id from social_uploads
                    where (status = 'QUEUED' and available_at <= ?)
                       or (status = 'UPLOADING' and lease_until < ?)
                    order by available_at, id
                    limit ?
                    for update skip locked)
                returning id
                """, Long.class, Timestamp.from(now.plus(lease)), Timestamp.from(now),
                Timestamp.from(now), Timestamp.from(now), limit);
    }
}
