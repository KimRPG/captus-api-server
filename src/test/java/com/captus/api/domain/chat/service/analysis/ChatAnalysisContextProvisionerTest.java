package com.captus.api.domain.chat.service.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.stream.service.StreamQueryService;
import com.captus.api.domain.stream.type.StreamStatus;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({StreamQueryService.class, ChatAnalysisContextProvisioner.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ChatAnalysisContextProvisionerTest {

    @Autowired private ChatAnalysisContextProvisioner provisioner;
    @Autowired private ChannelRepository channelRepository;
    @Autowired private StreamRepository streamRepository;
    @Autowired private ChatAnalysisJobRepository jobRepository;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        jobRepository.deleteAll();
        streamRepository.deleteAll();
        channelRepository.deleteAll();
    }

    @Test
    void createsOneVodAnalysisJobForExistingStream() {
        Stream stream = saveStream("analysis-stream");

        UUID first = provisioner.provision(stream.getId());
        UUID second = provisioner.provision(stream.getId());

        assertThat(second).isEqualTo(first);
        assertThat(jobRepository.count()).isOne();
        ChatAnalysisJob job = jobRepository.findById(first).orElseThrow();
        assertThat(job.getStream().getId()).isEqualTo(stream.getId());
        assertThat(job.getSource()).isEqualTo(ChatAnalysisSource.VOD);
    }

    @Test
    void concurrentRequestsReuseOneAnalysisJob() throws Exception {
        Stream stream = saveStream("concurrent-stream");
        CyclicBarrier barrier = new CyclicBarrier(2);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first =
                    executor.submit(
                            () -> {
                                barrier.await();
                                return provisioner.provision(stream.getId());
                            });
            var second =
                    executor.submit(
                            () -> {
                                barrier.await();
                                return provisioner.provision(stream.getId());
                            });

            assertThat(first.get(10, TimeUnit.SECONDS))
                    .isEqualTo(second.get(10, TimeUnit.SECONDS));
        }

        assertThat(jobRepository.count()).isOne();
    }

    private Stream saveStream(String videoId) {
        Channel channel =
                channelRepository.save(
                        Channel.builder()
                                .platform(StreamingPlatform.CHZZK)
                                .platformChannelId("channel-" + videoId)
                                .channelName("채널")
                                .build());
        return streamRepository.save(
                Stream.builder()
                        .channel(channel)
                        .platformStreamId(videoId)
                        .title("방송")
                        .category("게임")
                        .vodUrl("https://chzzk.naver.com/video/" + videoId)
                        .status(StreamStatus.ENDED)
                        .startedAt(Instant.parse("2026-08-10T00:00:00Z"))
                        .endedAt(Instant.parse("2026-08-10T01:00:00Z"))
                        .build());
    }
}
