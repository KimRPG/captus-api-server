package com.captus.api.global.objectstorage;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.object-storage")
public record ObjectStorageProperties(
        String bucket,
        String region,
        URI endpoint,
        String accessKey,
        String secretKey,
        boolean pathStyleAccess,
        Duration presignedUrlExpiration) {

    public ObjectStorageProperties {
        require(bucket != null && !bucket.isBlank(), "bucket must not be blank");
        require(region != null && !region.isBlank(), "region must not be blank");
        if (endpoint != null) {
            require(accessKey != null && !accessKey.isBlank(), "accessKey must not be blank");
            require(secretKey != null && !secretKey.isBlank(), "secretKey must not be blank");
        }
        require(
                presignedUrlExpiration != null
                        && !presignedUrlExpiration.isZero()
                        && !presignedUrlExpiration.isNegative(),
                "presignedUrlExpiration must be positive");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
