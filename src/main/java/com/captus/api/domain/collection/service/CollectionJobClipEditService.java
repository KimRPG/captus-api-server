package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.dto.ClipEditProjectResponse;
import com.captus.api.domain.collection.dto.ClipEditSourceResponse;
import com.captus.api.domain.collection.dto.UpdateClipEditProjectRequest;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJobClipEdit;
import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.domain.collection.repository.CollectionJobClipEditRepository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import jakarta.persistence.EntityNotFoundException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CollectionJobClipEditService {

    private final CollectionJobStateService stateService;
    private final CollectionJobClipRepository clipRepository;
    private final CollectionJobClipEditRepository editRepository;
    private final ClipEditProjectSourceLoader sourceLoader;
    private final ClipEditProjectValidator validator;
    private final ClipEditSourceLoader editSourceLoader;

    @Transactional(readOnly = true)
    public ClipEditProjectResponse find(UUID jobId, String clipId, Long userId) {
        CollectionJob job = requireClipJob(jobId, userId);
        CollectionJobClip clip =
                clipRepository
                        .findByCollectionJobIdAndClipId(job.getId(), clipId)
                        .orElseThrow(this::notFound);
        return editRepository
                .findByClipIdAndUserId(clip.getId(), userId)
                .map(ClipEditProjectResponse::from)
                .orElseGet(
                        () ->
                                ClipEditProjectResponse.original(
                                        sourceLoader.load(clip.getEditS3Uri())));
    }

    @Transactional(readOnly = true)
    public ClipEditSourceResponse source(UUID jobId, String clipId, Long userId) {
        CollectionJob job = requireClipJob(jobId, userId);
        CollectionJobClip clip = clipRepository
                .findByCollectionJobIdAndClipId(job.getId(), clipId)
                .orElseThrow(this::notFound);
        return editSourceLoader.load(clip);
    }

    @Transactional
    public ClipEditProjectResponse update(
            UUID jobId,
            String clipId,
            Long userId,
            UpdateClipEditProjectRequest request) {
        CollectionJob job = requireClipJob(jobId, userId);
        CollectionJobClip clip =
                clipRepository
                        .findByCollectionJobIdAndClipIdForUpdate(job.getId(), clipId)
                        .orElseThrow(this::notFound);
        if (request == null) {
            throw new InvalidClipEditProjectException();
        }
        validator.validate(request.project());

        CollectionJobClipEdit edit =
                editRepository
                        .findByClipIdAndUserId(clip.getId(), userId)
                        .orElse(null);
        if (edit == null) {
            edit =
                    CollectionJobClipEdit.builder()
                            .clip(clip)
                            .userId(userId)
                            .document(request.project())
                            .build();
        } else {
            edit.update(request.project());
        }
        return ClipEditProjectResponse.from(editRepository.saveAndFlush(edit));
    }

    @Transactional
    public void reset(UUID jobId, String clipId, Long userId) {
        CollectionJob job = requireClipJob(jobId, userId);
        CollectionJobClip clip =
                clipRepository
                        .findByCollectionJobIdAndClipIdForUpdate(job.getId(), clipId)
                        .orElseThrow(this::notFound);
        editRepository
                .findByClipIdAndUserId(clip.getId(), userId)
                .ifPresent(editRepository::delete);
    }

    private CollectionJob requireClipJob(UUID jobId, Long userId) {
        CollectionJob job = stateService.find(jobId, userId);
        if (job.getJobKind() != CollectionJobKind.CLIP) {
            throw notFound();
        }
        return job;
    }

    private EntityNotFoundException notFound() {
        return new EntityNotFoundException("Clip edit project not found");
    }
}
