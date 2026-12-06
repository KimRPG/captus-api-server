package com.captus.api.domain.social.service.upload;

import com.captus.api.domain.render.service.RenderJobService;
import com.captus.api.domain.social.config.SocialUploadProperties;
import com.captus.api.domain.social.entity.SocialUpload;
import com.captus.api.domain.social.notification.WebexYoutubeNotifier.VideoUploaded;
import com.captus.api.domain.social.repository.SocialUploadRepository;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.domain.social.type.SocialVideoVisibility;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

// Short transactions around a long-running upload; every write is ignored once the row
// is no longer UPLOADING (for example after its lease was taken over).
@Component
@RequiredArgsConstructor
public class SocialUploadStore {
    private static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(30);

    private final SocialUploadRepository uploads;
    private final RenderJobService renderJobs;
    private final SocialUploadProperties properties;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;

    public record Work(
            Long id, UUID renderJobId, Long connectionId, SocialProvider provider, String title,
            String description, SocialVideoVisibility visibility, boolean madeForKids,
            String region, String bucket, String key) {}

    @Transactional(readOnly = true)
    public Optional<Work> work(Long id) {
        return uploads.findById(id).filter(SocialUpload::running).flatMap(upload ->
                renderJobs.output(upload.getRenderJobId()).map(job -> new Work(
                        upload.getId(), upload.getRenderJobId(), upload.getSocialConnectionId(),
                        upload.getProvider(), upload.getTitle(), upload.getDescription(),
                        upload.getVisibility(), upload.isMadeForKids(), job.region(), job.bucketName(), job.outKey())));
    }

    public UploadSession session(Long id) {
        return new UploadSession() {
            @Override
            public String resumeUri() { return read(id); }

            @Override
            public void resumeUriCreated(String uri) { update(id, upload -> upload.resumeUri(uri)); }

            @Override
            public void resumeUriExpired() { update(id, upload -> upload.resumeUri(null)); }

            @Override
            public void progressed(long sent, long total) {
                update(id, upload -> upload.progressed(
                        (double) sent / total, clock.instant().plus(properties.lease())));
            }
        };
    }

    @Transactional
    public void published(Long id, PublishedVideo video) {
        uploads.findById(id).filter(SocialUpload::running)
                .ifPresent(upload -> {
                    upload.published(video.remoteId(), video.url(), clock.instant());
                    if (upload.getProvider() == SocialProvider.YOUTUBE) {
                        events.publishEvent(new VideoUploaded(
                                upload.getUserId(), upload.getId(), upload.getSocialConnectionId(),
                                upload.getTitle(), upload.getVideoUrl()));
                    }
                });
    }

    @Transactional
    public void failed(Long id, String code, boolean retryable) {
        uploads.findById(id).filter(SocialUpload::running).ifPresent(upload -> {
            if (retryable && upload.getAttempts() < properties.maxAttempts()) {
                upload.retryLater(code, clock.instant().plus(backoff(upload.getAttempts())));
            } else {
                upload.failed(code);
            }
        });
    }

    // The session callbacks run inside this bean, where @Transactional proxies do not apply.
    private String read(Long id) {
        return transactions.execute(status -> uploads.findById(id).map(SocialUpload::resumeUri).orElse(null));
    }

    private void update(Long id, Consumer<SocialUpload> change) {
        transactions.executeWithoutResult(status -> uploads.findById(id).filter(SocialUpload::running).ifPresent(change));
    }

    private Duration backoff(int attempts) {
        Duration delay = properties.retryDelay().multipliedBy(1L << Math.min(attempts - 1, 10));
        return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
    }
}
