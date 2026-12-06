package com.captus.api.domain.collection.messaging;

import com.captus.api.domain.collection.dto.PipelineJobRequest;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class PipelineJobRequestFactory {

    private static final int SCHEMA_VERSION = 1;

    public PipelineJobRequest create(CollectionJob job) {
        if (job.getType() != CollectionType.VOD) {
            throw new IllegalArgumentException("pipeline job requests support VOD only");
        }
        if (job.getRequestEventId() == null || job.getCreatedAt() == null) {
            throw new IllegalStateException("persisted job request metadata is required");
        }
        return new PipelineJobRequest(
                job.getRequestEventId(),
                eventType(job.getJobKind()),
                SCHEMA_VERSION,
                job.getCreatedAt().toString(),
                job.getId(),
                job.getPlatform().name().toLowerCase(Locale.ROOT),
                job.getType().name(),
                job.getTargetUrl(),
                options(job.getJobKind()));
    }

    private String eventType(CollectionJobKind jobKind) {
        return jobKind == CollectionJobKind.CHAT
                ? "chat.job.request"
                : "clip.job.request";
    }

    private Map<String, Object> options(CollectionJobKind jobKind) {
        return jobKind == CollectionJobKind.CHAT
                ? Map.of("chat_format", "parquet")
                : Map.of();
    }
}
