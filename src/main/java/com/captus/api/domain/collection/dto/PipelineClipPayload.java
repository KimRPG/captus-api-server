package com.captus.api.domain.collection.dto;

import java.net.URI;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PipelineClipPayload(
        String clipId,
        Double spikeSec,
        Double startSec,
        Double endSec,
        String title,
        String summary,
        Integer score,
        String s3Uri,
        String editS3Uri,
        String thumbnailS3Uri) {

    public PipelineClipPayload {
        require(clipId != null && !clipId.isBlank(), "clip_id must not be blank");
        requireFiniteNonNegative(spikeSec, "spike_sec");
        requireFiniteNonNegative(startSec, "start_sec");
        requireFiniteNonNegative(endSec, "end_sec");
        require(
                score == null || (score >= 0 && score <= 10),
                "score must be between 0 and 10");
        if (s3Uri != null) {
            requireS3Uri(s3Uri, "clip s3_uri");
        }
        if (editS3Uri != null) {
            requireS3Uri(editS3Uri, "clip edit_s3_uri");
        }
        if (thumbnailS3Uri != null) {
            requireS3Uri(thumbnailS3Uri, "clip thumbnail_s3_uri");
        }
    }

    private static void requireS3Uri(String value, String field) {
        URI uri = URI.create(value);
        require(
                "s3".equalsIgnoreCase(uri.getScheme()),
                field + " scheme must be s3");
        require(
                uri.getHost() != null && !uri.getHost().isBlank(),
                field + " bucket must not be blank");
        require(
                uri.getPath() != null && uri.getPath().length() > 1,
                field + " key must not be blank");
    }

    private static void requireFiniteNonNegative(Double value, String field) {
        require(
                value != null && Double.isFinite(value) && value >= 0,
                field + " must be a non-negative number");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
