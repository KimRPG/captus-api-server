package com.captus.api.domain.social.service.oauth;

import java.time.Instant;

public record SocialAuthorization(
        String accountId, String displayName, String profileImageUrl, String accessToken, String refreshToken,
        Instant accessTokenExpiresAt, Instant refreshTokenExpiresAt, String grantedScopes) {
    @Override
    public String toString() { return "SocialAuthorization[redacted]"; }
}
