package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.config.ClipWorkerProperties;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CollectionJobStateServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    @Mock private CollectionJobRepository jobRepository;
    @Mock private CollectionJobRequesterRepository requesterRepository;
    @Mock private CollectionMetrics collectionMetrics;

    private CollectionJobStateService service;

    @BeforeEach
    void setUp() {
        service =
                new CollectionJobStateService(
                        jobRepository,
                        requesterRepository,
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        collectionMetrics,
                        new ClipWorkerProperties(null, null, false, null));
    }

    @Test
    void failsJobInsteadOfReservingAttemptAfterDispatchLimit() {
        CollectionJob job = job();
        for (int attempt = 0; attempt < 10; attempt++) {
            job.recordDispatchAttempt();
        }
        when(jobRepository.findByIdForUpdate(job.getId())).thenReturn(Optional.of(job));

        CollectionJobDispatchReservation reserved = service.reserveDispatchAttempt(job.getId(), properties());

        assertThat(reserved).isNull();
        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.FAILED);
        assertThat(job.getErrorCode()).isEqualTo("dispatch_attempts_exhausted");
        assertThat(job.getDeduplicationKey()).isNull();
        assertThat(job.getFinishedAt()).isEqualTo(NOW);
        org.mockito.Mockito.verify(collectionMetrics)
                .recordTerminalTransition(job, CollectionJobStatus.QUEUED);
    }

    @Test
    void reservesDispatchAttemptBelowLimit() {
        CollectionJob job = job();
        when(jobRepository.findByIdForUpdate(job.getId())).thenReturn(Optional.of(job));

        CollectionJobDispatchReservation reserved = service.reserveDispatchAttempt(job.getId(), properties());

        assertThat(reserved).isNotNull();
        assertThat(job.getDispatchAttempts()).isEqualTo(1);
        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.QUEUED);
    }

    private CollectionMessagingProperties properties() {
        return new CollectionMessagingProperties(
                new CollectionMessagingProperties.Queues(
                        "chat.request", "chat.event", "clip.request", "clip.event", "analysis", "dlt"),
                Duration.ofSeconds(30), Duration.ofMinutes(1),
                Duration.ofMinutes(15), 10);
    }

    private CollectionJob job() {
        return CollectionJob.builder()
                .id(UUID.randomUUID())
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14205098")
                .targetUrl("https://chzzk.naver.com/video/14205098")
                .deduplicationKey("CHAT:VOD:CHZZK:14205098")
                .build();
    }
}
