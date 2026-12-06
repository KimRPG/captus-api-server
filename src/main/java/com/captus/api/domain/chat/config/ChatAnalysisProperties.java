package com.captus.api.domain.chat.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.chat-analysis")
public record ChatAnalysisProperties(String analysisVersion, int windowSeconds) {

    public static final int REQUIRED_WINDOW_SECONDS = 60;

    public ChatAnalysisProperties {
        if (windowSeconds != REQUIRED_WINDOW_SECONDS) {
            throw new IllegalArgumentException("windowSeconds must be 60");
        }
    }
}
