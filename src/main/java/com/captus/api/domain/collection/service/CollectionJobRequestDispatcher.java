package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.messaging.CollectionJobRequestPublisher;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.notification.CollectionRequestPublished;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class CollectionJobRequestDispatcher {

    private final CollectionJobRequestPublisher publisher;
    private final CollectionJobStateService stateService;
    private final CollectionMessagingProperties properties;
    private final CollectionMetrics collectionMetrics;
    private final ApplicationEventPublisher events;
    private final Executor publicationExecutor;

    public CollectionJobRequestDispatcher(
            CollectionJobRequestPublisher publisher,
            CollectionJobStateService stateService,
            CollectionMessagingProperties properties,
            CollectionMetrics collectionMetrics,
            ApplicationEventPublisher events,
            @Qualifier("collectionPublicationExecutor") Executor publicationExecutor) {
        this.publisher = publisher;
        this.stateService = stateService;
        this.properties = properties;
        this.collectionMetrics = collectionMetrics;
        this.events = events;
        this.publicationExecutor = publicationExecutor;
    }

    public void dispatch(CollectionJob job) {
        CollectionJobDispatchReservation reservation =
                stateService.reserveDispatchAttempt(job.getId(), properties);
        if (reservation == null) {
            return;
        }
        var reservedJob = reservation.job();
        var publishedEvent = new CollectionRequestPublished(reservedJob.getId(), reservedJob.getJobKind(),
                reservedJob.getPlatform(), reservedJob.getTargetId(), reservedJob.getTargetUrl(),
                reservedJob.isAutomaticallyRequested(), reservation.republished());
        try {
            publisher.publish(reservation.job())
                    .handleAsync(
                            (ignored, exception) -> {
                                if (exception == null) {
                                    recordPublication(reservation, publishedEvent);
                                } else {
                                    collectionMetrics.recordDispatchFailure(publishedEvent.jobKind());
                                    log.warn("Failed to publish collection job request {}", publishedEvent.jobId(), exception);
                                }
                                return null;
                            }, publicationExecutor)
                    .exceptionally(exception -> {
                        log.error("Failed to handle publication result for collection job {}", publishedEvent.jobId(), exception);
                        return null;
                    });
        } catch (RuntimeException exception) {
            collectionMetrics.recordDispatchFailure(job.getJobKind());
            log.warn(
                    "Failed to prepare collection job request {}",
                    job.getId(),
                    exception);
        }
    }

    private void recordPublication(
            CollectionJobDispatchReservation reservation, CollectionRequestPublished publishedEvent) {
        try {
            stateService.markRequestPublished(publishedEvent.jobId(), reservation.reservationId(), properties);
        } finally {
            // RabbitMQ confirmed even if a worker already claimed or DB confirmation failed.
            events.publishEvent(publishedEvent);
        }
    }
}
