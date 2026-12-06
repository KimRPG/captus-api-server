package com.captus.api.domain.chat.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.dto.ChatAnalysisJobResponse;
import com.captus.api.domain.chat.dto.ChatDashboardResponse;
import com.captus.api.domain.chat.dto.ChatMetricBucketResponse;
import com.captus.api.domain.chat.config.ChatAnalysisProperties;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.entity.ChatMetricBucket;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.chat.repository.ChatAnalysisSummaryRepository;
import com.captus.api.domain.chat.repository.ChatMetricBucketRepository;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.service.StreamQueryService;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class ChatDashboardService {

    private static final int MAX_RANGE_SECONDS = 86_400;

    private final StreamQueryService streamQueryService;
    private final ChatAnalysisJobRepository jobRepository;
    private final ChatAnalysisSummaryRepository summaryRepository;
    private final ChatMetricBucketRepository metricRepository;
    private final ChatAnalysisProperties properties;

    public ChatDashboardService(
            StreamQueryService streamQueryService,
            ChatAnalysisJobRepository jobRepository,
            ChatAnalysisSummaryRepository summaryRepository,
            ChatMetricBucketRepository metricRepository,
            ChatAnalysisProperties properties) {
        this.streamQueryService = streamQueryService;
        this.jobRepository = jobRepository;
        this.summaryRepository = summaryRepository;
        this.metricRepository = metricRepository;
        this.properties = properties;
    }

    public ChatAnalysisJobResponse job(UUID analysisRunId) {
        ChatAnalysisJob job =
                jobRepository
                        .findById(analysisRunId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Chat analysis job not found"));
        return ChatAnalysisJobResponse.from(job);
    }

    public ChatDashboardResponse dashboard(Long streamId) {
        Stream stream = findStream(streamId);
        return dashboard(stream);
    }

    public ChatDashboardResponse dashboard(StreamingPlatform platform, String videoId) {
        return dashboard(findStream(platform, videoId));
    }

    private ChatDashboardResponse dashboard(Stream stream) {
        ChatAnalysisJob job = selectJob(stream);
        if (!metricsAreReadable(job)) {
            return ChatDashboardResponse.statusOnly(job);
        }
        return summaryRepository
                .findByAnalysisJobId(job.getId())
                .map(summary -> ChatDashboardResponse.from(job, summary))
                .orElseGet(() -> ChatDashboardResponse.statusOnly(job));
    }

    public List<ChatMetricBucketResponse> chatMetrics(Long streamId, Integer from, Integer to) {
        Stream stream = findStream(streamId);
        return chatMetrics(stream, from, to);
    }

    public List<ChatMetricBucketResponse> chatMetrics(
            StreamingPlatform platform, String videoId, Integer from, Integer to) {
        return chatMetrics(findStream(platform, videoId), from, to);
    }

    private List<ChatMetricBucketResponse> chatMetrics(Stream stream, Integer from, Integer to) {
        validateOptionalRange(from, to);
        ChatAnalysisJob job = selectJob(stream);
        if (!metricsAreReadable(job)) {
            return List.of();
        }
        List<ChatMetricBucket> buckets =
                from == null
                        ? metricRepository.findByAnalysisJobIdOrderByBucketOffsetSeconds(job.getId())
                        : metricRepository
                                .findByAnalysisJobIdAndBucketOffsetSecondsBetweenOrderByBucketOffsetSeconds(
                                        job.getId(), from, to);
        return buckets
                .stream()
                .map(ChatMetricBucketResponse::from)
                .toList();
    }

    private ChatAnalysisJob selectJob(Stream stream) {
        return jobRepository
                .findFirstByStreamIdAndAnalysisVersionAndStatusOrderByCreatedAtDesc(
                        stream.getId(), properties.analysisVersion(), ChatAnalysisStatus.SUCCESS)
                .or(
                        () ->
                                jobRepository
                                        .findFirstByStreamIdAndAnalysisVersionOrderByCreatedAtDesc(
                                                stream.getId(), properties.analysisVersion()))
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "Chat analysis job not found"));
    }

    private boolean metricsAreReadable(ChatAnalysisJob job) {
        return job.getStatus() == ChatAnalysisStatus.SUCCESS;
    }

    private Stream findStream(Long streamId) {
        return streamQueryService.find(streamId);
    }

    private Stream findStream(StreamingPlatform platform, String videoId) {
        return streamQueryService.find(platform, videoId);
    }

    private void validateRange(int from, int to) {
        if (from < 0 || to < from || to - (long) from > MAX_RANGE_SECONDS) {
            throw new IllegalArgumentException("Invalid metric range");
        }
    }

    private void validateOptionalRange(Integer from, Integer to) {
        if (from == null && to == null) {
            return;
        }
        if (from == null || to == null) {
            throw new IllegalArgumentException("Both from and to must be provided");
        }
        validateRange(from, to);
    }
}
