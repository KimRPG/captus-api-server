package com.captus.api.domain.collection.dto;

import com.captus.api.domain.collection.type.CollectionJobKind;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record CollectionRequest(String url, CollectionJobKind jobKind) {

    public CollectionJobKind resolvedJobKind() {
        return jobKind == null ? CollectionJobKind.CHAT : jobKind;
    }
}
