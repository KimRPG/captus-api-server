package com.captus.api.domain.chat.service.analysis.vod;

public record VodChatBucketResult(
        int bucketOffsetSeconds,
        int messageCount,
        int donationCount,
        long donationAmountSum,
        int subscriptionCount) {}
