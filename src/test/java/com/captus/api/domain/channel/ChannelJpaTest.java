package com.captus.api.domain.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ChannelJpaTest {

    @Autowired
    private ChannelRepository channelRepository;

    @Test
    void savesChannel() {
        Channel channel = channelRepository.save(channel("chzzk-channel-1"));

        assertThat(channel.getId()).isNotNull();
        assertThat(channel.getPlatform()).isEqualTo(StreamingPlatform.CHZZK);
    }

    @Test
    void rejectsDuplicatedPlatformChannelId() {
        channelRepository.saveAndFlush(channel("same-channel"));

        assertThatThrownBy(() -> channelRepository.saveAndFlush(channel("same-channel")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Channel channel(String platformChannelId) {
        return Channel.builder()
                .platform(StreamingPlatform.CHZZK)
                .platformChannelId(platformChannelId)
                .channelName("captus-channel")
                .build();
    }
}
