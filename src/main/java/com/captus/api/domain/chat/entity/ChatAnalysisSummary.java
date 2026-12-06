package com.captus.api.domain.chat.entity;

import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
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
        name = "chat_analysis_summaries",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_chat_analysis_summaries_job",
                        columnNames = "analysis_job_id"))
public class ChatAnalysisSummary extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_job_id", nullable = false)
    private ChatAnalysisJob analysisJob;

    @Column(name = "total_message_count", nullable = false)
    private Long totalMessageCount;

    @Column(name = "peak_message_count", nullable = false)
    private Integer peakMessageCount;

    @Column(name = "peak_offset_seconds", nullable = false)
    private Integer peakOffsetSeconds;

    @Column(name = "total_donation_count", nullable = false)
    private Long totalDonationCount;

    @Column(name = "total_donation_amount", nullable = false)
    private Long totalDonationAmount;

    @Builder.Default
    @Column(name = "total_subscription_count", nullable = false)
    private Long totalSubscriptionCount = 0L;

    @Column(name = "average_message_count", nullable = false)
    private Double averageMessageCount;

    @Builder.Default
    @Column(nullable = false)
    private boolean completed = false;

    public void replace(
            long totalMessageCount,
            int peakMessageCount,
            int peakOffsetSeconds,
            long totalDonationCount,
            long totalDonationAmount,
            long totalSubscriptionCount,
            double averageMessageCount,
            boolean completed) {
        this.totalMessageCount = totalMessageCount;
        this.peakMessageCount = peakMessageCount;
        this.peakOffsetSeconds = peakOffsetSeconds;
        this.totalDonationCount = totalDonationCount;
        this.totalDonationAmount = totalDonationAmount;
        this.totalSubscriptionCount = totalSubscriptionCount;
        this.averageMessageCount = averageMessageCount;
        this.completed = completed;
    }
}
