package com.captus.api.domain.collection.dto;

import java.util.UUID;

public record ClipJobHeartbeatRequest(String workerId, UUID attemptId) {}
