package com.captus.api.domain.channelmonitor.dto;

import com.captus.api.domain.channel.type.StreamingPlatform;
import java.time.Instant;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonIgnore;

public record ChannelMonitorResponse(
        Long id, Long channelId, Long userId,
        StreamingPlatform platform, String platformChannelId, String channelName,
        boolean enabled, boolean schedulerEnabled, Instant startedAt, Instant lastPolledAt, Instant nextPollAt,
        int scanPage, String lastError, @JsonIgnore UUID leaseToken,
        @JsonIgnore Instant leaseExpiresAt) {}
