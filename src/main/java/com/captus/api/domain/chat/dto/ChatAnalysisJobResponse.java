package com.captus.api.domain.chat.dto;

import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import java.util.UUID;

public record ChatAnalysisJobResponse(
        UUID analysisRunId,
        ChatAnalysisStatus status,
        long processedMessageCount,
        int lastProcessedOffsetSeconds,
        boolean completed) {

    public static ChatAnalysisJobResponse from(ChatAnalysisJob job) {
        return new ChatAnalysisJobResponse(
                job.getId(),
                job.getStatus(),
                job.getProcessedMessageCount(),
                job.getLastProcessedOffsetSeconds(),
                job.getStatus() == ChatAnalysisStatus.SUCCESS);
    }
}
