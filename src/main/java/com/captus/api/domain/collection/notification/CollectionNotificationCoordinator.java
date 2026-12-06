package com.captus.api.domain.collection.notification;

import com.captus.api.domain.collection.dto.PipelineBroadcastPayload;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.service.CollectionRequestResult;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.stream.service.StreamQueryService;
import com.captus.api.global.notification.webex.WebexNotificationConfig;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import com.captus.api.global.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class CollectionNotificationCoordinator {

    private final WebexCollectionNotifier notifier;
    private final WebexNotificationProperties properties;
    private final CollectionJobRepository jobRepository;
    private final StreamQueryService streamQueryService;
    private final TaskScheduler taskScheduler;
    private final Clock clock;
    private final Map<RequestKey, PendingNotification> pendingNotifications =
            new HashMap<>();

    public CollectionNotificationCoordinator(
            WebexCollectionNotifier notifier,
            WebexNotificationProperties properties,
            CollectionJobRepository jobRepository,
            StreamQueryService streamQueryService,
            @Qualifier(WebexNotificationConfig.SCHEDULER_BEAN_NAME)
                    TaskScheduler taskScheduler,
            Clock clock) {
        this.notifier = notifier;
        this.properties = properties;
        this.jobRepository = jobRepository;
        this.streamQueryService = streamQueryService;
        this.taskScheduler = taskScheduler;
        this.clock = clock;
    }

    public void requested(
            AuthenticatedUser user, CollectionRequestResult result) {
        if (!properties.enabled()) {
            return;
        }
        CollectionNotificationContext context =
                CollectionNotificationContext.from(user, result);

        if (result.job().getStatus() == CollectionJobStatus.SUCCESS) {
            notifier.notifyCompleted(context, findBroadcast(result.job()));
            return;
        }
        scheduleTimeout(context);
    }

    public void completed(UUID jobId, PipelineBroadcastPayload broadcast) {
        if (!properties.enabled()) {
            return;
        }
        List<PendingNotification> completedNotifications =
                removePendingNotifications(jobId);
        CollectionBroadcastDetails details =
                CollectionBroadcastDetails.from(broadcast);
        completedNotifications.forEach(
                pending -> notifier.notifyCompleted(pending.context(), details));
    }

    private synchronized void scheduleTimeout(
            CollectionNotificationContext context) {
        RequestKey key = new RequestKey(context.jobId(), context.userId());
        if (pendingNotifications.containsKey(key)) {
            return;
        }
        Instant deadline = clock.instant().plus(properties.completionTimeout());
        try {
            ScheduledFuture<?> future =
                    taskScheduler.schedule(() -> handleTimeout(key), deadline);
            if (future == null) {
                log.warn(
                        "Webex notification timeout was not scheduled for job {}",
                        context.jobId());
                return;
            }
            pendingNotifications.put(
                    key, new PendingNotification(context, future));
        } catch (TaskRejectedException exception) {
            log.warn(
                    "Webex notification timeout task rejected for job {}",
                    context.jobId());
        }
    }

    private void handleTimeout(RequestKey key) {
        PendingNotification pending;
        synchronized (this) {
            pending = pendingNotifications.remove(key);
        }
        if (pending == null) {
            return;
        }

        CollectionJob job = jobRepository.findById(key.jobId()).orElse(null);
        if (job != null && job.getStatus() == CollectionJobStatus.SUCCESS) {
            notifier.notifyCompleted(pending.context(), findBroadcast(job));
            return;
        }
        notifier.notifyTimedOut(
                pending.context(), job, properties.completionTimeout());
    }

    private synchronized List<PendingNotification> removePendingNotifications(
            UUID jobId) {
        List<PendingNotification> removed = new ArrayList<>();
        pendingNotifications.entrySet().removeIf(
                entry -> {
                    if (!entry.getKey().jobId().equals(jobId)) {
                        return false;
                    }
                    entry.getValue().future().cancel(false);
                    removed.add(entry.getValue());
                    return true;
                });
        return removed;
    }

    private CollectionBroadcastDetails findBroadcast(CollectionJob job) {
        return streamQueryService
                .findBroadcastInfo(job.getPlatform(), job.getTargetId())
                .map(CollectionBroadcastDetails::from)
                .orElseGet(CollectionBroadcastDetails::unavailable);
    }

    private record RequestKey(UUID jobId, Long userId) {}

    private record PendingNotification(
            CollectionNotificationContext context,
            ScheduledFuture<?> future) {}
}
