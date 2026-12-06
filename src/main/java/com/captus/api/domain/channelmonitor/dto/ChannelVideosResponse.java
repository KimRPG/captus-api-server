package com.captus.api.domain.channelmonitor.dto;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.service.ChannelVideoPage;
import java.time.Instant;
import java.util.List;

public record ChannelVideosResponse(StreamingPlatform platform, String channelId, String channelUrl,
        Instant fetchedAt, Instant expiresAt, boolean hasMore, List<ChannelVideoPage.Video> videos) {

    public ChannelVideosResponse {
        videos = List.copyOf(videos);
    }
}
