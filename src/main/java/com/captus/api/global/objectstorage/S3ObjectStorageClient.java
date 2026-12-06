package com.captus.api.global.objectstorage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lombok.RequiredArgsConstructor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@RequiredArgsConstructor
public class S3ObjectStorageClient implements ObjectStorageClient {

    private final S3Client s3Client;
    private final ObjectStorageProperties properties;

    @Override
    public StoredObject putIfAbsent(String key, Path file) {
        try {
            long sizeBytes = Files.size(file);
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(properties.bucket())
                            .key(key)
                            .ifNoneMatch("*")
                            .build(),
                    RequestBody.fromFile(file));
            return new StoredObject(properties.bucket(), key, sizeBytes);
        } catch (S3Exception exception) {
            if (!isAlreadyExistingObject(exception)) {
                throw exception;
            }
            long existingSize =
                    s3Client.headObject(
                                    HeadObjectRequest.builder()
                                            .bucket(properties.bucket())
                                            .key(key)
                                            .build())
                            .contentLength();
            return new StoredObject(properties.bucket(), key, existingSize);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @Override
    public void download(String bucket, String key, Path destination) {
        try (ResponseInputStream<GetObjectResponse> input =
                s3Client.getObject(
                        GetObjectRequest.builder()
                                .bucket(bucket)
                                .key(key)
                                .build())) {
            Files.copy(input, destination, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @Override
    public byte[] read(String bucket, String key) {
        return s3Client
                .getObjectAsBytes(
                        GetObjectRequest.builder().bucket(bucket).key(key).build())
                .asByteArray();
    }

    private boolean isAlreadyExistingObject(S3Exception exception) {
        String errorCode =
                exception.awsErrorDetails() == null
                        ? null
                        : exception.awsErrorDetails().errorCode();
        return exception.statusCode() == 412
                || "PreconditionFailed".equals(errorCode)
                || "AlreadyExists".equals(errorCode);
    }
}
