package com.captus.api.domain.channelmonitor.dto;

import java.time.Instant;
import java.util.UUID;

public record ChannelMonitorVideoResponse(
        Long id, String platformVideoId, String title, String videoUrl, Instant publishedAt,
        String status, UUID collectionJobId, String errorCode, Boolean adult) {}
