package com.captus.api.domain.collection.dto;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobProgressStage;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import java.util.Locale;
import java.util.UUID;

public record CollectionJobResponse(
        UUID collectionJobId,
        CollectionType type,
        StreamingPlatform platform,
        String url,
        CollectionJobStatus status,
        CollectionJobKind jobKind,
        CollectionJobProgressStage progressStage,
        Integer progressDone,
        Integer progressTotal,
        Integer progressPercent,
        String errorCode,
        boolean reused,
        UUID analysisRunId,
        String statusUrl,
        String clipsUrl,
        String dashboardUrl,
        String chatMetricsUrl,
        BroadcastInfoResponse info) {

    public static CollectionJobResponse from(CollectionJob job, boolean reused) {
        return from(job, reused, null);
    }

    public static CollectionJobResponse from(
            CollectionJob job,
            boolean reused,
            BroadcastInfoResponse info) {
        return from(job, reused, info, "/api");
    }

    public static CollectionJobResponse from(
            CollectionJob job, boolean reused, BroadcastInfoResponse info, String apiPrefix) {
        UUID analysisRunId = job.getAnalysisJobId();
        boolean metricsReady =
                job.getType() == CollectionType.VOD
                        && job.getStatus() == CollectionJobStatus.SUCCESS
                        && analysisRunId != null;
        String streamPath =
                "/api/streams/"
                        + job.getPlatform().name().toLowerCase(Locale.ROOT)
                        + "/"
                        + job.getTargetId();
        String statusUrl = apiPrefix + "/collection-jobs/" + job.getId();
        return new CollectionJobResponse(
                job.getId(),
                job.getType(),
                job.getPlatform(),
                job.getTargetUrl(),
                job.getStatus(),
                job.getJobKind(),
                job.getProgressStage(),
                job.getProgressDone(),
                job.getProgressTotal(),
                progressPercent(job),
                job.getErrorCode(),
                reused,
                analysisRunId,
                statusUrl,
                job.getJobKind() == CollectionJobKind.CLIP
                        ? statusUrl + "/clips"
                        : null,
                metricsReady ? streamPath + "/dashboard" : null,
                metricsReady ? streamPath + "/chat-metrics" : null,
                info);
    }

    private static Integer progressPercent(CollectionJob job) {
        if (job.getStatus() == CollectionJobStatus.SUCCESS) {
            return 100;
        }
        Integer done = job.getProgressDone();
        Integer total = job.getProgressTotal();
        if (done == null || total == null || total == 0) {
            return null;
        }
        return (int) ((long) done * 100 / total);
    }
}
