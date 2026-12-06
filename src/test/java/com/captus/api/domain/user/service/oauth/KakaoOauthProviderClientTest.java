package com.captus.api.domain.user.service.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.user.config.OauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class KakaoOauthProviderClientTest {

    private static final String CLIENT_SECRET = "kakao-client-secret";
    private RestClient.Builder restClientBuilder;
    private MockRestServiceServer server;
    private KakaoOauthProviderClient client;

    @BeforeEach
    void setUp() {
        restClientBuilder = RestClient.builder();
        server = MockRestServiceServer.bindTo(restClientBuilder).build();
        client = new KakaoOauthProviderClient(properties(), restClientBuilder.build());
    }

    @Test
    void createsAuthorizationUri() {
        assertThat(client.provider()).isEqualTo(OauthProvider.KAKAO);
        assertThat(client.authorizationUri("state-2").toString())
                .contains("https://kauth.kakao.com/oauth/authorize")
                .contains("client_id=kakao-client")
                .contains("redirect_uri=https%3A%2F%2Fapi.example.com%2Foauth%2Fkakao")
                .contains("response_type=code")
                .contains("scope=profile_nickname,profile_image,account_email")
                .contains("state=state-2");
    }

    @Test
    void exchangesAuthorizationCodeAndReturnsProfile() {
        server.expect(requestTo("https://kauth.kakao.com/oauth/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(
                        content()
                                .formDataContains(
                                        Map.of(
                                                "grant_type", "authorization_code",
                                                "client_id", "kakao-client",
                                                "client_secret", CLIENT_SECRET,
                                                "redirect_uri",
                                                        "https://api.example.com/oauth/kakao",
                                                "code", "code-2")))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "token_type": "bearer",
                                  "access_token": "kakao-token",
                                  "expires_in": 43199,
                                  "refresh_token": "discard",
                                  "refresh_token_expires_in": 5184000,
                                  "scope": "profile_nickname"
                                }
                                """,
                                MediaType.APPLICATION_JSON));
        server.expect(
                        requestTo(
                                org.hamcrest.Matchers.startsWith(
                                        "https://kapi.kakao.com/v2/user/me")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(
                        content()
                                .contentType(
                                        MediaType.parseMediaType(
                                                "application/x-www-form-urlencoded;charset=UTF-8")))
                .andExpect(
                        queryParam(
                                "property_keys",
                                "%5B%22kakao_account.profile%22,%22kakao_account.email%22%5D"))
                .andExpect(queryParam("secure_resource", "true"))
                .andExpect(header("Authorization", "Bearer kakao-token"))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "id": 123456789,
                                  "kakao_account": {
                                    "email": "kakao-user@example.com",
                                    "is_email_valid": true,
                                    "is_email_verified": true,
                                    "profile": {
                                      "nickname": "카카오 사용자",
                                      "profile_image_url": "https://k.kakaocdn.net/profile.jpg"
                                    }
                                  }
                                }
                                """,
                                MediaType.APPLICATION_JSON));

        assertThat(client.fetchProfile("code-2", "state-2"))
                .isEqualTo(
                        new OauthProfile(
                                OauthProvider.KAKAO,
                                "123456789",
                                "카카오 사용자",
                                "https://k.kakaocdn.net/profile.jpg",
                                "kakao-user@example.com"));
        server.verify();
    }

    @Test
    void rejectsInvalidUserResponseWithoutLeakingSecrets() {
        server.expect(requestTo("https://kauth.kakao.com/oauth/token"))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "token_type": "bearer",
                                  "access_token": "kakao-token",
                                  "expires_in": 43199,
                                  "refresh_token": "discard",
                                  "refresh_token_expires_in": 5184000,
                                  "scope": "profile_nickname"
                                }
                                """,
                                MediaType.APPLICATION_JSON));
        server.expect(
                        requestTo(
                                org.hamcrest.Matchers.startsWith(
                                        "https://kapi.kakao.com/v2/user/me")))
                .andRespond(
                        withSuccess(
                                """
                                {"id":123456789,"kakao_account":null}
                                """,
                                MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchProfile("sensitive-code", "state-2"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("카카오 사용자 응답이 올바르지 않습니다.")
                .hasMessageNotContaining("kakao-token")
                .hasMessageNotContaining(CLIENT_SECRET)
                .hasMessageNotContaining("sensitive-code");
    }

    @Test
    void convertsHttpFailureWithoutLeakingSecrets() {
        server.expect(requestTo("https://kauth.kakao.com/oauth/token"))
                .andRespond(withServerError());

        assertThatThrownBy(() -> client.fetchProfile("sensitive-code", "state-2"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("카카오 OAuth 요청에 실패했습니다.")
                .hasMessageNotContaining(CLIENT_SECRET)
                .hasMessageNotContaining("sensitive-code");
    }

    private OauthProperties properties() {
        return new OauthProperties(
                "https://frontend.example.com",
                URI.create("https://frontend.example.com/oauth/success"),
                URI.create("https://frontend.example.com/oauth/failure"),
                new OauthProperties.Provider(
                        "chzzk-client",
                        "chzzk-client-secret",
                        URI.create("https://api.example.com/oauth/chzzk")),
                new OauthProperties.Provider(
                        "kakao-client",
                        CLIENT_SECRET,
                        URI.create("https://api.example.com/oauth/kakao")));
    }
}
