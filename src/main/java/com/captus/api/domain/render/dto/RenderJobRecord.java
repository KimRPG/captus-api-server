package com.captus.api.domain.render.dto;

import com.captus.api.domain.render.entity.RenderJob;
import com.captus.api.domain.render.type.RenderJobStatus;
import java.util.UUID;

public record RenderJobRecord(Job job, String etag) {

    public static RenderJobRecord from(RenderJob job) {
        return new RenderJobRecord(
                new Job(
                        job.getId(),
                        job.getUserId(),
                        job.getClip().getCollectionJob().getId(),
                        job.getClip().getClipId(),
                        job.getInputHash(),
                        job.getCreatedAt().toEpochMilli(),
                        job.getStatus(),
                        job.getProgress(),
                        job.getStage(),
                        job.getMessage(),
                        job.getRegion(),
                        job.getFunctionName(),
                        job.getBucketName(),
                        job.getRenderId(),
                        job.getOutKey()),
                Long.toString(job.getVersion()));
    }

    public record Job(
            UUID jobId,
            Long userId,
            UUID collectionJobId,
            String clipId,
            String inputHash,
            long createdAt,
            RenderJobStatus status,
            double progress,
            String stage,
            String message,
            String region,
            String functionName,
            String bucketName,
            String renderId,
            String outKey) {}
}
