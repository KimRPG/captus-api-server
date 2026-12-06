package com.captus.api.domain.chat.entity;

import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.chat.type.ChatAnalysisStatus;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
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
@Table(name = "chat_analysis_jobs")
public class ChatAnalysisJob extends BaseTimeEntity {

    @Id
    @Builder.Default
    private UUID id = UUID.randomUUID();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stream_id", nullable = false)
    private Stream stream;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private ChatAnalysisSource source;

    @Column(name = "analysis_version", nullable = false, length = 100)
    private String analysisVersion;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private ChatAnalysisStatus status = ChatAnalysisStatus.QUEUED;

    @Builder.Default
    @Column(name = "processed_message_count", nullable = false)
    private Long processedMessageCount = 0L;

    @Builder.Default
    @Column(name = "last_processed_offset_seconds", nullable = false)
    private Integer lastProcessedOffsetSeconds = 0;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    public void start(Instant startedAt) {
        status = ChatAnalysisStatus.RUNNING;
        this.startedAt = startedAt;
    }

    public void progress(long processedMessageCount, int lastProcessedOffsetSeconds) {
        this.processedMessageCount = processedMessageCount;
        this.lastProcessedOffsetSeconds = lastProcessedOffsetSeconds;
    }

    public void succeed(Instant finishedAt) {
        status = ChatAnalysisStatus.SUCCESS;
        this.finishedAt = finishedAt;
        errorMessage = null;
    }

    public void fail(String errorMessage, Instant finishedAt) {
        status = ChatAnalysisStatus.FAILED;
        this.errorMessage = errorMessage;
        this.finishedAt = finishedAt;
    }
}
