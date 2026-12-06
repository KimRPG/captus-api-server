package com.captus.api.domain.chat.entity;

import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Table(
        name = "chat_metric_buckets",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_chat_metric_buckets_job_bucket_window",
                        columnNames = {
                            "analysis_job_id", "window_seconds", "bucket_offset_seconds"
                        }))
public class ChatMetricBucket extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stream_id", nullable = false)
    private Stream stream;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_job_id", nullable = false)
    private ChatAnalysisJob analysisJob;

    @Column(name = "bucket_offset_seconds", nullable = false)
    private Integer bucketOffsetSeconds;

    @Column(name = "window_seconds", nullable = false)
    private Integer windowSeconds;

    @Column(name = "message_count", nullable = false)
    private Integer messageCount;

    @Column(name = "donation_count", nullable = false)
    private Integer donationCount;

    @Column(name = "donation_amount_sum", nullable = false)
    private Long donationAmountSum;

    @Builder.Default
    @Column(name = "subscription_count", nullable = false)
    private Integer subscriptionCount = 0;

    public void increment(
            int messageCount,
            int donationCount,
            long donationAmountSum,
            int subscriptionCount) {
        this.messageCount += messageCount;
        this.donationCount += donationCount;
        this.donationAmountSum += donationAmountSum;
        this.subscriptionCount += subscriptionCount;
    }
}
