package com.captus.api.domain.social;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import com.captus.api.domain.social.security.SocialTokenConverter;
import com.captus.api.domain.social.service.oauth.SocialAuthorization;
import com.captus.api.domain.social.service.oauth.SocialOauthClient;
import com.captus.api.domain.social.service.oauth.SocialOauthStateService;
import com.captus.api.domain.social.type.SocialConnectionStatus;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
    "app.social.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "spring.rabbitmq.listener.simple.auto-startup=false"
})
@AutoConfigureMockMvc
@Transactional
class SocialConnectionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired SocialConnectionRepository connections;
    @Autowired EntityManager em;
    @Autowired SocialOauthStateService states;
    @Autowired SocialTokenConverter tokenConverter;
    @MockitoBean SocialOauthClient oauthClient;

    @Test
    void listsOnlyOwnedConnectionsWithoutTokensAndEncryptsDatabaseValues() throws Exception {
        User owner = user();
        User other = user();
        SocialConnection connection = save(owner, "channel-a");
        save(other, "channel-b");
        Object[] raw = (Object[]) em.createNativeQuery(
                "select access_token, refresh_token from social_connections where id = :id")
                .setParameter("id", connection.getId()).getSingleResult();
        assertThat((String) raw[0]).startsWith("v1:").doesNotContain("access-secret");
        assertThat((String) raw[1]).startsWith("v1:").doesNotContain("refresh-secret");
        em.clear();
        // Forces Hibernate to read/decrypt the persisted token as well.
        assertThat(connections.findById(connection.getId())).isPresent();
        em.createNativeQuery("update social_connections set access_token = 'unreadable' where id = :id")
                .setParameter("id", connection.getId()).executeUpdate();
        em.clear();
        // Metadata routes must work without selecting/decrypting credential columns.
        mvc.perform(get("/api/social/connections").with(as(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].providerAccountId").value("channel-a"))
                .andExpect(jsonPath("$[0].provider").value("YOUTUBE"))
                .andExpect(jsonPath("$[0].accessToken").doesNotExist())
                .andExpect(jsonPath("$[0].refreshToken").doesNotExist());
        mvc.perform(get("/api/social/connections/{id}", connection.getId()).with(as(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("Channel"));
    }

    @Test
    void enforcesAuthenticationCsrfAndOwnership() throws Exception {
        User owner = user();
        User other = user();
        Long id = save(owner, "private-channel").getId();
        mvc.perform(get("/api/social/connections")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/social/connections/{id}", id).with(csrf()))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/social/connections/{id}", id).with(as(owner)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/social/connections/{id}", id).with(as(other)))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/social/connections/{id}", id).with(as(other)).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(connections.existsById(id)).isTrue();
        mvc.perform(delete("/api/social/connections/{id}", id).with(as(owner)).with(csrf()))
                .andExpect(status().isNoContent());
        em.clear();
        assertThat(connections.existsById(id)).isFalse();
        mvc.perform(delete("/api/social/connections/{id}", id).with(as(owner)).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsDuplicateAccountForSameUser() {
        User owner = user();
        save(owner, "duplicate");
        assertThatThrownBy(() -> save(owner, "duplicate"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void supportsMultipleAccountsAndCascadesUserDeletion() {
        User owner = user();
        User other = user();
        save(owner, "account-a");
        save(owner, "account-b");
        save(other, "account-a");
        users.delete(owner);
        users.flush();
        em.clear();
        assertThat(connections.findSummariesByUserId(owner.getId())).isEmpty();
        assertThat(connections.findSummariesByUserId(other.getId())).hasSize(1);
    }

    @Test
    void rejectsUnknownProviderAtDatabaseBoundary() {
        User owner = user();
        assertThatThrownBy(() -> em.createNativeQuery("""
                insert into social_connections (user_id, provider, provider_account_id, access_token)
                values (:userId, 'UNKNOWN', 'account', 'invalid')
                """).setParameter("userId", owner.getId()).executeUpdate())
                .isInstanceOf(RuntimeException.class).hasMessageContaining("ck_social_connections_provider");
    }


    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    void connectsAndReconnectsAllProvidersWithoutLeakingTokens(SocialProvider provider) throws Exception {
        User owner = user();
        var session = new MockHttpSession();
        var pending = states.issue(session, owner.getId(), provider);
        when(oauthClient.exchange(eq(provider), eq("good-code"), anyString()))
                .thenReturn(new SocialAuthorization("verified-account", "Creator", "https://cdn.example/creator.jpg", "access-secret",
                        "refresh-secret", Instant.now().plusSeconds(3600), null, "verified-scope"));
        String callback = "/api/social/oauth/" + provider.name().toLowerCase() + "/callback";
        mvc.perform(get(callback).session(session).with(as(owner)).param("code", "good-code").param("state", pending.state()))
                .andExpect(status().isFound()).andExpect(header().string("Location", org.hamcrest.Matchers.containsString("connectionId=")))
                .andExpect(header().string("Location", org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret"))));
        var first = connections.findSummariesByUserId(owner.getId()).getFirst();
        assertThat(first.providerAccountId()).isEqualTo("verified-account");
        assertThat(first.profileImageUrl()).isEqualTo("https://cdn.example/creator.jpg");
        // The callback cannot be replayed.
        mvc.perform(get(callback).session(session).with(as(owner)).param("code", "good-code").param("state", pending.state()))
                .andExpect(status().isFound()).andExpect(header().string("Location", org.hamcrest.Matchers.containsString("invalid_oauth_state")));
        verify(oauthClient, times(1)).exchange(eq(provider), eq("good-code"), anyString());
        var next = states.issue(session, owner.getId(), provider);
        when(oauthClient.exchange(eq(provider), eq("new-code"), anyString()))
                .thenReturn(new SocialAuthorization("verified-account", "Renamed", "https://cdn.example/renamed.jpg", "new-access",
                        null, Instant.now().plusSeconds(3600), null, "verified-scope"));
        mvc.perform(get(callback).session(session).with(as(owner)).param("code", "new-code").param("state", next.state()))
                .andExpect(status().isFound());
        em.clear();
        assertThat(connections.findSummariesByUserId(owner.getId())).hasSize(1);
        assertThat(connections.findSummariesByUserId(owner.getId()).getFirst().id()).isEqualTo(first.id());
        assertThat(connections.findSummariesByUserId(owner.getId()).getFirst().profileImageUrl())
                .isEqualTo("https://cdn.example/renamed.jpg");
        String storedRefresh = (String) em.createNativeQuery("select refresh_token from social_connections where id = :id")
                .setParameter("id", first.id()).getSingleResult();
        assertThat(tokenConverter.convertToEntityAttribute(storedRefresh)).isEqualTo("refresh-secret");
    }

    @Test
    void oauthStartRequiresAuthenticationCsrfAndConfiguration() throws Exception {
        User owner = user();
        mvc.perform(post("/api/social/oauth/youtube").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/social/oauth/youtube").with(as(owner))).andExpect(status().isForbidden());
        mvc.perform(post("/api/social/oauth/youtube").with(as(owner)).with(csrf())).andExpect(status().isServiceUnavailable());
        when(oauthClient.configured(SocialProvider.YOUTUBE)).thenReturn(true);
        when(oauthClient.authorizationUri(eq(SocialProvider.YOUTUBE), any()))
                .thenReturn(java.net.URI.create("https://accounts.google.com/authorize?state=test"));
        mvc.perform(post("/api/social/oauth/youtube").with(as(owner)).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.authorizationUrl").isNotEmpty())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void denialAndWrongUserConsumeStateWithoutCallingProvider() throws Exception {
        User owner = user();
        User other = user();
        var session = new MockHttpSession();
        var pending = states.issue(session, owner.getId(), SocialProvider.X);
        mvc.perform(get("/api/social/oauth/x/callback").session(session).with(as(other))
                        .param("state", pending.state()).param("code", "code"))
                .andExpect(status().isFound()).andExpect(header().string("Location", org.hamcrest.Matchers.containsString("invalid_oauth_state")));
        pending = states.issue(session, owner.getId(), SocialProvider.X);
        mvc.perform(get("/api/social/oauth/x/callback").session(session).with(as(owner))
                        .param("state", pending.state()).param("error", "provider-secret-error"))
                .andExpect(status().isFound()).andExpect(header().string("Location", org.hamcrest.Matchers.containsString("oauth_denied")));
        verifyNoInteractions(oauthClient);
        assertThat(connections.findSummariesByUserId(owner.getId())).isEmpty();
    }

    @Test
    void reconnectRejectsAnotherAccountAndOnlyRestoresTheExpectedConnection() throws Exception {
        var owner = user();
        var connection = save(owner, "original-channel");
        connection.requireReauthorization(Instant.now());
        connections.flush();
        var session = new MockHttpSession();
        var pending = states.issue(session, owner.getId(), SocialProvider.YOUTUBE, connection.getId());
        when(oauthClient.exchange(eq(SocialProvider.YOUTUBE), eq("wrong-code"), anyString()))
                .thenReturn(new SocialAuthorization("different-channel", "Other", null, "wrong-token", "wrong-refresh",
                        Instant.now().plusSeconds(3600), null, "upload"));
        mvc.perform(get("/api/social/oauth/youtube/callback").session(session).with(as(owner))
                        .param("code", "wrong-code").param("state", pending.state()))
                .andExpect(status().isFound()).andExpect(header().string("Location",
                        org.hamcrest.Matchers.containsString("code=social_reconnect_account_mismatch")));
        assertThat(connection.getStatus()).isEqualTo(SocialConnectionStatus.REAUTH_REQUIRED);
        assertThat(connection.accessToken()).isEqualTo("access-secret");
        assertThat(connections.findSummariesByUserId(owner.getId())).hasSize(1);
        pending = states.issue(session, owner.getId(), SocialProvider.YOUTUBE, connection.getId());
        when(oauthClient.exchange(eq(SocialProvider.YOUTUBE), eq("correct-code"), anyString()))
                .thenReturn(new SocialAuthorization("original-channel", "Channel", null, "new-token", "new-refresh",
                        Instant.now().plusSeconds(3600), null, "upload"));
        mvc.perform(get("/api/social/oauth/youtube/callback").session(session).with(as(owner))
                        .param("code", "correct-code").param("state", pending.state()))
                .andExpect(status().isFound()).andExpect(header().string("Location",
                        org.hamcrest.Matchers.containsString("connectionId=" + connection.getId() + "&reconnected=true")));
        assertThat(connection.getStatus()).isEqualTo(SocialConnectionStatus.ACTIVE);
        assertThat(connection.getLastVerifiedAt()).isNotNull();
        assertThat(connection.accessToken()).isEqualTo("new-token");
        mvc.perform(get("/api/social/connections").with(as(owner)))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"));
    }

    @Test
    void reconnectStartChecksOwnershipAndProviderAndBindsTargetToState() throws Exception {
        var owner = user();
        var connection = save(owner, "original");
        when(oauthClient.configured(any())).thenReturn(true);
        when(oauthClient.authorizationUri(any(), any())).thenReturn(java.net.URI.create("https://accounts.google.com/authorize"));
        mvc.perform(post("/api/social/oauth/youtube").with(as(user())).with(csrf())
                        .param("connectionId", connection.getId().toString()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/social/oauth/x").with(as(owner)).with(csrf())
                        .param("connectionId", connection.getId().toString()))
                .andExpect(status().isNotFound());
        var session = new MockHttpSession();
        mvc.perform(post("/api/social/oauth/youtube").session(session).with(as(owner)).with(csrf())
                        .param("connectionId", connection.getId().toString()))
                .andExpect(status().isOk());
        var captor = org.mockito.ArgumentCaptor.forClass(SocialOauthStateService.Pending.class);
        verify(oauthClient).authorizationUri(eq(SocialProvider.YOUTUBE), captor.capture());
        assertThat(states.consume(session, owner.getId(), SocialProvider.YOUTUBE, captor.getValue().state()).connectionId())
                .isEqualTo(connection.getId());
    }

    private User user() {
        return users.saveAndFlush(User.builder().email(UUID.randomUUID() + "@example.com")
                .nickname("Tester").role(UserRole.USER).build());
    }

    private SocialConnection save(User owner, String account) {
        return connections.saveAndFlush(SocialConnection.builder().userId(owner.getId())
                .provider(SocialProvider.YOUTUBE).providerAccountId(account).displayName("Channel")
                .accessToken("access-secret").refreshToken("refresh-secret")
                .grantedScopes("https://www.googleapis.com/auth/youtube.upload").build());
    }

    private RequestPostProcessor as(User user) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(user.getId(), user.getEmail(), user.getNickname(), UserRole.USER,
                        null, OauthProvider.GOOGLE, Instant.now()), null, List.of()));
    }
}
