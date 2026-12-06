package com.captus.api.domain.collection.dto;

import com.captus.api.domain.chat.dto.ChatBroadcastPayload;
import com.captus.api.domain.stream.service.VodStreamMetadata;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PipelineBroadcastPayload(
        String title,
        String channelName,
        String channelId,
        JsonNode videoId,
        String category,
        Long concurrentUserCount,
        Long openDateMs,
        Double duration,
        String thumbnailUrl) {

    public ChatBroadcastPayload toChatBroadcastPayload() {
        return new ChatBroadcastPayload(
                title,
                channelName,
                channelId,
                numericVideoId(),
                category,
                concurrentUserCount,
                openDateMs,
                roundedDuration(),
                thumbnailUrl);
    }

    public VodStreamMetadata toVodStreamMetadata() {
        return new VodStreamMetadata(
                title,
                channelName,
                channelId,
                category,
                openDateMs,
                roundedDuration(),
                thumbnailUrl);
    }

    private Long numericVideoId() {
        if (videoId == null || videoId.isNull()) {
            return null;
        }
        try {
            return videoId.isIntegralNumber()
                    ? videoId.asLong()
                    : Long.valueOf(videoId.asString());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "pipeline broadcast video_id must be numeric", exception);
        }
    }

    private Long roundedDuration() {
        if (duration == null) {
            return null;
        }
        if (!Double.isFinite(duration) || duration < 0) {
            throw new IllegalArgumentException(
                    "pipeline broadcast duration must not be negative");
        }
        return (long) Math.ceil(duration);
    }
}
