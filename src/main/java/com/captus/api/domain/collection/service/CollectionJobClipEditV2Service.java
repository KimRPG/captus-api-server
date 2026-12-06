package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.dto.ClipEditProjectV2Response;
import com.captus.api.domain.collection.dto.UpdateClipEditProjectV2Request;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJobClipEditV2;
import com.captus.api.domain.collection.entity.CollectionJobClipProjectV2;
import com.captus.api.domain.collection.exception.ClipEditProjectStateException;
import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.domain.collection.repository.CollectionJobClipEditV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipProjectV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CollectionJobClipEditV2Service {

    private final CollectionJobStateService stateService;
    private final CollectionJobClipRepository clipRepository;
    private final CollectionJobClipProjectV2Repository projectRepository;
    private final CollectionJobClipEditV2Repository editRepository;
    private final ClipEditProjectV2Validator validator;
    private final ClipEditProjectV2MediaService mediaService;
    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public UUID requireClipId(UUID jobId, String clipId, Long userId) {
        return requireClip(jobId, clipId, userId, false).getId();
    }

    @Transactional(readOnly = true)
    public ClipEditProjectV2Response find(UUID jobId, String clipId, Long userId) {
        CollectionJobClip clip = requireClip(jobId, clipId, userId, false);
        CollectionJobClipEditV2 edit = editRepository.findByClipIdAndUserId(clip.getId(), userId)
                .orElse(null);
        if (edit != null && edit.getDocument() != null) {
            return response(edit.getSourceS3Uri(), edit.getDocument(), edit.getRevision(), edit.getUpdatedAt());
        }
        CollectionJobClipProjectV2 original = requireOriginal(clip);
        return response(original.getSourceS3Uri(), original.getDocument(), edit == null ? 0 : edit.getRevision(), null);
    }

    @Transactional
    public ClipEditProjectV2Response update(
            UUID jobId, String clipId, Long userId, UpdateClipEditProjectV2Request request) {
        CollectionJobClip clip = requireClip(jobId, clipId, userId, true);
        CollectionJobClipProjectV2 original = requireOriginal(clip);
        if (request == null) {
            throw new InvalidClipEditProjectException();
        }
        CollectionJobClipEditV2 edit = editRepository.findByClipIdAndUserId(clip.getId(), userId)
                .orElseGet(() -> CollectionJobClipEditV2.builder()
                        .clip(clip).userId(userId).build());
        requireRevision(request.expectedRevision(), edit.getRevision());
        if (edit.getDocument() != null
                && !Objects.equals(edit.getSourceS3Uri(), original.getSourceS3Uri())) {
            throw new ClipEditProjectStateException(HttpStatus.CONFLICT, "edit_project_source_changed");
        }
        validator.validate(request.project());
        mediaService.requireOwnedSources(request.project(), original.getDocument());
        edit.update(original.getSourceS3Uri(), request.project());
        edit = editRepository.saveAndFlush(edit);
        return response(edit.getSourceS3Uri(), edit.getDocument(), edit.getRevision(), edit.getUpdatedAt());
    }

    @Transactional
    public void reset(UUID jobId, String clipId, Long userId, Long expectedRevision) {
        CollectionJobClip clip = requireClip(jobId, clipId, userId, true);
        CollectionJobClipEditV2 edit = editRepository.findByClipIdAndUserId(clip.getId(), userId)
                .orElseGet(() -> CollectionJobClipEditV2.builder().clip(clip).userId(userId).build());
        requireRevision(expectedRevision, edit.getRevision());
        // Keep the user's edit until a matching V2 initial document is available.
        requireOriginal(clip);
        edit.reset();
        editRepository.saveAndFlush(edit);
    }

    private void requireRevision(Long expectedRevision, long currentRevision) {
        if (expectedRevision == null || expectedRevision < 0) {
            throw new InvalidClipEditProjectException();
        }
        if (expectedRevision != currentRevision) {
            throw new ClipEditProjectStateException(HttpStatus.CONFLICT, "edit_project_conflict");
        }
    }

    private CollectionJobClip requireClip(UUID jobId, String clipId, Long userId, boolean lock) {
        CollectionJob job = stateService.find(jobId, userId);
        if (job.getJobKind() != CollectionJobKind.CLIP) {
            throw new EntityNotFoundException("Clip edit project not found");
        }
        CollectionJobClip clip = (lock
                ? clipRepository.findByCollectionJobIdAndClipIdForUpdate(jobId, clipId)
                : clipRepository.findByCollectionJobIdAndClipId(jobId, clipId))
                .orElseThrow(() -> new EntityNotFoundException("Clip edit project not found"));
        if (lock) {
            // 요청 앞단에서 영속성 컨텍스트에 남은 값 대신 잠금 이후의 원본 URI를 확인한다.
            entityManager.refresh(clip);
        }
        return clip;
    }

    private CollectionJobClipProjectV2 requireOriginal(CollectionJobClip clip) {
        if (clip.getEditS3Uri() == null || clip.getEditS3Uri().isBlank()) {
            throw new EntityNotFoundException("Clip edit project not found");
        }
        // Migrated V2 projects coexist with the original V1 S3 document and its status.
        // The shared version describes S3; it must not hide an independently stored V2 project.
        CollectionJobClipProjectV2 stored = projectRepository.findByClipId(clip.getId())
                .filter(project -> Objects.equals(project.getSourceS3Uri(), clip.getEditS3Uri()))
                .orElse(null);
        if (stored != null) {
            return stored;
        }
        if (clip.getEditProjectStatus() == ClipEditProjectStatus.FAILED) {
            throw new ClipEditProjectStateException(
                    HttpStatus.SERVICE_UNAVAILABLE, "edit_project_unavailable");
        }
        if (clip.getEditProjectStatus() != ClipEditProjectStatus.READY) {
            throw new ClipEditProjectStateException(HttpStatus.ACCEPTED, "edit_project_pending");
        }
        if (!Integer.valueOf(2).equals(clip.getEditDocumentVersion())) {
            throw ClipEditProjectStateException.versionUnavailable();
        }
        throw new ClipEditProjectStateException(HttpStatus.ACCEPTED, "edit_project_pending");
    }

    private ClipEditProjectV2Response response(
            String sourceS3Uri, Map<String, Object> project, long revision, Instant updatedAt) {
        ClipEditProjectV2MediaService.ResolvedMedia media =
                mediaService.resolve(project, sourceS3Uri);
        return new ClipEditProjectV2Response(revision, updatedAt, project, media.urls(), media.expiresAt());
    }
}
