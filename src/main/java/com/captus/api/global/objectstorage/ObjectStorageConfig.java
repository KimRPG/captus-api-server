package com.captus.api.global.objectstorage;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ObjectStorageProperties.class, CloudFrontProperties.class})
public class ObjectStorageConfig {

    @Bean
    public S3Client s3Client(ObjectStorageProperties properties) {
        S3ClientBuilder builder =
                S3Client.builder()
                        .region(Region.of(properties.region()))
                        .serviceConfiguration(
                                S3Configuration.builder()
                                        .pathStyleAccessEnabled(
                                                properties.pathStyleAccess())
                                        .build());

        if (properties.endpoint() == null) {
            builder.credentialsProvider(DefaultCredentialsProvider.builder().build());
        } else {
            builder.endpointOverride(properties.endpoint())
                    .credentialsProvider(
                            StaticCredentialsProvider.create(
                                    AwsBasicCredentials.create(
                                            properties.accessKey(), properties.secretKey())));
        }

        return builder.build();
    }

    @Bean
    public S3Presigner s3Presigner(ObjectStorageProperties properties) {
        S3Presigner.Builder builder =
                S3Presigner.builder()
                        .region(Region.of(properties.region()))
                        .serviceConfiguration(
                                S3Configuration.builder()
                                        .pathStyleAccessEnabled(
                                                properties.pathStyleAccess())
                                        .build());

        if (properties.endpoint() == null) {
            builder.credentialsProvider(DefaultCredentialsProvider.builder().build());
        } else {
            builder.endpointOverride(properties.endpoint())
                    .credentialsProvider(
                            StaticCredentialsProvider.create(
                                    AwsBasicCredentials.create(
                                            properties.accessKey(), properties.secretKey())));
        }

        return builder.build();
    }

    @Bean
    ObjectStorageClient objectStorageClient(
            S3Client s3Client, ObjectStorageProperties properties) {
        return new S3ObjectStorageClient(s3Client, properties);
    }
}
