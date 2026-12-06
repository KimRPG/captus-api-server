package com.captus.api.domain.social.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import com.captus.api.domain.social.service.oauth.*;
import com.captus.api.domain.social.type.*;
import java.time.*;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class SocialAccessTokenServiceTest {
    final Instant now = Instant.parse("2026-10-27T00:00:00Z");
    final SocialConnectionRepository repository = mock(SocialConnectionRepository.class);
    final SocialOauthClient client = mock(SocialOauthClient.class);
    final SocialAccessTokenService service = new SocialAccessTokenService(repository, client,
            new TransactionTemplate(mock(PlatformTransactionManager.class)), Clock.fixed(now, ZoneOffset.UTC));
    SocialConnection connection;

    @BeforeEach void setup() {
        connection = SocialConnection.builder().id(1L).provider(SocialProvider.YOUTUBE)
                .accessToken("old").refreshToken("refresh").accessTokenExpiresAt(now.minusSeconds(1)).build();
        when(repository.findById(1L)).thenReturn(Optional.of(connection));
        when(repository.findLockedById(1L)).thenReturn(Optional.of(connection));
    }

    @Test void rejectedRefreshPersistsStatusAndPreventsFurtherCalls() {
        when(client.refresh(SocialProvider.YOUTUBE, "old", "refresh"))
                .thenThrow(new SocialOauthException("social_reauth_required"));
        assertThatThrownBy(() -> service.accessToken(1L)).hasMessage("social_reauth_required");
        assertThat(connection.getStatus()).isEqualTo(SocialConnectionStatus.REAUTH_REQUIRED);
        assertThat(connection.getStatusChangedAt()).isEqualTo(now);
        assertThatThrownBy(() -> service.accessToken(1L)).hasMessage("social_reauth_required");
        verify(client, times(1)).refresh(any(), any(), any());
    }

    @Test void transientFailureDoesNotMarkConnectionInvalid() {
        when(client.refresh(any(), any(), any())).thenThrow(new SocialOauthException("social_provider_error"));
        assertThatThrownBy(() -> service.accessToken(1L)).hasMessage("social_provider_error");
        assertThat(connection.getStatus()).isEqualTo(SocialConnectionStatus.ACTIVE);
        assertThat(connection.getLastVerifiedAt()).isNull();
    }

    @Test void successfulRefreshRecordsVerification() {
        when(client.refresh(any(), any(), any())).thenReturn(new SocialToken("new", null, now.plusSeconds(3600), null));
        assertThat(service.accessToken(1L)).isEqualTo("new");
        assertThat(connection.refreshToken()).isEqualTo("refresh");
        assertThat(connection.getLastVerifiedAt()).isEqualTo(now);
    }

    @Test void oldRefreshFailureCannotUndoSuccessfulReconnection() {
        when(client.refresh(any(), any(), any())).thenAnswer(invocation -> {
            connection.authorize(new SocialAuthorization("channel", "Channel", null, "new", "new-refresh",
                    now.plusSeconds(3600), null, "upload"), now);
            throw new SocialOauthException("social_reauth_required");
        });
        assertThatThrownBy(() -> service.accessToken(1L)).hasMessage("social_provider_error");
        assertThat(connection.getStatus()).isEqualTo(SocialConnectionStatus.ACTIVE);
        assertThat(connection.accessToken()).isEqualTo("new");
    }
}
