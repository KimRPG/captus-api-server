package com.captus.api.domain.chat.service.analysis.vod;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.dto.ChatBroadcastPayload;
import java.net.URI;

public record VodChatAnalysisRequest(
        StreamingPlatform platform,
        ChatBroadcastPayload broadcast,
        String parquetUri) {

    public VodChatAnalysisRequest {
        require(platform != null, "platform must not be null");
        require(broadcast != null, "broadcast must not be null");
        require(broadcast.videoId() != null, "broadcast videoId must not be null");
        require(parquetUri != null && !parquetUri.isBlank(), "parquetUri must not be blank");
        URI uri = URI.create(parquetUri);
        require("s3".equalsIgnoreCase(uri.getScheme()), "parquetUri scheme must be s3");
        require(
                uri.getHost() != null && !uri.getHost().isBlank(),
                "parquetUri bucket must not be blank");
        require(
                uri.getPath() != null && uri.getPath().length() > 1,
                "parquetUri key must not be blank");
    }

    public String videoId() {
        return broadcast.videoId().toString();
    }

    public String bucket() {
        return parsedUri().getHost();
    }

    public String key() {
        return parsedUri().getPath().substring(1);
    }

    private URI parsedUri() {
        return URI.create(parquetUri);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
