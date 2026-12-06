package com.captus.api.domain.user.service.oauth;

import com.captus.api.domain.user.config.GoogleOauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
@EnableConfigurationProperties(GoogleOauthProperties.class)
public class GoogleOauthProviderClient implements OauthProviderClient {

    private static final String AUTHORIZATION_URI = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URI = "https://oauth2.googleapis.com/token";
    private static final String USER_INFO_URI = "https://openidconnect.googleapis.com/v1/userinfo";

    private final GoogleOauthProperties properties;
    private final RestClient restClient;

    @Autowired
    public GoogleOauthProviderClient(GoogleOauthProperties properties) {
        this(properties, createRestClient());
    }

    GoogleOauthProviderClient(GoogleOauthProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public OauthProvider provider() {
        return OauthProvider.GOOGLE;
    }

    @Override
    public URI authorizationUri(String state) {
        validateConfiguration();
        return UriComponentsBuilder.fromUriString(AUTHORIZATION_URI)
                .queryParam("client_id", "{clientId}")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("response_type", "code")
                .queryParam("scope", "openid email profile")
                .queryParam("state", "{state}")
                .encode()
                .buildAndExpand(
                        Map.of(
                                "clientId", properties.clientId(),
                                "redirectUri", properties.callbackUri(),
                                "state", state))
                .toUri();
    }

    @Override
    public OauthProfile fetchProfile(String code, String state) {
        validateConfiguration();
        try {
            var tokenForm = new LinkedMultiValueMap<String, String>();
            tokenForm.add("grant_type", "authorization_code");
            tokenForm.add("client_id", properties.clientId());
            tokenForm.add("client_secret", properties.clientSecret());
            tokenForm.add("redirect_uri", properties.callbackUri().toString());
            tokenForm.add("code", code);

            GoogleTokenResponse token = restClient.post()
                    .uri(TOKEN_URI)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(tokenForm)
                    .retrieve()
                    .body(GoogleTokenResponse.class);
            if (token == null || token.accessToken() == null || token.accessToken().isBlank()) {
                throw new OauthProviderException("Google OAuth 토큰 응답이 올바르지 않습니다.");
            }

            GoogleUserResponse user = restClient.get()
                    .uri(USER_INFO_URI)
                    .headers(headers -> headers.setBearerAuth(token.accessToken()))
                    .retrieve()
                    .body(GoogleUserResponse.class);
            if (user == null || user.sub() == null || user.sub().isBlank()
                    || user.email() == null || user.email().isBlank()
                    || !Boolean.TRUE.equals(user.emailVerified())) {
                throw new OauthProviderException("Google 사용자 식별자와 확인된 이메일이 필요합니다.");
            }
            String nickname = user.name() == null || user.name().isBlank()
                    ? user.email() : user.name();
            return new OauthProfile(
                    OauthProvider.GOOGLE, user.sub(), nickname, user.picture(), user.email());
        } catch (RestClientException exception) {
            // 공급자 오류 본문에는 토큰이나 인증 코드가 포함될 수 있다.
            throw new OauthProviderException("Google OAuth 요청에 실패했습니다.");
        }
    }

    private void validateConfiguration() {
        if (properties.clientId() == null || properties.clientId().isBlank()
                || properties.clientSecret() == null || properties.clientSecret().isBlank()
                || properties.callbackUri() == null) {
            throw new OauthProviderException("Google OAuth 설정을 확인해 주세요.");
        }
    }

    private static RestClient createRestClient() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(factory).build();
    }

    private record GoogleTokenResponse(@JsonProperty("access_token") String accessToken) {}

    private record GoogleUserResponse(
            String sub,
            String name,
            String picture,
            String email,
            @JsonProperty("email_verified") Boolean emailVerified) {}
}
