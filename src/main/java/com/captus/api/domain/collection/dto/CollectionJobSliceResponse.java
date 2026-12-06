package com.captus.api.domain.collection.dto;

import java.util.List;

public record CollectionJobSliceResponse(
        List<CollectionJobSummaryResponse> items,
        String nextCursor,
        boolean hasNext) {}
