package com.captus.api.domain.user.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.oauth")
public record OauthProperties(
        String frontendOrigin,
        URI successRedirectUri,
        URI failureRedirectUri,
        Provider chzzk,
        Provider kakao) {

    public record Provider(String clientId, String clientSecret, URI callbackUri) {}
}
