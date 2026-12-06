package com.captus.api.domain.social.entity;

import com.captus.api.domain.social.security.SocialTokenConverter;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.domain.social.type.SocialUploadStatus;
import com.captus.api.domain.social.type.SocialVideoVisibility;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

// One row per (render job, social account). The worker claims QUEUED rows with a lease.
@Getter
@Entity
@Table(name = "social_uploads")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SocialUpload extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "request_id", nullable = false)
    private UUID requestId;

    @Column(name = "render_job_id", nullable = false)
    private UUID renderJobId;

    @Column(name = "social_connection_id")
    private Long socialConnectionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SocialProvider provider;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SocialVideoVisibility visibility;

    @Column(name = "made_for_kids", nullable = false)
    private boolean madeForKids;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private SocialUploadStatus status;

    @Column(nullable = false)
    private double progress;

    @Getter(AccessLevel.NONE)
    @Convert(converter = SocialTokenConverter.class)
    @Column(name = "resume_uri", columnDefinition = "text")
    private String resumeUri;

    @Column(name = "remote_video_id")
    private String remoteVideoId;

    @Column(name = "video_url", length = 2048)
    private String videoUrl;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "available_at", nullable = false)
    private Instant availableAt;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Column(name = "completed_at")
    private Instant completedAt;

    public static SocialUpload queue(
            Long userId, UUID requestId, UUID renderJobId, SocialConnection connection, String title,
            String description, SocialVideoVisibility visibility, boolean madeForKids, Instant now) {
        SocialUpload upload = new SocialUpload();
        upload.userId = userId;
        upload.requestId = requestId;
        upload.renderJobId = renderJobId;
        upload.socialConnectionId = connection.getId();
        upload.provider = connection.getProvider();
        upload.title = title;
        upload.description = description;
        upload.visibility = visibility;
        upload.madeForKids = madeForKids;
        upload.status = SocialUploadStatus.QUEUED;
        upload.availableAt = now;
        return upload;
    }

    public String resumeUri() { return resumeUri; }

    public boolean running() { return status == SocialUploadStatus.UPLOADING; }

    public void resumeUri(String uri) { resumeUri = uri; }

    public void progressed(double value, Instant leaseUntil) {
        progress = Math.max(0, Math.min(1, value));
        this.leaseUntil = leaseUntil;
    }

    public void published(String remoteVideoId, String videoUrl, Instant now) {
        status = SocialUploadStatus.PUBLISHED;
        progress = 1;
        this.remoteVideoId = remoteVideoId;
        this.videoUrl = videoUrl;
        resumeUri = null;
        errorCode = null;
        leaseUntil = null;
        completedAt = now;
    }

    // Keeps the resume URI so the next attempt continues where this one stopped.
    public void retryLater(String code, Instant availableAt) {
        status = SocialUploadStatus.QUEUED;
        errorCode = code;
        this.availableAt = availableAt;
        leaseUntil = null;
    }

    public void failed(String code) {
        status = SocialUploadStatus.FAILED;
        errorCode = code;
        leaseUntil = null;
    }

    public void requeue(Instant now) {
        status = SocialUploadStatus.QUEUED;
        attempts = 0;
        errorCode = null;
        availableAt = now;
    }
}
