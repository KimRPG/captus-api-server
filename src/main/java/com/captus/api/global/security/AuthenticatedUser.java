package com.captus.api.global.security;

import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import java.io.Serializable;
import java.time.Instant;

public record AuthenticatedUser(
        Long id,
        String email,
        String nickname,
        UserRole role,
        String profileImageUrl,
        OauthProvider platform,
        Instant createdAt)
        implements Serializable {

    public static AuthenticatedUser from(User user) {
        return from(user, null, null);
    }

    public static AuthenticatedUser from(
            User user, OauthProvider platform, String profileImageUrl) {
        return new AuthenticatedUser(
                user.getId(),
                user.getEmail(),
                user.getNickname(),
                user.getRole(),
                profileImageUrl,
                platform,
                user.getCreatedAt());
    }
}
