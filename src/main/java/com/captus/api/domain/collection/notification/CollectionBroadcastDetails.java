package com.captus.api.domain.collection.notification;

import com.captus.api.domain.collection.dto.PipelineBroadcastPayload;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;

record CollectionBroadcastDetails(
        String channelName,
        String channelId,
        String title,
        String category) {

    static CollectionBroadcastDetails from(PipelineBroadcastPayload broadcast) {
        if (broadcast == null) {
            return unavailable();
        }
        return new CollectionBroadcastDetails(
                broadcast.channelName(),
                broadcast.channelId(),
                broadcast.title(),
                broadcast.category());
    }

    static CollectionBroadcastDetails from(BroadcastInfoResponse broadcast) {
        if (broadcast == null) {
            return unavailable();
        }
        return new CollectionBroadcastDetails(
                broadcast.channelName(),
                broadcast.channelId(),
                broadcast.title(),
                broadcast.category());
    }

    static CollectionBroadcastDetails unavailable() {
        return new CollectionBroadcastDetails(null, null, null, null);
    }
}
