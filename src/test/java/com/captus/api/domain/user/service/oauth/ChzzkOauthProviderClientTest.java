package com.captus.api.domain.user.service.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.user.config.OauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ChzzkOauthProviderClientTest {

    private static final String CLIENT_SECRET = "chzzk-client-secret";
    private RestClient.Builder restClientBuilder;
    private MockRestServiceServer server;
    private ChzzkOauthProviderClient client;

    @BeforeEach
    void setUp() {
        restClientBuilder = RestClient.builder();
        server = MockRestServiceServer.bindTo(restClientBuilder).build();
        client = new ChzzkOauthProviderClient(properties(), restClientBuilder.build());
    }

    @Test
    void createsAuthorizationUri() {
        assertThat(client.provider()).isEqualTo(OauthProvider.CHZZK);
        assertThat(client.authorizationUri("state-1").toString())
                .contains("https://chzzk.naver.com/account-interlock")
                .contains("clientId=chzzk-client")
                .contains("redirectUri=https%3A%2F%2Fapi.example.com%2Foauth%2Fchzzk")
                .contains("state=state-1");
    }

    @Test
    void exchangesAuthorizationCodeAndReturnsProfile() {
        server.expect(requestTo("https://openapi.chzzk.naver.com/auth/v1/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(
                        content()
                                .json(
                                        """
                                        {
                                          "grantType": "authorization_code",
                                          "clientId": "chzzk-client",
                                          "clientSecret": "chzzk-client-secret",
                                          "code": "code-1",
                                          "state": "state-1"
                                        }
                                        """,
                                        JsonCompareMode.STRICT))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "code": 200,
                                  "message": null,
                                  "content": {
                                    "accessToken": "chzzk-token",
                                    "refreshToken": "discard",
                                    "tokenType": "Bearer",
                                    "expiresIn": "86400"
                                  }
                                }
                                """,
                                MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://openapi.chzzk.naver.com/open/v1/users/me"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer chzzk-token"))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "code": 200,
                                  "message": null,
                                  "content": {
                                    "channelId": "channel-123",
                                    "channelName": "치지직 사용자"
                                  }
                                }
                                """,
                                MediaType.APPLICATION_JSON));
        server.expect(
                        requestTo(
                                org.hamcrest.Matchers.startsWith(
                                        "https://openapi.chzzk.naver.com/open/v1/channels")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(
                        org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam(
                                "channelIds", "channel-123"))
                .andExpect(header("Client-Id", "chzzk-client"))
                .andExpect(header("Client-Secret", CLIENT_SECRET))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "code": 200,
                                  "message": null,
                                  "content": {
                                    "data": [
                                      {
                                        "channelId": "channel-123",
                                        "channelName": "치지직 사용자",
                                        "channelImageUrl": "https://ssl.pstatic.net/chzzk/profile.png",
                                        "followerCount": 10,
                                        "verifiedMark": false
                                      }
                                    ]
                                  }
                                }
                                """,
                                MediaType.APPLICATION_JSON));

        assertThat(client.fetchProfile("code-1", "state-1"))
                .isEqualTo(
                        new OauthProfile(
                                OauthProvider.CHZZK,
                                "channel-123",
                                "치지직 사용자",
                                "https://ssl.pstatic.net/chzzk/profile.png"));
        server.verify();
    }

    @Test
    void rejectsInvalidProviderEnvelopeWithoutLeakingSecrets() {
        server.expect(requestTo("https://openapi.chzzk.naver.com/auth/v1/token"))
                .andRespond(
                        withSuccess(
                                """
                                {"code":401,"message":"invalid chzzk-token","content":null}
                                """,
                                MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchProfile("sensitive-code", "state-1"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("CHZZK OAuth 응답이 올바르지 않습니다.")
                .hasMessageNotContaining("401")
                .hasMessageNotContaining("chzzk-token")
                .hasMessageNotContaining(CLIENT_SECRET)
                .hasMessageNotContaining("sensitive-code");
    }

    @Test
    void rejectsMissingAccessTokenWithoutRequestingUserProfile() {
        server.expect(requestTo("https://openapi.chzzk.naver.com/auth/v1/token"))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "code": 200,
                                  "message": null,
                                  "content": {
                                    "refreshToken": "discard",
                                    "tokenType": "Bearer",
                                    "expiresIn": "86400"
                                  }
                                }
                                """,
                                MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchProfile("sensitive-code", "state-1"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("CHZZK OAuth token 응답이 올바르지 않습니다.")
                .hasMessageNotContaining(CLIENT_SECRET)
                .hasMessageNotContaining("sensitive-code");
        server.verify();
    }

    @Test
    void rejectsBlankAccessTokenWithoutRequestingUserProfile() {
        server.expect(requestTo("https://openapi.chzzk.naver.com/auth/v1/token"))
                .andRespond(
                        withSuccess(
                                """
                                {
                                  "code": 200,
                                  "message": null,
                                  "content": {
                                    "accessToken": "   ",
                                    "refreshToken": "discard",
                                    "tokenType": "Bearer",
                                    "expiresIn": "86400"
                                  }
                                }
                                """,
                                MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetchProfile("sensitive-code", "state-1"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("CHZZK OAuth token 응답이 올바르지 않습니다.")
                .hasMessageNotContaining(CLIENT_SECRET)
                .hasMessageNotContaining("sensitive-code");
        server.verify();
    }

    @Test
    void convertsHttpFailureWithoutLeakingSecrets() {
        server.expect(requestTo("https://openapi.chzzk.naver.com/auth/v1/token"))
                .andRespond(withServerError());

        assertThatThrownBy(() -> client.fetchProfile("sensitive-code", "state-1"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("CHZZK OAuth 요청에 실패했습니다.")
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
                        CLIENT_SECRET,
                        URI.create("https://api.example.com/oauth/chzzk")),
                new OauthProperties.Provider(
                        "kakao-client",
                        "kakao-client-secret",
                        URI.create("https://api.example.com/oauth/kakao")));
    }
}
