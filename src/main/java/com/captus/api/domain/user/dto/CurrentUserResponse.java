package com.captus.api.domain.user.dto;

import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import java.time.Instant;

public record CurrentUserResponse(
        Long id,
        String email,
        String nickname,
        UserRole role,
        String profileImageUrl,
        OauthProvider platform,
        Instant createdAt) {

    public static CurrentUserResponse from(AuthenticatedUser user) {
        return new CurrentUserResponse(
                user.id(),
                user.email(),
                user.nickname(),
                user.role(),
                user.profileImageUrl(),
                user.platform(),
                user.createdAt());
    }
}
