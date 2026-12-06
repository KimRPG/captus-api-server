package com.captus.api.domain.channelmonitor.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.dto.ChannelVideosResponse;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.domain.user.type.OauthProvider;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class UserChannelVideoService {

    private static final Duration CACHE_TTL = Duration.ofMinutes(5);
    private final UserQueryService users;
    private final ChannelVideoClient client;
    private final Clock clock;
    private final Cache<ChannelKey, ChannelVideosResponse> cache;

    @Autowired
    public UserChannelVideoService(UserQueryService users, ChannelVideoClient client, Clock clock) {
        this(users, client, clock, Ticker.systemTicker());
    }

    UserChannelVideoService(UserQueryService users, ChannelVideoClient client, Clock clock, Ticker ticker) {
        this.users = users;
        this.client = client;
        this.clock = clock;
        this.cache = Caffeine.newBuilder().maximumSize(1000).expireAfterWrite(CACHE_TTL).ticker(ticker).build();
    }

    public ChannelVideosResponse get(Long userId, OauthProvider provider) {
        if (provider != OauthProvider.CHZZK && provider != OauthProvider.SOOP) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "streaming_login_required");
        }
        var accounts = users.findOauthAccounts(userId, provider);
        if (accounts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "channel_login_account_not_found");
        }
        if (accounts.size() != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "multiple_channel_login_accounts");
        }
        String channelId = accounts.getFirst().getProviderId();
        String identifier = provider == OauthProvider.CHZZK ? "[a-fA-F0-9]{32}" : "[a-zA-Z0-9_-]+";
        if (channelId == null || !channelId.matches(identifier)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "channel_provider_id_invalid");
        }
        return cache.get(new ChannelKey(StreamingPlatform.valueOf(provider.name()), channelId), this::load);
    }

    private ChannelVideosResponse load(ChannelKey key) {
        try {
            var page = client.fetchRecentBroadcasts(key.platform(), key.channelId());
            var fetchedAt = clock.instant();
            String channelUrl = key.platform() == StreamingPlatform.CHZZK
                    ? "https://chzzk.naver.com/" + key.channelId() + "/videos?videoType=&sortType=LATEST&page=1"
                    : "https://www.sooplive.com/station/" + key.channelId() + "/vod";
            return new ChannelVideosResponse(key.platform(), key.channelId(), channelUrl,
                    fetchedAt, fetchedAt.plus(CACHE_TTL), page.hasNext(), page.videos());
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "channel_videos_unavailable");
        }
    }

    private record ChannelKey(StreamingPlatform platform, String channelId) {}
}
