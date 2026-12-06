package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.entity.CollectionJob;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CollectionJobSlice(
        List<CollectionJob> jobs,
        Instant nextRequestedAt,
        UUID nextCollectionJobId,
        boolean hasNext) {}
