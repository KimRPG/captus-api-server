package com.captus.api.domain.collection.notification;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.service.CollectionRequestResult;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.UUID;

record CollectionNotificationContext(
        Long userId,
        String username,
        UUID jobId,
        CollectionJobKind jobKind,
        StreamingPlatform platform,
        String targetId,
        String targetUrl,
        boolean reused) {

    static CollectionNotificationContext from(
            AuthenticatedUser user, CollectionRequestResult result) {
        CollectionJob job = result.job();
        return new CollectionNotificationContext(
                user.id(),
                user.nickname(),
                job.getId(),
                job.getJobKind(),
                job.getPlatform(),
                job.getTargetId(),
                job.getTargetUrl(),
                result.reused());
    }
}
