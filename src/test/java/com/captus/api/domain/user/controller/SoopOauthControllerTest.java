package com.captus.api.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.CaptusApiServerApplication;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.service.oauth.OauthProviderClientRegistry;
import com.captus.api.domain.user.service.oauth.SoopOauthClient;
import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

@SpringBootTest(classes = CaptusApiServerApplication.class, properties = {
        "app.oauth.success-redirect-uri=http://localhost:3000/oauth/success",
        "app.oauth.failure-redirect-uri=http://localhost:3000/oauth/failure"
})
@AutoConfigureMockMvc
class SoopOauthControllerTest {
    private static final String START = "/api/auth/oauth/soop";
    private static final String FAILURE = "http://localhost:3000/oauth/failure?code=invalid_oauth_state";
    @Autowired private MockMvc mockMvc;
    @Autowired private OauthAccountRepository accounts;
    @MockitoBean private SoopOauthClient client;
    @MockitoBean private OauthProviderClientRegistry registry;
    private OauthProfile profile;

    @BeforeEach
    void setUp() {
        String nickname = "soop-" + UUID.randomUUID();
        profile = new OauthProfile(OauthProvider.SOOP, nickname, nickname,
                "https://example.com/profile.jpg", "soop_station-" + nickname + "@oauth.captus.local");
        when(registry.get(OauthProvider.SOOP)).thenReturn(client);
        when(client.authorizationUri(anyString())).thenAnswer(invocation -> URI.create(
                "https://openapi.sooplive.com/auth/code?state=" + invocation.getArgument(0)));
        when(client.fetchProfile(eq("sample-code"), anyString())).thenReturn(profile);
    }

    @Test
    void logsInImmediatelyAfterCallbackAndReusesAccount() throws Exception {
        var session = new MockHttpSession();
        String state = start(session);
        assertThat(accounts.findByProviderAndProviderId(OauthProvider.SOOP, profile.providerId())).isEmpty();
        login(session, state);
        Long accountId = accounts.findByProviderAndProviderId(OauthProvider.SOOP, profile.providerId())
                .orElseThrow().getId();
        assertThat(session.getAttribute("SPRING_SECURITY_CONTEXT")).isNotNull();
        var currentUser = mockMvc.perform(get("/api/users/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("nickname").value(profile.nickname()))
                .andExpect(jsonPath("email").value(profile.email()))
                .andExpect(jsonPath("platform").value("SOOP"))
                .andExpect(jsonPath("createdAt").isNotEmpty())
                .andReturn();
        String createdAt = com.jayway.jsonpath.JsonPath.read(
                currentUser.getResponse().getContentAsString(), "$.createdAt");
        var secondSession = new MockHttpSession();
        login(secondSession, start(secondSession));
        mockMvc.perform(get("/api/users/me").session(secondSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("createdAt").value(createdAt));
        assertThat(accounts.findByProviderAndProviderId(OauthProvider.SOOP, profile.providerId())
                .orElseThrow().getId()).isEqualTo(accountId);
        mockMvc.perform(get(START + "/callback").session(session)
                        .param("code", "sample-code").param("state", state))
                .andExpect(redirectedUrl(FAILURE));
    }

    @Test
    void rejectsMissingWrongAndOtherSessionStateBeforeFetchingProfile() throws Exception {
        mockMvc.perform(get(START + "/callback").param("code", "sample-code"))
                .andExpect(redirectedUrl(FAILURE));
        var session = new MockHttpSession();
        String state = start(session);
        mockMvc.perform(get(START + "/callback").session(new MockHttpSession())
                        .param("code", "sample-code").param("state", state))
                .andExpect(redirectedUrl(FAILURE));
        mockMvc.perform(get(START + "/callback").session(session)
                        .param("code", "sample-code").param("state", "wrong"))
                .andExpect(redirectedUrl(FAILURE));
        start(session);
        mockMvc.perform(get(START + "/callback").session(session).param("code", "sample-code"))
                .andExpect(redirectedUrl(FAILURE));
        verify(client, never()).fetchProfile(anyString(), anyString());
        assertThat(accounts.findByProviderAndProviderId(OauthProvider.SOOP, profile.providerId())).isEmpty();
    }

    private String start(MockHttpSession session) throws Exception {
        String location = mockMvc.perform(get(START).session(session)).andExpect(status().isFound())
                .andReturn().getResponse().getRedirectedUrl();
        return UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("state");
    }

    private void login(MockHttpSession session, String state) throws Exception {
        mockMvc.perform(get(START + "/callback").session(session)
                        .param("code", "sample-code").param("state", state))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost:3000/oauth/success"));
    }
}
