package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobEventInbox;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.repository.CollectionJobEventInboxRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.stream.type.StreamStatus;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({CollectionAnalysisCoordinator.class, CollectionAnalysisCoordinatorTest.TestConfig.class})
class CollectionAnalysisCoordinatorTest {

    private static final Instant NOW = Instant.parse("2026-07-22T05:00:00Z");

    @Autowired private CollectionAnalysisCoordinator coordinator;
    @Autowired private CollectionJobRepository collectionJobRepository;
    @Autowired private CollectionJobEventInboxRepository inboxRepository;
    @Autowired private ChatAnalysisJobRepository analysisJobRepository;
    @Autowired private ChannelRepository channelRepository;
    @Autowired private StreamRepository streamRepository;
    @Autowired private EntityManager entityManager;
    @MockitoBean private CollectionMetrics collectionMetrics;

    @Test
    void linksMatchingVodAnalysisAndCompletesCollection() {
        Channel channel =
                channelRepository.save(
                        Channel.builder()
                                .platform(StreamingPlatform.CHZZK)
                                .platformChannelId("channel-id")
                                .channelName("channel")
                                .build());
        Stream stream =
                streamRepository.save(
                        Stream.builder()
                                .channel(channel)
                                .platformStreamId("14205098")
                                .title("title")
                                .category("category")
                                .status(StreamStatus.ENDED)
                                .startedAt(NOW.minusSeconds(60))
                                .endedAt(NOW)
                                .build());
        ChatAnalysisJob analysisJob =
                analysisJobRepository.save(
                        ChatAnalysisJob.builder()
                                .stream(stream)
                                .source(ChatAnalysisSource.VOD)
                                .analysisVersion("v1")
                                .build());
        CollectionJob collectionJob =
                collectionJobRepository.save(
                        CollectionJob.builder()
                                .type(CollectionType.VOD)
                                .platform(StreamingPlatform.CHZZK)
                                .targetId("14205098")
                                .targetUrl("https://chzzk.naver.com/video/14205098")
                                .deduplicationKey("CHAT:VOD:CHZZK:14205098")
                                .build());

        coordinator.prepareVod(collectionJob.getId(), null, analysisJob::getId);
        coordinator.succeedVod(collectionJob.getId(), null);
        entityManager.flush();
        entityManager.clear();

        CollectionJob completed =
                collectionJobRepository.findById(collectionJob.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(CollectionJobStatus.SUCCESS);
        assertThat(completed.getAnalysisJobId()).isEqualTo(analysisJob.getId());
        assertThat(completed.getChatAnalysisCompletedAt()).isEqualTo(NOW);
        assertThat(completed.getFinishedAt()).isEqualTo(NOW);
        assertThat(completed.getDeduplicationKey())
                .isEqualTo("CHAT:VOD:CHZZK:14205098");
        verify(collectionMetrics)
                .recordTerminalTransition(
                        collectionJob, CollectionJobStatus.ANALYZING);
    }

    @Test
    void completesClipCollectionOnlyAfterChatAnalysisAndClipResultsAreReady() {
        Channel channel =
                channelRepository.save(
                        Channel.builder()
                                .platform(StreamingPlatform.CHZZK)
                                .platformChannelId("clip-channel-id")
                                .channelName("clip-channel")
                                .build());
        Stream stream =
                streamRepository.save(
                        Stream.builder()
                                .channel(channel)
                                .platformStreamId("14468386")
                                .title("title")
                                .category("category")
                                .status(StreamStatus.ENDED)
                                .startedAt(NOW.minusSeconds(60))
                                .endedAt(NOW)
                                .build());
        ChatAnalysisJob analysisJob =
                analysisJobRepository.save(
                        ChatAnalysisJob.builder()
                                .stream(stream)
                                .source(ChatAnalysisSource.VOD)
                                .analysisVersion("v1")
                                .build());
        CollectionJob collectionJob =
                collectionJobRepository.save(
                        CollectionJob.builder()
                                .jobKind(CollectionJobKind.CLIP)
                                .type(CollectionType.VOD)
                                .platform(StreamingPlatform.CHZZK)
                                .targetId("14468386")
                                .targetUrl("https://chzzk.naver.com/video/14468386")
                                .deduplicationKey("CLIP:VOD:CHZZK:14468386")
                                .build());

        coordinator.prepareVod(collectionJob.getId(), null, analysisJob::getId);
        coordinator.succeedVod(collectionJob.getId(), null);

        assertThat(collectionJob.getStatus())
                .isEqualTo(CollectionJobStatus.ANALYZING);
        assertThat(collectionJob.getAnalysisJobId()).isEqualTo(analysisJob.getId());
        assertThat(collectionJob.getChatAnalysisCompletedAt()).isEqualTo(NOW);

        inboxRepository.saveAndFlush(
                CollectionJobEventInbox.builder()
                        .eventId(java.util.UUID.randomUUID())
                        .collectionJobId(collectionJob.getId())
                        .eventType("clip.job.completed")
                        .processedAt(NOW)
                        .build());
        coordinator.succeedVod(collectionJob.getId(), null);

        assertThat(collectionJob.getStatus()).isEqualTo(CollectionJobStatus.SUCCESS);
        assertThat(collectionJob.getFinishedAt()).isEqualTo(NOW);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestConfig {

        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }
}
