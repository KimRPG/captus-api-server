package com.captus.api.domain.social.service.oauth;

import java.time.Instant;

// Refresh result; refreshToken is null when the provider keeps the previous one.
public record SocialToken(
        String accessToken, String refreshToken, Instant accessTokenExpiresAt, Instant refreshTokenExpiresAt) {
    @Override
    public String toString() { return "SocialToken[redacted]"; }
}
