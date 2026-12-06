package com.captus.api.domain.collection.dto;

import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

public record CollectionJobClipResponse(
        String clipId,
        Double spikeSec,
        Double startSec,
        Double endSec,
        String title,
        String summary,
        Integer score,
        String videoUrl,
        String editMetadataUrl,
        String thumbnailUrl,
        Instant urlExpiresAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer chatCount,
        Integer editDocumentVersion,
        String editProjectStatus,
        String editProjectUrl) {

    public static CollectionJobClipResponse from(
            CollectionJobClip clip,
            String videoUrl,
            String editMetadataUrl,
            String thumbnailUrl,
            Instant urlExpiresAt) {
        return from(clip, videoUrl, editMetadataUrl, thumbnailUrl, urlExpiresAt, null);
    }

    public static CollectionJobClipResponse from(
            CollectionJobClip clip,
            String videoUrl,
            String editMetadataUrl,
            String thumbnailUrl,
            Instant urlExpiresAt,
            Integer chatCount) {
        return from(clip, videoUrl, editMetadataUrl, thumbnailUrl, urlExpiresAt, chatCount, null);
    }

    public static CollectionJobClipResponse from(
            CollectionJobClip clip,
            String videoUrl,
            String editMetadataUrl,
            String thumbnailUrl,
            Instant urlExpiresAt,
            Integer chatCount,
            String editProjectUrl) {
        return from(clip, videoUrl, editMetadataUrl, thumbnailUrl, urlExpiresAt, chatCount,
                editProjectUrl, clip.getEditDocumentVersion(),
                clip.getEditS3Uri() == null || clip.getEditS3Uri().isBlank()
                        ? "UNAVAILABLE" : clip.getEditProjectStatus().name());
    }

    public static CollectionJobClipResponse from(
            CollectionJobClip clip,
            String videoUrl,
            String editMetadataUrl,
            String thumbnailUrl,
            Instant urlExpiresAt,
            Integer chatCount,
            String editProjectUrl,
            Integer documentVersion,
            String projectStatus) {
        return new CollectionJobClipResponse(
                clip.getClipId(),
                clip.getSpikeSec(),
                clip.getStartSec(),
                clip.getEndSec(),
                clip.getTitle(),
                clip.getSummary(),
                clip.getScore(),
                videoUrl,
                editMetadataUrl,
                thumbnailUrl,
                urlExpiresAt,
                chatCount,
                documentVersion,
                projectStatus,
                editProjectUrl);
    }
}
