package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.dto.CollectionJobClipResponse;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.repository.CollectionJobClipProjectV2Repository;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import com.captus.api.global.objectstorage.ObjectDownloadUrlSigner;
import com.captus.api.global.objectstorage.PresignedObjectUrl;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriUtils;

@Service
@RequiredArgsConstructor
public class CollectionJobClipResponseAssembler {

    private final ObjectDownloadUrlSigner urlSigner;
    private final ClipEditProjectReconciler editProjectReconciler;
    private final CollectionJobClipProjectV2Repository projectV2Repository;

    public CollectionJobClipResponse assemble(CollectionJobClip clip) {
        return assemble(clip, null);
    }

    public CollectionJobClipResponse assemble(CollectionJobClip clip, Integer chatCount) {
        return assemble(clip, chatCount, 1);
    }

    public CollectionJobClipResponse assemble(CollectionJobClip clip, Integer chatCount, int version) {
        if (version == 1 && clip.getEditProjectStatus() != ClipEditProjectStatus.READY
                && clip.getEditS3Uri() != null && !clip.getEditS3Uri().isBlank()) {
            clip = editProjectReconciler.prepare(clip.getId()).orElse(clip);
        }
        boolean ready = version == 2
                ? clip.getEditS3Uri() != null && !clip.getEditS3Uri().isBlank()
                        && projectV2Repository.existsByClipIdAndSourceS3Uri(clip.getId(), clip.getEditS3Uri())
                : clip.getEditProjectStatus() == ClipEditProjectStatus.READY
                        && Integer.valueOf(version).equals(clip.getEditDocumentVersion());
        PresignedObjectUrl video = sign(clip.getS3Uri());
        PresignedObjectUrl editMetadata = ready && version == 1 ? sign(clip.getEditS3Uri()) : null;
        PresignedObjectUrl thumbnail = sign(clip.getThumbnailS3Uri());
        return CollectionJobClipResponse.from(
                clip,
                url(video),
                url(editMetadata),
                url(thumbnail),
                earliestExpiration(video, editMetadata, thumbnail),
                chatCount,
                ready ? "/api/v" + version + "/collection-jobs/" + clip.getCollectionJob().getId()
                        + "/clips/" + UriUtils.encodePathSegment(
                                clip.getClipId(), StandardCharsets.UTF_8)
                        + "/edit-project" : null,
                ready ? Integer.valueOf(version) : clip.getEditDocumentVersion(),
                ready ? "READY" : clip.getEditS3Uri() == null || clip.getEditS3Uri().isBlank()
                        ? "UNAVAILABLE" : clip.getEditProjectStatus().name());
    }

    private PresignedObjectUrl sign(String s3Uri) {
        return s3Uri == null ? null : urlSigner.sign(s3Uri);
    }

    private String url(PresignedObjectUrl presignedUrl) {
        return presignedUrl == null ? null : presignedUrl.url();
    }

    private Instant earliestExpiration(PresignedObjectUrl... presignedUrls) {
        return Arrays.stream(presignedUrls)
                .filter(Objects::nonNull)
                .map(PresignedObjectUrl::expiresAt)
                .min(Comparator.naturalOrder())
                .orElse(null);
    }
}
