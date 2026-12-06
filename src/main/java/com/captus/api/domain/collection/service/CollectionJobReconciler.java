package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.config.ClipWorkerProperties;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import java.time.Clock;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CollectionJobReconciler {

    private final CollectionJobRepository jobRepository;
    private final CollectionJobRequestDispatcher dispatcher;
    private final CollectionMessagingProperties properties;
    private final Clock clock;
    private final ClipWorkerProperties workerProperties;

    public CollectionJobReconciler(
            CollectionJobRepository jobRepository,
            CollectionJobRequestDispatcher dispatcher,
            CollectionMessagingProperties properties,
            Clock clock, ClipWorkerProperties workerProperties) {
        this.jobRepository = jobRepository;
        this.dispatcher = dispatcher;
        this.properties = properties;
        this.clock = clock;
        this.workerProperties = workerProperties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resumeQueuedJobs() {
        dispatchReadyJobs();
    }

    @Scheduled(fixedDelayString = "${app.collection.messaging.reconcile-interval:30s}")
    public void retryQueuedJobs() {
        dispatchReadyJobs();
    }

    private void dispatchReadyJobs() {
        if (workerProperties.recoveryEnabled()) {
            jobRepository.findRecoverableClipJobs(
                            clock.instant(), clock.instant().minus(properties.staleJobAfter()))
                    .forEach(dispatcher::dispatch);
        }
        jobRepository
                .findAllVodJobsReadyForDispatch()
                .forEach(dispatcher::dispatch);
        jobRepository
                .findAllStaleVodJobs(
                        clock.instant().minus(properties.staleJobAfter()))
                .forEach(dispatcher::dispatch);
    }
}
