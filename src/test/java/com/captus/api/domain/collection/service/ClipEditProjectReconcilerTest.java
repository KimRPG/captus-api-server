package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJobClipProjectV2;
import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.domain.collection.repository.CollectionJobClipProjectV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

@ExtendWith(MockitoExtension.class)
class ClipEditProjectReconcilerTest {

    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");
    private static final String SOURCE = "s3://captus/clips/spike_10.edit.json";

    @Mock private CollectionJobClipRepository clipRepository;
    @Mock private CollectionJobClipProjectV2Repository projectRepository;
    @Mock private ClipEditProjectSourceLoader sourceLoader;
    @Mock private ClipEditProjectValidator validator;
    @Mock private ClipEditProjectV2Validator v2Validator;
    @Mock private PlatformTransactionManager transactionManager;
    @Mock private EntityManager entityManager;

    private ClipEditProjectReconciler reconciler;

    @BeforeEach
    void setUp() {
        reconciler = new ClipEditProjectReconciler(
                clipRepository, projectRepository, sourceLoader, validator, v2Validator,
                Clock.fixed(NOW, ZoneOffset.UTC), transactionManager, entityManager);
    }

    @Test
    void storesV2EnvelopeAndMarksClipReady() {
        CollectionJobClip clip = pendingClip();
        Map<String, Object> document = Map.of("version", 2, "document", Map.of("version", 2));
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenReturn(document);

        reconciler.prepare(clip.getId());

        ArgumentCaptor<CollectionJobClipProjectV2> saved =
                ArgumentCaptor.forClass(CollectionJobClipProjectV2.class);
        verify(projectRepository).save(saved.capture());
        assertThat(saved.getValue().getClip()).isSameAs(clip);
        assertThat(saved.getValue().getDocument()).isEqualTo(document);
        assertThat(saved.getValue().getSourceS3Uri()).isEqualTo(SOURCE);
        assertThat(clip.getEditDocumentVersion()).isEqualTo(2);
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
        assertThat(clip.getEditProjectCheckedAt()).isEqualTo(NOW);
        verify(v2Validator).validate(document);
        verifyNoInteractions(validator);
    }

    @Test
    void classifiesV1WithoutCreatingV2Project() {
        CollectionJobClip clip = pendingClip();
        Map<String, Object> document = Map.of("version", 1);
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenReturn(document);

        reconciler.prepare(clip.getId());

        assertThat(clip.getEditDocumentVersion()).isEqualTo(1);
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
        verify(validator).validate(document);
        verifyNoInteractions(projectRepository, v2Validator);
    }

    @Test
    void failedReadRemainsRetryableAndSuccessfulRetryCompletes() {
        CollectionJobClip clip = pendingClip();
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE))
                .thenThrow(new IllegalStateException("temporary storage failure"))
                .thenReturn(Map.of("version", 2));

        reconciler.prepare(clip.getId());
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.FAILED);
        assertThat(clip.getEditProjectCheckedAt()).isEqualTo(NOW);
        assertThat(clip.getEditDocumentVersion()).isNull();

        reconciler.prepare(clip.getId());
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
        verify(projectRepository).save(any());
    }

    @Test
    void databaseFailureDoesNotBreakCaller() {
        CollectionJobClip clip = pendingClip();
        when(clipRepository.findById(clip.getId()))
                .thenThrow(new IllegalStateException("temporary database failure"));

        assertThat(reconciler.prepare(clip.getId())).isEmpty();
        verifyNoInteractions(sourceLoader, projectRepository);
    }

    @Test
    void invalidV2DoesNotBecomeReady() {
        CollectionJobClip clip = pendingClip();
        Map<String, Object> document = Map.of("version", 2);
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenReturn(document);
        doThrow(new InvalidClipEditProjectException()).when(v2Validator).validate(document);

        reconciler.prepare(clip.getId());

        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.FAILED);
        verifyNoInteractions(projectRepository);
    }

    @Test
    void sourceChangedDuringReadDoesNotSaveStaleProject() {
        CollectionJobClip clip = pendingClip();
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenAnswer(invocation -> {
            clip.update(10, 5, 15, null, null, null, null,
                    "s3://captus/clips/replacement.edit.json", null);
            return Map.of("version", 2);
        });

        reconciler.prepare(clip.getId());

        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.PENDING);
        assertThat(clip.getEditDocumentVersion()).isNull();
        verifyNoInteractions(projectRepository);
    }

    @Test
    void failedReadDoesNotOverwriteAnotherPreparersSuccessfulState() {
        CollectionJobClip clip = pendingClip();
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenAnswer(invocation -> {
            clip.completeEditProjectPreparation(2, NOW);
            when(projectRepository.existsByClipIdAndSourceS3Uri(clip.getId(), SOURCE)).thenReturn(true);
            throw new IllegalStateException("temporary storage failure");
        });

        reconciler.prepare(clip.getId());

        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
        assertThat(clip.getEditDocumentVersion()).isEqualTo(2);
        verify(projectRepository, never()).save(any());
    }

    @Test
    void prepareV2StoresPendingDocument() {
        CollectionJobClip clip = pendingClip();
        Map<String, Object> document = Map.of("version", 2);
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenReturn(document);

        reconciler.prepareV2(clip.getId());

        verify(projectRepository).save(any());
        assertThat(clip.getEditDocumentVersion()).isEqualTo(2);
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
    }

    @Test
    void prepareV2SkipsStorageWhenMatchingProjectExists() {
        CollectionJobClip clip = pendingClip();
        when(clipRepository.findById(clip.getId())).thenReturn(Optional.of(clip));
        when(projectRepository.existsByClipIdAndSourceS3Uri(clip.getId(), SOURCE)).thenReturn(true);

        reconciler.prepareV2(clip.getId());

        verifyNoInteractions(sourceLoader);
        verify(clipRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void prepareV2RetriesFailedClipOnNextRequest() {
        CollectionJobClip clip = pendingClip();
        clip.failEditProjectPreparation(NOW);
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenReturn(Map.of("version", 2));

        reconciler.prepareV2(clip.getId());

        verify(projectRepository).save(any());
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
    }

    @Test
    void prepareV2RestoresMissingProjectOfReadyV2Clip() {
        CollectionJobClip clip = pendingClip();
        clip.completeEditProjectPreparation(2, NOW);
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenReturn(Map.of("version", 2));

        reconciler.prepareV2(clip.getId());

        verify(projectRepository).save(any());
    }

    @Test
    void prepareV2RecordsFailureWhenMissingProjectCannotBeRestored() {
        CollectionJobClip clip = pendingClip();
        clip.completeEditProjectPreparation(2, NOW);
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenThrow(new IllegalStateException("storage failure"));

        reconciler.prepareV2(clip.getId());

        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.FAILED);
        verify(projectRepository, never()).save(any());
    }

    @Test
    void prepareV2LeavesReadyV1ClipAlone() {
        CollectionJobClip clip = pendingClip();
        clip.completeEditProjectPreparation(1, NOW);
        when(clipRepository.findById(clip.getId())).thenReturn(Optional.of(clip));

        reconciler.prepareV2(clip.getId());

        verifyNoInteractions(sourceLoader);
    }

    @Test
    void prepareV2KeepsProjectSavedByConcurrentRequest() {
        CollectionJobClip clip = pendingClip();
        stubClip(clip);
        when(sourceLoader.loadRaw(SOURCE)).thenAnswer(invocation -> {
            clip.completeEditProjectPreparation(2, NOW);
            when(projectRepository.existsByClipIdAndSourceS3Uri(clip.getId(), SOURCE)).thenReturn(true);
            return Map.of("version", 2);
        });

        reconciler.prepareV2(clip.getId());

        verify(projectRepository, never()).save(any());
    }

    @Test
    void prepareV2DoesNotBreakCallerOnDatabaseFailure() {
        CollectionJobClip clip = pendingClip();
        when(clipRepository.findById(clip.getId()))
                .thenThrow(new IllegalStateException("temporary database failure"));

        reconciler.prepareV2(clip.getId());

        verifyNoInteractions(sourceLoader);
    }

    @Test
    void readyProjectIsNotLoadedOrOverwrittenAgain() {
        CollectionJobClip clip = pendingClip();
        clip.completeEditProjectPreparation(2, NOW);
        when(clipRepository.findById(clip.getId())).thenReturn(Optional.of(clip));

        reconciler.prepare(clip.getId());

        verifyNoInteractions(sourceLoader, projectRepository);
        verify(clipRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void sameSourceUpdatePreservesPreparedStateAndChangedSourceResetsIt() {
        CollectionJobClip clip = pendingClip();
        clip.completeEditProjectPreparation(2, NOW);

        clip.update(10, 5, 15, "changed title", null, null, null, SOURCE, null);

        assertThat(clip.getEditDocumentVersion()).isEqualTo(2);
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.READY);
        assertThat(clip.getEditProjectCheckedAt()).isEqualTo(NOW);

        clip.update(10, 5, 15, "changed title", null, null, null, SOURCE + ".new", null);

        assertThat(clip.getEditDocumentVersion()).isNull();
        assertThat(clip.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.PENDING);
        assertThat(clip.getEditProjectCheckedAt()).isNull();
    }

    private CollectionJobClip pendingClip() {
        return CollectionJobClip.builder().editS3Uri(SOURCE).build();
    }

    private void stubClip(CollectionJobClip clip) {
        when(clipRepository.findById(clip.getId())).thenReturn(Optional.of(clip));
        when(clipRepository.findByIdForUpdate(clip.getId())).thenReturn(Optional.of(clip));
    }
}
