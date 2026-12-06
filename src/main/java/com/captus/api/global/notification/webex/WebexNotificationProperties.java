package com.captus.api.global.notification.webex;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.notification.webex")
public record WebexNotificationProperties(
        String webhookUrl, Duration completionTimeout) {

    public WebexNotificationProperties {
        if (completionTimeout == null
                || completionTimeout.isZero()
                || completionTimeout.isNegative()) {
            throw new IllegalArgumentException(
                    "Webex collection completion timeout must be positive");
        }
    }

    public boolean enabled() {
        return webhookUrl != null && !webhookUrl.isBlank();
    }
}
