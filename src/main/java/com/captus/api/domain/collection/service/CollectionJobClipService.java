package com.captus.api.domain.collection.service;

import com.captus.api.domain.chat.config.ChatAnalysisProperties;
import com.captus.api.domain.collection.dto.CollectionJobClipChatCount;
import com.captus.api.domain.collection.dto.PipelineClipPayload;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import jakarta.persistence.EntityNotFoundException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CollectionJobClipService {

    private final CollectionJobClipRepository clipRepository;
    private final CollectionJobStateService stateService;

    public CollectionJobClipService(
            CollectionJobClipRepository clipRepository,
            CollectionJobStateService stateService) {
        this.clipRepository = clipRepository;
        this.stateService = stateService;
    }

    @Transactional
    public void upsert(CollectionJob job, List<PipelineClipPayload> clips) {
        requireUniqueClipIds(clips);
        Map<String, CollectionJobClip> existingByClipId =
                clipRepository
                        .findAllByCollectionJobIdForUpdate(job.getId())
                        .stream()
                        .collect(
                                Collectors.toMap(
                                        CollectionJobClip::getClipId,
                                        Function.identity()));
        List<CollectionJobClip> results =
                clips.stream()
                        .map(
                                clip ->
                                        upsert(
                                                job,
                                                clip,
                                                existingByClipId.get(clip.clipId())))
                        .toList();
        clipRepository.saveAll(results);
    }

    private void requireUniqueClipIds(List<PipelineClipPayload> clips) {
        Set<String> clipIds = new HashSet<>();
        if (clips.stream().anyMatch(clip -> !clipIds.add(clip.clipId()))) {
            throw new IllegalArgumentException(
                    "clip_id must be unique within collection job event");
        }
    }

    @Transactional(readOnly = true)
    public CollectionJobClip find(UUID jobId, String clipId, Long userId) {
        requireClipJob(jobId, userId);
        return clipRepository.findByCollectionJobIdAndClipId(jobId, clipId)
                .orElseThrow(() -> new EntityNotFoundException("Clip not found"));
    }

    @Transactional(readOnly = true)
    public List<CollectionJobClip> findAll(UUID jobId, Long userId) {
        requireClipJob(jobId, userId);
        return clipRepository.findAllByCollectionJobIdOrderBySpikeSecAsc(jobId);
    }

    @Transactional(readOnly = true)
    public List<CollectionJobClipChatCount> findAllWithChatCount(UUID jobId, Long userId) {
        requireClipJob(jobId, userId);
        return clipRepository.findAllWithChatCount(
                jobId, ChatAnalysisProperties.REQUIRED_WINDOW_SECONDS);
    }

    private void requireClipJob(UUID jobId, Long userId) {
        CollectionJob job = stateService.find(jobId, userId);
        if (job.getJobKind() != CollectionJobKind.CLIP) {
            throw new EntityNotFoundException("Clip collection job not found");
        }
    }

    private CollectionJobClip upsert(
            CollectionJob job,
            PipelineClipPayload payload,
            CollectionJobClip existing) {
        CollectionJobClip clip =
                existing == null
                        ? CollectionJobClip.builder()
                                .collectionJob(job)
                                .clipId(payload.clipId())
                                .build()
                        : existing;
        clip.update(
                payload.spikeSec(),
                payload.startSec(),
                payload.endSec(),
                payload.title(),
                payload.summary(),
                payload.score(),
                payload.s3Uri(),
                payload.editS3Uri(),
                payload.thumbnailS3Uri());
        return clip;
    }
}
