package com.captus.api.domain.chat.service.analysis.vod;

import java.util.List;

public record VodChatAnalysisResult(
        List<VodChatBucketResult> buckets,
        long totalMessageCount,
        long totalDonationCount,
        long totalDonationAmount,
        long totalSubscriptionCount,
        int lastProcessedOffsetSeconds) {

    public VodChatAnalysisResult {
        buckets = List.copyOf(buckets);
    }
}
