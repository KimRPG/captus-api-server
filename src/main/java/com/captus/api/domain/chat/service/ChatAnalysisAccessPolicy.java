package com.captus.api.domain.chat.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import java.util.UUID;

public interface ChatAnalysisAccessPolicy {

    void requireStreamRequester(Long streamId, Long userId);

    void requireStreamRequester(
            StreamingPlatform platform, String videoId, Long userId);

    void requireAnalysisRequester(UUID analysisRunId, Long userId);
}
