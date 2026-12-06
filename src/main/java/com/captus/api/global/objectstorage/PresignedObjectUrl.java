package com.captus.api.global.objectstorage;

import java.time.Instant;

public record PresignedObjectUrl(String url, Instant expiresAt) {}
