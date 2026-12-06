package com.captus.api.domain.channel.repository;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.type.StreamingPlatform;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChannelRepository extends JpaRepository<Channel, Long> {

    Optional<Channel> findByPlatformAndPlatformChannelId(
            StreamingPlatform platform, String platformChannelId);
}
