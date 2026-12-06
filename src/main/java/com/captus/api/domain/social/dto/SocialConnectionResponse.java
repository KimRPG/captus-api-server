package com.captus.api.domain.social.dto;

import com.captus.api.domain.social.type.SocialConnectionStatus;
import com.captus.api.domain.social.type.SocialProvider;
import java.time.Instant;

// Constructor projection: listing connections never loads or decrypts stored tokens.
public record SocialConnectionResponse(
        Long id, SocialProvider provider, String providerAccountId, String displayName,
        String profileImageUrl,        String grantedScopes, Instant accessTokenExpiresAt, Instant refreshTokenExpiresAt,
        Instant createdAt, Instant updatedAt, SocialConnectionStatus status, Instant lastVerifiedAt) {}
