package com.captus.api.domain.stream.dto;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.stream.entity.Stream;
import java.time.Duration;

public record BroadcastInfoResponse(
        StreamingPlatform platform,
        String videoId,
        String title,
        String channelId,
        String channelName,
        String category,
        long openDateMs,
        Long duration,
        String thumbnailUrl,
        String vodUrl) {

    public static BroadcastInfoResponse from(Stream stream) {
        Long duration =
                stream.getEndedAt() == null
                        ? null
                        : Duration.between(stream.getStartedAt(), stream.getEndedAt()).toSeconds();
        return new BroadcastInfoResponse(
                stream.getChannel().getPlatform(),
                stream.getPlatformStreamId(),
                stream.getTitle(),
                stream.getChannel().getPlatformChannelId(),
                stream.getChannel().getChannelName(),
                stream.getCategory(),
                stream.getStartedAt().toEpochMilli(),
                duration,
                stream.getThumbnailUrl(),
                stream.getVodUrl());
    }
}
