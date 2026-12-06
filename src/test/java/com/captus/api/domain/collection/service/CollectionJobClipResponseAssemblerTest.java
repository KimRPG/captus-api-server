package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.dto.CollectionJobClipResponse;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import com.captus.api.domain.collection.repository.CollectionJobClipProjectV2Repository;
import com.captus.api.global.objectstorage.ObjectDownloadUrlSigner;
import com.captus.api.global.objectstorage.PresignedObjectUrl;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CollectionJobClipResponseAssemblerTest {

    @Mock private ObjectDownloadUrlSigner urlSigner;
    @Mock private ClipEditProjectReconciler editProjectReconciler;
    @Mock private CollectionJobClipProjectV2Repository projectV2Repository;
    @InjectMocks private CollectionJobClipResponseAssembler assembler;

    @Test
    void leavesMissingEditMetadataUrlNull() {
        CollectionJobClip clip =
                CollectionJobClip.builder()
                        .clipId("spike_10")
                        .spikeSec(10.0)
                        .startSec(5.0)
                        .endSec(30.0)
                        .s3Uri("s3://captus/clips/spike_10.mp4")
                        .editS3Uri(null)
                        .build();
        PresignedObjectUrl video =
                new PresignedObjectUrl(
                        "https://storage.example/clips/spike_10.mp4?signature=video",
                        Instant.parse("2026-08-10T07:10:00Z"));
        when(urlSigner.sign(clip.getS3Uri())).thenReturn(video);

        CollectionJobClipResponse response = assembler.assemble(clip);

        assertThat(response.videoUrl()).isEqualTo(video.url());
        assertThat(response.editMetadataUrl()).isNull();
        assertThat(response.urlExpiresAt()).isEqualTo(video.expiresAt());
        verify(urlSigner).sign(clip.getS3Uri());
        verifyNoMoreInteractions(urlSigner);
        verifyNoInteractions(editProjectReconciler);
    }

    @Test
    void pendingV1DocumentProvidesMetadataImmediatelyAfterPreparation() {
        CollectionJobClip pending = pendingClip();
        CollectionJobClip prepared = preparedClip(pending, 1);
        PresignedObjectUrl metadata = new PresignedObjectUrl(
                "https://storage.example/clips/spike_10.edit.json?signature=edit",
                Instant.parse("2026-11-03T12:30:00Z"));
        when(editProjectReconciler.prepare(pending.getId())).thenReturn(Optional.of(prepared));
        when(urlSigner.sign(prepared.getEditS3Uri())).thenReturn(metadata);

        CollectionJobClipResponse response = assembler.assemble(pending);

        assertThat(response.editMetadataUrl()).isEqualTo(metadata.url());
        assertThat(response.editDocumentVersion()).isEqualTo(1);
        assertThat(response.editProjectStatus()).isEqualTo("READY");
        assertThat(response.editProjectUrl()).endsWith("/clips/spike_10/edit-project");
        assertThat(pending.getEditProjectStatus()).isEqualTo(ClipEditProjectStatus.PENDING);
    }

    @Test
    void pendingV2DocumentDoesNotLeakIntoLegacyMetadataUrl() {
        CollectionJobClip pending = pendingClip();
        when(editProjectReconciler.prepare(pending.getId()))
                .thenReturn(Optional.of(preparedClip(pending, 2)));

        CollectionJobClipResponse response = assembler.assemble(pending);

        assertThat(response.editMetadataUrl()).isNull();
        assertThat(response.editProjectUrl()).isNull();
        assertThat(response.editDocumentVersion()).isEqualTo(2);
        assertThat(response.editProjectStatus()).isEqualTo("READY");
        verifyNoInteractions(urlSigner);
    }

    @Test
    void readyV1DocumentDoesNotRequestPreparationAgain() {
        CollectionJobClip ready = preparedClip(pendingClip(), 1);
        PresignedObjectUrl metadata = new PresignedObjectUrl(
                "https://storage.example/clips/spike_10.edit.json?signature=edit",
                Instant.parse("2026-11-03T12:30:00Z"));
        when(urlSigner.sign(ready.getEditS3Uri())).thenReturn(metadata);

        assertThat(assembler.assemble(ready).editMetadataUrl()).isEqualTo(metadata.url());

        verifyNoInteractions(editProjectReconciler);
    }

    @Test
    void v2ListDoesNotPrepareDocuments() {
        CollectionJobClip pending = pendingClip();

        CollectionJobClipResponse response = assembler.assemble(pending, null, 2);

        assertThat(response.editMetadataUrl()).isNull();
        assertThat(response.editProjectStatus()).isEqualTo("PENDING");
        verifyNoInteractions(editProjectReconciler, urlSigner);
    }

    @Test
    void failedPreparationStillReturnsClipMetadata() {
        CollectionJobClip pending = pendingClip();
        CollectionJobClip failed = pendingClip();
        failed.failEditProjectPreparation(Instant.parse("2026-11-03T12:00:00Z"));
        when(editProjectReconciler.prepare(pending.getId())).thenReturn(Optional.of(failed));

        CollectionJobClipResponse response = assembler.assemble(pending);

        assertThat(response.clipId()).isEqualTo("spike_10");
        assertThat(response.editMetadataUrl()).isNull();
        assertThat(response.editProjectStatus()).isEqualTo("FAILED");
        verifyNoInteractions(urlSigner);
    }

    private CollectionJobClip pendingClip() {
        return CollectionJobClip.builder()
                .collectionJob(CollectionJob.builder().build())
                .clipId("spike_10")
                .editS3Uri("s3://captus/clips/spike_10.edit.json")
                .build();
    }

    private CollectionJobClip preparedClip(CollectionJobClip pending, int version) {
        return CollectionJobClip.builder()
                .id(pending.getId())
                .collectionJob(pending.getCollectionJob())
                .clipId(pending.getClipId())
                .editS3Uri(pending.getEditS3Uri())
                .editDocumentVersion(version)
                .editProjectStatus(ClipEditProjectStatus.READY)
                .build();
    }
}
