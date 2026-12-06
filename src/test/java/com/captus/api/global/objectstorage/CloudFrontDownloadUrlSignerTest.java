package com.captus.api.global.objectstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class CloudFrontDownloadUrlSignerTest {

    private static final Instant NOW = Instant.parse("2026-09-11T03:00:00.123Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final URI BASE_URL = URI.create("https://cdn.example.com/");
    private static final ObjectStorageProperties STORAGE = new ObjectStorageProperties(
            "captus", "ap-northeast-2", null, null, null, false, Duration.ofHours(1));
    private static KeyPair keyPair;

    @TempDir Path temporaryDirectory;

    @BeforeAll
    static void generateTestKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "clips/video/spike_120.mp4",
        "clips/video/edit.json",
        "clips/%ED%95%9C%EA%B8%80%20%2B%25%23%3F%2A.mp4"
    })
    void signsExactCloudFrontResourceAndExpirationWithoutS3Credentials(String encodedKey)
            throws Exception {
        S3Presigner s3Presigner = mock(S3Presigner.class);
        ObjectDownloadUrlSigner signer = new ObjectDownloadUrlSigner(
                s3Presigner, STORAGE, properties(writePrivateKey()), CLOCK);

        PresignedObjectUrl result = signer.sign("s3://captus/" + encodedKey);

        String resourceUrl = "https://cdn.example.com/" + encodedKey;
        assertThat(result.url()).startsWith(resourceUrl + "?");
        assertThat(result.expiresAt()).isEqualTo(Instant.parse("2026-09-11T04:00:00Z"));
        Map<String, String> query = query(result.url());
        assertThat(query).containsOnlyKeys("Expires", "Signature", "Key-Pair-Id")
                .containsEntry("Expires", Long.toString(result.expiresAt().getEpochSecond()))
                .containsEntry("Key-Pair-Id", "test-public-key-id");
        assertThat(verifySignature(resourceUrl, result.expiresAt(), query.get("Signature")))
                .isTrue();
        assertThat(verifySignature(resourceUrl + "-tampered", result.expiresAt(),
                query.get("Signature"))).isFalse();
        assertThat(verifySignature(resourceUrl, result.expiresAt().plusSeconds(1),
                query.get("Signature"))).isFalse();
        verifyNoInteractions(s3Presigner);
    }

    @Test
    void rejectsObjectsOutsideConfiguredBucket() throws Exception {
        ObjectDownloadUrlSigner signer = new ObjectDownloadUrlSigner(
                mock(S3Presigner.class), STORAGE, properties(writePrivateKey()), CLOCK);

        assertThatThrownBy(() -> signer.sign("s3://another-bucket/clip.mp4"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("S3 URI bucket must match configured bucket");
    }

    @Test
    void readsPrivateKeyOnceAtStartup() throws Exception {
        Path keyFile = writePrivateKey();
        ObjectDownloadUrlSigner signer = new ObjectDownloadUrlSigner(
                mock(S3Presigner.class), STORAGE, properties(keyFile), CLOCK);
        Files.delete(keyFile);

        assertThat(signer.sign("s3://captus/clip.mp4").url())
                .startsWith("https://cdn.example.com/clip.mp4?");
    }

    @Test
    void failsToStartOnMissingOrInvalidKeyWithoutS3Fallback() throws Exception {
        Path missingKey = temporaryDirectory.resolve("missing.pem");
        assertThatThrownBy(() -> new ObjectDownloadUrlSigner(
                mock(S3Presigner.class), STORAGE, properties(missingKey), CLOCK))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot load CloudFront");
        Path invalidKey = temporaryDirectory.resolve("invalid.pem");
        Files.writeString(invalidKey, "not a private key");
        contextRunner().withPropertyValues(
                        "app.cloudfront.enabled=true",
                        "app.cloudfront.base-url=" + BASE_URL,
                        "app.cloudfront.public-key-id=test-public-key-id",
                        "app.cloudfront.private-key-path=" + invalidKey,
                        "app.cloudfront.url-expiration=1h")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void bindsEnvironmentConfigurationWithoutChangingResponseContract() throws Exception {
        contextRunner()
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "CLOUDFRONT_ENABLED=true",
                        "CLOUDFRONT_BASE_URL=" + BASE_URL,
                        "CLOUDFRONT_PUBLIC_KEY_ID=test-public-key-id",
                        "CLOUDFRONT_PRIVATE_KEY_PATH=" + writePrivateKey(),
                        "CLOUDFRONT_URL_EXPIRATION=30m")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PresignedObjectUrl result = context.getBean(ObjectDownloadUrlSigner.class)
                            .sign("s3://captus/clips/video.mp4");
                    assertThat(result.url()).startsWith("https://cdn.example.com/clips/video.mp4?");
                    assertThat(result.expiresAt()).isEqualTo(Instant.parse("2026-09-11T03:30:00Z"));
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://cdn.example.com", "https://cdn.example.com/prefix",
        "https://cdn.example.com?query=value", "https://cdn.example.com#fragment",
        "https://user@cdn.example.com", "https://cdn.example.com:443", "https:/missing-host"
    })
    void rejectsInvalidCloudFrontOrigin(String baseUrl) {
        assertThatThrownBy(() -> new CloudFrontProperties(
                true, URI.create(baseUrl), "key-id", Path.of("private.pem"), Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTTPS origin");
    }

    @Test
    void requiresCompleteConfigurationOnlyWhenEnabled() {
        assertThat(new CloudFrontProperties(false, null, null, null, null).enabled()).isFalse();
        assertThatThrownBy(() -> new CloudFrontProperties(
                true, BASE_URL, " ", Path.of("private.pem"), Duration.ofHours(1)))
                .hasMessageContaining("publicKeyId");
        assertThatThrownBy(() -> new CloudFrontProperties(
                true, BASE_URL, "key-id", null, Duration.ofHours(1)))
                .hasMessageContaining("privateKeyPath");
        assertThatThrownBy(() -> new CloudFrontProperties(
                true, BASE_URL, "key-id", Path.of("private.pem"), Duration.ZERO))
                .hasMessageContaining("urlExpiration");
    }

    private ApplicationContextRunner contextRunner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(ObjectStorageConfig.class, ObjectDownloadUrlSigner.class)
                .withBean(Clock.class, () -> CLOCK)
                .withPropertyValues(
                        "app.object-storage.bucket=captus",
                        "app.object-storage.region=ap-northeast-2",
                        "app.object-storage.presigned-url-expiration=1h");
    }

    private CloudFrontProperties properties(Path keyFile) {
        return new CloudFrontProperties(
                true, BASE_URL, "test-public-key-id", keyFile, Duration.ofHours(1));
    }

    private Path writePrivateKey() throws Exception {
        Path path = temporaryDirectory.resolve("private.pem");
        String body = Base64.getMimeEncoder(64, new byte[] {'\n'})
                .encodeToString(keyPair.getPrivate().getEncoded());
        Files.writeString(path, "-----BEGIN PRIVATE KEY-----\n" + body
                + "\n-----END PRIVATE KEY-----\n");
        return path;
    }

    private Map<String, String> query(String url) {
        return Arrays.stream(URI.create(url).getRawQuery().split("&"))
                .map(part -> part.split("=", 2))
                .collect(Collectors.toMap(parts -> parts[0],
                        parts -> URLDecoder.decode(parts[1], StandardCharsets.UTF_8)));
    }

    private boolean verifySignature(String resourceUrl, Instant expiresAt, String encodedSignature)
            throws Exception {
        String policy = "{\"Statement\":[{\"Resource\":\"" + resourceUrl
                + "\",\"Condition\":{\"DateLessThan\":{\"AWS:EpochTime\":"
                + expiresAt.getEpochSecond() + "}}}]}";
        Signature verifier = Signature.getInstance("SHA1withRSA");
        verifier.initVerify(keyPair.getPublic());
        verifier.update(policy.getBytes(StandardCharsets.UTF_8));
        return verifier.verify(Base64.getDecoder().decode(
                encodedSignature.replace('-', '+').replace('_', '=').replace('~', '/')));
    }
}
