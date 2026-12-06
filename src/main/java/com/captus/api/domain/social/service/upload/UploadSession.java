package com.captus.api.domain.social.service.upload;

// Durable per-upload state a publisher uses to resume after crashes or retries.
public interface UploadSession {
    String resumeUri();

    void resumeUriCreated(String uri);

    void resumeUriExpired();

    void progressed(long sentBytes, long totalBytes);
}
