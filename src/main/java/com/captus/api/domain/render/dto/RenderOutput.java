package com.captus.api.domain.render.dto;

import com.captus.api.domain.render.type.RenderJobStatus;
import java.util.UUID;

// Where a render job's mp4 lives, for other domains that publish or copy the result.
public record RenderOutput(
        UUID jobId, Long userId, RenderJobStatus status, String region, String bucketName, String outKey) {
    public boolean ready() {
        return status == RenderJobStatus.SUCCEEDED && outKey != null;
    }
}
