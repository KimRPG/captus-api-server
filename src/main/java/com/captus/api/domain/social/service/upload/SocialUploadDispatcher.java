package com.captus.api.domain.social.service.upload;

import com.captus.api.domain.social.config.SocialUploadProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

@Component
public class SocialUploadDispatcher {
    private final SocialUploadQueue queue;
    private final SocialUploadWorker worker;
    private final SocialUploadStore store;
    private final SocialUploadProperties properties;
    private final ThreadPoolTaskExecutor executor;

    public SocialUploadDispatcher(
            SocialUploadQueue queue, SocialUploadWorker worker, SocialUploadStore store,
            SocialUploadProperties properties, @Qualifier("socialUploadExecutor") ThreadPoolTaskExecutor executor) {
        this.queue = queue;
        this.worker = worker;
        this.store = store;
        this.properties = properties;
        this.executor = executor;
    }

    @Scheduled(fixedDelayString = "${app.social.upload.poll-interval:5s}", scheduler = "socialUploadScheduler")
    public void dispatch() {
        if (!properties.enabled()) return;
        int idle = executor.getMaxPoolSize() - executor.getActiveCount();
        for (Long id : queue.claim(idle, properties.lease())) {
            try {
                executor.execute(() -> worker.run(id));
            } catch (TaskRejectedException exception) {
                // Lost the race for a thread; hand the claim back instead of waiting for the lease.
                store.failed(id, "social_upload_busy", true);
            }
        }
    }
}
