package com.captus.api.domain.collection.dto;

import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import java.time.Instant;
import java.util.UUID;

public record ClipJobExecutionResponse(
        UUID attemptId, CollectionJobExecutionStatus status,
        Instant leaseExpiresAt, Instant finishedAt) {}
