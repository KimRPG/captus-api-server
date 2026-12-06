package com.captus.api.domain.chat.service;

import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ChatAnalysisJobQueryService {

    private final ChatAnalysisJobRepository jobRepository;

    public Optional<BroadcastInfoResponse> findBroadcastInfo(UUID analysisJobId) {
        return jobRepository
                .findById(analysisJobId)
                .map(job -> BroadcastInfoResponse.from(job.getStream()));
    }
}
