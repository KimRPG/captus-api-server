package com.captus.api.domain.social.dto;

import com.captus.api.domain.social.entity.SocialUpload;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.domain.social.type.SocialUploadStatus;
import com.captus.api.domain.social.type.SocialVideoVisibility;
import java.time.Instant;
import java.util.UUID;

public record SocialUploadResponse(
        Long id, UUID renderJobId, Long connectionId, SocialProvider provider, String title,
        String description, SocialVideoVisibility visibility, boolean madeForKids,
        SocialUploadStatus status, double progress, String videoUrl, String errorCode,
        String thumbnailUrl, Instant createdAt, Instant updatedAt, Instant completedAt) {

    public static SocialUploadResponse from(SocialUpload upload, String thumbnailUrl) {
        return new SocialUploadResponse(
                upload.getId(), upload.getRenderJobId(), upload.getSocialConnectionId(), upload.getProvider(),
                upload.getTitle(), upload.getDescription(), upload.getVisibility(), upload.isMadeForKids(),
                upload.getStatus(), upload.getProgress(), upload.getVideoUrl(), upload.getErrorCode(),
                thumbnailUrl, upload.getCreatedAt(), upload.getUpdatedAt(), upload.getCompletedAt());
    }
}
