package com.captus.api.domain.user.service.oauth;

import com.captus.api.domain.user.config.OauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class KakaoOauthProviderClient implements OauthProviderClient {

    private static final String AUTHORIZATION_URI = "https://kauth.kakao.com/oauth/authorize";
    private static final String TOKEN_URI = "https://kauth.kakao.com/oauth/token";
    private static final MediaType USER_INFO_CONTENT_TYPE =
            MediaType.parseMediaType("application/x-www-form-urlencoded;charset=UTF-8");

    private final OauthProperties properties;
    private final RestClient restClient;

    @Autowired
    public KakaoOauthProviderClient(OauthProperties properties) {
        this(properties, RestClient.create());
    }

    KakaoOauthProviderClient(OauthProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public OauthProvider provider() {
        return OauthProvider.KAKAO;
    }

    @Override
    public URI authorizationUri(String state) {
        return UriComponentsBuilder.fromUriString(AUTHORIZATION_URI)
                .queryParam("client_id", "{clientId}")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("response_type", "code")
                .queryParam("scope", "profile_nickname,profile_image,account_email")
                .queryParam("state", "{state}")
                .encode()
                .buildAndExpand(
                        Map.of(
                                "clientId", properties.kakao().clientId(),
                                "redirectUri", properties.kakao().callbackUri(),
                                "state", state))
                .toUri();
    }

    @Override
    public OauthProfile fetchProfile(String code, String state) {
        try {
            MultiValueMap<String, String> tokenForm = new LinkedMultiValueMap<>();
            tokenForm.add("grant_type", "authorization_code");
            tokenForm.add("client_id", properties.kakao().clientId());
            tokenForm.add("client_secret", properties.kakao().clientSecret());
            tokenForm.add("redirect_uri", properties.kakao().callbackUri().toString());
            tokenForm.add("code", code);

            KakaoTokenResponse token =
                    restClient
                            .post()
                            .uri(TOKEN_URI)
                            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                            .body(tokenForm)
                            .retrieve()
                            .body(KakaoTokenResponse.class);
            String accessToken = requireAccessToken(token);

            KakaoUserResponse user =
                    restClient
                            .get()
                            .uri(
                                    uriBuilder ->
                                            uriBuilder
                                                    .scheme("https")
                                                    .host("kapi.kakao.com")
                                                    .path("/v2/user/me")
                                                    .queryParam(
                                                            "property_keys",
                                                            "[\"kakao_account.profile\",\"kakao_account.email\"]")
                                                    .queryParam("secure_resource", true)
                                                    .build())
                            .headers(
                                    headers -> {
                                        headers.setContentType(USER_INFO_CONTENT_TYPE);
                                        headers.setBearerAuth(accessToken);
                                    })
                            .retrieve()
                            .body(KakaoUserResponse.class);

            return requireProfile(user);
        } catch (RestClientException exception) {
            throw providerFailure(exception);
        }
    }

    private String requireAccessToken(KakaoTokenResponse response) {
        if (response == null
                || response.accessToken() == null
                || response.accessToken().isBlank()) {
            throw new OauthProviderException(
                    "카카오 OAuth token 응답이 올바르지 않습니다.");
        }
        return response.accessToken();
    }

    private OauthProfile requireProfile(KakaoUserResponse response) {
        if (response == null
                || response.id() == null
                || response.kakaoAccount() == null
                || response.kakaoAccount().profile() == null) {
            throw new OauthProviderException(
                    "카카오 사용자 응답이 올바르지 않습니다.");
        }
        return new OauthProfile(
                OauthProvider.KAKAO,
                response.id().toString(),
                response.kakaoAccount().profile().nickname(),
                response.kakaoAccount().profile().profileImageUrl(),
                response.kakaoAccount().email());
    }

    private OauthProviderException providerFailure(RestClientException exception) {
        return new OauthProviderException(
                "카카오 OAuth 요청에 실패했습니다.", exception);
    }

    private record KakaoTokenResponse(
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("expires_in") Long expiresIn,
            @JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("refresh_token_expires_in") Long refreshTokenExpiresIn,
            String scope) {}

    private record KakaoUserResponse(
            Long id, @JsonProperty("kakao_account") KakaoAccount kakaoAccount) {}

    private record KakaoAccount(Profile profile, String email) {}

    private record Profile(
            String nickname,
            @JsonProperty("profile_image_url") String profileImageUrl) {}
}
