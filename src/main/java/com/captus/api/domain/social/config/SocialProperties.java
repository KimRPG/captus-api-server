package com.captus.api.domain.social.config;

import com.captus.api.domain.social.type.SocialProvider;
import java.net.URI;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.social")
public record SocialProperties(String tokenEncryptionKey, URI successRedirectUri, URI failureRedirectUri,
        Map<SocialProvider, Provider> providers) {
    public record Provider(String clientId, String clientSecret, URI callbackUri) {}
}
