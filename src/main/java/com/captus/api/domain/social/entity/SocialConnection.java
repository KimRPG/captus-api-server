package com.captus.api.domain.social.entity;

import com.captus.api.domain.social.security.SocialTokenConverter;
import com.captus.api.domain.social.service.oauth.SocialAuthorization;
import com.captus.api.domain.social.service.oauth.SocialToken;
import com.captus.api.domain.social.type.SocialConnectionStatus;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Table(name = "social_connections", uniqueConstraints = @UniqueConstraint(
        name = "uk_social_connections_user_provider_account",
        columnNames = {"user_id", "provider", "provider_account_id"}))
public class SocialConnection extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SocialProvider provider;

    @Column(name = "provider_account_id", nullable = false)
    private String providerAccountId;

    @Column(name = "display_name")
    private String displayName;

    @Column(name = "profile_image_url", length = 2048)
    private String profileImageUrl;

    @Getter(AccessLevel.NONE)
    @Convert(converter = SocialTokenConverter.class)
    @Column(name = "access_token", nullable = false, columnDefinition = "text")
    private String accessToken;

    @Getter(AccessLevel.NONE)
    @Convert(converter = SocialTokenConverter.class)
    @Column(name = "refresh_token", columnDefinition = "text")
    private String refreshToken;

    @Column(name = "access_token_expires_at")
    private Instant accessTokenExpiresAt;

    @Column(name = "refresh_token_expires_at")
    private Instant refreshTokenExpiresAt;

    @Builder.Default
    @Column(name = "granted_scopes", nullable = false, columnDefinition = "text")
    private String grantedScopes = "";

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SocialConnectionStatus status = SocialConnectionStatus.ACTIVE;

    @Builder.Default
    @Column(name = "status_changed_at", nullable = false)
    private Instant statusChangedAt = Instant.now();

    @Column(name = "last_verified_at")
    private Instant lastVerifiedAt;

    public void requireReauthorization(Instant now) {
        if (status != SocialConnectionStatus.REAUTH_REQUIRED) statusChangedAt = now;
        status = SocialConnectionStatus.REAUTH_REQUIRED;
    }

    private void verified(Instant now) {
        if (status != SocialConnectionStatus.ACTIVE) statusChangedAt = now;
        status = SocialConnectionStatus.ACTIVE;
        lastVerifiedAt = now;
    }

    // Tokens stay out of getters so they never leak through serialization by accident.
    public String accessToken() { return accessToken; }

    public String refreshToken() { return refreshToken; }

    public void refresh(SocialToken token, Instant now) {
        verified(now);
        accessToken = token.accessToken();
        accessTokenExpiresAt = token.accessTokenExpiresAt();
        if (token.refreshToken() != null) {
            refreshToken = token.refreshToken();
            refreshTokenExpiresAt = token.refreshTokenExpiresAt();
        }
    }

    // Forces a refresh on next use after the provider rejected an unexpired token.
    public void expireAccessToken(Instant now) { accessTokenExpiresAt = now; }

    public void authorize(SocialAuthorization authorization, Instant now) {
        verified(now);
        displayName = authorization.displayName();
        profileImageUrl = authorization.profileImageUrl();
        accessToken = authorization.accessToken();
        accessTokenExpiresAt = authorization.accessTokenExpiresAt();
        grantedScopes = authorization.grantedScopes();
        // Google may omit refresh_token when the user has previously consented.
        if (authorization.refreshToken() != null) {
            refreshToken = authorization.refreshToken();
            refreshTokenExpiresAt = authorization.refreshTokenExpiresAt();
        }
    }
}
