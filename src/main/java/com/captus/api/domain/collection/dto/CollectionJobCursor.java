package com.captus.api.domain.collection.dto;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

public record CollectionJobCursor(Instant requestedAt, UUID collectionJobId) {

    public static CollectionJobCursor decode(String value) {
        if (value == null) {
            return null;
        }
        try {
            String decoded =
                    new String(
                            Base64.getUrlDecoder().decode(value),
                            StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\|", -1);
            if (parts.length != 2) {
                throw new IllegalArgumentException("Invalid collection job cursor");
            }
            return new CollectionJobCursor(
                    Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid collection job cursor", exception);
        }
    }

    public String encode() {
        String value = requestedAt + "|" + collectionJobId;
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
