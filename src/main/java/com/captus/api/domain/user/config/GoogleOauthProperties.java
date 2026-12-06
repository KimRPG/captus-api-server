package com.captus.api.domain.user.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.oauth.google")
public record GoogleOauthProperties(String clientId, String clientSecret, URI callbackUri) {}
