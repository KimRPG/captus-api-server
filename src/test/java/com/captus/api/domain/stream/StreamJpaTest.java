package com.captus.api.domain.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.entity.ChatAnalysisSummary;
import com.captus.api.domain.chat.entity.ChatMetricBucket;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.chat.repository.ChatAnalysisSummaryRepository;
import com.captus.api.domain.chat.repository.ChatMetricBucketRepository;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import com.captus.api.domain.stream.type.StreamStatus;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class StreamJpaTest {

    @Autowired
    private ChannelRepository channelRepository;

    @Autowired
    private StreamRepository streamRepository;

    @Autowired
    private ChatMetricBucketRepository chatMetricBucketRepository;

    @Autowired
    private ChatAnalysisJobRepository chatAnalysisJobRepository;

    @Autowired
    private ChatAnalysisSummaryRepository chatAnalysisSummaryRepository;

    @Test
    void savesChatAnalysisDashboardReadModel() {
        Stream stream = streamRepository.save(stream());
        ChatAnalysisJob job = chatAnalysisJobRepository.save(analysisJob(stream));
        ChatMetricBucket metric =
                chatMetricBucketRepository.save(
                        ChatMetricBucket.builder()
                                .stream(stream)
                                .analysisJob(job)
                                .bucketOffsetSeconds(60)
                                .windowSeconds(60)
                                .messageCount(120)
                                .donationCount(3)
                                .donationAmountSum(15000L)
                                .build());
        ChatAnalysisSummary summary =
                chatAnalysisSummaryRepository.save(
                        ChatAnalysisSummary.builder()
                                .analysisJob(job)
                                .totalMessageCount(120L)
                                .peakMessageCount(120)
                                .peakOffsetSeconds(60)
                                .totalDonationCount(3L)
                                .totalDonationAmount(15000L)
                                .averageMessageCount(120.0)
                                .build());
        assertThat(job.getStatus()).isEqualTo(ChatAnalysisStatus.QUEUED);
        assertThat(metric.getAnalysisJob().getId()).isEqualTo(job.getId());
        assertThat(summary.getTotalMessageCount()).isEqualTo(120L);
        assertThat(
                        chatAnalysisJobRepository
                                .findFirstByStreamIdAndAnalysisVersionAndStatusInOrderByCreatedAtDesc(
                                        stream.getId(),
                                        "v1",
                                        List.of(ChatAnalysisStatus.QUEUED)))
                .contains(job);
        assertThat(
                        chatMetricBucketRepository
                                .findByAnalysisJobIdAndBucketOffsetSecondsBetweenOrderByBucketOffsetSeconds(
                                        job.getId(), 0, 120))
                .containsExactly(metric);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void jobLookupLoadsStreamAndChannelOutsidePersistenceContext() {
        try {
            Stream stream = streamRepository.save(stream());
            ChatAnalysisJob job = analysisJob(stream);
            job.succeed(Instant.parse("2026-07-05T10:05:00Z"));
            chatAnalysisJobRepository.save(job);

            ChatAnalysisJob archivedJob =
                    chatAnalysisJobRepository
                            .findFirstByStreamChannelPlatformAndStreamPlatformStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
                                    StreamingPlatform.CHZZK, "vod-1", "v1")
                            .orElseThrow();

            assertThat(archivedJob.getStream().getChannel().getPlatform())
                    .isEqualTo(StreamingPlatform.CHZZK);
        } finally {
            chatAnalysisJobRepository.deleteAll();
            streamRepository.deleteAll();
            channelRepository.deleteAll();
        }
    }

    @Test
    void rejectsDuplicatedMetricBucketWindow() {
        Stream stream = streamRepository.save(stream());
        ChatAnalysisJob job = chatAnalysisJobRepository.save(analysisJob(stream));
        chatMetricBucketRepository.saveAndFlush(metricBucket(stream, job));

        assertThatThrownBy(() -> chatMetricBucketRepository.saveAndFlush(metricBucket(stream, job)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsDuplicatedAnalysisSummary() {
        Stream stream = streamRepository.save(stream());
        ChatAnalysisJob job = chatAnalysisJobRepository.save(analysisJob(stream));
        chatAnalysisSummaryRepository.saveAndFlush(summary(job));

        assertThatThrownBy(() -> chatAnalysisSummaryRepository.saveAndFlush(summary(job)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void updatesChatAnalysisJobLifecycle() {
        ChatAnalysisJob job = analysisJob(streamRepository.save(stream()));
        Instant startedAt = Instant.parse("2026-07-05T10:00:00Z");
        Instant finishedAt = Instant.parse("2026-07-05T10:05:00Z");

        job.start(startedAt);
        job.progress(120L, 300);
        job.succeed(finishedAt);

        assertThat(job.getStatus()).isEqualTo(ChatAnalysisStatus.SUCCESS);
        assertThat(job.getProcessedMessageCount()).isEqualTo(120L);
        assertThat(job.getLastProcessedOffsetSeconds()).isEqualTo(300);
        assertThat(job.getStartedAt()).isEqualTo(startedAt);
        assertThat(job.getFinishedAt()).isEqualTo(finishedAt);
        assertThat(job.getErrorMessage()).isNull();
    }

    @Test
    void marksChatAnalysisJobAsFailed() {
        ChatAnalysisJob job = analysisJob(streamRepository.save(stream()));
        Instant finishedAt = Instant.parse("2026-07-05T10:05:00Z");

        job.fail("analysis failed", finishedAt);

        assertThat(job.getStatus()).isEqualTo(ChatAnalysisStatus.FAILED);
        assertThat(job.getErrorMessage()).isEqualTo("analysis failed");
        assertThat(job.getFinishedAt()).isEqualTo(finishedAt);
    }

    @Test
    void keepsExistingVodUrlWhenFillingMissingMetadata() {
        Stream stream =
                Stream.builder()
                        .vodUrl("https://example.com/existing-vod")
                        .build();

        stream.updateVodUrl("https://chzzk.naver.com/video/14136545");

        assertThat(stream.getVodUrl()).isEqualTo("https://example.com/existing-vod");
    }

    private Stream stream() {
        Channel channel =
                channelRepository.save(
                        Channel.builder()
                                .platform(StreamingPlatform.CHZZK)
                                .platformChannelId("stream-channel")
                                .channelName("stream-channel-name")
                                .build());
        return Stream.builder()
                .channel(channel)
                .platformStreamId("vod-1")
                .title("vod title")
                .category("game")
                .status(StreamStatus.ENDED)
                .startedAt(Instant.parse("2026-07-05T10:00:00Z"))
                .endedAt(Instant.parse("2026-07-05T11:00:00Z"))
                .build();
    }

    private ChatAnalysisJob analysisJob(Stream stream) {
        return ChatAnalysisJob.builder()
                .stream(stream)
                .source(ChatAnalysisSource.VOD)
                .analysisVersion("v1")
                .build();
    }

    private ChatMetricBucket metricBucket(Stream stream, ChatAnalysisJob job) {
        return ChatMetricBucket.builder()
                .stream(stream)
                .analysisJob(job)
                .bucketOffsetSeconds(10)
                .windowSeconds(10)
                .messageCount(42)
                .donationCount(2)
                .donationAmountSum(10000L)
                .build();
    }

    private ChatAnalysisSummary summary(ChatAnalysisJob job) {
        return ChatAnalysisSummary.builder()
                .analysisJob(job)
                .totalMessageCount(120L)
                .peakMessageCount(120)
                .peakOffsetSeconds(60)
                .totalDonationCount(3L)
                .totalDonationAmount(15000L)
                .averageMessageCount(120.0)
                .build();
    }
}
