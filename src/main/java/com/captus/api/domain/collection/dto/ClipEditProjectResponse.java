package com.captus.api.domain.collection.dto;

import com.captus.api.domain.collection.entity.CollectionJobClipEdit;
import java.time.Instant;
import java.util.Map;

public record ClipEditProjectResponse(Instant updatedAt, Map<String, Object> project) {

    public static ClipEditProjectResponse original(Map<String, Object> project) {
        return new ClipEditProjectResponse(null, project);
    }

    public static ClipEditProjectResponse from(CollectionJobClipEdit edit) {
        return new ClipEditProjectResponse(edit.getUpdatedAt(), edit.getDocument());
    }
}
