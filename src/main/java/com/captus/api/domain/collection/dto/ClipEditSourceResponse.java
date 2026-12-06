package com.captus.api.domain.collection.dto;

import java.util.List;

public record ClipEditSourceResponse(
        String assetId, long sourceStartMs, long durationMs, List<Caption> captions) {
    public record Caption(String id, long startMs, long endMs, String text) {}
}
