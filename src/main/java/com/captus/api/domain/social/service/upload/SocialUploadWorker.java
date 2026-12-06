package com.captus.api.domain.social.service.upload;

import com.captus.api.domain.social.service.SocialAccessTokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class SocialUploadWorker {
    private final SocialUploadStore store;
    private final SocialVideoPublishers publishers;
    private final SocialAccessTokenService tokens;
    private final RenderVideoSources sources;

    public void run(Long uploadId) {
        var work = store.work(uploadId).orElse(null);
        if (work == null) return;
        try {
            if (work.connectionId() == null) throw new SocialUploadException("social_connection_not_found", false);
            if (work.key() == null) throw new SocialUploadException("render_output_missing", false);
            var publisher = publishers.get(work.provider());
            var request = new PublishRequest(tokens.accessToken(work.connectionId()), work.title(),
                    work.description(), work.visibility(), work.madeForKids());
            var video = publisher.publish(request, sources.open(work.region(), work.bucket(), work.key()), store.session(uploadId));
            store.published(uploadId, video);
        } catch (SocialUploadException exception) {
            if ("social_access_token_rejected".equals(exception.code())) tokens.expire(work.connectionId());
            store.failed(uploadId, exception.code(), exception.retryable());
        } catch (RuntimeException exception) {
            // Provider and storage errors may echo URLs or tokens; log only opaque identifiers.
            log.warn("Social upload deferred: uploadId={}, error={}", uploadId, exception.getClass().getSimpleName());
            store.failed(uploadId, "social_upload_failed", true);
        }
    }
}
