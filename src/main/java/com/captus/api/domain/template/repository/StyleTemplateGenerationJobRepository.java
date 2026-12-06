package com.captus.api.domain.template.repository;

import com.captus.api.domain.template.dto.StyleTemplateGenerationJobResponse;
import com.captus.api.domain.template.dto.StyleTemplateReferenceImage;
import com.captus.api.domain.template.type.StyleTemplateGenerationStatus;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class StyleTemplateGenerationJobRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public boolean hasActiveJob(Long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from style_template_generation_jobs
                    where user_id = ? and status in ('QUEUED', 'RUNNING'))
                """, Boolean.class, userId));
    }

    public void insert(UUID id, Long userId, StyleTemplateReferenceImage image, Instant now) {
        jdbc.update("""
                insert into style_template_generation_jobs
                    (id, user_id, status, image_bytes, image_mime_type, image_width, image_height,
                     deadline_at, expires_at, created_at, updated_at)
                values (?, ?, 'QUEUED', ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, userId, image.bytes(), image.mimeType(), image.width(), image.height(),
                Timestamp.from(now.plus(Duration.ofMinutes(10))), Timestamp.from(now.plus(Duration.ofHours(24))),
                Timestamp.from(now), Timestamp.from(now));
    }

    public Optional<StyleTemplateGenerationJobResponse> find(Long userId, UUID id, Instant now) {
        return jdbc.query("""
                select id, status, template, error_code, created_at, updated_at
                from style_template_generation_jobs where id = ? and user_id = ? and expires_at > ?
                """, (row, number) -> {
                    String template = row.getString("template");
                    return new StyleTemplateGenerationJobResponse(row.getObject("id", UUID.class),
                            StyleTemplateGenerationStatus.valueOf(row.getString("status")),
                            template == null ? null : objectMapper.readValue(template, new TypeReference<>() {}),
                            row.getString("error_code"), row.getTimestamp("created_at").toInstant(),
                            row.getTimestamp("updated_at").toInstant());
                }, id, userId, Timestamp.from(now)).stream().findFirst();
    }

    @Transactional
    public List<Work> claim(int limit, Instant now) {
        if (limit <= 0) return List.of();
        return jdbc.query("""
                update style_template_generation_jobs
                set status = 'RUNNING', deadline_at = ?, updated_at = ?
                where id in (
                    select id from style_template_generation_jobs
                    where status = 'QUEUED' and deadline_at > ?
                    order by created_at, id limit ? for update skip locked)
                returning id, image_bytes, image_mime_type, image_width, image_height
                """, (row, number) -> new Work(row.getObject("id", UUID.class), new StyleTemplateReferenceImage(
                        row.getInt("image_width"), row.getInt("image_height"),
                        row.getString("image_mime_type"), row.getBytes("image_bytes"))),
                Timestamp.from(now.plus(Duration.ofMinutes(5))), Timestamp.from(now), Timestamp.from(now), limit);
    }

    public void complete(UUID id, Map<String, Object> template, Instant now) {
        jdbc.update("""
                update style_template_generation_jobs
                set status = 'COMPLETED', template = ?::jsonb, image_bytes = null, updated_at = ?
                where id = ? and status = 'RUNNING' and deadline_at > ?
                """, objectMapper.writeValueAsString(template), Timestamp.from(now), id, Timestamp.from(now));
    }

    public void fail(UUID id, String code, Instant now) {
        jdbc.update("""
                update style_template_generation_jobs
                set status = 'FAILED', error_code = ?, image_bytes = null, updated_at = ?
                where id = ? and status = 'RUNNING'
                """, code, Timestamp.from(now), id);
    }

    public void release(UUID id, Instant now) {
        jdbc.update("""
                update style_template_generation_jobs set status = 'QUEUED', updated_at = ?
                where id = ? and status = 'RUNNING'
                """, Timestamp.from(now), id);
    }

    public void expire(Instant now) {
        jdbc.update("""
                update style_template_generation_jobs
                set status = 'FAILED', error_code = 'style_template_generation_timeout',
                    image_bytes = null, updated_at = ?
                where status in ('QUEUED', 'RUNNING') and deadline_at <= ?
                """, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("delete from style_template_generation_jobs where expires_at <= ?", Timestamp.from(now));
    }

    public record Work(UUID jobId, StyleTemplateReferenceImage image) {}
}
