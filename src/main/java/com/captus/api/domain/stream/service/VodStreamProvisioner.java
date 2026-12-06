package com.captus.api.domain.stream.service;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.service.ChannelProvisioner;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.stream.type.StreamStatus;
import java.time.Instant;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class VodStreamProvisioner {

    private static final String UNCATEGORIZED_CATEGORY = "미분류";

    private final ChannelProvisioner channelProvisioner;
    private final StreamRepository streamRepository;
    private final TransactionTemplate transactionTemplate;

    public VodStreamProvisioner(
            ChannelProvisioner channelProvisioner,
            StreamRepository streamRepository,
            PlatformTransactionManager transactionManager) {
        this.channelProvisioner = channelProvisioner;
        this.streamRepository = streamRepository;
        transactionTemplate = new TransactionTemplate(transactionManager);
        transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Long provision(
            StreamingPlatform platform, String videoId, VodStreamMetadata metadata) {
        validate(videoId, metadata);
        try {
            return transactionTemplate.execute(
                    status -> createOrUpdate(platform, videoId, metadata));
        } catch (DataIntegrityViolationException exception) {
            return transactionTemplate.execute(
                    status -> createOrUpdate(platform, videoId, metadata));
        }
    }

    private Long createOrUpdate(
            StreamingPlatform platform, String videoId, VodStreamMetadata metadata) {
        Channel channel =
                channelProvisioner.provision(
                        platform, metadata.channelId(), metadata.channelName());

        Stream candidate =
                streamRepository
                        .findByChannelIdAndPlatformStreamId(channel.getId(), videoId)
                        .orElseGet(() -> createStream(channel, videoId, metadata));
        Stream stream = streamRepository.findByIdForUpdate(candidate.getId()).orElseThrow();
        updateStream(stream, metadata);
        return stream.getId();
    }

    private Stream createStream(
            Channel channel, String videoId, VodStreamMetadata metadata) {
        Instant startedAt = Instant.ofEpochMilli(metadata.openDateMs());
        return streamRepository.saveAndFlush(
                Stream.builder()
                        .channel(channel)
                        .platformStreamId(videoId)
                        .title(metadata.title())
                        .category(normalizeCategory(metadata.category()))
                        .thumbnailUrl(metadata.thumbnailUrl())
                        .vodUrl(vodUrl(channel.getPlatform(), videoId))
                        .status(StreamStatus.ENDED)
                        .startedAt(startedAt)
                        .endedAt(endedAt(metadata, startedAt))
                        .build());
    }

    private void updateStream(Stream stream, VodStreamMetadata metadata) {
        stream.updateBroadcast(
                metadata.title(),
                normalizeCategory(metadata.category()),
                metadata.thumbnailUrl());
        stream.updateVodUrl(
                vodUrl(
                        stream.getChannel().getPlatform(),
                        stream.getPlatformStreamId()));
        stream.end(endedAt(metadata, stream.getStartedAt()));
    }

    private String vodUrl(StreamingPlatform platform, String videoId) {
        return switch (platform) {
            case CHZZK -> "https://chzzk.naver.com/video/" + videoId;
            case SOOP -> "https://vod.sooplive.com/player/" + videoId;
        };
    }

    private Instant endedAt(VodStreamMetadata metadata, Instant startedAt) {
        if (metadata.durationSeconds() == null) {
            return null;
        }
        return startedAt.plusSeconds(metadata.durationSeconds());
    }

    private String normalizeCategory(String category) {
        return category == null || category.isBlank() ? UNCATEGORIZED_CATEGORY : category;
    }

    private void validate(String videoId, VodStreamMetadata metadata) {
        require(videoId != null && !videoId.isBlank(), "videoId must not be blank");
        require(metadata != null, "metadata must not be null");
        require(
                metadata.title() != null && !metadata.title().isBlank(),
                "title must not be blank");
        require(metadata.openDateMs() != null, "openDateMs must not be null");
        require(
                metadata.durationSeconds() == null || metadata.durationSeconds() >= 0,
                "durationSeconds must not be negative");
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
