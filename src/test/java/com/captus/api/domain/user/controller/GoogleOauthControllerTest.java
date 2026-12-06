package com.captus.api.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.CaptusApiServerApplication;
import com.captus.api.domain.user.config.GoogleOauthProperties;
import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.oauth.GoogleOauthProviderClient;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.service.oauth.OauthProviderClientRegistry;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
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
    "app.oauth.failure-redirect-uri=http://localhost:3000/oauth/failure",
    "app.oauth.google.client-id=google-client",
    "app.oauth.google.client-secret=google-secret",
    "app.oauth.google.callback-uri=http://localhost:8080/api/auth/oauth/google/callback",
    "spring.rabbitmq.listener.simple.auto-startup=false"
})
@AutoConfigureMockMvc
class GoogleOauthControllerTest {

    private static final String START = "/api/auth/oauth/google";
    private static final String FAILURE = "http://localhost:3000/oauth/failure?code=";
    @Autowired private MockMvc mockMvc;
    @Autowired private OauthAccountRepository accounts;
    @Autowired private UserRepository users;
    @Autowired private GoogleOauthProperties properties;
    @Autowired private GoogleOauthProviderClient configuredClient;
    @MockitoBean private OauthProviderClientRegistry registry;
    private GoogleOauthProviderClient client;
    private OauthProfile profile;

    @BeforeEach
    void setUp() {
        String subject = UUID.randomUUID().toString();
        profile = new OauthProfile(OauthProvider.GOOGLE, subject, "구글 사용자",
                "https://example.com/profile.jpg", subject + "@example.com");
        client = mock(GoogleOauthProviderClient.class);
        when(registry.get(OauthProvider.GOOGLE)).thenReturn(client);
        when(client.authorizationUri(anyString())).thenAnswer(invocation ->
                configuredClient.authorizationUri(invocation.getArgument(0)));
        when(client.fetchProfile(eq("sample-code"), anyString())).thenReturn(profile);
    }

    @Test
    void signsUpAndReusesGoogleAccountWithOriginalCreationTime() throws Exception {
        assertThat(properties.clientId()).isEqualTo("google-client");
        assertThat(properties.clientSecret()).isEqualTo("google-secret");
        assertThat(properties.callbackUri())
                .isEqualTo(URI.create("http://localhost:8080/api/auth/oauth/google/callback"));
        var session = new MockHttpSession();
        String state = start(session);
        callback(session, state, "http://localhost:3000/oauth/success");

        var account = accounts.findByProviderAndProviderId(OauthProvider.GOOGLE, profile.providerId())
                .orElseThrow();
        String createdAt = account.getUser().getCreatedAt().toString();
        mockMvc.perform(get("/api/users/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("id").value(account.getUser().getId()))
                .andExpect(jsonPath("nickname").value(profile.nickname()))
                .andExpect(jsonPath("email").value(profile.email()))
                .andExpect(jsonPath("profileImageUrl").value(profile.profileImageUrl()))
                .andExpect(jsonPath("platform").value("GOOGLE"))
                .andExpect(jsonPath("createdAt").value(createdAt));

        var secondSession = new MockHttpSession();
        callback(secondSession, start(secondSession), "http://localhost:3000/oauth/success");
        assertThat(accounts.findByProviderAndProviderId(OauthProvider.GOOGLE, profile.providerId())
                .orElseThrow().getId()).isEqualTo(account.getId());
        mockMvc.perform(get("/api/users/me").session(secondSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("id").value(account.getUser().getId()))
                .andExpect(jsonPath("createdAt").value(createdAt));
        callback(session, state, FAILURE + "invalid_oauth_state");
    }

    @Test
    void rejectsMissingWrongAndOtherSessionStateBeforeTokenExchange() throws Exception {
        var session = new MockHttpSession();
        String state = start(session);
        callback(new MockHttpSession(), state, FAILURE + "invalid_oauth_state");
        callback(session, "wrong", FAILURE + "invalid_oauth_state");
        mockMvc.perform(get(START + "/callback").param("code", "sample-code"))
                .andExpect(redirectedUrl(FAILURE + "invalid_oauth_state"));
        verify(client, never()).fetchProfile(anyString(), anyString());
        assertThat(accounts.findByProviderAndProviderId(OauthProvider.GOOGLE, profile.providerId()))
                .isEmpty();
    }

    @Test
    void redirectsDeniedConsentWithoutCreatingAccount() throws Exception {
        var session = new MockHttpSession();
        String state = start(session);
        mockMvc.perform(get(START + "/callback").session(session)
                        .param("error", "access_denied").param("state", state))
                .andExpect(redirectedUrl(FAILURE + "oauth_denied"));
        verify(client, never()).fetchProfile(anyString(), anyString());
        assertThat(session.getAttribute("SPRING_SECURITY_CONTEXT")).isNull();
    }

    @Test
    void createsSeparateGoogleUserWhenKakaoUserHasSameEmail() throws Exception {
        User existingUser = users.saveAndFlush(User.builder().email(profile.email())
                .nickname("기존 카카오 사용자").role(UserRole.USER).build());
        String kakaoId = UUID.randomUUID().toString();
        accounts.saveAndFlush(OauthAccount.builder().user(existingUser)
                .provider(OauthProvider.KAKAO).providerId(kakaoId).build());

        var session = new MockHttpSession();
        callback(session, start(session), "http://localhost:3000/oauth/success");
        var googleAccount = accounts.findByProviderAndProviderId(
                OauthProvider.GOOGLE, profile.providerId()).orElseThrow();
        Long googleUserId = googleAccount.getUser().getId();
        assertThat(googleUserId).isNotEqualTo(existingUser.getId());
        assertThat(googleAccount.getUser().getEmail()).isEqualTo(existingUser.getEmail());
        assertThat(accounts.findByProviderAndProviderId(OauthProvider.KAKAO, kakaoId)
                .orElseThrow().getUser().getId()).isEqualTo(existingUser.getId());
        mockMvc.perform(get("/api/users/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("id").value(googleUserId))
                .andExpect(jsonPath("platform").value("GOOGLE"));

        var secondSession = new MockHttpSession();
        callback(secondSession, start(secondSession), "http://localhost:3000/oauth/success");
        mockMvc.perform(get("/api/users/me").session(secondSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("id").value(googleUserId));
    }

    private String start(MockHttpSession session) throws Exception {
        String location = mockMvc.perform(get(START).session(session))
                .andExpect(status().isFound()).andReturn().getResponse().getRedirectedUrl();
        assertThat(location).startsWith("https://accounts.google.com/o/oauth2/v2/auth?");
        return UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("state");
    }

    private void callback(MockHttpSession session, String state, String expectedRedirect) throws Exception {
        mockMvc.perform(get(START + "/callback").session(session)
                        .param("code", "sample-code").param("state", state))
                .andExpect(status().isFound()).andExpect(redirectedUrl(expectedRedirect));
    }
}
