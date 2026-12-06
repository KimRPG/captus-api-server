package com.captus.api.domain.collection.entity;

import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

@Getter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Table(
        name = "collection_job_clip_edits",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_collection_job_clip_edits_clip_user",
                        columnNames = {"collection_job_clip_id", "user_id"}))
public class CollectionJobClipEdit extends BaseTimeEntity {

    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "collection_job_clip_id", nullable = false)
    private CollectionJobClip clip;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "edit_document", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> document;

    public void update(Map<String, Object> document) {
        this.document = document;
    }
}
