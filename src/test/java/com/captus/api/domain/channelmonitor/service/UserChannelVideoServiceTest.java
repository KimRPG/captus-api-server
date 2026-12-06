package com.captus.api.domain.channelmonitor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.domain.user.type.OauthProvider;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class UserChannelVideoServiceTest {

    private static final String CHANNEL = "5d00530779170cec218427b9850cdf9f";
    private final UserQueryService users = mock(UserQueryService.class);
    private final ChannelVideoClient client = mock(ChannelVideoClient.class);
    private final AtomicLong time = new AtomicLong();
    private final UserChannelVideoService service = new UserChannelVideoService(users, client,
            Clock.fixed(Instant.parse("2026-11-07T00:00:00Z"), ZoneOffset.UTC), time::get);

    @Test
    void rejectsUnsupportedPlatformsBeforeAnyLookup() {
        for (OauthProvider provider : new OauthProvider[] {OauthProvider.GOOGLE, OauthProvider.KAKAO, null}) {
            assertThatThrownBy(() -> service.get(1L, provider)).hasMessageContaining("streaming_login_required");
        }
        verifyNoInteractions(users, client);
    }

    @Test
    void rejectsMissingAmbiguousAndInvalidProviderIdsWithoutFetching() {
        when(users.findOauthAccounts(1L, OauthProvider.SOOP)).thenReturn(List.of());
        assertThatThrownBy(() -> service.get(1L, OauthProvider.SOOP))
                .hasMessageContaining("channel_login_account_not_found");
        when(users.findOauthAccounts(1L, OauthProvider.SOOP)).thenReturn(List.of(
                account(OauthProvider.SOOP, "old_nickname"), account(OauthProvider.SOOP, "actual_id")));
        assertThatThrownBy(() -> service.get(1L, OauthProvider.SOOP))
                .hasMessageContaining("multiple_channel_login_accounts");
        for (String invalid : List.of("숲닉네임", "../another", "owner?user=other", "")) {
            user(1L, OauthProvider.SOOP, invalid);
            assertThatThrownBy(() -> service.get(1L, OauthProvider.SOOP))
                    .hasMessageContaining("channel_provider_id_invalid");
        }
        user(1L, OauthProvider.CHZZK, "not-a-channel-id");
        assertThatThrownBy(() -> service.get(1L, OauthProvider.CHZZK))
                .hasMessageContaining("channel_provider_id_invalid");
        verifyNoInteractions(client);
    }

    @Test
    void changedProviderIdDoesNotReturnPreviouslyCachedChannel() {
        user(1L, OauthProvider.SOOP, "old_owner");
        when(client.fetchRecentBroadcasts(StreamingPlatform.SOOP, "old_owner")).thenReturn(empty());
        assertThat(service.get(1L, OauthProvider.SOOP).channelId()).isEqualTo("old_owner");
        user(1L, OauthProvider.SOOP, "new_owner");
        when(client.fetchRecentBroadcasts(StreamingPlatform.SOOP, "new_owner")).thenReturn(empty());
        assertThat(service.get(1L, OauthProvider.SOOP).channelId()).isEqualTo("new_owner");
        verify(client).fetchRecentBroadcasts(StreamingPlatform.SOOP, "new_owner");
    }

    @Test
    void cachesEmptyResultsExpiresAfterFiveMinutesAndRechecksDatabaseIdentity() {
        user(1L, OauthProvider.SOOP, "hunsung99");
        when(client.fetchRecentBroadcasts(StreamingPlatform.SOOP, "hunsung99")).thenReturn(empty());
        var first = service.get(1L, OauthProvider.SOOP);
        assertThat(first.channelUrl()).isEqualTo("https://www.sooplive.com/station/hunsung99/vod");
        assertThat(first.expiresAt()).isEqualTo(first.fetchedAt().plusSeconds(300));
        assertThat(service.get(1L, OauthProvider.SOOP)).isSameAs(first);
        time.set(Duration.ofMinutes(5).toNanos());
        assertThat(service.get(1L, OauthProvider.SOOP)).isNotSameAs(first);
        verify(client, times(2)).fetchRecentBroadcasts(StreamingPlatform.SOOP, "hunsung99");
        when(users.findOauthAccounts(1L, OauthProvider.SOOP)).thenReturn(List.of());
        assertThatThrownBy(() -> service.get(1L, OauthProvider.SOOP)).hasMessageContaining("channel_login_account_not_found");
    }

    @Test
    void separatesChannelsAndDoesNotCacheUpstreamFailureAsEmptySuccess() {
        user(1L, OauthProvider.CHZZK, CHANNEL);
        user(2L, OauthProvider.SOOP, "hunsung99");
        when(client.fetchRecentBroadcasts(StreamingPlatform.CHZZK, CHANNEL))
                .thenThrow(new IllegalStateException("upstream body")).thenReturn(empty());
        when(client.fetchRecentBroadcasts(StreamingPlatform.SOOP, "hunsung99")).thenReturn(empty());
        assertThatThrownBy(() -> service.get(1L, OauthProvider.CHZZK))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getReason()).isEqualTo("channel_videos_unavailable");
                    assertThat(e.getCause()).isNull();
                });
        assertThat(service.get(1L, OauthProvider.CHZZK).channelId()).isEqualTo(CHANNEL);
        assertThat(service.get(2L, OauthProvider.SOOP).channelId()).isEqualTo("hunsung99");
        verify(client, times(2)).fetchRecentBroadcasts(StreamingPlatform.CHZZK, CHANNEL);
        verify(client).fetchRecentBroadcasts(StreamingPlatform.SOOP, "hunsung99");
    }

    @Test
    void simultaneousRequestsShareOneUpstreamFetch() throws Exception {
        user(1L, OauthProvider.CHZZK, CHANNEL);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(client.fetchRecentBroadcasts(StreamingPlatform.CHZZK, CHANNEL)).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return empty();
        });
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.get(1L, OauthProvider.CHZZK));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> service.get(1L, OauthProvider.CHZZK));
            release.countDown();
            assertThat(second.get(5, TimeUnit.SECONDS)).isSameAs(first.get(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
        verify(client).fetchRecentBroadcasts(StreamingPlatform.CHZZK, CHANNEL);
    }

    private void user(Long id, OauthProvider provider, String channelId) {
        when(users.findOauthAccounts(id, provider)).thenReturn(List.of(account(provider, channelId)));
    }

    private OauthAccount account(OauthProvider provider, String channelId) {
        return OauthAccount.builder().provider(provider).providerId(channelId).build();
    }

    private ChannelVideoPage empty() {
        return new ChannelVideoPage(List.of(), false, null);
    }
}
