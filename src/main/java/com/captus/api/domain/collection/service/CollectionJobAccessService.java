package com.captus.api.domain.collection.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.service.ChatAnalysisAccessPolicy;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.stream.exception.StreamNotFoundException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CollectionJobAccessService implements ChatAnalysisAccessPolicy {

    private final CollectionJobRequesterRepository requesterRepository;

    @Override
    public void requireStreamRequester(Long streamId, Long userId) {
        if (!requesterRepository.existsByStreamId(streamId, userId)) {
            throw new StreamNotFoundException(streamId);
        }
    }

    @Override
    public void requireStreamRequester(
            StreamingPlatform platform, String videoId, Long userId) {
        if (!requesterRepository.existsByStreamIdentifier(platform, videoId, userId)) {
            throw new StreamNotFoundException(platform + ":" + videoId);
        }
    }

    @Override
    public void requireAnalysisRequester(UUID analysisRunId, Long userId) {
        if (!requesterRepository.existsByAnalysisRunId(analysisRunId, userId)) {
            throw new StreamNotFoundException(analysisRunId.toString());
        }
    }
}
