package com.captus.api.domain.user.service.oauth;

import com.captus.api.domain.user.config.SoopOauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

@Service
@EnableConfigurationProperties(SoopOauthProperties.class)
public class SoopOauthClient implements OauthProviderClient {

    private static final Pattern PROFILE_IMAGE_PATH = Pattern.compile(
            "^/LOGO/([a-zA-Z0-9_-]{1,2})/([a-zA-Z0-9_-]{1,231})/"
                    + "(?:[a-zA-Z0-9_-]+/)?[a-zA-Z0-9_-]+\\.[a-zA-Z0-9]+$");
    private static final String INVALID_PROFILE_IMAGE =
            "SOOP 프로필 이미지에서 사용자 ID를 확인할 수 없습니다.";

    private final SoopOauthProperties properties;
    private final RestClient restClient;

    @Autowired
    public SoopOauthClient(SoopOauthProperties properties) {
        this(properties, createRestClient());
    }

    SoopOauthClient(SoopOauthProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public OauthProvider provider() {
        return OauthProvider.SOOP;
    }

    @Override
    public URI authorizationUri(String state) {
        if (properties.clientId() == null || properties.clientId().isBlank()
                || properties.clientSecret() == null || properties.clientSecret().isBlank()
                || properties.callbackUri() == null) {
            throw new OauthProviderException("SOOP OAuth 설정을 확인해 주세요.");
        }
        // SOOP uses the redirect URI registered in its developer console.
        return UriComponentsBuilder.fromUriString("https://openapi.sooplive.com/auth/code")
                .queryParam("client_id", "{clientId}")
                .queryParam("scope", "user_stationinfo")
                .queryParam("state", "{state}")
                .encode()
                .buildAndExpand(properties.clientId(), state)
                .toUri();
    }

    @Override
    public OauthProfile fetchProfile(String code, String state) {
        String stage = "token";
        try {
            var tokenForm = new LinkedMultiValueMap<String, String>();
            tokenForm.add("grant_type", "authorization_code");
            tokenForm.add("client_id", properties.clientId());
            tokenForm.add("client_secret", properties.clientSecret());
            tokenForm.add("redirect_uri", properties.callbackUri().toString());
            tokenForm.add("code", code);
            JsonNode token = post("/auth/token", tokenForm);
            if (token == null) {
                throw new OauthProviderException("SOOP 토큰 응답이 비어 있습니다.");
            }
            String accessToken = token.path("access_token").asString("");
            if (accessToken.isBlank()) {
                throw new OauthProviderException("SOOP 토큰 발급에 실패했습니다.");
            }

            stage = "stationinfo";
            var stationForm = new LinkedMultiValueMap<String, String>();
            stationForm.add("access_token", accessToken);
            JsonNode station = post("/user/stationinfo", stationForm);
            if (station == null) {
                throw new OauthProviderException("SOOP 방송국 응답이 비어 있습니다.");
            }
            if (station.path("result").asInt() != 1) {
                throw new OauthProviderException("SOOP 방송국 조회에 실패했습니다.");
            }
            JsonNode data = station.path("data");
            String nickname = data.path("user_nick").asString("");
            String profileImageUrl = data.path("profile_image").asString(null);
            String providerId = parseProviderId(profileImageUrl);
            return new OauthProfile(
                    OauthProvider.SOOP,
                    providerId,
                    nickname,
                    profileImageUrl,
                    "soop_" + providerId + "@oauth.captus.local");
        } catch (RestClientException exception) {
            // Provider error bodies may contain credentials. Never log the raw exception.
            throw new OauthProviderException("SOOP " + stage + " 요청에 실패했습니다.");
        }
    }

    private static String parseProviderId(String profileImageUrl) {
        if (profileImageUrl == null || profileImageUrl.isBlank()) {
            throw new OauthProviderException(INVALID_PROFILE_IMAGE);
        }
        URI imageUri;
        try {
            imageUri = URI.create(profileImageUrl);
        } catch (IllegalArgumentException exception) {
            throw new OauthProviderException(INVALID_PROFILE_IMAGE);
        }
        String host = imageUri.getHost();
        String normalizedHost = host == null ? "" : host.toLowerCase(Locale.ROOT);
        if (!"https".equalsIgnoreCase(imageUri.getScheme())
                || !(normalizedHost.equals("sooplive.com") || normalizedHost.endsWith(".sooplive.com"))
                || imageUri.getUserInfo() != null) {
            throw new OauthProviderException(INVALID_PROFILE_IMAGE);
        }
        var matcher = PROFILE_IMAGE_PATH.matcher(imageUri.getRawPath());
        if (!matcher.matches()) {
            throw new OauthProviderException(INVALID_PROFILE_IMAGE);
        }
        // The account directory stays stable across nickname and image changes.
        String providerId = matcher.group(2);
        if (!matcher.group(1).equals(providerId.substring(0, Math.min(2, providerId.length())))) {
            throw new OauthProviderException(INVALID_PROFILE_IMAGE);
        }
        return providerId;
    }

    private JsonNode post(String path, LinkedMultiValueMap<String, String> form) {
        return restClient.post()
                .uri("https://openapi.sooplive.com" + path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class);
    }

    private static RestClient createRestClient() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(factory).build();
    }
}
