package com.captus.api.global.objectstorage;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.cloudfront")
public record CloudFrontProperties(
        boolean enabled,
        URI baseUrl,
        String publicKeyId,
        Path privateKeyPath,
        Duration urlExpiration) {

    public CloudFrontProperties {
        if (enabled) {
            require(
                    baseUrl != null
                            && "https".equalsIgnoreCase(baseUrl.getScheme())
                            && baseUrl.getHost() != null
                            && baseUrl.getUserInfo() == null
                            && baseUrl.getPort() == -1
                            && baseUrl.getRawQuery() == null
                            && baseUrl.getRawFragment() == null
                            && (baseUrl.getPath().isEmpty() || "/".equals(baseUrl.getPath())),
                    "CloudFront baseUrl must be an HTTPS origin without a path or query");
            require(publicKeyId != null && !publicKeyId.isBlank(),
                    "CloudFront publicKeyId must not be blank");
            require(privateKeyPath != null && !privateKeyPath.toString().isBlank(),
                    "CloudFront privateKeyPath must not be blank");
            require(urlExpiration != null && !urlExpiration.isNegative()
                            && urlExpiration.compareTo(Duration.ofSeconds(1)) >= 0,
                    "CloudFront urlExpiration must be at least one second");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
