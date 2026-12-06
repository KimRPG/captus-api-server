package com.captus.api.domain.social.service.oauth;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import com.captus.api.domain.social.config.SocialProperties;
import com.captus.api.domain.social.type.SocialProvider;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.EnumMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class SocialOauthClientTest {
    private final Instant now = Instant.parse("2026-10-25T00:00:00Z");
    private final String callback = "https://api.example.com/callback";
    private MockRestServiceServer server;
    private SocialOauthClient client;

    @BeforeEach
    void setup() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        var providers = new EnumMap<SocialProvider, SocialProperties.Provider>(SocialProvider.class);
        for (var provider : SocialProvider.values()) providers.put(provider,
                new SocialProperties.Provider("client", "client-secret", URI.create(callback)));
        client = new SocialOauthClient(new SocialProperties("", URI.create("https://app.example.com/social"),
                URI.create("https://app.example.com/social"), providers), Clock.fixed(now, ZoneOffset.UTC), builder.build());
    }

    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    void buildsProviderAuthorizationUrlsWithoutSecrets(SocialProvider provider) {
        var pending = new SocialOauthStateService.Pending(1L, provider, "state&evil=1", "verifier", now);
        String url = client.authorizationUri(provider, pending).toString();
        assertThat(url).contains("state=state%26evil%3D1", "response_type=code")
                .doesNotContain("client-secret", "code_verifier");
        assertThat(url).contains(provider == SocialProvider.TIKTOK ? "client_key=client" : "client_id=client");
        if (provider == SocialProvider.YOUTUBE || provider == SocialProvider.X) {
            assertThat(url).contains("code_challenge_method=S256", "code_challenge=" + SocialOauthStateService.challenge("verifier"));
        } else assertThat(url).doesNotContain("code_challenge");
        if (provider == SocialProvider.YOUTUBE) assertThat(url).contains("access_type=offline", "prompt=consent%20select_account");
    }

    @Test
    void youtubeUsesActualChannelAndOfflineTokens() {
        expectToken("https://oauth2.googleapis.com/token", """
                {"access_token":"access","refresh_token":"refresh","expires_in":3600,
                 "scope":"https://www.googleapis.com/auth/youtube.upload https://www.googleapis.com/auth/youtube.readonly"}
                """, "client_id=client", "code_verifier=verifier", "client_secret=client-secret");
        expectProfile("https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true", "access",
                "{\"items\":[{\"id\":\"channel-id\",\"snippet\":{\"title\":\"Channel\",\"thumbnails\":{\"default\":{\"url\":\"https://yt3.ggpht.com/avatar\"}}}}]}");
        var result = client.exchange(SocialProvider.YOUTUBE, "code", "verifier");
        assertThat(result.accountId()).isEqualTo("channel-id");
        assertThat(result.profileImageUrl()).isEqualTo("https://yt3.ggpht.com/avatar");
        assertThat(result.refreshToken()).isEqualTo("refresh");
        assertThat(result.accessTokenExpiresAt()).isEqualTo(now.plusSeconds(3600));
        server.verify();
    }

    @Test
    void instagramExchangesWrappedResponseForLongLivedTokenAndFetchesProfessionalId() {
        expectToken("https://api.instagram.com/oauth/access_token", """
                {"data":[{"access_token":"short","user_id":123,
                 "permissions":["instagram_business_basic","instagram_business_content_publish"]}]}
                """, "client_id=client", "client_secret=client-secret");
        server.expect(request -> {
            assertThat(request.getURI().getHost()).isEqualTo("graph.instagram.com");
            assertThat(request.getURI().getQuery()).contains("grant_type=ig_exchange_token", "access_token=short", "client_secret=client-secret");
        }).andRespond(withSuccess("{\"access_token\":\"long\",\"expires_in\":5184000}", MediaType.APPLICATION_JSON));
        expectProfile("https://graph.instagram.com/me?fields=user_id,username,profile_picture_url", "long",
                "{\"user_id\":123,\"username\":\"creator\",\"profile_picture_url\":\"https://cdn.instagram.com/p.jpg\"}");
        var result = client.exchange(SocialProvider.INSTAGRAM, "code", "unused");
        assertThat(result.accountId()).isEqualTo("123");
        assertThat(result.profileImageUrl()).isEqualTo("https://cdn.instagram.com/p.jpg");
        assertThat(result.accessToken()).isEqualTo("long");
        server.verify();
    }

    @Test
    void threadsExchangesLongLivedTokenWithoutInventingGrantedScopes() {
        expectToken("https://graph.threads.net/oauth/access_token", "{\"access_token\":\"short\",\"user_id\":\"thread-user\"}", "client_id=client");
        server.expect(request -> {
            assertThat(request.getURI().getHost()).isEqualTo("graph.threads.net");
            assertThat(request.getURI().getQuery()).contains("grant_type=th_exchange_token", "access_token=short");
        }).andRespond(withSuccess("{\"access_token\":\"long\",\"expires_in\":5184000}", MediaType.APPLICATION_JSON));
        expectProfile("https://graph.threads.net/me?fields=id,username,threads_profile_picture_url", "long",
                "{\"id\":\"thread-user\",\"username\":\"creator\"}");
        var result = client.exchange(SocialProvider.THREADS, "code", "unused");
        assertThat(result.accountId()).isEqualTo("thread-user");
        assertThat(result.profileImageUrl()).isNull();
        assertThat(result.grantedScopes()).isEmpty();
        server.verify();
    }

    @Test
    void tiktokChecksOpenIdAndCapturesRefreshExpiry() {
        expectToken("https://open.tiktokapis.com/v2/oauth/token/", """
                {"access_token":"access","refresh_token":"refresh","open_id":"open-id",
                 "expires_in":86400,"refresh_expires_in":31536000,"scope":"user.info.basic,video.publish"}
                """, "client_key=client", "client_secret=client-secret");
        expectProfile("https://open.tiktokapis.com/v2/user/info/?fields=open_id,display_name,avatar_url", "access",
                "{\"data\":{\"user\":{\"open_id\":\"open-id\",\"display_name\":\"Creator\",\"avatar_url\":\"http://insecure.example/a.jpg\"}},\"error\":{\"code\":\"ok\"}}");
        var result = client.exchange(SocialProvider.TIKTOK, "code", "unused");
        assertThat(result.accountId()).isEqualTo("open-id");
        // Non-https avatars are dropped rather than failing the connection.
        assertThat(result.profileImageUrl()).isNull();
        assertThat(result.refreshTokenExpiresAt()).isEqualTo(now.plusSeconds(31536000));
        server.verify();
    }

    @Test
    void xUsesConfidentialBasicAuthAndPkce() {
        server.expect(requestTo("https://api.x.com/2/oauth2/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Basic " + Base64.getEncoder().encodeToString("client:client-secret".getBytes(StandardCharsets.UTF_8))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("code_verifier=verifier")))
                .andRespond(withSuccess("{\"access_token\":\"access\",\"refresh_token\":\"refresh\",\"expires_in\":7200,\"scope\":\"tweet.read users.read tweet.write media.write offline.access\"}", MediaType.APPLICATION_JSON));
        expectProfile("https://api.x.com/2/users/me?user.fields=profile_image_url", "access",
                "{\"data\":{\"id\":\"x-id\",\"username\":\"creator\",\"profile_image_url\":\"https://pbs.twimg.com/a.jpg\"}}");
        var result = client.exchange(SocialProvider.X, "code", "verifier");
        assertThat(result.accountId()).isEqualTo("x-id");
        assertThat(result.profileImageUrl()).isEqualTo("https://pbs.twimg.com/a.jpg");
        server.verify();
    }

    @Test
    void youtubeRefreshKeepsStoredRefreshTokenWhenGoogleOmitsIt() {
        expectToken("https://oauth2.googleapis.com/token", "{\"access_token\":\"renewed\",\"expires_in\":3600}",
                "grant_type=refresh_token", "refresh_token=refresh", "client_id=client", "client_secret=client-secret");
        var token = client.refresh(SocialProvider.YOUTUBE, "old", "refresh");
        assertThat(token.accessToken()).isEqualTo("renewed");
        assertThat(token.refreshToken()).isNull();
        assertThat(token.accessTokenExpiresAt()).isEqualTo(now.plusSeconds(3600));
        server.verify();
    }

    @Test
    void rejectedRefreshAsksUserToReconnect() {
        server.expect(requestTo("https://oauth2.googleapis.com/token")).andRespond(withBadRequest().body("{\"error\":\"invalid_grant\"}").contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.refresh(SocialProvider.YOUTUBE, "old", "refresh"))
                .isInstanceOf(SocialOauthException.class).hasMessage("social_reauth_required");
        assertThatThrownBy(() -> client.refresh(SocialProvider.TIKTOK, "old", null))
                .isInstanceOf(SocialOauthException.class).hasMessage("social_reauth_required");
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 408, 429, 500, 503})
    void otherProviderErrorsRemainRetryable(int status) {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withStatus(HttpStatus.valueOf(status))
                        .body("{\"error\":\"invalid_client\"}").contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.refresh(SocialProvider.YOUTUBE, "old", "refresh"))
                .hasMessage("social_provider_error").hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401})
    void invalidGrantMarksReauthorization(int status) {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withStatus(HttpStatus.valueOf(status))
                        .body("{\"error\":\"invalid_grant\"}").contentType(MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.refresh(SocialProvider.YOUTUBE, "old", "refresh"))
                .hasMessage("social_reauth_required").hasNoCause();
    }

    @Test
    void malformedErrorIsNotAnAuthorizationRevocation() {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withBadRequest().body("<html>upstream error</html>"));
        assertThatThrownBy(() -> client.refresh(SocialProvider.YOUTUBE, "old", "refresh"))
                .hasMessage("social_provider_error").hasNoCause();
    }

    @Test
    void instagramRefreshExtendsLongLivedToken() {
        server.expect(request -> {
            assertThat(request.getURI().getHost()).isEqualTo("graph.instagram.com");
            assertThat(request.getURI().getPath()).isEqualTo("/refresh_access_token");
            assertThat(request.getURI().getQuery()).contains("grant_type=ig_refresh_token", "access_token=long");
        }).andRespond(withSuccess("{\"access_token\":\"longer\",\"expires_in\":5184000}", MediaType.APPLICATION_JSON));
        assertThat(client.refresh(SocialProvider.INSTAGRAM, "long", null).accessToken()).isEqualTo("longer");
        server.verify();
    }

    @Test
    void rejectsPartialGrantBeforeFetchingProfile() {
        expectToken("https://open.tiktokapis.com/v2/oauth/token/", "{\"access_token\":\"access\",\"scope\":\"user.info.basic\"}", "client_key=client");
        assertThatThrownBy(() -> client.exchange(SocialProvider.TIKTOK, "code", "unused"))
                .isInstanceOf(SocialOauthException.class).hasMessage("social_scope_missing");
        server.verify();
    }

    @Test
    void rejectsYoutubeWithoutAChannel() {
        expectToken("https://oauth2.googleapis.com/token", "{\"access_token\":\"access\"}", "code_verifier=verifier");
        expectProfile("https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true", "access", "{\"items\":[]}");
        assertThatThrownBy(() -> client.exchange(SocialProvider.YOUTUBE, "code", "verifier"))
                .hasMessage("youtube_channel_required");
        server.verify();
    }

    @Test
    void redactsProviderErrors() {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withBadRequest().body("code=secret-code&access_token=secret-token"));
        assertThatThrownBy(() -> client.exchange(SocialProvider.YOUTUBE, "secret-code", "verifier"))
                .hasMessage("social_provider_error").hasNoCause();
    }

    private void expectToken(String url, String response, String... expectedForm) {
        var expectation = server.expect(requestTo(url)).andExpect(method(HttpMethod.POST));
        for (String part : expectedForm) expectation.andExpect(content().string(org.hamcrest.Matchers.containsString(part)));
        expectation.andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }
    private void expectProfile(String url, String token, String response) {
        server.expect(requestTo(url)).andExpect(header("Authorization", "Bearer " + token))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }
}
