package com.captus.api.domain.collection.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.type.CollectionType;

public record CollectionTarget(
        CollectionType type,
        StreamingPlatform platform,
        String targetId,
        String url) {}
