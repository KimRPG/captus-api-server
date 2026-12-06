package com.captus.api.domain.social.service.upload;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

// Render outputs live in the Remotion bucket on AWS, not in app object storage (MinIO locally),
// so they get their own clients per render region. Ranged reads keep one chunk in memory.
@Component
public class RenderVideoSources implements DisposableBean {
    private final AwsCredentialsProvider credentials = DefaultCredentialsProvider.builder().build();
    private final Map<String, S3Client> clients = new ConcurrentHashMap<>();

    public VideoSource open(String region, String bucket, String key) {
        S3Client s3 = clients.computeIfAbsent(region, name ->
                S3Client.builder().region(Region.of(name)).credentialsProvider(credentials).build());
        return new S3VideoSource(s3, bucket, key);
    }

    @Override
    public void destroy() {
        clients.values().forEach(S3Client::close);
    }

    private static final class S3VideoSource implements VideoSource {
        private final S3Client s3;
        private final String bucket;
        private final String key;
        private Long size;

        S3VideoSource(S3Client s3, String bucket, String key) {
            this.s3 = s3;
            this.bucket = bucket;
            this.key = key;
        }

        @Override
        public long size() {
            if (size == null) {
                size = call(() -> s3.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build())
                        .contentLength());
            }
            return size;
        }

        @Override
        public String contentType() { return "video/mp4"; }

        @Override
        public byte[] read(long offset, int length) {
            String range = "bytes=" + offset + "-" + (offset + length - 1);
            return call(() -> s3.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(bucket).key(key).range(range).build()).asByteArray());
        }

        // Missing files and denied access will not fix themselves; other S3 errors are retried.
        private static <T> T call(Supplier<T> request) {
            try {
                return request.get();
            } catch (NoSuchKeyException exception) {
                throw new SocialUploadException("render_output_missing", false);
            } catch (S3Exception exception) {
                if (exception.statusCode() == 404) throw new SocialUploadException("render_output_missing", false);
                if (exception.statusCode() == 403) throw new SocialUploadException("render_output_forbidden", false);
                throw exception;
            } catch (SdkClientException exception) {
                // Usually missing or expired credentials (for example an expired local SSO session).
                throw new SocialUploadException("render_storage_unavailable", true);
            }
        }
    }
}
