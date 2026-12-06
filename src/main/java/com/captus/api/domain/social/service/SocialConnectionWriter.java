package com.captus.api.domain.social.service;

import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.notification.WebexYoutubeNotifier.AccountConnected;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import com.captus.api.domain.social.service.oauth.SocialAuthorization;
import com.captus.api.domain.social.service.oauth.SocialOauthException;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.domain.user.service.UserLockService;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SocialConnectionWriter {
    private final SocialConnectionRepository repository;
    private final UserLockService userLockService;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    @Transactional
    public Long save(Long userId, SocialProvider provider, SocialAuthorization authorization, Long connectionId) {
        // Serialize reconnect/upsert for a user; no database lock during provider HTTP requests.
        userLockService.lock(userId);
        SocialConnection connection;
        if (connectionId != null) {
            connection = repository.findLockedById(connectionId)
                    .filter(c -> c.getUserId().equals(userId) && c.getProvider() == provider)
                    .orElseThrow(() -> new SocialOauthException("social_connection_not_found"));
            if (!connection.getProviderAccountId().equals(authorization.accountId())) {
                throw new SocialOauthException("social_reconnect_account_mismatch");
            }
        } else {
            var existing = repository.findByUserIdAndProviderAndProviderAccountId(userId, provider, authorization.accountId());
            connection = existing.map(c -> repository.findLockedById(c.getId()).orElseThrow())
                    .orElseGet(() -> SocialConnection.builder().userId(userId).provider(provider)
                            .providerAccountId(authorization.accountId()).build());
        }
        connection.authorize(authorization, clock.instant());
        Long savedConnectionId = repository.saveAndFlush(connection).getId();
        if (provider == SocialProvider.YOUTUBE) {
            events.publishEvent(new AccountConnected(
                    userId, savedConnectionId, connection.getDisplayName(), connection.getProviderAccountId()));
        }
        return savedConnectionId;
    }
}
