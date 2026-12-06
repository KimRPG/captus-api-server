package com.captus.api.global.objectstorage;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.cloudfront.CloudFrontUtilities;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.utils.http.SdkHttpUtils;

@Component
public class ObjectDownloadUrlSigner {

    private final S3Presigner presigner;
    private final ObjectStorageProperties properties;
    private final CloudFrontProperties cloudFront;
    private final Clock clock;
    private final PrivateKey privateKey;
    private final CloudFrontUtilities cloudFrontUtilities = CloudFrontUtilities.create();

    public ObjectDownloadUrlSigner(
            S3Presigner presigner,
            ObjectStorageProperties properties,
            CloudFrontProperties cloudFront,
            Clock clock) {
        this.presigner = presigner;
        this.properties = properties;
        this.cloudFront = cloudFront;
        this.clock = clock;
        this.privateKey = cloudFront.enabled() ? loadPrivateKey(cloudFront) : null;
    }

    public PresignedObjectUrl sign(String s3Uri) {
        S3Location location = parse(s3Uri);
        require(
                properties.bucket().equals(location.bucket()),
                "S3 URI bucket must match configured bucket");

        if (cloudFront.enabled()) {
            return signCloudFront(location.key());
        }

        GetObjectRequest objectRequest =
                GetObjectRequest.builder()
                        .bucket(location.bucket())
                        .key(location.key())
                        .build();
        PresignedGetObjectRequest presignedRequest =
                presigner.presignGetObject(
                        GetObjectPresignRequest.builder()
                                .signatureDuration(
                                        properties.presignedUrlExpiration())
                                .getObjectRequest(objectRequest)
                                .build());
        if (!presignedRequest.isBrowserExecutable()) {
            throw new IllegalStateException(
                    "Presigned request must be browser executable");
        }

        return new PresignedObjectUrl(
                presignedRequest.url().toExternalForm(),
                presignedRequest.expiration());
    }

    private PresignedObjectUrl signCloudFront(String objectKey) {
        String origin = "https://" + cloudFront.baseUrl().getHost();
        String resourceUrl = origin + "/" + SdkHttpUtils.urlEncodeIgnoreSlashes(objectKey);
        Instant expiresAt = clock.instant().plus(cloudFront.urlExpiration())
                .truncatedTo(ChronoUnit.SECONDS);
        String signedUrl = cloudFrontUtilities.getSignedUrlWithCannedPolicy(
                request -> request.resourceUrl(resourceUrl)
                        .privateKey(privateKey)
                        .keyPairId(cloudFront.publicKeyId())
                        .expirationDate(expiresAt)).url();
        return new PresignedObjectUrl(signedUrl, expiresAt);
    }

    private static PrivateKey loadPrivateKey(CloudFrontProperties cloudFront) {
        try {
            String pem = Files.readString(cloudFront.privateKeyPath());
            byte[] encoded = Base64.getDecoder().decode(
                    pem.replace("-----BEGIN PRIVATE KEY-----", "")
                            .replace("-----END PRIVATE KEY-----", "")
                            .replaceAll("\\s", ""));
            RSAPrivateKey key = (RSAPrivateKey) KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(encoded));
            if (key.getModulus().bitLength() != 2048) {
                throw new IllegalArgumentException("CloudFront requires an RSA 2048-bit key");
            }
            return key;
        } catch (IOException | GeneralSecurityException | IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "Cannot load CloudFront RSA 2048-bit PKCS#8 PEM private key", exception);
        }
    }

    private S3Location parse(String value) {
        require(value != null && !value.isBlank(), "S3 URI must not be blank");
        URI uri = URI.create(value);
        require("s3".equalsIgnoreCase(uri.getScheme()), "S3 URI scheme must be s3");
        require(
                uri.getHost() != null && !uri.getHost().isBlank(),
                "S3 URI bucket must not be blank");
        require(
                uri.getPath() != null && uri.getPath().length() > 1,
                "S3 URI key must not be blank");
        return new S3Location(uri.getHost(), uri.getPath().substring(1));
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }

    private record S3Location(String bucket, String key) {}
}
