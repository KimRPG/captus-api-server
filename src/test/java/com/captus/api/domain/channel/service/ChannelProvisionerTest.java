package com.captus.api.domain.channel.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ChannelProvisioner.class)
class ChannelProvisionerTest {

    @Autowired private ChannelProvisioner provisioner;
    @Autowired private ChannelRepository channelRepository;

    @Test
    void createsAndUpdatesOneChannel() {
        Channel first =
                provisioner.provision(
                        StreamingPlatform.CHZZK, "channel-id", "기존 채널명");
        Channel second =
                provisioner.provision(
                        StreamingPlatform.CHZZK, "channel-id", "새 채널명");

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(channelRepository.count()).isOne();
        assertThat(second.getChannelName()).isEqualTo("새 채널명");
    }

    @Test
    void rejectsBlankPlatformChannelId() {
        assertThatThrownBy(
                        () ->
                                provisioner.provision(
                                        StreamingPlatform.CHZZK, " ", "채널명"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("platformChannelId must not be blank");
    }
}
