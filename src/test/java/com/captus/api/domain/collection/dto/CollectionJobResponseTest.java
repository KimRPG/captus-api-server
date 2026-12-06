package com.captus.api.domain.collection.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobProgressStage;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.type.StreamStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CollectionJobResponseTest {

    @Test
    void exposesBroadcastInfoInCollectionSummary() {
        Channel channel =
                Channel.builder()
                        .platform(StreamingPlatform.CHZZK)
                        .platformChannelId("channel-id")
                        .channelName("채널명")
                        .build();
        Stream stream =
                Stream.builder()
                        .channel(channel)
                        .platformStreamId("14269586")
                        .title("1부 노래 / 2부 시참 사과게임")
                        .category("음악/노래")
                        .status(StreamStatus.ENDED)
                        .startedAt(Instant.parse("2026-07-19T07:30:39.651Z"))
                        .endedAt(Instant.parse("2026-07-19T10:07:06.651Z"))
                        .thumbnailUrl("https://example.com/thumbnail.jpg")
                        .vodUrl("https://chzzk.naver.com/video/14269586")
                        .build();
        CollectionJob job =
                CollectionJob.builder()
                        .type(CollectionType.VOD)
                        .platform(StreamingPlatform.CHZZK)
                        .targetId("14269586")
                        .targetUrl("https://chzzk.naver.com/video/14269586")
                        .analysisJobId(UUID.randomUUID())
                        .build();

        CollectionJobSummaryResponse response =
                CollectionJobSummaryResponse.from(job, BroadcastInfoResponse.from(stream));

        assertThat(response.info().platform()).isEqualTo(StreamingPlatform.CHZZK);
        assertThat(response.info().videoId()).isEqualTo("14269586");
        assertThat(response.info().title()).isEqualTo("1부 노래 / 2부 시참 사과게임");
        assertThat(response.info().channelId()).isEqualTo("channel-id");
        assertThat(response.info().channelName()).isEqualTo("채널명");
        assertThat(response.info().category()).isEqualTo("음악/노래");
        assertThat(response.info().duration()).isEqualTo(9_387L);
        assertThat(response.info().thumbnailUrl())
                .isEqualTo("https://example.com/thumbnail.jpg");
        assertThat(response.info().vodUrl())
                .isEqualTo("https://chzzk.naver.com/video/14269586");
    }

    @Test
    void exposesMetricLinksForSuccessfulVodAnalysis() {
        UUID collectionJobId = UUID.randomUUID();
        UUID analysisJobId = UUID.randomUUID();
        CollectionJob job =
                CollectionJob.builder()
                        .id(collectionJobId)
                        .type(CollectionType.VOD)
                        .platform(StreamingPlatform.CHZZK)
                        .targetId("14205098")
                        .targetUrl("https://chzzk.naver.com/video/14205098")
                        .build();
        job.startAnalysis(analysisJobId);
        job.succeed(Instant.parse("2026-07-22T05:00:00Z"));

        CollectionJobResponse response = CollectionJobResponse.from(job, true);

        assertThat(response.reused()).isTrue();
        assertThat(response.analysisRunId()).isEqualTo(analysisJobId);
        assertThat(response.url())
                .isEqualTo("https://chzzk.naver.com/video/14205098");
        assertThat(response.dashboardUrl())
                .isEqualTo("/api/streams/chzzk/14205098/dashboard");
        assertThat(response.chatMetricsUrl())
                .isEqualTo("/api/streams/chzzk/14205098/chat-metrics");
        assertThat(response.statusUrl())
                .isEqualTo("/api/collection-jobs/" + collectionJobId);
        assertThat(response.progressPercent()).isEqualTo(100);
    }

    @Test
    void calculatesProgressPercentFromPipelineProgress() {
        CollectionJob job =
                CollectionJob.builder()
                        .type(CollectionType.VOD)
                        .platform(StreamingPlatform.CHZZK)
                        .targetId("14344493")
                        .targetUrl("https://chzzk.naver.com/video/14344493")
                        .build();
        job.progress(
                CollectionJobProgressStage.COLLECTING,
                35,
                100,
                Instant.parse("2026-08-06T05:00:00Z"));

        CollectionJobResponse response = CollectionJobResponse.from(job, false);
        CollectionJobSummaryResponse summary = CollectionJobSummaryResponse.from(job, null);

        assertThat(response.progressPercent()).isEqualTo(35);
        assertThat(summary.progressPercent()).isEqualTo(35);
    }

    @Test
    void omitsProgressPercentBeforePipelineReportsProgress() {
        CollectionJob job =
                CollectionJob.builder()
                        .type(CollectionType.VOD)
                        .platform(StreamingPlatform.CHZZK)
                        .targetId("14344493")
                        .targetUrl("https://chzzk.naver.com/video/14344493")
                        .build();

        CollectionJobResponse response = CollectionJobResponse.from(job, false);

        assertThat(response.progressPercent()).isNull();
    }

    @Test
    void exposesClipResultsLinkForClipJob() {
        UUID collectionJobId = UUID.randomUUID();
        CollectionJob job =
                CollectionJob.builder()
                        .id(collectionJobId)
                        .jobKind(CollectionJobKind.CLIP)
                        .type(CollectionType.VOD)
                        .platform(StreamingPlatform.CHZZK)
                        .targetId("14344493")
                        .targetUrl("https://chzzk.naver.com/video/14344493")
                        .build();

        CollectionJobResponse response = CollectionJobResponse.from(job, false);

        assertThat(response.clipsUrl())
                .isEqualTo(
                        "/api/collection-jobs/"
                                + collectionJobId
                                + "/clips");
        assertThat(response.dashboardUrl()).isNull();
        assertThat(response.chatMetricsUrl()).isNull();
    }
}
