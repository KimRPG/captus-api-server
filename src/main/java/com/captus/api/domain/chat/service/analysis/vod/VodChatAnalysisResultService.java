package com.captus.api.domain.chat.service.analysis.vod;

import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.entity.ChatAnalysisSummary;
import com.captus.api.domain.chat.entity.ChatMetricBucket;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.chat.repository.ChatAnalysisSummaryRepository;
import com.captus.api.domain.chat.repository.ChatMetricBucketRepository;
import jakarta.persistence.EntityNotFoundException;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class VodChatAnalysisResultService {

    private final ChatAnalysisJobRepository jobRepository;
    private final ChatMetricBucketRepository bucketRepository;
    private final ChatAnalysisSummaryRepository summaryRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public boolean isCompleted(UUID analysisJobId) {
        return jobRepository
                .findById(analysisJobId)
                .map(job -> job.getStatus() == ChatAnalysisStatus.SUCCESS)
                .orElseThrow(
                        () ->
                                new EntityNotFoundException(
                                        "Chat analysis job not found: " + analysisJobId));
    }

    @Transactional
    public void save(UUID analysisJobId, VodChatAnalysisResult result, int windowSeconds) {
        ChatAnalysisJob job =
                jobRepository
                        .findByIdForUpdate(analysisJobId)
                        .orElseThrow(
                                () ->
                                        new EntityNotFoundException(
                                                "Chat analysis job not found: " + analysisJobId));
        if (job.getStatus() == ChatAnalysisStatus.SUCCESS) {
            return;
        }
        if (job.getStatus() == ChatAnalysisStatus.FAILED) {
            throw new IllegalStateException("Failed chat analysis job cannot be overwritten");
        }

        bucketRepository.deleteByAnalysisJobId(analysisJobId);
        bucketRepository.flush();
        List<ChatMetricBucket> buckets =
                result.buckets().stream()
                        .map(bucket -> toEntity(job, bucket, windowSeconds))
                        .toList();
        bucketRepository.saveAll(buckets);
        bucketRepository.flush();

        VodChatBucketResult peak = peak(result.buckets());
        double averageMessageCount =
                result.buckets().isEmpty()
                        ? 0
                        : (double) result.totalMessageCount() / result.buckets().size();
        ChatAnalysisSummary summary =
                summaryRepository
                        .findByAnalysisJobId(analysisJobId)
                        .orElseGet(() -> emptySummary(job));
        summary.replace(
                result.totalMessageCount(),
                peak == null ? 0 : peak.messageCount(),
                peak == null ? 0 : peak.bucketOffsetSeconds(),
                result.totalDonationCount(),
                result.totalDonationAmount(),
                result.totalSubscriptionCount(),
                averageMessageCount,
                true);
        summaryRepository.save(summary);

        if (job.getStatus() == ChatAnalysisStatus.QUEUED) {
            job.start(clock.instant());
        }
        job.progress(result.totalMessageCount(), result.lastProcessedOffsetSeconds());
        job.succeed(clock.instant());
    }

    private ChatMetricBucket toEntity(
            ChatAnalysisJob job, VodChatBucketResult bucket, int windowSeconds) {
        return ChatMetricBucket.builder()
                .stream(job.getStream())
                .analysisJob(job)
                .bucketOffsetSeconds(bucket.bucketOffsetSeconds())
                .windowSeconds(windowSeconds)
                .messageCount(bucket.messageCount())
                .donationCount(bucket.donationCount())
                .donationAmountSum(bucket.donationAmountSum())
                .subscriptionCount(bucket.subscriptionCount())
                .build();
    }

    private ChatAnalysisSummary emptySummary(ChatAnalysisJob job) {
        return ChatAnalysisSummary.builder()
                .analysisJob(job)
                .totalMessageCount(0L)
                .peakMessageCount(0)
                .peakOffsetSeconds(0)
                .totalDonationCount(0L)
                .totalDonationAmount(0L)
                .totalSubscriptionCount(0L)
                .averageMessageCount(0.0)
                .build();
    }

    private VodChatBucketResult peak(List<VodChatBucketResult> buckets) {
        return buckets.stream()
                .max(
                        Comparator.comparingInt(VodChatBucketResult::messageCount)
                                .thenComparing(
                                        VodChatBucketResult::bucketOffsetSeconds,
                                        Comparator.reverseOrder()))
                .orElse(null);
    }
}
