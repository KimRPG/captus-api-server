package com.captus.api.domain.template.entity;

import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** A style template a user saved, stored as the editor's template JSON. */
@Getter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Table(
        name = "user_style_templates",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_user_style_templates_user_template",
                        columnNames = {"user_id", "template_id"}))
public class UserStyleTemplate extends BaseTimeEntity {

    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** The editor's template ID, which edit documents record; not the row ID. */
    @Column(name = "template_id", nullable = false, length = 64)
    private String templateId;

    @Column(nullable = false)
    private int version;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "template", columnDefinition = "jsonb", nullable = false)
    private Map<String, Object> template;

    public void replace(int version, Map<String, Object> template) {
        this.version = version;
        this.template = template;
    }
}
