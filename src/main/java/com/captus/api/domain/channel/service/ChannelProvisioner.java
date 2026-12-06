package com.captus.api.domain.channel.service;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChannelProvisioner {

    private final ChannelRepository channelRepository;

    @Transactional
    public Channel provision(
            StreamingPlatform platform, String platformChannelId, String channelName) {
        validate(platform, platformChannelId, channelName);
        Channel channel =
                channelRepository
                        .findByPlatformAndPlatformChannelId(platform, platformChannelId)
                        .orElseGet(
                                () ->
                                        channelRepository.saveAndFlush(
                                                Channel.builder()
                                                        .platform(platform)
                                                        .platformChannelId(platformChannelId)
                                                        .channelName(channelName)
                                                        .build()));
        channel.updateName(channelName);
        return channel;
    }

    private void validate(
            StreamingPlatform platform, String platformChannelId, String channelName) {
        require(platform != null, "platform must not be null");
        require(
                platformChannelId != null && !platformChannelId.isBlank(),
                "platformChannelId must not be blank");
        require(
                channelName != null && !channelName.isBlank(),
                "channelName must not be blank");
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
