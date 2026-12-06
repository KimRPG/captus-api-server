package com.captus.api.domain.collection.service;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.config.ClipWorkerProperties;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CollectionJobReconcilerTest {

    private static final Instant NOW = Instant.parse("2026-08-06T01:35:10Z");

    @Mock private CollectionJobRepository jobRepository;
    @Mock private CollectionJobRequestDispatcher dispatcher;

    @Test
    void retriesUnpublishedQueuedVodJobs() {
        CollectionJob job = CollectionJob.builder().build();
        when(jobRepository.findAllVodJobsReadyForDispatch())
                .thenReturn(List.of(job));
        CollectionJobReconciler reconciler =
                new CollectionJobReconciler(
                        jobRepository,
                        dispatcher,
                        properties(),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        new ClipWorkerProperties(null, null, false, null));

        reconciler.retryQueuedJobs();

        verify(dispatcher).dispatch(job);
    }

    @Test
    void doesNotDispatchWhenNoUnpublishedOrStaleJobsExist() {
        CollectionJobReconciler reconciler =
                new CollectionJobReconciler(
                        jobRepository,
                        dispatcher,
                        properties(),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        new ClipWorkerProperties(null, null, false, null));

        reconciler.resumeQueuedJobs();
        for (int check = 0; check < 11; check++) {
            reconciler.retryQueuedJobs();
        }

        verifyNoInteractions(dispatcher);
    }

    @Test
    void republishesActiveVodJobsWithoutRecentRequestOrEvent() {
        CollectionJob job = CollectionJob.builder().build();
        Instant inactiveBefore = NOW.minus(Duration.ofMinutes(15));
        when(jobRepository.findAllStaleVodJobs(inactiveBefore))
                .thenReturn(List.of(job));
        CollectionJobReconciler reconciler =
                new CollectionJobReconciler(
                        jobRepository,
                        dispatcher,
                        properties(),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        new ClipWorkerProperties(null, null, false, null));

        reconciler.retryQueuedJobs();

        verify(dispatcher).dispatch(job);
    }

    @Test
    void dispatchesExpiredAndUnclaimedClipJobsWhenRecoveryEnabled() {
        CollectionJob job = CollectionJob.builder().build();
        when(jobRepository.findRecoverableClipJobs(NOW, NOW.minusSeconds(900)))
                .thenReturn(List.of(job));
        CollectionJobReconciler reconciler = new CollectionJobReconciler(
                jobRepository, dispatcher, properties(), Clock.fixed(NOW, ZoneOffset.UTC),
                new ClipWorkerProperties(null, null, true, null));

        reconciler.retryQueuedJobs();

        verify(dispatcher).dispatch(job);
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
