package com.captus.api.domain.chat.dto;

import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.entity.ChatAnalysisSummary;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatDashboardResponse(
        BroadcastInfoResponse broadcastInfo,
        UUID analysisRunId,
        ChatAnalysisStatus status,
        boolean completed,
        Long totalMessageCount,
        Integer peakMessageCount,
        Integer peakOffsetSeconds,
        Long totalDonationCount,
        Long totalDonationAmount,
        Long totalSubscriptionCount,
        Double averageMessageCount) {

    public static ChatDashboardResponse statusOnly(ChatAnalysisJob job) {
        return new ChatDashboardResponse(
                BroadcastInfoResponse.from(job.getStream()),
                job.getId(),
                job.getStatus(),
                false,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    public static ChatDashboardResponse from(
            ChatAnalysisJob job, ChatAnalysisSummary summary) {
        return new ChatDashboardResponse(
                BroadcastInfoResponse.from(job.getStream()),
                job.getId(),
                job.getStatus(),
                job.getStatus() == ChatAnalysisStatus.SUCCESS && summary.isCompleted(),
                summary.getTotalMessageCount(),
                summary.getPeakMessageCount(),
                summary.getPeakOffsetSeconds(),
                summary.getTotalDonationCount(),
                summary.getTotalDonationAmount(),
                summary.getTotalSubscriptionCount(),
                summary.getAverageMessageCount());
    }
}
