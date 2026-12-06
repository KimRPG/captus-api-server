package com.captus.api.domain.chat.dto;

import com.captus.api.domain.chat.entity.ChatMetricBucket;

public record ChatMetricBucketResponse(
        int bucketOffsetSeconds,
        int windowSeconds,
        int messageCount,
        int donationCount,
        long donationAmountSum,
        int subscriptionCount) {

    public static ChatMetricBucketResponse from(ChatMetricBucket bucket) {
        return new ChatMetricBucketResponse(
                bucket.getBucketOffsetSeconds(),
                bucket.getWindowSeconds(),
                bucket.getMessageCount(),
                bucket.getDonationCount(),
                bucket.getDonationAmountSum(),
                bucket.getSubscriptionCount());
    }
}
