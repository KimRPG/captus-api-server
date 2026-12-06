package com.captus.api.domain.collection.dto;

import java.time.Instant;
import java.util.UUID;

public record ClipJobLeaseResponse(UUID attemptId, Instant leaseExpiresAt) {}
