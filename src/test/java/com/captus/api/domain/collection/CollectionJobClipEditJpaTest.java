package com.captus.api.domain.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJobClipEdit;
import com.captus.api.domain.collection.repository.CollectionJobClipEditRepository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class CollectionJobClipEditJpaTest {

    @Autowired private UserRepository userRepository;
    @Autowired private CollectionJobRepository jobRepository;
    @Autowired private CollectionJobClipRepository clipRepository;
    @Autowired private CollectionJobClipEditRepository editRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void storesAndLoadsEditProjectAsPostgresqlJsonb() {
        User user = userRepository.save(user());
        CollectionJobClip clip = clipRepository.save(clip(jobRepository.save(job())));
        CollectionJobClipEdit edit =
                editRepository.saveAndFlush(
                        CollectionJobClipEdit.builder()
                                .clip(clip)
                                .userId(user.getId())
                                .document(document("DB 편집 제목"))
                                .build());

        entityManager.clear();

        CollectionJobClipEdit reloaded = editRepository.findById(edit.getId()).orElseThrow();
        assertThat(reloaded.getDocument())
                .containsEntry("version", 1)
                .containsEntry("tracks", List.of(Map.of("text", "DB 편집 제목")));
    }

    private User user() {
        return User.builder()
                .email("clip-editor@example.com")
                .nickname("편집 사용자")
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
                .clipId("spike_jsonb")
                .spikeSec(10.0)
                .startSec(5.0)
                .endSec(15.0)
                .build();
    }

    private Map<String, Object> document(String title) {
        return Map.of(
                "version", 1,
                "canvas", Map.of("width", 1080, "height", 1920, "fps", 30),
                "tracks", List.of(Map.of("text", title)));
    }
}
