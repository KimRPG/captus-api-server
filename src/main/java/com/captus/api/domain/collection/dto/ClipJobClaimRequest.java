package com.captus.api.domain.collection.dto;

import java.util.UUID;

public record ClipJobClaimRequest(String workerId, UUID claimRequestId) {}
