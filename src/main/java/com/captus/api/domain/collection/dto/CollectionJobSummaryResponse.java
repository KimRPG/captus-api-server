package com.captus.api.domain.collection.dto;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobProgressStage;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import java.util.UUID;

public record CollectionJobSummaryResponse(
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
        UUID analysisRunId,
        String statusUrl,
        String clipsUrl,
        String dashboardUrl,
        String chatMetricsUrl,
        BroadcastInfoResponse info) {

    public static CollectionJobSummaryResponse from(
            CollectionJob job, BroadcastInfoResponse info) {
        return from(job, info, "/api");
    }

    public static CollectionJobSummaryResponse from(
            CollectionJob job, BroadcastInfoResponse info, String apiPrefix) {
        CollectionJobResponse response = CollectionJobResponse.from(job, false, info, apiPrefix);
        return new CollectionJobSummaryResponse(
                response.collectionJobId(),
                response.type(),
                response.platform(),
                response.url(),
                response.status(),
                response.jobKind(),
                response.progressStage(),
                response.progressDone(),
                response.progressTotal(),
                response.progressPercent(),
                response.errorCode(),
                response.analysisRunId(),
                response.statusUrl(),
                response.clipsUrl(),
                response.dashboardUrl(),
                response.chatMetricsUrl(),
                info);
    }
}
