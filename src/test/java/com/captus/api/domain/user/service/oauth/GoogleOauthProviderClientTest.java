package com.captus.api.domain.user.service.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.user.config.GoogleOauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GoogleOauthProviderClientTest {

    private static final String CALLBACK_URI = "https://api.example.com/api/auth/oauth/google/callback";
    private MockRestServiceServer server;
    private GoogleOauthProviderClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GoogleOauthProviderClient(
                new GoogleOauthProperties("google-client", "google-secret", URI.create(CALLBACK_URI)),
                builder.build());
    }

    @Test
    void createsAuthorizationUriWithEncodedStateAndLoginScopes() {
        assertThat(client.provider()).isEqualTo(OauthProvider.GOOGLE);
        assertThat(client.authorizationUri("state&redirect_uri=evil").toString())
                .startsWith("https://accounts.google.com/o/oauth2/v2/auth?")
                .contains("client_id=google-client")
                .contains("redirect_uri=https%3A%2F%2Fapi.example.com%2Fapi%2Fauth%2Foauth%2Fgoogle%2Fcallback")
                .contains("response_type=code")
                .contains("scope=openid%20email%20profile")
                .contains("state=state%26redirect_uri%3Devil")
                .doesNotContain("google-secret");
    }

    @Test
    void exchangesAuthorizationCodeAndUsesGoogleSubjectAsIdentity() {
        expectToken();
        expectUser("""
                {"sub":"123456789", "name":"구글 사용자", "email":"user@example.com",
                 "email_verified":true, "picture":"https://example.com/profile.jpg"}
                """);

        assertThat(client.fetchProfile("sample-code", "state"))
                .isEqualTo(new OauthProfile(OauthProvider.GOOGLE, "123456789", "구글 사용자",
                        "https://example.com/profile.jpg", "user@example.com"));
        server.verify();
    }

    @Test
    void usesVerifiedEmailWhenOptionalDisplayNameIsMissing() {
        expectToken();
        expectUser("""
                {"sub":"123456789", "email":"user@example.com", "email_verified":true}
                """);

        OauthProfile profile = client.fetchProfile("sample-code", "state");
        assertThat(profile.nickname()).isEqualTo("user@example.com");
        assertThat(profile.profileImageUrl()).isNull();
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "null", "{}", "{\"access_token\":\"\"}", "{\"access_token\":\" \"}", "not-json"
    })
    void rejectsInvalidTokenResponses(String response) {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchProfile("sample-code", "state"))
                .isInstanceOf(OauthProviderException.class);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "null", "{}", "not-json",
        "{\"name\":\"Name\",\"email\":\"user@example.com\",\"email_verified\":true}",
        "{\"sub\":\" \",\"email\":\"user@example.com\",\"email_verified\":true}",
        "{\"sub\":\"123\",\"email_verified\":true}",
        "{\"sub\":\"123\",\"email\":\"user@example.com\"}",
        "{\"sub\":\"123\",\"email\":\"user@example.com\",\"email_verified\":false}"
    })
    void rejectsMissingIdentityOrUnverifiedEmail(String response) {
        expectToken();
        expectUser(response);

        assertThatThrownBy(() -> client.fetchProfile("sample-code", "state"))
                .isInstanceOf(OauthProviderException.class);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void hidesCredentialsInTokenAndUserInfoErrors(boolean userInfoFailure) {
        if (userInfoFailure) {
            expectToken();
        }
        server.expect(requestTo(userInfoFailure
                        ? "https://openidconnect.googleapis.com/v1/userinfo"
                        : "https://oauth2.googleapis.com/token"))
                .andRespond(withServerError().body("google-secret sample-code google-token"));

        assertThatThrownBy(() -> client.fetchProfile("sample-code", "state"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("Google OAuth 요청에 실패했습니다.")
                .hasNoCause();
        server.verify();
    }

    @Test
    void rejectsUnconfiguredGoogleLoginBeforeCallingProvider() {
        var unconfigured = new GoogleOauthProviderClient(
                new GoogleOauthProperties("", "", URI.create(CALLBACK_URI)), RestClient.create());
        assertThatThrownBy(() -> unconfigured.authorizationUri("state"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("Google OAuth 설정을 확인해 주세요.");
    }

    private void expectToken() {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code",
                        "client_id", "google-client",
                        "client_secret", "google-secret",
                        "redirect_uri", CALLBACK_URI,
                        "code", "sample-code")))
                .andRespond(withSuccess("""
                        {"access_token":"google-token", "token_type":"Bearer", "expires_in":3600,
                         "id_token":"unused", "scope":"openid email profile"}
                        """, MediaType.APPLICATION_JSON));
    }

    private void expectUser(String response) {
        server.expect(requestTo("https://openidconnect.googleapis.com/v1/userinfo"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer google-token"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }
}
