package com.captus.api.domain.render.dto;

import com.captus.api.domain.render.type.RenderJobStatus;

public record UpdateRenderJobRequest(
        Long version,
        RenderJobStatus status,
        Double progress,
        String stage,
        String message,
        String renderId,
        String outKey) {}
