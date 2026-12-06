package com.captus.api.domain.stream.entity;

import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.stream.type.StreamStatus;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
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
        name = "streams",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_streams_channel_platform_stream_id",
                        columnNames = {"channel_id", "platform_stream_id"}))
public class Stream extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "channel_id", nullable = false)
    private Channel channel;

    @Column(name = "platform_stream_id", nullable = false)
    private String platformStreamId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, length = 100)
    private String category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private StreamStatus status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "vod_url", length = 1000)
    private String vodUrl;

    @Column(name = "thumbnail_url", length = 2000)
    private String thumbnailUrl;

    public void updateBroadcast(String title, String category, String thumbnailUrl) {
        this.title = title;
        this.category = category;
        if (thumbnailUrl != null && !thumbnailUrl.isBlank()) {
            this.thumbnailUrl = thumbnailUrl;
        }
    }

    public void updateVodUrl(String vodUrl) {
        if (this.vodUrl == null || this.vodUrl.isBlank()) {
            this.vodUrl = vodUrl;
        }
    }

    public void end(Instant endedAt) {
        status = StreamStatus.ENDED;
        this.endedAt = endedAt;
    }
}
