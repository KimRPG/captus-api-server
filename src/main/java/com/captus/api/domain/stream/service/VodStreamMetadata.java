package com.captus.api.domain.stream.service;

public record VodStreamMetadata(
        String title,
        String channelName,
        String channelId,
        String category,
        Long openDateMs,
        Long durationSeconds,
        String thumbnailUrl) {}
