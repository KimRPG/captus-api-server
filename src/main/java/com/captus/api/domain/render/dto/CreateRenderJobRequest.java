package com.captus.api.domain.render.dto;

import java.util.Map;
import java.util.UUID;

public record CreateRenderJobRequest(
        UUID jobId,
        Long userId,
        UUID collectionJobId,
        String clipId,
        String inputHash,
        Map<String, Object> document,
        String region,
        String functionName,
        String bucketName) {}
