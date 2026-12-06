package com.captus.api.domain.collection.notification;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.type.CollectionJobKind;
import java.util.UUID;

public record CollectionRequestPublished(
        UUID jobId, CollectionJobKind jobKind, StreamingPlatform platform,
        String targetId, String targetUrl, boolean automatic, boolean republished) {}
