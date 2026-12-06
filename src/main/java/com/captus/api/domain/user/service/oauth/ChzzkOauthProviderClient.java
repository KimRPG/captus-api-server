package com.captus.api.domain.user.service.oauth;

import com.captus.api.domain.user.config.OauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public class ChzzkOauthProviderClient implements OauthProviderClient {

    private static final String AUTHORIZATION_URI =
            "https://chzzk.naver.com/account-interlock";
    private static final String TOKEN_URI = "https://openapi.chzzk.naver.com/auth/v1/token";
    private static final String USER_URI = "https://openapi.chzzk.naver.com/open/v1/users/me";

    private final OauthProperties properties;
    private final RestClient restClient;

    @Autowired
    public ChzzkOauthProviderClient(OauthProperties properties) {
        this(properties, RestClient.create());
    }

    ChzzkOauthProviderClient(OauthProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public OauthProvider provider() {
        return OauthProvider.CHZZK;
    }

    @Override
    public URI authorizationUri(String state) {
        return UriComponentsBuilder.fromUriString(AUTHORIZATION_URI)
                .queryParam("clientId", "{clientId}")
                .queryParam("redirectUri", "{redirectUri}")
                .queryParam("state", "{state}")
                .encode()
                .buildAndExpand(
                        Map.of(
                                "clientId", properties.chzzk().clientId(),
                                "redirectUri", properties.chzzk().callbackUri(),
                                "state", state))
                .toUri();
    }

    @Override
    public OauthProfile fetchProfile(String code, String state) {
        try {
            ChzzkEnvelope<ChzzkTokenResponse> tokenEnvelope =
                    restClient
                            .post()
                            .uri(TOKEN_URI)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(
                                    new ChzzkTokenRequest(
                                            "authorization_code",
                                            properties.chzzk().clientId(),
                                            properties.chzzk().clientSecret(),
                                            code,
                                            state))
                            .retrieve()
                            .body(new ParameterizedTypeReference<>() {});
            ChzzkTokenResponse token = requireContent(tokenEnvelope);
            String accessToken = requireAccessToken(token);

            ChzzkEnvelope<ChzzkUserResponse> userEnvelope =
                    restClient
                            .get()
                            .uri(USER_URI)
                            .headers(headers -> headers.setBearerAuth(accessToken))
                            .retrieve()
                            .body(new ParameterizedTypeReference<>() {});
            ChzzkUserResponse user = requireContent(userEnvelope);
            OauthProfile profile =
                    new OauthProfile(
                            OauthProvider.CHZZK, user.channelId(), user.channelName());
            String profileImageUrl = fetchProfileImageUrl(profile.providerId());

            return new OauthProfile(
                    profile.provider(),
                    profile.providerId(),
                    profile.nickname(),
                    profileImageUrl);
        } catch (RestClientException exception) {
            throw providerFailure(exception);
        }
    }

    private String fetchProfileImageUrl(String channelId) {
        ChzzkEnvelope<ChzzkChannelsResponse> channelEnvelope =
                restClient
                        .get()
                        .uri(
                                uriBuilder ->
                                        uriBuilder
                                                .scheme("https")
                                                .host("openapi.chzzk.naver.com")
                                                .path("/open/v1/channels")
                                                .queryParam("channelIds", channelId)
                                                .build())
                        .headers(
                                headers -> {
                                    headers.set("Client-Id", properties.chzzk().clientId());
                                    headers.set(
                                            "Client-Secret",
                                            properties.chzzk().clientSecret());
                                })
                        .retrieve()
                        .body(new ParameterizedTypeReference<>() {});
        ChzzkChannelsResponse channels = requireContent(channelEnvelope);
        if (channels.data() == null || channels.data().isEmpty()) {
            return null;
        }
        return channels.data().getFirst().channelImageUrl();
    }

    private <T> T requireContent(ChzzkEnvelope<T> envelope) {
        if (envelope == null || envelope.code() != 200 || envelope.content() == null) {
            throw new OauthProviderException("CHZZK OAuth 응답이 올바르지 않습니다.");
        }
        return envelope.content();
    }

    private String requireAccessToken(ChzzkTokenResponse response) {
        if (response.accessToken() == null || response.accessToken().isBlank()) {
            throw new OauthProviderException(
                    "CHZZK OAuth token 응답이 올바르지 않습니다.");
        }
        return response.accessToken();
    }

    private OauthProviderException providerFailure(RestClientException exception) {
        return new OauthProviderException("CHZZK OAuth 요청에 실패했습니다.", exception);
    }

    private record ChzzkEnvelope<T>(int code, String message, T content) {}

    private record ChzzkTokenRequest(
            String grantType, String clientId, String clientSecret, String code, String state) {}

    private record ChzzkTokenResponse(
            String accessToken,
            String refreshToken,
            String tokenType,
            String expiresIn) {}

    private record ChzzkUserResponse(String channelId, String channelName) {}

    private record ChzzkChannelsResponse(List<ChzzkChannelResponse> data) {}

    private record ChzzkChannelResponse(String channelImageUrl) {}
}
