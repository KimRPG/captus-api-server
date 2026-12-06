package com.captus.api.domain.collection.repository;

import java.time.Instant;
import java.util.UUID;

public record CollectionJobRequestPosition(UUID collectionJobId, Instant requestedAt) {}
