package com.captus.api.domain.social.service;

import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import com.captus.api.domain.social.service.oauth.SocialOauthClient;
import com.captus.api.domain.social.service.oauth.SocialOauthException;
import com.captus.api.domain.social.service.oauth.SocialToken;
import com.captus.api.domain.social.service.upload.SocialUploadException;
import com.captus.api.domain.social.type.SocialConnectionStatus;
import com.captus.api.domain.social.type.SocialProvider;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class SocialAccessTokenService {
    private static final Duration EXPIRY_MARGIN = Duration.ofMinutes(2);

    private final SocialConnectionRepository repository;
    private final SocialOauthClient client;
    private final TransactionTemplate transactions;
    private final Clock clock;

    // Returns a usable access token, refreshing it first when it is about to expire.
    // The provider call runs outside any transaction so no row lock is held during HTTP.
    public String accessToken(Long connectionId) {
        Snapshot snapshot = transactions.execute(status -> repository.findById(connectionId)
                .map(c -> new Snapshot(c.getProvider(), c.accessToken(), c.refreshToken(), c.getAccessTokenExpiresAt(), c.getStatus(), c.getLastVerifiedAt()))
                .orElse(null));
        if (snapshot == null) throw new SocialUploadException("social_connection_not_found", false);
        if (snapshot.status() == SocialConnectionStatus.REAUTH_REQUIRED) {
            throw new SocialUploadException("social_reauth_required", false);
        }
        Instant expiresAt = snapshot.expiresAt();
        if (expiresAt == null || expiresAt.isAfter(clock.instant().plus(EXPIRY_MARGIN))) {
            return snapshot.accessToken();
        }
        SocialToken token;
        try {
            token = client.refresh(snapshot.provider(), snapshot.accessToken(), snapshot.refreshToken());
        } catch (SocialOauthException exception) {
            boolean reauth = "social_reauth_required".equals(exception.getMessage());
            if (reauth) {
                boolean marked = Boolean.TRUE.equals(transactions.execute(status ->
                        repository.findLockedById(connectionId).map(connection -> {
                            if (!snapshot.matches(connection)) return false;
                            connection.requireReauthorization(clock.instant());
                            return true;
                        }).orElse(false)));
                // A concurrent reconnection wins over this old refresh result.
                if (!marked) throw new SocialUploadException("social_provider_error", true);
            }
            throw new SocialUploadException(exception.getMessage(), !reauth);
        }
        return transactions.execute(status -> {
            var connection = repository.findLockedById(connectionId)
                    .orElseThrow(() -> new SocialUploadException("social_connection_not_found", false));
            if (snapshot.matches(connection)) connection.refresh(token, clock.instant());
            if (connection.getStatus() == SocialConnectionStatus.REAUTH_REQUIRED) {
                throw new SocialUploadException("social_reauth_required", false);
            }
            return connection.accessToken();
        });
    }

    public void expire(Long connectionId) {
        transactions.executeWithoutResult(status ->
                repository.findById(connectionId).ifPresent(c -> c.expireAccessToken(clock.instant())));
    }

    private record Snapshot(SocialProvider provider, String accessToken, String refreshToken, Instant expiresAt,
            SocialConnectionStatus status, Instant verifiedAt) {
        boolean matches(SocialConnection connection) {
            return Objects.equals(accessToken, connection.accessToken())
                    && Objects.equals(refreshToken, connection.refreshToken())
                    && Objects.equals(verifiedAt, connection.getLastVerifiedAt());
        }
    }
}
