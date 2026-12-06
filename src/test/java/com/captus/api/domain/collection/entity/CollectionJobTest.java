package com.captus.api.domain.collection.entity;

import static org.assertj.core.api.Assertions.assertThat;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CollectionJobTest {

    private static final Instant STARTED_AT = Instant.parse("2026-07-22T05:00:00Z");
    private static final Instant FINISHED_AT = Instant.parse("2026-07-22T05:10:00Z");

    @Test
    void tracksCollectionAndAnalysisLifecycle() {
        CollectionJob job = vodJob();
        UUID analysisJobId = UUID.randomUUID();

        job.accept(STARTED_AT);
        job.startAnalysis(analysisJobId);
        job.completeChatAnalysis(FINISHED_AT);
        job.succeed(FINISHED_AT);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.SUCCESS);
        assertThat(job.getAnalysisJobId()).isEqualTo(analysisJobId);
        assertThat(job.hasCompletedChatAnalysis()).isTrue();
        assertThat(job.getStartedAt()).isEqualTo(STARTED_AT);
        assertThat(job.getFinishedAt()).isEqualTo(FINISHED_AT);
        assertThat(job.getDeduplicationKey())
                .isEqualTo("CHAT:VOD:CHZZK:14205098");
    }

    @Test
    void failureReleasesDeduplicationKeyForRetry() {
        CollectionJob job = vodJob();

        job.accept(STARTED_AT);
        job.fail("collector_failed", "collector exited with code 7", FINISHED_AT);

        assertThat(job.getStatus()).isEqualTo(CollectionJobStatus.FAILED);
        assertThat(job.getErrorCode()).isEqualTo("collector_failed");
        assertThat(job.getErrorMessage()).isEqualTo("collector exited with code 7");
        assertThat(job.getDeduplicationKey()).isNull();
        assertThat(job.getFinishedAt()).isEqualTo(FINISHED_AT);
    }

    private CollectionJob vodJob() {
        return CollectionJob.builder()
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14205098")
                .targetUrl("https://chzzk.naver.com/video/14205098")
                .deduplicationKey("CHAT:VOD:CHZZK:14205098")
                .build();
    }
}
