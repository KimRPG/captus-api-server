package com.captus.api.domain.user.service.oauth;

import com.captus.api.domain.user.type.OauthProvider;
import java.util.Objects;

public record OauthProfile(
        OauthProvider provider,
        String providerId,
        String nickname,
        String profileImageUrl,
        String email) {

    public OauthProfile(OauthProvider provider, String providerId, String nickname) {
        this(provider, providerId, nickname, null, null);
    }

    public OauthProfile(
            OauthProvider provider, String providerId, String nickname, String profileImageUrl) {
        this(provider, providerId, nickname, profileImageUrl, null);
    }

    public OauthProfile {
        Objects.requireNonNull(provider);
        if (providerId == null || providerId.isBlank()) {
            throw new OauthProviderException("OAuth 사용자 식별자가 없습니다.");
        }
        if (nickname == null || nickname.isBlank()) {
            throw new OauthProviderException("OAuth 사용자 닉네임이 없습니다.");
        }
    }
}
