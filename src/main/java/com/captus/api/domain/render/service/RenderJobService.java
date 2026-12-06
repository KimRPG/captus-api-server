package com.captus.api.domain.render.service;

import com.captus.api.domain.collection.service.ClipEditDocumentLimits;
import com.captus.api.domain.collection.service.CollectionJobClipService;
import com.captus.api.domain.render.dto.CreateRenderJobRequest;
import com.captus.api.domain.render.dto.RenderJobRecord;
import com.captus.api.domain.render.dto.RenderJobResponse;
import com.captus.api.domain.render.dto.RenderOutput;
import com.captus.api.domain.render.dto.UpdateRenderJobRequest;
import com.captus.api.domain.render.entity.RenderJob;
import com.captus.api.domain.render.entity.RenderJobDocument;
import com.captus.api.domain.render.exception.RenderJobException;
import com.captus.api.domain.render.repository.RenderJobDocumentRepository;
import com.captus.api.domain.render.repository.RenderJobRepository;
import com.captus.api.domain.render.type.RenderJobStatus;
import com.captus.api.domain.user.service.UserLockService;
import com.captus.api.global.objectstorage.ObjectDownloadUrlSigner;
import jakarta.persistence.EntityNotFoundException;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class RenderJobService {

    private static final List<RenderJobStatus> ACTIVE =
            List.of(
                    RenderJobStatus.STARTING,
                    RenderJobStatus.RENDERING,
                    RenderJobStatus.SUBMISSION_UNKNOWN);
    private final RenderJobRepository repository;
    private final RenderJobDocumentRepository documentRepository;
    private final CollectionJobClipService clipService;
    private final UserLockService userLockService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ObjectDownloadUrlSigner urlSigner;

    public record Creation(RenderJobRecord record, boolean created) {}

    public record Pending(UUID jobId, Long userId) {}

    @Transactional
    public Creation create(CreateRenderJobRequest request) {
        validate(request);
        userLockService.lock(request.userId());
        RenderJob existing = repository.findById(request.jobId()).orElse(null);
        if (existing != null) {
            if (!existing.getUserId().equals(request.userId())) {
                throw notFound();
            }
            if (!existing.getInputHash().equals(request.inputHash())
                    || !existing.getClip()
                            .getCollectionJob()
                            .getId()
                            .equals(request.collectionJobId())
                    || !existing.getClip().getClipId().equals(request.clipId())) {
                throw new RenderJobException(
                        409, "RENDER_REQUEST_CONFLICT", "같은 요청 ID로 다른 편집 내용을 내보낼 수 없어요.");
            }
            return new Creation(RenderJobRecord.from(existing), false);
        }
        var clip = clipService.find(request.collectionJobId(), request.clipId(), request.userId());
        if (repository.findFirstByUserIdAndStatusIn(request.userId(), ACTIVE).isPresent()) {
            throw new RenderJobException(429, "RENDER_ALREADY_ACTIVE", "이미 내보내는 영상이 있어요.");
        }
        RenderJob job = repository.saveAndFlush(RenderJob.create(request, clip, clock.instant()));
        documentRepository.saveAndFlush(new RenderJobDocument(job.getId(), request.document()));
        return new Creation(RenderJobRecord.from(job), true);
    }

    @Transactional(readOnly = true)
    public RenderJobRecord record(Long userId, UUID jobId) {
        return RenderJobRecord.from(owned(userId, jobId));
    }

    @Transactional(readOnly = true)
    public UUID active(Long userId) {
        return repository
                .findFirstByUserIdAndStatusIn(userId, ACTIVE)
                .map(RenderJob::getId)
                .orElse(null);
    }

    @Transactional
    public boolean update(Long userId, UUID jobId, UpdateRenderJobRequest request) {
        return repository
                .findForUpdate(jobId, userId)
                .orElseThrow(this::notFound)
                .update(request, clock.instant());
    }

    @Transactional(readOnly = true)
    public List<RenderJobResponse> history(
            Long userId, UUID collectionJobId, String clipId, int page, int size) {
        if (page < 0 || size < 1 || size > 50 || (clipId != null && collectionJobId == null)) {
            throw new IllegalArgumentException("Invalid history pagination or clip filter");
        }
        return repository
                .findHistory(userId, collectionJobId, clipId, PageRequest.of(page, size))
                .stream()
                .map(job -> {
                    String thumbnail = job.getClip().getThumbnailS3Uri();
                    return RenderJobResponse.from(
                            job, thumbnail == null ? null : urlSigner.sign(thumbnail).url());
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<RenderOutput> output(UUID jobId) {
        return repository.findById(jobId).map(job -> new RenderOutput(
                job.getId(), job.getUserId(), job.getStatus(), job.getRegion(), job.getBucketName(),
                job.getOutKey()));
    }

    @Transactional(readOnly = true)
    public Map<UUID, String> thumbnailUrls(Collection<UUID> jobIds) {
        Map<UUID, String> urls = new HashMap<>();
        for (RenderJob job : repository.findAllById(jobIds)) {
            String thumbnail = job.getClip().getThumbnailS3Uri();
            if (thumbnail != null) urls.put(job.getId(), urlSigner.sign(thumbnail).url());
        }
        return urls;
    }

    @Transactional(readOnly = true)
    public RenderJobResponse status(Long userId, UUID jobId) {
        return RenderJobResponse.from(owned(userId, jobId));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> document(Long userId, UUID jobId) {
        owned(userId, jobId);
        return documentRepository.findById(jobId).orElseThrow(this::notFound).getDocument();
    }

    @Transactional(readOnly = true)
    public List<Pending> pending() {
        return repository
                .findByStatusInOrderByLastCheckedAtAsc(ACTIVE, PageRequest.of(0, 50))
                .stream()
                .map(job -> new Pending(job.getId(), job.getUserId()))
                .toList();
    }

    @Transactional
    public void markChecked(UUID jobId) {
        repository.markChecked(jobId, clock.instant());
    }

    private RenderJob owned(Long userId, UUID jobId) {
        return repository.findByIdAndUserId(jobId, userId).orElseThrow(this::notFound);
    }

    private EntityNotFoundException notFound() {
        return new EntityNotFoundException("Render job not found");
    }

    private void validate(CreateRenderJobRequest request) {
        if (request == null
                || request.jobId() == null
                || request.userId() == null
                || request.userId() < 1
                || request.collectionJobId() == null
                || request.clipId() == null
                || !request.clipId().matches("[\\w-]{1,200}")
                || request.inputHash() == null
                || !request.inputHash().matches("[a-f0-9]{64}")
                || request.region() == null
                || !request.region().matches("[a-z0-9-]{1,50}")
                || request.functionName() == null
                || !request.functionName().matches("[A-Za-z0-9_-]{1,200}")
                || request.bucketName() == null
                || !request.bucketName().matches("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]")
                || request.document() == null
                || request.document().isEmpty()
                || objectMapper.writeValueAsBytes(request.document()).length > ClipEditDocumentLimits.MAX_DOCUMENT_BYTES) {
            throw new IllegalArgumentException("Invalid render request");
        }
    }
}
