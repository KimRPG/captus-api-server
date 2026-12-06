package com.captus.api.domain.collection.service;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.messaging.CollectionJobRequestPublisher;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CollectionJobRequestDispatcherTest {

    @Mock private CollectionJobRequestPublisher publisher;
    @Mock private CollectionJobStateService stateService;
    @Mock private CollectionMetrics collectionMetrics;
    @Mock private org.springframework.context.ApplicationEventPublisher events;

    @Test
    void schedulesDatabaseUpdateAfterBrokerConfirm() {
        CollectionJob job = job();
        UUID reservationId = UUID.randomUUID();
        when(stateService.reserveDispatchAttempt(job.getId(), properties()))
                .thenReturn(new CollectionJobDispatchReservation(job, reservationId, false));
        var confirmed = new CompletableFuture<Void>();
        when(publisher.publish(job)).thenReturn(confirmed);
        var pendingTasks = new ArrayDeque<Runnable>();
        CollectionJobRequestDispatcher dispatcher =
                new CollectionJobRequestDispatcher(
                        publisher, stateService, properties(), collectionMetrics, events, pendingTasks::add);

        dispatcher.dispatch(job);
        confirmed.complete(null);
        verify(stateService, never()).markRequestPublished(job.getId(), reservationId, properties());
        verifyNoInteractions(events);
        pendingTasks.remove().run();

        verify(stateService).reserveDispatchAttempt(job.getId(), properties());
        verify(stateService).markRequestPublished(job.getId(), reservationId, properties());
        verifyNoInteractions(collectionMetrics);
        verify(events).publishEvent(new com.captus.api.domain.collection.notification.CollectionRequestPublished(
                job.getId(), job.getJobKind(), job.getPlatform(), job.getTargetId(), job.getTargetUrl(), false, false));
    }

    @Test
    void leavesJobUnpublishedWhenBrokerPublishFails() {
        CollectionJob job = job();
        UUID reservationId = UUID.randomUUID();
        when(stateService.reserveDispatchAttempt(job.getId(), properties()))
                .thenReturn(new CollectionJobDispatchReservation(job, reservationId, false));
        when(publisher.publish(job))
                .thenReturn(
                        CompletableFuture.failedFuture(
                                new IllegalStateException("broker unavailable")));
        CollectionJobRequestDispatcher dispatcher =
                new CollectionJobRequestDispatcher(
                        publisher, stateService, properties(), collectionMetrics, events, Runnable::run);

        dispatcher.dispatch(job);

        verify(stateService).reserveDispatchAttempt(job.getId(), properties());
        verify(stateService, never()).markRequestPublished(job.getId(), reservationId, properties());
        verify(collectionMetrics).recordDispatchFailure(job.getJobKind());
        verifyNoInteractions(events);
    }

    @Test
    void doesNotPublishAfterDispatchAttemptLimit() {
        CollectionJob job = job();
        UUID reservationId = UUID.randomUUID();
        when(stateService.reserveDispatchAttempt(job.getId(), properties())).thenReturn(null);
        CollectionJobRequestDispatcher dispatcher =
                new CollectionJobRequestDispatcher(
                        publisher, stateService, properties(), collectionMetrics, events, Runnable::run);

        dispatcher.dispatch(job);

        verifyNoInteractions(publisher, collectionMetrics);
        verify(stateService, never()).markRequestPublished(job.getId(), reservationId, properties());
    }

    @Test
    void confirmedPublicationIsNotLostWhenDatabaseConfirmationFails() {
        CollectionJob job = job();
        UUID reservationId = UUID.randomUUID();
        when(stateService.reserveDispatchAttempt(job.getId(), properties()))
                .thenReturn(new CollectionJobDispatchReservation(job, reservationId, true));
        when(publisher.publish(job)).thenReturn(CompletableFuture.completedFuture(null));
        org.mockito.Mockito.doThrow(new IllegalStateException("database unavailable"))
                .when(stateService).markRequestPublished(job.getId(), reservationId, properties());
        var dispatcher = new CollectionJobRequestDispatcher(publisher, stateService, properties(), collectionMetrics, events, Runnable::run);

        dispatcher.dispatch(job);

        verify(events).publishEvent(new com.captus.api.domain.collection.notification.CollectionRequestPublished(
                job.getId(), job.getJobKind(), job.getPlatform(), job.getTargetId(), job.getTargetUrl(), false, true));
    }

    private CollectionJob job() {
        return CollectionJob.builder().id(UUID.randomUUID()).build();
    }

    private CollectionMessagingProperties properties() {
        return new CollectionMessagingProperties(
                new CollectionMessagingProperties.Queues(
                        "chat.job.request",
                        "chat.job.event",
                        "clip.job.request",
                        "clip.job.event",
                        "collection.chat.analysis",
                        "collection.job.event.dlq"),
                Duration.ofSeconds(30),
                Duration.ofMinutes(1),
                Duration.ofMinutes(15),
                10);
    }
}
