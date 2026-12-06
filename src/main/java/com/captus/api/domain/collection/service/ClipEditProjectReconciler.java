package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJobClipProjectV2;
import com.captus.api.domain.collection.repository.CollectionJobClipProjectV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
public class ClipEditProjectReconciler {

    private final CollectionJobClipRepository clipRepository;
    private final CollectionJobClipProjectV2Repository projectRepository;
    private final ClipEditProjectSourceLoader sourceLoader;
    private final ClipEditProjectValidator validator;
    private final ClipEditProjectV2Validator v2Validator;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final EntityManager entityManager;

    public ClipEditProjectReconciler(
            CollectionJobClipRepository clipRepository,
            CollectionJobClipProjectV2Repository projectRepository,
            ClipEditProjectSourceLoader sourceLoader,
            ClipEditProjectValidator validator,
            ClipEditProjectV2Validator v2Validator,
            Clock clock,
            PlatformTransactionManager transactionManager,
            EntityManager entityManager) {
        this.clipRepository = clipRepository;
        this.projectRepository = projectRepository;
        this.sourceLoader = sourceLoader;
        this.validator = validator;
        this.v2Validator = v2Validator;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.entityManager = entityManager;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Optional<CollectionJobClip> prepare(UUID clipId) {
        try {
            Optional<CollectionJobClip> clip = transactionTemplate.execute(status ->
                    clipRepository.findById(clipId));
            Source source = clip.filter(value -> value.getEditProjectStatus() != ClipEditProjectStatus.READY)
                    .filter(value -> value.getEditS3Uri() != null && !value.getEditS3Uri().isBlank())
                    .map(Source::from)
                    .orElse(null);
            if (source == null) {
                return clip;
            }
            prepare(source);
            return transactionTemplate.execute(status -> clipRepository.findById(clipId));
        } catch (RuntimeException exception) {
            log.warn("Could not resolve clip edit project: clipId={}, failure={}",
                    clipId, exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /**
     * Prepares the initial V2 document a request is about to use. A failure is recorded on the
     * clip, so the caller reports the clip's state instead of this method throwing.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void prepareV2(UUID clipId) {
        try {
            Source source = transactionTemplate.execute(status -> clipRepository.findById(clipId)
                    .filter(this::needsV2Project)
                    .map(Source::from)
                    .orElse(null));
            if (source != null) {
                prepare(source);
            }
        } catch (RuntimeException exception) {
            log.warn("Could not prepare V2 edit project: clipId={}, failure={}",
                    clipId, exception.getClass().getSimpleName());
        }
    }

    private boolean needsV2Project(CollectionJobClip clip) {
        String source = clip.getEditS3Uri();
        if (source == null || source.isBlank() || hasV2Project(clip, source)) {
            return false;
        }
        return clip.getEditProjectStatus() != ClipEditProjectStatus.READY || isV2(clip);
    }

    private boolean isV2(CollectionJobClip clip) {
        return Integer.valueOf(2).equals(clip.getEditDocumentVersion());
    }

    private boolean hasV2Project(CollectionJobClip clip, String source) {
        return projectRepository.existsByClipIdAndSourceS3Uri(clip.getId(), source);
    }

    private void prepare(Source source) {
        try {
            Map<String, Object> document = sourceLoader.loadRaw(source.s3Uri());
            int version = validate(document);
            transactionTemplate.executeWithoutResult(status ->
                    lockCurrentClip(source)
                            .ifPresent(clip -> {
                                if (version == 2) {
                                    CollectionJobClipProjectV2 project = projectRepository
                                            .findByClipId(clip.getId())
                                            .orElseGet(() -> CollectionJobClipProjectV2.builder()
                                                    .clip(clip)
                                                    .build());
                                    project.update(source.s3Uri(), document);
                                    projectRepository.save(project);
                                }
                                clip.completeEditProjectPreparation(version, clock.instant());
                            }));
        } catch (RuntimeException exception) {
            log.warn("Clip edit project preparation failed: clipId={}, failure={}",
                    source.clipId(), exception.getClass().getSimpleName());
            recordFailure(source);
        }
    }

    private int validate(Map<String, Object> document) {
        Object value = document == null ? null : document.get("version");
        if (value instanceof Number version && version.doubleValue() == 1) {
            validator.validate(document);
            return 1;
        }
        if (value instanceof Number version && version.doubleValue() == 2) {
            v2Validator.validate(document);
            return 2;
        }
        throw new IllegalStateException("Unsupported clip edit project version");
    }

    private void recordFailure(Source source) {
        try {
            transactionTemplate.executeWithoutResult(status ->
                    lockCurrentClip(source)
                            .ifPresent(clip -> clip.failEditProjectPreparation(clock.instant())));
        } catch (RuntimeException exception) {
            log.warn("Could not record clip edit project preparation failure: clipId={}, failure={}",
                    source.clipId(), exception.getClass().getSimpleName());
        }
    }

    private boolean isCurrent(CollectionJobClip clip, Source source) {
        return Objects.equals(clip.getEditS3Uri(), source.s3Uri())
                && (clip.getEditProjectStatus() != ClipEditProjectStatus.READY
                        || (isV2(clip) && !hasV2Project(clip, source.s3Uri())));
    }

    private Optional<CollectionJobClip> lockCurrentClip(Source source) {
        return clipRepository.findByIdForUpdate(source.clipId())
                .map(clip -> {
                    // 목록 요청의 영속성 컨텍스트에 남은 값 대신 잠금 이후의 URI와 상태를 확인한다.
                    entityManager.refresh(clip);
                    return clip;
                })
                .filter(clip -> isCurrent(clip, source));
    }

    private record Source(UUID clipId, String s3Uri) {

        private static Source from(CollectionJobClip clip) {
            return new Source(clip.getId(), clip.getEditS3Uri());
        }
    }
}
