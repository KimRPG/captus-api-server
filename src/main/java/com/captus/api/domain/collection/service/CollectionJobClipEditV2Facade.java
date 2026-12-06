package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.dto.ClipEditProjectV2Response;
import com.captus.api.domain.collection.dto.UpdateClipEditProjectV2Request;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Prepares a clip's initial document on first use. Storage reads stay outside the edit service's
 * transactions and clip locks, and run only after the requester's access is confirmed.
 */
@Service
@RequiredArgsConstructor
public class CollectionJobClipEditV2Facade {

    private final CollectionJobClipEditV2Service editService;
    private final ClipEditProjectReconciler reconciler;

    public ClipEditProjectV2Response find(UUID jobId, String clipId, Long userId) {
        prepare(jobId, clipId, userId);
        return editService.find(jobId, clipId, userId);
    }

    public ClipEditProjectV2Response update(
            UUID jobId, String clipId, Long userId, UpdateClipEditProjectV2Request request) {
        prepare(jobId, clipId, userId);
        return editService.update(jobId, clipId, userId, request);
    }

    public void reset(UUID jobId, String clipId, Long userId, Long expectedRevision) {
        prepare(jobId, clipId, userId);
        editService.reset(jobId, clipId, userId, expectedRevision);
    }

    private void prepare(UUID jobId, String clipId, Long userId) {
        reconciler.prepareV2(editService.requireClipId(jobId, clipId, userId));
    }
}
