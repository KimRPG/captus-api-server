package com.captus.api.domain.stream.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.exception.StreamNotFoundException;
import com.captus.api.domain.stream.repository.StreamRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class StreamQueryService {

    private final StreamRepository streamRepository;

    @Transactional(readOnly = true)
    public Stream find(Long streamId) {
        return streamRepository
                .findById(streamId)
                .orElseThrow(() -> new StreamNotFoundException(streamId));
    }

    @Transactional(readOnly = true)
    public Stream find(StreamingPlatform platform, String videoId) {
        return streamRepository
                .findByChannelPlatformAndPlatformStreamId(platform, videoId)
                .orElseThrow(() -> new StreamNotFoundException(platform + ":" + videoId));
    }

    @Transactional(readOnly = true)
    public Optional<BroadcastInfoResponse> findBroadcastInfo(
            StreamingPlatform platform, String videoId) {
        return streamRepository
                .findByChannelPlatformAndPlatformStreamId(platform, videoId)
                .map(BroadcastInfoResponse::from);
    }

    @Transactional
    public Stream findForUpdate(Long streamId) {
        return streamRepository
                .findByIdForUpdate(streamId)
                .orElseThrow(() -> new StreamNotFoundException(streamId));
    }
}
