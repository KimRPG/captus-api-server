package com.captus.api.domain.channelmonitor.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.OauthStateService;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.service.oauth.OauthProviderClient;
import com.captus.api.domain.user.service.oauth.OauthProviderClientRegistry;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"spring.rabbitmq.listener.simple.auto-startup=false"})
@AutoConfigureMockMvc
class ChannelMonitorControllerIntegrationTest {

    private static final String BASE = "/api/users/me/channel-monitors";
    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @Autowired private OauthAccountRepository accounts;
    @Autowired private OauthStateService states;
    @MockitoBean private OauthProviderClientRegistry clients;
    private final List<Long> userIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        users.deleteAllById(userIds);
    }

    @ParameterizedTest
    @EnumSource(value = OauthProvider.class, names = {"CHZZK", "SOOP"})
    void loginThenExplicitSubscriptionImmediatelyEnablesOwnChannel(OauthProvider provider) throws Exception {
        var owner = user();
        String channelId = account(owner, provider);
        var client = mock(OauthProviderClient.class);
        when(clients.get(provider)).thenReturn(client);
        when(client.fetchProfile(eq("code"), anyString())).thenReturn(new OauthProfile(provider, channelId, "Channel"));
        var session = new MockHttpSession();
        String state = states.issue(session, provider);
        mvc.perform(get("/api/auth/oauth/{provider}/callback", provider.name().toLowerCase(Locale.ROOT))
                        .session(session).param("code", "code").param("state", state)).andExpect(status().isFound());
        mvc.perform(get(BASE).session(session)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        String response = subscribe(session);
        Number id = JsonPath.read(response, "$.id");
        assertThat(JsonPath.<String>read(response, "$.platformChannelId")).isEqualTo(channelId);
        assertThat(JsonPath.<Number>read(response, "$.userId").longValue()).isEqualTo(owner.getId());
        mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$[0].id").value(id.intValue()))
                .andExpect(jsonPath("$[0].enabled").value(true))
                .andExpect(jsonPath("$[0].schedulerEnabled").value(false))
                .andExpect(jsonPath("$[0].ownershipId").doesNotExist())
                .andExpect(jsonPath("$[0].leaseToken").doesNotExist());
        mvc.perform(get(BASE + "/{id}/videos", id).session(session)).andExpect(status().isOk());
    }

    @Test
    void repeatedSubscriptionPreservesIdentityAndPauseResumePersist() throws Exception {
        var owner = user();
        account(owner, OauthProvider.CHZZK);
        var session = session(owner, OauthProvider.CHZZK);
        String first = subscribe(session);
        Number id = JsonPath.read(first, "$.id");
        String startedAt = JsonPath.read(first, "$.startedAt");
        for (boolean enabled : new boolean[] {false, true}) {
            mvc.perform(put(BASE + "/{id}", id).session(session).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":" + enabled + "}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("enabled").value(enabled));
            mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$[0].enabled").value(enabled));
        }
        mvc.perform(put(BASE + "/{id}", id).session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).andExpect(status().isOk());
        for (int attempt = 0; attempt < 2; attempt++) {
            String again = subscribe(session);
            assertThat(JsonPath.<Number>read(again, "$.id")).isEqualTo(id);
            String resumedAt = JsonPath.read(again, "$.startedAt");
            if (attempt == 0) {
                assertThat(Instant.parse(resumedAt)).isAfter(Instant.parse(startedAt));
                startedAt = resumedAt;
            } else {
                assertThat(resumedAt).isEqualTo(startedAt);
            }
        }
        mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void clientCannotSelectAnotherUserOrPlatformOrChangeOthersSubscription() throws Exception {
        var owner = user();
        String channelId = account(owner, OauthProvider.CHZZK);
        account(owner, OauthProvider.SOOP);
        var other = user();
        account(other, OauthProvider.SOOP);
        var session = session(owner, OauthProvider.CHZZK);
        String response = mvc.perform(post(BASE).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":" + other.getId() + ",\"platform\":\"SOOP\",\"channelId\":123}"))
                .andExpect(status().isOk()).andExpect(jsonPath("userId").value(owner.getId()))
                .andExpect(jsonPath("platform").value("CHZZK"))
                .andExpect(jsonPath("platformChannelId").value(channelId)).andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(response, "$.id");
        var otherSession = session(other, OauthProvider.SOOP);
        mvc.perform(get(BASE).session(otherSession)).andExpect(jsonPath("$").isEmpty());
        mvc.perform(get(BASE + "/{id}/videos", id).session(otherSession)).andExpect(status().isNotFound());
        mvc.perform(put(BASE + "/{id}", id).session(otherSession).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isNotFound());
        mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$[0].enabled").value(true));
    }

    @ParameterizedTest
    @EnumSource(value = OauthProvider.class, names = {"GOOGLE", "KAKAO"})
    @NullSource
    void onlyCurrentStreamingLoginCanUseSubscriptionApis(OauthProvider provider) throws Exception {
        var owner = user();
        account(owner, OauthProvider.CHZZK);
        Number id = JsonPath.read(subscribe(session(owner, OauthProvider.CHZZK)), "$.id");
        var session = session(owner, provider);
        mvc.perform(get(BASE).session(session)).andExpect(status().isForbidden());
        mvc.perform(post(BASE).session(session).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/{id}/videos", id).session(session)).andExpect(status().isForbidden());
        mvc.perform(put(BASE + "/{id}", id).session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/users/me").session(session)).andExpect(status().isOk());
    }

    @Test
    void authenticationCsrfAndUpdateBodyAreRequired() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(post(BASE).with(csrf())).andExpect(status().isUnauthorized());
        var owner = user();
        account(owner, OauthProvider.CHZZK);
        var session = session(owner, OauthProvider.CHZZK);
        mvc.perform(post(BASE).session(session)).andExpect(status().isForbidden())
                .andExpect(jsonPath("code").value("forbidden"));
        Number id = JsonPath.read(subscribe(session), "$.id");
        mvc.perform(put(BASE + "/{id}", id).session(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}")).andExpect(status().isForbidden());
        mvc.perform(put(BASE + "/{id}", id).session(session).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$[0].enabled").value(true));
    }

    @Test
    void missingOrAmbiguousAccountCannotSubscribeAndOldAdminRoutesAreAbsent() throws Exception {
        var owner = user();
        var session = session(owner, OauthProvider.CHZZK);
        mvc.perform(post(BASE).session(session).with(csrf())).andExpect(status().isNotFound());
        account(owner, OauthProvider.CHZZK);
        account(owner, OauthProvider.CHZZK);
        mvc.perform(post(BASE).session(session).with(csrf())).andExpect(status().isConflict());
        mvc.perform(get(BASE).session(session)).andExpect(jsonPath("$").isEmpty());
        mvc.perform(post("/api/admin/channel-monitors").session(session).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/users/me/channels").session(session)).andExpect(status().isNotFound());
    }

    private String subscribe(MockHttpSession session) throws Exception {
        return mvc.perform(post(BASE).session(session).with(csrf())).andExpect(status().isOk())
                .andExpect(jsonPath("enabled").value(true)).andReturn().getResponse().getContentAsString();
    }

    private User user() {
        User user = users.saveAndFlush(User.builder().email(UUID.randomUUID() + "@example.com")
                .nickname("Owner").role(UserRole.USER).build());
        userIds.add(user.getId());
        return user;
    }

    private String account(User user, OauthProvider provider) {
        String channelId = UUID.randomUUID().toString();
        accounts.saveAndFlush(OauthAccount.builder().user(user).provider(provider).providerId(channelId).build());
        return channelId;
    }

    private MockHttpSession session(User user, OauthProvider provider) {
        var session = new MockHttpSession();
        var auth = UsernamePasswordAuthenticationToken.authenticated(AuthenticatedUser.from(user, provider, null), null, List.of());
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, new SecurityContextImpl(auth));
        return session;
    }
}
