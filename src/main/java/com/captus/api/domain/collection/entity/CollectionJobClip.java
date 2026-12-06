package com.captus.api.domain.collection.entity;

import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Table(
        name = "collection_job_clips",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_collection_job_clips_job_clip",
                        columnNames = {"collection_job_id", "clip_id"}))
public class CollectionJobClip extends BaseTimeEntity {

    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "collection_job_id", nullable = false)
    private CollectionJob collectionJob;

    @Column(name = "clip_id", nullable = false)
    private String clipId;

    @Column(name = "spike_sec", nullable = false)
    private Double spikeSec;

    @Column(name = "start_sec", nullable = false)
    private Double startSec;

    @Column(name = "end_sec", nullable = false)
    private Double endSec;

    @Column(columnDefinition = "text")
    private String title;

    @Column(columnDefinition = "text")
    private String summary;

    private Integer score;

    @Column(name = "s3_uri", length = 2000)
    private String s3Uri;

    @Column(name = "edit_s3_uri", length = 2000)
    private String editS3Uri;

    @Column(name = "edit_document_version")
    private Integer editDocumentVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "edit_project_status", nullable = false, length = 20)
    @Builder.Default
    private ClipEditProjectStatus editProjectStatus = ClipEditProjectStatus.PENDING;

    @Column(name = "edit_project_checked_at")
    private Instant editProjectCheckedAt;

    @Column(name = "thumbnail_s3_uri", length = 2000)
    private String thumbnailS3Uri;

    public void update(
            double spikeSec,
            double startSec,
            double endSec,
            String title,
            String summary,
            Integer score,
            String s3Uri,
            String editS3Uri,
            String thumbnailS3Uri) {
        this.spikeSec = spikeSec;
        this.startSec = startSec;
        this.endSec = endSec;
        this.title = title;
        this.summary = summary;
        this.score = score;
        this.s3Uri = s3Uri;
        if (!Objects.equals(this.editS3Uri, editS3Uri)) {
            this.editDocumentVersion = null;
            this.editProjectStatus = ClipEditProjectStatus.PENDING;
            this.editProjectCheckedAt = null;
        }
        this.editS3Uri = editS3Uri;
        this.thumbnailS3Uri = thumbnailS3Uri;
    }

    public void completeEditProjectPreparation(int version, Instant checkedAt) {
        this.editDocumentVersion = version;
        this.editProjectStatus = ClipEditProjectStatus.READY;
        this.editProjectCheckedAt = checkedAt;
    }

    public void failEditProjectPreparation(Instant checkedAt) {
        this.editProjectStatus = ClipEditProjectStatus.FAILED;
        this.editProjectCheckedAt = checkedAt;
    }
}
