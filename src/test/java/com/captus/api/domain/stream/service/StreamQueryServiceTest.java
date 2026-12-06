package com.captus.api.domain.stream.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.exception.StreamNotFoundException;
import com.captus.api.domain.stream.repository.StreamRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StreamQueryServiceTest {

    @Mock private StreamRepository streamRepository;

    private StreamQueryService service;

    @BeforeEach
    void setUp() {
        service = new StreamQueryService(streamRepository);
    }

    @Test
    void findsStreamByPlatformAndVideoId() {
        Stream stream = Stream.builder().id(1L).build();
        when(streamRepository.findByChannelPlatformAndPlatformStreamId(
                        StreamingPlatform.CHZZK, "video-id"))
                .thenReturn(Optional.of(stream));

        assertThat(service.find(StreamingPlatform.CHZZK, "video-id"))
                .isSameAs(stream);
    }

    @Test
    void findsBroadcastInfoByPlatformAndVideoId() {
        Channel channel =
                Channel.builder()
                        .platform(StreamingPlatform.CHZZK)
                        .platformChannelId("channel-id")
                        .channelName("채널명")
                        .build();
        Stream stream =
                Stream.builder()
                        .channel(channel)
                        .platformStreamId("video-id")
                        .title("방송 제목")
                        .category("게임")
                        .startedAt(Instant.EPOCH)
                        .build();
        when(streamRepository.findByChannelPlatformAndPlatformStreamId(
                        StreamingPlatform.CHZZK, "video-id"))
                .thenReturn(Optional.of(stream));

        assertThat(
                        service.findBroadcastInfo(
                                StreamingPlatform.CHZZK, "video-id"))
                .get()
                .satisfies(
                        info -> {
                            assertThat(info.channelName()).isEqualTo("채널명");
                            assertThat(info.title()).isEqualTo("방송 제목");
                        });
    }

    @Test
    void findsStreamForUpdate() {
        Stream stream = Stream.builder().id(1L).build();
        when(streamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(stream));

        assertThat(service.findForUpdate(1L)).isSameAs(stream);
    }

    @Test
    void rejectsMissingStream() {
        when(streamRepository.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.find(1L))
                .isInstanceOf(StreamNotFoundException.class);
    }
}
