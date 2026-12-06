package com.captus.api.domain.channel.entity;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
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
        name = "channels",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_channels_platform_platform_channel_id",
                        columnNames = {"platform", "platform_channel_id"}))
public class Channel extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private StreamingPlatform platform;

    @Column(name = "platform_channel_id", nullable = false)
    private String platformChannelId;

    @Column(name = "channel_name", nullable = false)
    private String channelName;

    public void updateName(String channelName) {
        this.channelName = channelName;
    }
}
