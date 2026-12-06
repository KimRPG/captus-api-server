package com.captus.api.domain.collection.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class CollectionMetricsTest {

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void recordsCollectionRequestAndCurrentJobCount() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CollectionJobRepository repository = mock(CollectionJobRepository.class);
        when(repository.countByJobKindAndStatus(
                        CollectionJobKind.CLIP,
                        CollectionJobStatus.ANALYZING))
                .thenReturn(3L);
        CollectionMetrics metrics = new CollectionMetrics(registry, repository);

        metrics.recordRequest(CollectionJobKind.CLIP);

        assertThat(
                        registry.get("captus.api.collection.requests")
                                .tag("kind", "CLIP")
                                .counter()
                                .count())
                .isEqualTo(1.0);
        assertThat(
                        registry.get("captus.api.jobs.current")
                                .tag("kind", "CLIP")
                                .tag("status", "ANALYZING")
                                .gauge()
                                .value())
                .isEqualTo(3.0);
    }

    @Test
    void recordsTerminalJobOnlyAfterTransactionCommit() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CollectionMetrics metrics =
                new CollectionMetrics(
                        registry, mock(CollectionJobRepository.class));
        CollectionJob job = completedJob();
        TransactionSynchronizationManager.initSynchronization();

        metrics.recordTerminalTransition(
                job, CollectionJobStatus.ANALYZING);

        assertThat(registry.find("captus.api.jobs.completed").counter())
                .isNull();
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);

        assertThat(
                        registry.get("captus.api.jobs.completed")
                                .tag("kind", "CLIP")
                                .tag("result", "SUCCESS")
                                .counter()
                                .count())
                .isEqualTo(1.0);
        assertThat(
                        registry.get("captus.api.job.duration")
                                .tag("kind", "CLIP")
                                .tag("result", "SUCCESS")
                                .timer()
                                .count())
                .isEqualTo(1L);
    }

    @Test
    void doesNotRecordTerminalJobWhenTransactionRollsBack() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CollectionMetrics metrics =
                new CollectionMetrics(
                        registry, mock(CollectionJobRepository.class));
        TransactionSynchronizationManager.initSynchronization();

        metrics.recordTerminalTransition(
                completedJob(), CollectionJobStatus.ANALYZING);
        TransactionSynchronizationManager.clearSynchronization();

        assertThat(registry.find("captus.api.jobs.completed").counter())
                .isNull();
    }

    @Test
    void boundsUnknownMessagingEventTypeCardinality() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CollectionMetrics metrics =
                new CollectionMetrics(
                        registry, mock(CollectionJobRepository.class));

        metrics.recordMessagingEvent("unexpected.event", "DLQ");

        assertThat(
                        registry.get("captus.api.messaging.events")
                                .tag("event_type", "unknown")
                                .tag("result", "DLQ")
                                .counter()
                                .count())
                .isEqualTo(1.0);
    }

    private CollectionJob completedJob() {
        return CollectionJob.builder()
                .jobKind(CollectionJobKind.CLIP)
                .status(CollectionJobStatus.SUCCESS)
                .startedAt(Instant.parse("2026-08-12T01:00:00Z"))
                .finishedAt(Instant.parse("2026-08-12T01:05:00Z"))
                .build();
    }
}
