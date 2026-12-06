package com.captus.api.domain.collection.dto;

import java.time.Instant;
import java.util.Map;

public record ClipEditProjectV2Response(
        long revision,
        Instant updatedAt,
        Map<String, Object> project,
        Map<String, String> mediaUrls,
        Instant urlExpiresAt) {}
