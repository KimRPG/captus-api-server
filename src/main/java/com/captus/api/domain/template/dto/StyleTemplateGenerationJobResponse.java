package com.captus.api.domain.template.dto;

import com.captus.api.domain.template.type.StyleTemplateGenerationStatus;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record StyleTemplateGenerationJobResponse(
        UUID jobId,
        StyleTemplateGenerationStatus status,
        Map<String, Object> template,
        String errorCode,
        Instant createdAt,
        Instant updatedAt) {}
