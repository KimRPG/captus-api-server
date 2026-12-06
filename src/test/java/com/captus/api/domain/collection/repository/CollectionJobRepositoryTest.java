package com.captus.api.domain.collection.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionType;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class CollectionJobRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-08-06T02:00:00Z");

    @Autowired private CollectionJobRepository repository;

    @Test
    void findsOnlyUnpublishedQueuedVodJobs() {
        CollectionJob unpublished = queuedVod("14344501");
        CollectionJob failedPublication = queuedVod("14344502");
        failedPublication.recordDispatchAttempt();
        CollectionJob published = queuedVod("14344503");
        published.markRequestPublished(NOW.minusSeconds(86_400));
        for (int attempt = 0; attempt < 10; attempt++) {
            published.recordDispatchAttempt();
        }
        CollectionJob active = activeVod("14344504", NOW.minusSeconds(1_200));
        CollectionJob failed = queuedVod("14344505");
        failed.fail("dispatch_attempts_exhausted", "failed", NOW);
        repository.saveAllAndFlush(
                List.of(unpublished, failedPublication, published, active, failed));

        assertThat(repository.findAllVodJobsReadyForDispatch())
                .extracting(CollectionJob::getId)
                .containsExactlyInAnyOrder(unpublished.getId(), failedPublication.getId());
        assertThat(repository.findAllStaleVodJobs(NOW.minusSeconds(900)))
                .extracting(CollectionJob::getId)
                .doesNotContain(published.getId());
    }

    @Test
    void findsOnlyActiveVodJobsWithoutRecentRequestOrEvent() {
        CollectionJob stale = activeVod("14344491", NOW.minusSeconds(1_200));
        CollectionJob fresh = activeVod("14344492", NOW.minusSeconds(300));
        CollectionJob completed = activeVod("14344493", NOW.minusSeconds(1_200));
        completed.succeed(NOW.minusSeconds(1_100));
        repository.saveAllAndFlush(List.of(stale, fresh, completed));

        List<CollectionJob> jobs =
                repository.findAllStaleVodJobs(NOW.minusSeconds(900));

        assertThat(jobs).extracting(CollectionJob::getId).containsExactly(stale.getId());
    }

    private CollectionJob activeVod(String videoId, Instant lastActivityAt) {
        CollectionJob job = queuedVod(videoId);
        job.markRequestPublished(lastActivityAt);
        job.accept(lastActivityAt);
        return job;
    }

    private CollectionJob queuedVod(String videoId) {
        return
                CollectionJob.builder()
                        .type(CollectionType.VOD)
                        .platform(StreamingPlatform.CHZZK)
                        .targetId(videoId)
                        .targetUrl("https://chzzk.naver.com/video/" + videoId)
                        .deduplicationKey("CHAT:VOD:CHZZK:" + videoId)
                        .build();
    }
}
