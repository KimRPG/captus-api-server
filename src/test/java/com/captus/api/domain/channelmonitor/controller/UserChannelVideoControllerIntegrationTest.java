package com.captus.api.domain.channelmonitor.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.service.ChannelVideoClient;
import com.captus.api.domain.channelmonitor.service.ChannelVideoPage;
import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"spring.rabbitmq.listener.simple.auto-startup=false"})
@AutoConfigureMockMvc
class UserChannelVideoControllerIntegrationTest {

    private static final String URL = "/api/users/me/channel-videos";
    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @Autowired private OauthAccountRepository accounts;
    @MockitoBean private ChannelVideoClient client;
    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        users.deleteAllById(userIds);
    }

    @ParameterizedTest
    @EnumSource(value = OauthProvider.class, names = {"CHZZK", "SOOP"})
    void servesProviderIdChannelDespiteLegacyEmailAndCachesWithoutSubscription(OauthProvider provider) throws Exception {
        String channel = UUID.randomUUID().toString().replace("-", "");
        var owner = user("soop_예전방송국@oauth.captus.local");
        account(owner, provider, channel);
        OauthProvider otherProvider = provider == OauthProvider.CHZZK ? OauthProvider.SOOP : OauthProvider.CHZZK;
        account(owner, otherProvider, UUID.randomUUID().toString().replace("-", ""));
        var other = user("other@example.com");
        String otherChannel = UUID.randomUUID().toString().replace("-", "");
        account(other, provider, otherChannel);
        var platform = StreamingPlatform.valueOf(provider.name());
        var video = new ChannelVideoPage.Video("123", "Replay", "https://example.com/video/123",
                Instant.parse("2026-11-07T00:00:00Z"), true, "https://example.com/thumb.jpg", 60L, 1L, "Owner", true);
        when(client.fetchRecentBroadcasts(platform, channel)).thenReturn(new ChannelVideoPage(List.of(video), false, null));
        var session = session(owner, provider);
        for (int i = 0; i < 2; i++) {
            mvc.perform(get(URL).session(session).param("userId", other.getId().toString()).param("channelId", otherChannel))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("channelId").value(channel))
                    .andExpect(jsonPath("platform").value(provider.name()))
                    .andExpect(jsonPath("videos[0].id").value("123"))
                    .andExpect(jsonPath("videos[0].title").value("Replay"))
                    .andExpect(jsonPath("videos[0].url").value("https://example.com/video/123"))
                    .andExpect(jsonPath("videos[0].thumbnailUrl").value("https://example.com/thumb.jpg"))
                    .andExpect(jsonPath("videos[0].publishedAt").value("2026-11-07T00:00:00Z"))
                    .andExpect(jsonPath("videos[0].ready").value(true))
                    .andExpect(jsonPath("videos[0].durationSeconds").value(60))
                    .andExpect(jsonPath("videos[0].viewCount").value(1))
                    .andExpect(jsonPath("videos[0].channelName").value("Owner"))
                    .andExpect(jsonPath("videos[0].adult").value(true)).andExpect(jsonPath("expiresAt").isNotEmpty());
        }
        verify(client).fetchRecentBroadcasts(platform, channel);
        verifyNoMoreInteractions(client);
    }

    @ParameterizedTest
    @EnumSource(value = OauthProvider.class, names = {"GOOGLE", "KAKAO"})
    @NullSource
    void rejectsOtherLoginPlatforms(OauthProvider provider) throws Exception {
        var owner = user("soop_owner@oauth.captus.local");
        mvc.perform(get(URL).session(session(owner, provider))).andExpect(status().isForbidden());
        verifyNoInteractions(client);
    }

    @Test
    void rejectsAnonymousAndEmailOnlyIdentity() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        var owner = user("chzzk_5d00530779170cec218427b9850cdf9f@oauth.captus.local");
        mvc.perform(get(URL).session(session(owner, OauthProvider.CHZZK))).andExpect(status().isNotFound());
        verifyNoInteractions(client);
    }

    @Test
    void rejectsMultipleSoopIdentitiesInsteadOfChoosingNicknameOrNewId() throws Exception {
        var owner = user("soop_방송국@oauth.captus.local");
        account(owner, OauthProvider.SOOP, "old_" + UUID.randomUUID());
        account(owner, OauthProvider.SOOP, "new_" + UUID.randomUUID());
        mvc.perform(get(URL).session(session(owner, OauthProvider.SOOP))).andExpect(status().isConflict());
        verifyNoInteractions(client);
    }

    @Test
    void matchingEmailCannotBorrowAnotherUsersOauthAccount() throws Exception {
        String channel = UUID.randomUUID().toString().replace("-", "");
        var owner = user("soop_" + channel + "@oauth.captus.local");
        var other = user("another@example.com");
        account(other, OauthProvider.SOOP, channel);
        mvc.perform(get(URL).session(session(owner, OauthProvider.SOOP))).andExpect(status().isNotFound());
        verifyNoInteractions(client);
    }

    @Test
    void temporaryOtherChannelEndpointIsRemoved() throws Exception {
        var owner = user("soop_owner@oauth.captus.local");
        mvc.perform(get("/api/dev/soop/channel-videos").param("channelId", "moonwol0614")
                .session(session(owner, OauthProvider.SOOP))).andExpect(status().isNotFound());
        verifyNoInteractions(client);
    }

    private User user(String email) {
        var user = users.saveAndFlush(User.builder().email(email).nickname("Owner").role(UserRole.USER).build());
        userIds.add(user.getId());
        return user;
    }

    private void account(User user, OauthProvider provider, String channelId) {
        accounts.saveAndFlush(OauthAccount.builder().user(user).provider(provider).providerId(channelId).build());
    }

    private MockHttpSession session(User user, OauthProvider provider) {
        var session = new MockHttpSession();
        var auth = UsernamePasswordAuthenticationToken.authenticated(
                AuthenticatedUser.from(user, provider, null), null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(auth));
        return session;
    }
}
