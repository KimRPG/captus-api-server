package com.captus.api.domain.render.dto;

import com.captus.api.domain.render.entity.RenderJob;
import com.captus.api.domain.render.type.RenderJobStatus;
import java.util.UUID;

public record RenderJobResponse(
        UUID jobId,
        UUID collectionJobId,
        String clipId,
        String title,
        String thumbnailUrl,
        Integer score,
        String summary,
        long createdAt,
        Long completedAt,
        RenderJobStatus status,
        double progress,
        String stage,
        String message,
        String downloadUrl) {

    public static RenderJobResponse from(RenderJob job) {
        return from(job, null);
    }

    public static RenderJobResponse from(RenderJob job, String thumbnailUrl) {
        return new RenderJobResponse(
                job.getId(),
                job.getClip().getCollectionJob().getId(),
                job.getClip().getClipId(),
                job.getClip().getTitle(),
                thumbnailUrl,
                job.getClip().getScore(),
                job.getClip().getSummary(),
                job.getCreatedAt().toEpochMilli(),
                job.getCompletedAt() == null ? null : job.getCompletedAt().toEpochMilli(),
                job.getStatus(),
                job.getProgress(),
                job.getStage(),
                job.getMessage(),
                job.getStatus() == RenderJobStatus.SUCCEEDED
                        ? "/render-api/jobs/" + job.getId() + "/download"
                        : null);
    }
}
