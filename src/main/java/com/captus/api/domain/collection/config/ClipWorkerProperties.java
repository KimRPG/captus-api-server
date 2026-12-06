package com.captus.api.domain.collection.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.collection.worker")
public record ClipWorkerProperties(
        String internalToken, Duration leaseDuration, boolean recoveryEnabled, Integer maxExecutionAttempts) {

    public ClipWorkerProperties {
        maxExecutionAttempts = maxExecutionAttempts == null ? 3 : maxExecutionAttempts;
        if (maxExecutionAttempts < 1) {
            throw new IllegalArgumentException("Clip worker max execution attempts must be positive");
        }
        internalToken = internalToken == null ? "" : internalToken;
        leaseDuration = leaseDuration == null ? Duration.ofSeconds(90) : leaseDuration;
        if (!internalToken.isEmpty() && !internalToken.matches("[A-Za-z0-9_-]{32,256}")) {
            throw new IllegalArgumentException(
                    "Clip worker internal token must be 32-256 URL-safe characters");
        }
        if (leaseDuration.isNegative() || leaseDuration.isZero()) {
            throw new IllegalArgumentException("Clip worker lease duration must be positive");
        }
    }

    @Override
    public String toString() {
        return "ClipWorkerProperties[internalToken=REDACTED, leaseDuration=" + leaseDuration + "]";
    }
}
