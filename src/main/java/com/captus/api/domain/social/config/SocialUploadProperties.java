package com.captus.api.domain.social.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.social.upload")
public record SocialUploadProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("2") int concurrency,
        @DefaultValue("5") int maxAttempts,
        @DefaultValue("10m") Duration lease,
        @DefaultValue("30s") Duration retryDelay) {}
