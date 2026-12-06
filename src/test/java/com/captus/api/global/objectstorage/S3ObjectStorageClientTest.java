package com.captus.api.global.objectstorage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Clock;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.env.StandardEnvironment;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Testcontainers
class S3ObjectStorageClientTest {

    private static final String BUCKET = "captus";
    private static final String ACCESS_KEY = "minio-test-user";
    private static final String SECRET_KEY = "minio-test-password";

    @Container
    static final GenericContainer<?> MINIO =
            new GenericContainer<>(
                            DockerImageName.parse(
                                    "minio/minio:RELEASE.2025-04-22T22-12-26Z"))
                    .withEnv("MINIO_ROOT_USER", ACCESS_KEY)
                    .withEnv("MINIO_ROOT_PASSWORD", SECRET_KEY)
                    .withCommand("server", "/data")
                    .withExposedPorts(9000);

    @Test
    void conditionalUploadDoesNotOverwriteExistingMinioObject() throws Exception {
        ObjectStorageProperties properties =
                new ObjectStorageProperties(
                        BUCKET,
                        "us-east-1",
                        URI.create(
                                "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000)),
                        ACCESS_KEY,
                        SECRET_KEY,
                        true,
                        Duration.ofHours(1));
        byte[] expected = "captus parquet bytes".getBytes(StandardCharsets.UTF_8);
        Path firstFile = Files.createTempFile("captus-object-storage-first-", ".bin");
        Path secondFile = Files.createTempFile("captus-object-storage-second-", ".bin");
        Path downloadedFile = Files.createTempFile("captus-object-storage-download-", ".bin");
        Files.write(firstFile, expected);
        Files.write(secondFile, "different bytes".getBytes(StandardCharsets.UTF_8));

        ObjectStorageConfig config = new ObjectStorageConfig();
        try (S3Client s3Client = config.s3Client(properties);
                S3Presigner presigner = config.s3Presigner(properties)) {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
            S3ObjectStorageClient objectStorageClient =
                    new S3ObjectStorageClient(s3Client, properties);
            StoredObject first = objectStorageClient.putIfAbsent("raw/test.bin", firstFile);
            StoredObject second = objectStorageClient.putIfAbsent("raw/test.bin", secondFile);
            objectStorageClient.download(BUCKET, "raw/test.bin", downloadedFile);
            byte[] readBytes = objectStorageClient.read(BUCKET, "raw/test.bin");

            ResponseBytes<GetObjectResponse> downloaded =
                    s3Client.getObject(
                            GetObjectRequest.builder()
                                    .bucket(BUCKET)
                                    .key("raw/test.bin")
                                    .build(),
                            ResponseTransformer.toBytes());

            assertThat(downloaded.asByteArray()).isEqualTo(expected);
            assertThat(Files.readAllBytes(downloadedFile)).isEqualTo(expected);
            assertThat(readBytes).isEqualTo(expected);
            assertThat(first)
                    .isEqualTo(new StoredObject(BUCKET, "raw/test.bin", expected.length));
            assertThat(second)
                    .isEqualTo(new StoredObject(BUCKET, "raw/test.bin", expected.length));

            PresignedObjectUrl presignedUrl =
                    new ObjectDownloadUrlSigner(presigner, properties,
                            new CloudFrontProperties(false, null, null, null, null),
                            Clock.systemUTC())
                            .sign("s3://captus/raw/test.bin");
            HttpResponse<byte[]> presignedDownload =
                    HttpClient.newHttpClient()
                            .send(
                                    HttpRequest.newBuilder(
                                                    URI.create(presignedUrl.url()))
                                            .GET()
                                            .build(),
                                    HttpResponse.BodyHandlers.ofByteArray());

            assertThat(presignedDownload.statusCode()).isEqualTo(200);
            assertThat(presignedDownload.body()).isEqualTo(expected);
            assertThat(URI.create(presignedUrl.url()).getPath())
                    .isEqualTo("/captus/raw/test.bin");
            assertThat(URI.create(presignedUrl.url()).getQuery())
                    .contains("X-Amz-Expires=3600");
        } finally {
            Files.deleteIfExists(firstFile);
            Files.deleteIfExists(secondFile);
            Files.deleteIfExists(downloadedFile);
        }
    }

    @Test
    void nonPreconditionS3FailurePropagatesWithoutHeadLookup() throws Exception {
        S3Client s3Client = mock(S3Client.class);
        ObjectStorageProperties properties =
                new ObjectStorageProperties(
                        BUCKET,
                        "us-east-1",
                        null,
                        "",
                        "",
                        false,
                        Duration.ofHours(1));
        Path file = Files.createTempFile("captus-object-storage-failure-", ".bin");
        S3Exception failure =
                (S3Exception)
                        S3Exception.builder()
                                .statusCode(500)
                                .awsErrorDetails(
                                        AwsErrorDetails.builder()
                                                .errorCode("InternalError")
                                                .build())
                                .message("storage failed")
                                .build();
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(failure);

        try {
            assertThatThrownBy(
                            () ->
                                    new S3ObjectStorageClient(s3Client, properties)
                                            .putIfAbsent("raw/test.bin", file))
                    .isSameAs(failure);
            verify(s3Client, never()).headObject(any(HeadObjectRequest.class));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void alreadyExistingResponseReturnsHeadMetadataAndUsesConditionalHeader() throws Exception {
        S3Client s3Client = mock(S3Client.class);
        ObjectStorageProperties properties =
                new ObjectStorageProperties(
                        BUCKET,
                        "us-east-1",
                        null,
                        "",
                        "",
                        false,
                        Duration.ofHours(1));
        Path file = Files.createTempFile("captus-object-storage-existing-", ".bin");
        S3Exception alreadyExists =
                (S3Exception)
                        S3Exception.builder()
                                .statusCode(409)
                                .awsErrorDetails(
                                        AwsErrorDetails.builder()
                                                .errorCode("AlreadyExists")
                                                .build())
                                .build();
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(alreadyExists);
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(123L).build());

        try {
            StoredObject stored =
                    new S3ObjectStorageClient(s3Client, properties)
                            .putIfAbsent("raw/test.bin", file);

            ArgumentCaptor<PutObjectRequest> request =
                    ArgumentCaptor.forClass(PutObjectRequest.class);
            verify(s3Client).putObject(request.capture(), any(RequestBody.class));
            assertThat(request.getValue().ifNoneMatch()).isEqualTo("*");
            assertThat(stored).isEqualTo(new StoredObject(BUCKET, "raw/test.bin", 123L));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void presignedDownloadRejectsInvalidOrDifferentBucketUri() {
        ObjectStorageProperties properties =
                new ObjectStorageProperties(
                        BUCKET,
                        "us-east-1",
                        URI.create("http://localhost:9000"),
                        ACCESS_KEY,
                        SECRET_KEY,
                        true,
                        Duration.ofHours(1));

        try (S3Presigner presigner = new ObjectStorageConfig().s3Presigner(properties)) {
            ObjectDownloadUrlSigner signer =
                    new ObjectDownloadUrlSigner(presigner, properties,
                            new CloudFrontProperties(false, null, null, null, null),
                            Clock.systemUTC());

            assertThatThrownBy(() -> signer.sign("https://captus/raw/test.bin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("S3 URI scheme must be s3");
            assertThatThrownBy(() -> signer.sign("s3://other/raw/test.bin"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("S3 URI bucket must match configured bucket");
            assertThatThrownBy(() -> signer.sign("s3://captus"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("S3 URI key must not be blank");
        }
    }

    @Test
    void declaresExactLocalStorageAndComposeConfiguration() throws Exception {
        Properties local = loadYaml("application.yaml");
        String compose = Files.readString(Path.of("compose.yaml"));

        assertThat(local)
                .containsEntry("app.object-storage.bucket", BUCKET)
                .containsEntry("app.object-storage.region", "us-east-1")
                .containsEntry("app.object-storage.endpoint", "http://localhost:9000")
                .containsEntry("app.object-storage.presigned-url-expiration", "1h");
        assertThat(local.get("app.object-storage.path-style-access")).isEqualTo(true);
        assertThat(compose)
                .contains("9000:9000")
                .contains("9001:9001")
                .contains(BUCKET)
                .contains("minio-data:/data")
                .contains("minio/mc:");
    }

    @Test
    void effectiveProductionConfigUsesDefaultCredentialChain() {
        productionContext()
                .run(
                        context -> {
                            assertThat(context.getStartupFailure()).isNull();
                            ObjectStorageProperties properties =
                                    context.getBean(ObjectStorageProperties.class);
                            S3Client s3Client = context.getBean(S3Client.class);

                            assertThat(properties.bucket()).isEqualTo("captus-chat-production");
                            assertThat(properties.region()).isEqualTo("ap-northeast-2");
                            assertThat(properties.endpoint()).isNull();
                            assertThat(properties.accessKey()).isBlank();
                            assertThat(properties.secretKey()).isBlank();
                            assertThat(properties.pathStyleAccess()).isFalse();
                            assertThat(properties.presignedUrlExpiration())
                                    .isEqualTo(Duration.ofHours(1));
                            assertThat(s3Client.serviceClientConfiguration().credentialsProvider())
                                    .isInstanceOf(DefaultCredentialsProvider.class);
                        });
    }

    @Test
    void localEndpointRejectsBlankStaticCredentials() {
        assertThatThrownBy(
                        () ->
                                new ObjectStorageProperties(
                                        BUCKET,
                                        "us-east-1",
                                        URI.create("http://localhost:9000"),
                                        " ",
                                        SECRET_KEY,
                                        true,
                                        Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("accessKey must not be blank");
        assertThatThrownBy(
                        () ->
                                new ObjectStorageProperties(
                                        BUCKET,
                                        "us-east-1",
                                        URI.create("http://localhost:9000"),
                                        ACCESS_KEY,
                                        " ",
                                        true,
                                        Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("secretKey must not be blank");
        assertThatThrownBy(
                        () ->
                                new ObjectStorageProperties(
                                        BUCKET,
                                        "us-east-1",
                                        null,
                                        "",
                                        "",
                                        false,
                                        Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("presignedUrlExpiration must be positive");
    }

    private Properties loadYaml(String resourceName) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource(resourceName));
        return factory.getObject();
    }

    private ApplicationContextRunner productionContext() {
        return new ApplicationContextRunner()
                .withInitializer(
                        context -> {
                            context.getEnvironment().setActiveProfiles("prod");
                            context.getEnvironment()
                                    .getPropertySources()
                                    .remove(
                                            StandardEnvironment
                                                    .SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                        })
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "CHAT_ARCHIVE_BUCKET=captus-chat-production",
                        "AWS_REGION=ap-northeast-2")
                .withUserConfiguration(ObjectStorageConfig.class);
    }
}
