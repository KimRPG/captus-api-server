package com.captus.api.domain.channelmonitor.service;

import com.captus.api.domain.channel.service.ChannelProvisioner;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorResponse;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorVideoResponse;
import com.captus.api.domain.channelmonitor.repository.ChannelMonitorRepository;
import com.captus.api.domain.channelmonitor.notification.WebexChannelMonitorNotifier.Registered;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.service.CollectionJobRegistrationService;
import com.captus.api.domain.collection.service.CollectionRequestResult;
import com.captus.api.domain.collection.service.CollectionTarget;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.user.service.UserLockService;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.domain.user.type.OauthProvider;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ChannelMonitorService {

    private static final Duration POLL_INTERVAL = Duration.ofMinutes(5);
    private static final Duration POLL_LEASE = Duration.ofMinutes(2);
    private static final Duration RETRY_DELAY = Duration.ofMinutes(1);
    private static final int MAX_REQUEST_ATTEMPTS = 5;
    private static final int REQUESTS_PER_TICK = 4;

    private final ChannelMonitorRepository repository;
    private final UserQueryService users;
    private final UserLockService userLockService;
    private final ChannelProvisioner channels;
    private final CollectionJobRegistrationService jobs;
    private final CollectionMetrics metrics;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    @Value("${app.channel-monitor.max-outstanding-jobs:10}")
    private int maxOutstandingJobs;

    @Transactional
    public ChannelMonitorResponse subscribe(Long userId, OauthProvider platform) {
        if (platform != OauthProvider.CHZZK && platform != OauthProvider.SOOP) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "streaming_login_required");
        }
        userLockService.lock(userId);
        var accounts = users.findOauthAccounts(userId, platform);
        if (accounts.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "channel_login_account_not_found");
        if (accounts.size() != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "multiple_channel_login_accounts");
        var account = accounts.getFirst();
        var channel = channels.provision(StreamingPlatform.valueOf(platform.name()), account.getProviderId(),
                account.getUser().getNickname());
        boolean registered = repository.list(userId).stream()
                .anyMatch(monitor -> monitor.channelId().equals(channel.getId()));
        Long id = repository.register(channel.getId(), userId, clock.instant());
        var monitor = repository.find(id, false).orElseThrow();
        if (!registered) events.publishEvent(new Registered(monitor));
        return monitor;
    }

    @Transactional(readOnly = true)
    public List<ChannelMonitorResponse> list(Long userId) {
        return repository.list(userId);
    }

    @Transactional
    public ChannelMonitorResponse setEnabled(Long id, Long userId, boolean enabled) {
        requireOwner(id, userId);
        userLockService.lock(userId);
        repository.find(id, true).orElseThrow();
        if (enabled && !repository.hasLoginAccount(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "channel_login_account_required");
        }
        repository.setEnabled(id, enabled, clock.instant());
        return repository.find(id, false).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<ChannelMonitorVideoResponse> videos(Long id, Long userId, Long beforeId, int size) {
        requireOwner(id, userId);
        if (size < 1 || size > 100 || (beforeId != null && beforeId < 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid_pagination");
        }
        return repository.videos(id, beforeId, MAX_REQUEST_ATTEMPTS, size);
    }

    private void requireOwner(Long id, Long userId) {
        repository.find(id, false).filter(monitor -> monitor.userId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "channel_monitor_not_found"));
    }

    @Transactional
    public Optional<ChannelMonitorResponse> claim() {
        Instant now = clock.instant();
        return repository.claim(now, now.plus(POLL_LEASE), UUID.randomUUID());
    }

    @Transactional
    public void acceptPage(ChannelMonitorResponse claimed, ChannelVideoPage page) {
        var current = repository.find(claimed.id(), true).orElse(null);
        Instant now = clock.instant();
        if (current == null || !current.enabled() || !Objects.equals(current.leaseToken(), claimed.leaseToken())
                || current.leaseExpiresAt() == null || !current.leaseExpiresAt().isAfter(now)) return;
        for (var video : page.videos()) {
            repository.saveVideo(current.id(), video, now, !video.publishedAt().isBefore(current.startedAt()));
        }
        boolean finished = !page.hasNext() || (page.newestPublishedAt() != null
                && page.newestPublishedAt().isBefore(current.startedAt())
                && !repository.hasUnsubmittedVideosAtOrBefore(current.id(), page.newestPublishedAt()));
        repository.finishPage(current.id(), finished ? 0 : current.scanPage() + 1, now,
                finished ? now.plus(POLL_INTERVAL) : now);
    }

    @Transactional
    public void pollFailed(ChannelMonitorResponse monitor) {
        repository.pollFailed(monitor.id(), monitor.leaseToken(), clock.instant().plus(RETRY_DELAY));
    }

    @Transactional(readOnly = true)
    public List<Long> pending() {
        return repository.pendingVideos(clock.instant(), MAX_REQUEST_ATTEMPTS, REQUESTS_PER_TICK);
    }

    @Transactional
    public Optional<CollectionRequestResult> submit(Long videoId) {
        // Serialize admission across instances so the shared automatic-job limit cannot be exceeded.
        repository.lockDispatch();
        var video = repository.video(videoId, false).orElse(null);
        if (video == null || video.jobId() != null) return Optional.empty();
        var monitor = repository.find(video.monitorId(), false).orElse(null);
        if (monitor == null || !monitor.enabled()) return Optional.empty();
        userLockService.lock(monitor.userId());
        monitor = repository.find(monitor.id(), true).orElseThrow();
        if (!monitor.enabled()) return Optional.empty();
        video = repository.video(videoId, true).orElseThrow();
        if (video.jobId() != null || Boolean.TRUE.equals(video.adult()) || !video.ready() || video.attempts() >= MAX_REQUEST_ATTEMPTS
                || video.nextRequestAt().isAfter(clock.instant())) return Optional.empty();

        var target = new CollectionTarget(CollectionType.VOD, monitor.platform(), video.platformVideoId(), video.url());
        var reusable = jobs.findReusableAutomatic(target, CollectionJobKind.CLIP, monitor.userId());
        CollectionRequestResult result;
        if (reusable.isPresent()) {
            result = reusable.get();
        } else {
            if (repository.outstandingJobs() >= maxOutstandingJobs) {
                repository.defer(videoId, clock.instant().plus(RETRY_DELAY));
                return Optional.empty();
            }
            result = jobs.registerAutomatic(target, CollectionJobKind.CLIP, monitor.userId());
        }
        repository.attach(videoId, result.job().getId());
        metrics.recordRequest(CollectionJobKind.CLIP);
        return Optional.of(result);
    }

    @Transactional
    public void failed(Long videoId) {
        repository.requestFailed(videoId, clock.instant().plus(RETRY_DELAY));
    }
}
