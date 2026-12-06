package com.captus.api.domain.chat.dto;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ChatBroadcastPayload(
        String title,
        String channelName,
        String channelId,
        Long videoId,
        String category,
        Long concurrentUserCount,
        Long openDateMs,
        Long duration,
        String thumbnailUrl) {

    public ChatBroadcastPayload {
        if (videoId != null && videoId < 0) {
            throw new IllegalArgumentException("videoId must not be negative");
        }
    }

    public ChatBroadcastPayload(
            String title,
            String channelName,
            String channelId,
            Long videoId,
            String category,
            Long concurrentUserCount,
            Long openDateMs,
            Long duration) {
        this(
                title,
                channelName,
                channelId,
                videoId,
                category,
                concurrentUserCount,
                openDateMs,
                duration,
                null);
    }

    public ChatBroadcastPayload(
            String title,
            String channelName,
            String channelId,
            String category,
            Long concurrentUserCount,
            Long openDateMs,
            Long duration) {
        this(
                title,
                channelName,
                channelId,
                null,
                category,
                concurrentUserCount,
                openDateMs,
                duration,
                null);
    }
}
