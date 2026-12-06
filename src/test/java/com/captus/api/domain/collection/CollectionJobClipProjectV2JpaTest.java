package com.captus.api.domain.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJobClipEdit;
import com.captus.api.domain.collection.entity.CollectionJobClipEditV2;
import com.captus.api.domain.collection.entity.CollectionJobClipProjectV2;
import com.captus.api.domain.collection.repository.CollectionJobClipEditRepository;
import com.captus.api.domain.collection.repository.CollectionJobClipEditV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipProjectV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class CollectionJobClipProjectV2JpaTest {

    private static final String SOURCE = "s3://captus/clips/spike_10.edit.json";

    @Autowired private UserRepository userRepository;
    @Autowired private CollectionJobRepository jobRepository;
    @Autowired private CollectionJobClipRepository clipRepository;
    @Autowired private CollectionJobClipEditRepository v1EditRepository;
    @Autowired private CollectionJobClipProjectV2Repository projectRepository;
    @Autowired private CollectionJobClipEditV2Repository editRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void storesInitialProjectAndUserEditSeparatelyFromV1() {
        User user = userRepository.save(user());
        CollectionJobClip clip = clipRepository.save(clip(jobRepository.save(job())));
        projectRepository.save(project(clip));
        v1EditRepository.save(CollectionJobClipEdit.builder()
                .clip(clip).userId(user.getId()).document(Map.of("version", 1)).build());
        editRepository.saveAndFlush(CollectionJobClipEditV2.builder()
                .clip(clip).userId(user.getId()).sourceS3Uri(SOURCE)
                .document(document("edited")).build());
        entityManager.clear();

        assertThat(projectRepository.findByClipId(clip.getId()).orElseThrow().getDocument())
                .isEqualTo(document("initial"));
        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                .orElseThrow().getDocument()).isEqualTo(document("edited"));
        assertThat(v1EditRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                .orElseThrow().getDocument()).containsEntry("version", 1);
        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId() + 1)).isEmpty();
    }

    @Test
    void deletingClipCascadesInitialAndEditedV2Documents() {
        User user = userRepository.save(user());
        CollectionJobClip clip = clipRepository.save(clip(jobRepository.save(job())));
        UUID projectId = projectRepository.save(project(clip)).getId();
        UUID editId = editRepository.saveAndFlush(CollectionJobClipEditV2.builder()
                .clip(clip).userId(user.getId()).sourceS3Uri(SOURCE)
                .document(document("edited")).build()).getId();
        entityManager.clear();

        clipRepository.deleteAllByCollectionJobId(clip.getCollectionJob().getId());
        clipRepository.flush();
        entityManager.clear();

        assertThat(projectRepository.findById(projectId)).isEmpty();
        assertThat(editRepository.findById(editId)).isEmpty();
    }

    @Test
    void forbidsTwoInitialV2ProjectsForSameClip() {
        CollectionJobClip clip = clipRepository.save(clip(jobRepository.save(job())));
        projectRepository.saveAndFlush(project(clip));

        assertThatThrownBy(() -> projectRepository.saveAndFlush(project(clip)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private User user() {
        return User.builder()
                .email("clip-editor-v2@example.com")
                .nickname("v2 편집 사용자")
                .role(UserRole.USER)
                .build();
    }

    private CollectionJob job() {
        return CollectionJob.builder()
                .jobKind(CollectionJobKind.CLIP)
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14349999")
                .targetUrl("https://chzzk.naver.com/video/14349999")
                .deduplicationKey("CLIP:VOD:CHZZK:14349999")
                .build();
    }

    private CollectionJobClip clip(CollectionJob job) {
        return CollectionJobClip.builder()
                .collectionJob(job)
                .clipId("spike_" + UUID.randomUUID())
                .spikeSec(10.0)
                .startSec(5.0)
                .endSec(15.0)
                .editS3Uri(SOURCE)
                .build();
    }

    private CollectionJobClipProjectV2 project(CollectionJobClip clip) {
        return CollectionJobClipProjectV2.builder()
                .clip(clip).sourceS3Uri(SOURCE).document(document("initial")).build();
    }

    private Map<String, Object> document(String title) {
        return Map.of("version", 2,
                "document", Map.of("version", 2, "title", title),
                "mediaSources", Map.of("clip", "spike_10.mp4"));
    }
}
