package com.captus.api.domain.stream.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.service.ChannelProvisioner;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.stream.type.StreamStatus;
import java.time.Instant;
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
@Import({ChannelProvisioner.class, VodStreamProvisioner.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class VodStreamProvisionerTest {

    @Autowired private VodStreamProvisioner provisioner;
    @Autowired private ChannelRepository channelRepository;
    @Autowired private StreamRepository streamRepository;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        streamRepository.deleteAll();
        channelRepository.deleteAll();
    }

    @Test
    void createsAndUpdatesOneChzzkChannelAndStream() {
        Long first =
                provisioner.provision(
                        StreamingPlatform.CHZZK,
                        "14344493",
                        metadata("기존 제목", "기존 채널", "게임", 120L));
        Long second =
                provisioner.provision(
                        StreamingPlatform.CHZZK,
                        "14344493",
                        metadata("새 제목", "새 채널", "게임", 121L));

        assertThat(second).isEqualTo(first);
        assertThat(channelRepository.count()).isOne();
        assertThat(streamRepository.count()).isOne();
        Stream stream = streamRepository.findById(first).orElseThrow();
        assertThat(channelRepository.findAll().getFirst().getChannelName())
                .isEqualTo("새 채널");
        assertThat(stream.getTitle()).isEqualTo("새 제목");
        assertThat(stream.getVodUrl())
                .isEqualTo("https://chzzk.naver.com/video/14344493");
        assertThat(stream.getStatus()).isEqualTo(StreamStatus.ENDED);
        assertThat(stream.getEndedAt())
                .isEqualTo(Instant.ofEpochMilli(1_786_291_200_000L).plusSeconds(121));
    }

    @Test
    void createsSoopStreamWithUncategorizedFallback() {
        Long streamId =
                provisioner.provision(
                        StreamingPlatform.SOOP,
                        "203068283",
                        metadata("SOOP 방송", "SOOP 채널", " ", null));

        Stream stream = streamRepository.findById(streamId).orElseThrow();
        assertThat(stream.getCategory()).isEqualTo("미분류");
        assertThat(stream.getVodUrl())
                .isEqualTo("https://vod.sooplive.com/player/203068283");
        assertThat(stream.getEndedAt()).isNull();
    }

    @Test
    void concurrentRequestsReuseOneChannelAndStream() throws Exception {
        VodStreamMetadata metadata = metadata("방송", "채널", "게임", 120L);
        CyclicBarrier barrier = new CyclicBarrier(2);

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first =
                    executor.submit(
                            () -> {
                                barrier.await();
                                return provisioner.provision(
                                        StreamingPlatform.CHZZK,
                                        "concurrent-video",
                                        metadata);
                            });
            var second =
                    executor.submit(
                            () -> {
                                barrier.await();
                                return provisioner.provision(
                                        StreamingPlatform.CHZZK,
                                        "concurrent-video",
                                        metadata);
                            });

            assertThat(first.get(10, TimeUnit.SECONDS))
                    .isEqualTo(second.get(10, TimeUnit.SECONDS));
        }

        assertThat(channelRepository.count()).isOne();
        assertThat(streamRepository.count()).isOne();
    }

    private VodStreamMetadata metadata(
            String title, String channelName, String category, Long durationSeconds) {
        return new VodStreamMetadata(
                title,
                channelName,
                "channel-id",
                category,
                1_786_291_200_000L,
                durationSeconds,
                "https://example.com/thumbnail.jpg");
    }
}
