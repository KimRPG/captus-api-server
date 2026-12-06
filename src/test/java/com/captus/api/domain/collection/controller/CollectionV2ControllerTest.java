package com.captus.api.domain.collection.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.CaptusApiServerApplication;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.entity.CollectionJobClipEdit;
import com.captus.api.domain.collection.entity.CollectionJobClipProjectV2;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import com.captus.api.domain.collection.repository.CollectionJobClipEditRepository;
import com.captus.api.domain.collection.repository.CollectionJobClipEditV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipProjectV2Repository;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.service.ClipEditProjectReconciler;
import com.captus.api.domain.collection.service.CollectionJobRequestDispatcher;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.objectstorage.ObjectDownloadUrlSigner;
import com.captus.api.global.objectstorage.ObjectStorageClient;
import com.captus.api.global.objectstorage.PresignedObjectUrl;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(
        classes = CaptusApiServerApplication.class,
        properties = "spring.rabbitmq.listener.simple.auto-startup=false")
@AutoConfigureMockMvc
@Transactional
class CollectionV2ControllerTest {

    private static final Instant URL_EXPIRES_AT = Instant.parse("2026-11-03T01:10:00Z");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private CollectionJobRepository jobRepository;
    @Autowired private CollectionJobClipRepository clipRepository;
    @Autowired private CollectionJobClipProjectV2Repository projectRepository;
    @Autowired private CollectionJobClipEditV2Repository editRepository;
    @Autowired private CollectionJobClipEditRepository legacyEditRepository;
    @MockitoSpyBean private ClipEditProjectReconciler projectReconciler;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private CollectionJobRequestDispatcher requestDispatcher;
    @MockitoBean private CollectionNotificationCoordinator notificationCoordinator;
    @MockitoBean private ObjectDownloadUrlSigner downloadUrlSigner;
    @MockitoBean private ObjectStorageClient objectStorageClient;

    @Test
    void readsStoredV2ProjectAndProvidesMediaUrlsSeparately() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);

        mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.revision").value(0))
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(jsonPath("$.project.version").value(2))
                .andExpect(jsonPath("$.project.document.version").value(2))
                .andExpect(jsonPath("$.project.document.tracks[0].clips.length()").value(2))
                .andExpect(jsonPath("$.project.document.transcripts.speech.cues.length()").value(3))
                .andExpect(jsonPath("$.project.document.assets.clip.url").doesNotExist())
                .andExpect(jsonPath("$.project.mediaSources.clip").value("spike_1.mp4"))
                .andExpect(jsonPath("$.mediaUrls.clip").value("https://storage.example/spike_1.mp4"))
                .andExpect(jsonPath("$.mediaUrls['platform-chzzk']").value("/platform/chzzk.svg"))
                .andExpect(jsonPath("$.urlExpiresAt").value(URL_EXPIRES_AT.toString()));

        verify(downloadUrlSigner).sign("s3://captus/clips/spike_1.mp4");
        verifyNoInteractions(objectStorageClient);
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void firstReadPreparesPythonDocumentWithoutWaiting() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(v2Project()));
            stubMediaUrl();

            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(0))
                    .andExpect(jsonPath("$.project.version").value(2))
                    .andExpect(jsonPath("$.project.document.tracks[0].clips.length()").value(2))
                    .andExpect(jsonPath("$.mediaUrls.clip").value("https://storage.example/spike_1.mp4"));

            assertThat(clipRepository.findById(clip.getId()).orElseThrow().getEditProjectStatus())
                    .isEqualTo(ClipEditProjectStatus.READY);
            assertThat(projectRepository.findByClipId(clip.getId())).isPresent();
            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                    .andExpect(status().isOk());
            mockMvc.perform(get(clipsEndpoint(clip)).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].editProjectUrl").value(endpoint(clip, 2)));
            verify(objectStorageClient).read("captus", "clips/spike_1.edit.json");
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void listLeavesUnopenedDocumentPendingWithoutReadingStorage() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            stubMediaUrl();

            mockMvc.perform(get(clipsEndpoint(clip)).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].editProjectStatus").value("PENDING"))
                    .andExpect(jsonPath("$[0].editProjectUrl").doesNotExist());

            verifyNoInteractions(objectStorageClient);
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void firstReadReportsV1SourceAsUnavailableVersion() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(legacyProject()));

            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("edit_project_version_unavailable"));

            assertThat(projectRepository.findByClipId(clip.getId())).isEmpty();
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void failedFirstReadRecoversOnNextRequest() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenThrow(new IllegalStateException("storage unavailable"))
                    .thenReturn(objectMapper.writeValueAsBytes(v2Project()));
            stubMediaUrl();

            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("edit_project_unavailable"));
            assertThat(clipRepository.findById(clip.getId()).orElseThrow().getEditProjectStatus())
                    .isEqualTo(ClipEditProjectStatus.FAILED);

            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.project.version").value(2));

            assertThat(clipRepository.findById(clip.getId()).orElseThrow().getEditProjectStatus())
                    .isEqualTo(ClipEditProjectStatus.READY);
            verify(objectStorageClient, times(2)).read("captus", "clips/spike_1.edit.json");
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void firstSavePreparesOriginalBeforeStoringEdit() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(v2Project()));
            stubMediaUrl();

            mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(v2Body("첫 저장", 0)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(1));

            assertThat(projectRepository.findByClipId(clip.getId())).isPresent();
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void resetRestoresMissingOriginalFromStorage() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(v2Project()));
            stubMediaUrl();
            mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(v2Body("지울 편집", 0)))
                    .andExpect(status().isOk());
            projectRepository.delete(projectRepository.findByClipId(clip.getId()).orElseThrow());

            mockMvc.perform(delete(endpoint(clip, 2)).param("expectedRevision", "1")
                            .with(authenticated(user)).with(csrf()))
                    .andExpect(status().isNoContent());

            assertThat(projectRepository.findByClipId(clip.getId())).isPresent();
            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(2))
                    .andExpect(jsonPath("$.project.document.tracks[0].clips.length()").value(2));
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void resetKeepsEditWhenOriginalCannotBeRestored() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(v2Project()));
            stubMediaUrl();
            mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(v2Body("보존할 편집", 0)))
                    .andExpect(status().isOk());
            projectRepository.delete(projectRepository.findByClipId(clip.getId()).orElseThrow());
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenThrow(new IllegalStateException("storage unavailable"));

            mockMvc.perform(delete(endpoint(clip, 2)).param("expectedRevision", "1")
                            .with(authenticated(user)).with(csrf()))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("edit_project_unavailable"));

            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(1))
                    .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("보존할 편집"));
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void resetKeepsEditWhenSourceChangesAfterPreflight() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(v2Project()));
            stubMediaUrl();
            mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(v2Body("보존할 편집", 0)))
                    .andExpect(status().isOk());
            doAnswer(invocation -> {
                jdbcTemplate.update("""
                        update collection_job_clips
                        set edit_s3_uri = ?, edit_project_status = 'PENDING', edit_document_version = null
                        where id = ?
                        """, "s3://captus/reprocessed/spike_1.edit.json", clip.getId());
                return null;
            }).when(projectReconciler).prepareV2(clip.getId());

            mockMvc.perform(delete(endpoint(clip, 2)).param("expectedRevision", "1")
                            .with(authenticated(user)).with(csrf()))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.code").value("edit_project_pending"));

            assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                    .orElseThrow().getDocument()).isNotNull();
        } finally {
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void otherUsersCannotTriggerStorageRead() throws Exception {
        User user = saveUser();
        User other = saveUser();
        CollectionJobClip clip = saveClip(user, null, ClipEditProjectStatus.PENDING);
        try {
            mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(other)))
                    .andExpect(status().isNotFound());

            verifyNoInteractions(objectStorageClient);
        } finally {
            userRepository.deleteById(other.getId());
            deleteCommitted(clip, user);
        }
    }

    @Test
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    void keepsSavedMediaSourceWhenCanonicalProjectChangesUntilUserResets() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);
        try {
            mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(v2Body("기존 원본 편집", 0)))
                    .andExpect(status().isOk());
            ObjectNode replacement = v2Project();
            ((ObjectNode) replacement.at("/document/tracks/1/clips/0")).put("text", "새 원본");
            when(objectStorageClient.read("captus", "reprocessed/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(replacement));
            when(downloadUrlSigner.sign("s3://captus/reprocessed/spike_1.mp4"))
                    .thenReturn(new PresignedObjectUrl("https://storage.example/reprocessed/spike_1.mp4", URL_EXPIRES_AT));
            clip.update(10, 5, 15, null, null, null,
                    "s3://captus/reprocessed/spike_1.mp4", "s3://captus/reprocessed/spike_1.edit.json", null);
            clipRepository.saveAndFlush(clip);

            mockMvc.perform(get(endpoint).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(1))
                    .andExpect(jsonPath("$.mediaUrls.clip").value("https://storage.example/spike_1.mp4"));
            projectReconciler.prepare(clip.getId());
            mockMvc.perform(get(endpoint).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(1))
                    .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("기존 원본 편집"))
                    .andExpect(jsonPath("$.mediaUrls.clip").value("https://storage.example/spike_1.mp4"));
            mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON).content(v2Body("이전 원본의 늦은 수정", 1)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("edit_project_source_changed"));
            assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                    .orElseThrow().getSourceS3Uri()).isEqualTo("s3://captus/clips/spike_1.edit.json");

            mockMvc.perform(delete(endpoint).param("expectedRevision", "1")
                            .with(authenticated(user)).with(csrf()))
                    .andExpect(status().isNoContent());
            mockMvc.perform(get(endpoint).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.revision").value(2))
                    .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("새 원본"))
                    .andExpect(jsonPath("$.mediaUrls.clip").value("https://storage.example/reprocessed/spike_1.mp4"));
        } finally {
            jdbcTemplate.update("delete from collection_jobs where id = ?", clip.getCollectionJob().getId());
            userRepository.deleteById(user.getId());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "FAILED", "V1", "MISSING"})
    void readsSavedEditButRejectsResetWhenCurrentOriginalIsUnavailable(String originalState) throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("보존할 편집", 0)))
                .andExpect(status().isOk());
        clip.update(10, 5, 15, null, null, null, clip.getS3Uri(),
                originalState.equals("MISSING") ? null : "s3://captus/reprocessed/spike_1.edit.json", null);
        int expectedStatus = switch (originalState) {
            case "FAILED" -> {
                clip.failEditProjectPreparation(Instant.now());
                yield 503;
            }
            case "V1" -> {
                clip.completeEditProjectPreparation(1, Instant.now());
                yield 409;
            }
            case "MISSING" -> 404;
            default -> 202;
        };
        clipRepository.saveAndFlush(clip);

        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("보존할 편집"))
                .andExpect(jsonPath("$.mediaUrls.clip").value("https://storage.example/spike_1.mp4"));
        mockMvc.perform(delete(endpoint).param("expectedRevision", "1")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().is(expectedStatus));
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("보존할 편집"))
                .andExpect(jsonPath("$.mediaUrls.clip").value("https://storage.example/spike_1.mp4"));
        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                .orElseThrow().getSourceS3Uri()).isEqualTo("s3://captus/clips/spike_1.edit.json");
    }

    @Test
    void savesAndResetsOnlyCurrentUsersV2EditAndKeepsV1Edit() throws Exception {
        User user = saveUser();
        User secondUser = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        addRequester(clip.getCollectionJob().getId(), secondUser);
        Map<String, Object> legacyProject = legacyProject();
        legacyEditRepository.saveAndFlush(CollectionJobClipEdit.builder()
                .clip(clip).userId(user.getId()).document(legacyProject).build());

        mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("내 v2 수정")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty())
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("내 v2 수정"));
        mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(secondUser)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("다른 사용자 수정")))
                .andExpect(status().isOk());
        mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("내 v2 수정"));
        mockMvc.perform(delete(endpoint(clip, 2)).param("expectedRevision", "1")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text")
                        .value("Example title\nSecond line"));
        mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(secondUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("다른 사용자 수정"));
        mockMvc.perform(get(endpoint(clip, 1)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.version").value(1));

        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                .orElseThrow().getDocument()).isNull();
        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                .orElseThrow().getRevision()).isEqualTo(2);
        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), secondUser.getId())).isPresent();
        assertThat(legacyEditRepository.findByClipIdAndUserId(clip.getId(), user.getId())
                .orElseThrow().getDocument()).isEqualTo(legacyProject);
        assertThat(projectRepository.findByClipId(clip.getId())).isPresent();
        verifyNoInteractions(objectStorageClient);
    }

    @Test
    void v1AliasUsesExistingStorageAndResetBehavior() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, 1, ClipEditProjectStatus.READY);
        when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                .thenReturn(objectMapper.writeValueAsBytes(legacyProject()));

        mockMvc.perform(put(endpoint(clip, 1)).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("project", legacyProject()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.version").value(1));
        mockMvc.perform(get(endpoint(clip, 0)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());
        mockMvc.perform(delete(endpoint(clip, 1)).with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(endpoint(clip, 0)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(jsonPath("$.project.version").value(1));

        assertThat(projectRepository.findByClipId(clip.getId())).isEmpty();
        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())).isEmpty();
    }

    @Test
    void protectsV2ReadWriteAndResetWithAuthenticationCsrfAndRequesterChecks() throws Exception {
        User user = saveUser();
        User otherUser = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);
        String body = v2Body("보호된 문서");

        mockMvc.perform(get(endpoint)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(endpoint).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(endpoint).param("expectedRevision", "0").with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put(endpoint).with(authenticated(user))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(endpoint).param("expectedRevision", "0").with(authenticated(user)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(endpoint).with(authenticated(otherUser)))
                .andExpect(status().isNotFound());
        mockMvc.perform(put(endpoint).with(authenticated(otherUser)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(endpoint).param("expectedRevision", "0")
                        .with(authenticated(otherUser)).with(csrf()))
                .andExpect(status().isNotFound());

        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())).isEmpty();
        verifyNoInteractions(objectStorageClient, downloadUrlSigner);
    }

    @Test
    void rejectsStaleSaveAndResetWithoutOverwritingLatestEdit() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);

        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("첫 저장", 0)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1));
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("최신 저장", 1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2));
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("오래된 저장", 1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("edit_project_conflict"));
        mockMvc.perform(delete(endpoint).param("expectedRevision", "1")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("edit_project_conflict"));
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("최신 저장"));
    }

    @Test
    void resetPreservesRevisionSoPreResetSavesCannotReappear() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);

        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("초기화 전", 0)))
                .andExpect(status().isOk());
        mockMvc.perform(delete(endpoint).param("expectedRevision", "1")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        for (long staleRevision : List.of(0L, 1L)) {
            mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(v2Body("초기화 전 늦은 저장", staleRevision)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("edit_project_conflict"));
        }
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text")
                        .value("Example title\nSecond line"));
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("초기화 후", 2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("초기화 후"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "differentSource"})
    void resetPreservesEditWhenMatchingInitialProjectIsUnavailable(String reason) throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("보존할 편집", 0)))
                .andExpect(status().isOk());
        var saved = editRepository.findByClipIdAndUserId(clip.getId(), user.getId()).orElseThrow();
        var document = saved.getDocument();
        String sourceS3Uri = saved.getSourceS3Uri();
        Instant updatedAt = saved.getUpdatedAt();
        var original = projectRepository.findByClipId(clip.getId()).orElseThrow();
        if (reason.equals("missing")) {
            projectRepository.delete(original);
        } else {
            original.update("s3://captus/clips/old.edit.json", original.getDocument());
            projectRepository.save(original);
        }
        projectRepository.flush();

        mockMvc.perform(delete(endpoint).param("expectedRevision", "1")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("edit_project_pending"));
        var preserved = editRepository.findByClipIdAndUserId(clip.getId(), user.getId()).orElseThrow();
        assertThat(preserved.getRevision()).isEqualTo(1);
        assertThat(preserved.getDocument()).isEqualTo(document);
        assertThat(preserved.getSourceS3Uri()).isEqualTo(sourceS3Uri);
        assertThat(preserved.getUpdatedAt()).isEqualTo(updatedAt);
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.project.document.tracks[1].clips[0].text").value("보존할 편집"));
    }

    @Test
    void resetWithoutV2InitialProjectDoesNotCreateAnEdit() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, 1, ClipEditProjectStatus.READY);
        mockMvc.perform(delete(endpoint(clip, 2)).param("expectedRevision", "0")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("edit_project_version_unavailable"));
        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())).isEmpty();
    }

    @Test
    void resettingUneditedProjectAlsoInvalidatesAlreadyLoadedRevision() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);

        mockMvc.perform(delete(endpoint).param("expectedRevision", "0")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("초기화 전 로딩", 0)))
                .andExpect(status().isConflict());
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.updatedAt").doesNotExist());
    }

    @Test
    void requiresNonnegativeExpectedRevisionForV2Mutations() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        String endpoint = endpoint(clip, 2);

        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("project", v2Project()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_edit_project"));
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("음수 리비전", -1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_edit_project"));
        mockMvc.perform(delete(endpoint).with(authenticated(user)).with(csrf()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete(endpoint).param("expectedRevision", "-1")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_edit_project"));

        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"version", "duration", "sourceRange", "sourcePath", "otherMedia"})
    void rejectsInvalidV2DocumentsWithoutPersistingThem(String invalidField) throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        ObjectNode project = v2Project();
        switch (invalidField) {
            case "version" -> project.put("version", 1);
            case "duration" -> ((ObjectNode) project.path("document")).put("durationMs", 0);
            case "sourceRange" -> ((ObjectNode) project.at("/document/tracks/0/clips/1"))
                    .put("sourceInMs", 19000);
            case "sourcePath" -> ((ObjectNode) project.path("mediaSources"))
                    .put("clip", "../another-users-video.mp4");
            case "otherMedia" -> ((ObjectNode) project.path("mediaSources"))
                    .put("clip", "another-users-video.mp4");
            default -> throw new IllegalArgumentException(invalidField);
        }

        mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("project", project, "expectedRevision", 0))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_edit_project"));

        assertThat(editRepository.findByClipIdAndUserId(clip.getId(), user.getId())).isEmpty();
    }

    @Test
    void acceptsZeroTimelineStartAndPlacementOutsideCanvasInV2() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);
        ObjectNode project = v2Project();
        ((ObjectNode) project.at("/document/tracks/0/clips/0/place")).put("x", -0.5);
        ((ObjectNode) project.at("/document/tracks/0/clips/0")).put("sourceInMs", 0);

        mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("project", project, "expectedRevision", 0))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.document.tracks[0].clips[0].startMs").value(0))
                .andExpect(jsonPath("$.project.document.tracks[0].clips[0].sourceInMs").value(0))
                .andExpect(jsonPath("$.project.document.tracks[0].clips[0].place.x").value(-0.5));
    }

    @Test
    void reportsUnavailableVersionRatherThanReturningTheOtherVersion() throws Exception {
        User user = saveUser();
        CollectionJobClip v1Clip = saveClip(user, 1, ClipEditProjectStatus.READY);
        CollectionJobClip v2Clip = saveReadyV2Clip(user);
        when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                .thenReturn(objectMapper.writeValueAsBytes(v2Project()));

        mockMvc.perform(get(endpoint(v1Clip, 2)).with(authenticated(user)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("edit_project_version_unavailable"));
        for (int version : List.of(0, 1)) {
            mockMvc.perform(get(endpoint(v2Clip, version)).with(authenticated(user)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("edit_project_version_unavailable"));
        }
    }

    @Test
    void distinguishesPendingFailedAndMissingV2Projects() throws Exception {
        User user = saveUser();
        CollectionJobClip pending = saveClip(user, null, ClipEditProjectStatus.PENDING);
        CollectionJobClip failed = saveClip(user, null, ClipEditProjectStatus.FAILED);

        mockMvc.perform(get(endpoint(pending, 2)).with(authenticated(user)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("edit_project_pending"));
        mockMvc.perform(get(endpoint(failed, 2)).with(authenticated(user)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("edit_project_unavailable"));
        mockMvc.perform(get("/api/v2/collection-jobs/{jobId}/clips/missing/edit-project",
                        pending.getCollectionJob().getId()).with(authenticated(user)))
                .andExpect(status().isNotFound());
        verifyNoInteractions(objectStorageClient);
    }

    @Test
    void clipListsExposeVersionAndApiRouteWithoutLeakingV2SourceToV1Clients() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveReadyV2Clip(user);

        mockMvc.perform(get("/api/v2/collection-jobs/{jobId}/clips", clip.getCollectionJob().getId())
                        .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$[0].editDocumentVersion").value(2))
                .andExpect(jsonPath("$[0].editProjectStatus").value("READY"))
                .andExpect(jsonPath("$[0].editProjectUrl").value(endpoint(clip, 2)))
                .andExpect(jsonPath("$[0].editMetadataUrl").doesNotExist());
        mockMvc.perform(get("/api/collection-jobs/{jobId}/clips", clip.getCollectionJob().getId())
                        .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].editMetadataUrl").doesNotExist())
                .andExpect(jsonPath("$[0].editProjectUrl").doesNotExist());

        verify(downloadUrlSigner, never()).sign(clip.getEditS3Uri());
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "PENDING", "FAILED"})
    void migratedV2ProjectIsIndependentOfTheSharedV1VersionAndStatus(String sourceStatus) throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, 1, ClipEditProjectStatus.valueOf(sourceStatus));
        projectRepository.saveAndFlush(CollectionJobClipProjectV2.builder()
                .clip(clip).sourceS3Uri(clip.getEditS3Uri())
                .document(objectMapper.convertValue(v2Project(), new TypeReference<>() {})).build());
        when(downloadUrlSigner.sign("s3://captus/clips/spike_1.mp4"))
                .thenReturn(new PresignedObjectUrl("https://storage.example/spike_1.mp4", URL_EXPIRES_AT));

        mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.version").value(2));
        mockMvc.perform(get("/api/v2/collection-jobs/{jobId}/clips", clip.getCollectionJob().getId())
                        .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].editDocumentVersion").value(2))
                .andExpect(jsonPath("$[0].editProjectStatus").value("READY"))
                .andExpect(jsonPath("$[0].editProjectUrl").value(endpoint(clip, 2)))
                .andExpect(jsonPath("$[0].editMetadataUrl").doesNotExist());
        mockMvc.perform(put(endpoint(clip, 2)).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(v2Body("migrated")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1));
        mockMvc.perform(delete(endpoint(clip, 2)).param("expectedRevision", "1")
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2));
        assertThat(clipRepository.findById(clip.getId()).orElseThrow().getEditDocumentVersion()).isEqualTo(1);
        assertThat(clipRepository.findById(clip.getId()).orElseThrow().getEditProjectStatus().name())
                .isEqualTo(sourceStatus);
        if (sourceStatus.equals("READY")) {
            when(objectStorageClient.read("captus", "clips/spike_1.edit.json"))
                    .thenReturn(objectMapper.writeValueAsBytes(legacyProject()));
            mockMvc.perform(get(endpoint(clip, 1)).with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.project.version").value(1));
            mockMvc.perform(get("/api/v1/collection-jobs/{jobId}/clips", clip.getCollectionJob().getId())
                            .with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].editDocumentVersion").value(1))
                    .andExpect(jsonPath("$[0].editProjectUrl").value(endpoint(clip, 1)));
        }
    }

    @Test
    void migratedProjectForAnOldSourceIsNotExposed() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, 1, ClipEditProjectStatus.READY);
        projectRepository.saveAndFlush(CollectionJobClipProjectV2.builder()
                .clip(clip).sourceS3Uri("s3://captus/clips/old.edit.json")
                .document(objectMapper.convertValue(v2Project(), new TypeReference<>() {})).build());
        mockMvc.perform(get(endpoint(clip, 2)).with(authenticated(user)))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v2/collection-jobs/{jobId}/clips", clip.getCollectionJob().getId())
                        .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].editProjectUrl").doesNotExist());
    }

    private void stubMediaUrl() {
        when(downloadUrlSigner.sign("s3://captus/clips/spike_1.mp4"))
                .thenReturn(new PresignedObjectUrl("https://storage.example/spike_1.mp4", URL_EXPIRES_AT));
    }

    private String clipsEndpoint(CollectionJobClip clip) {
        return "/api/v2/collection-jobs/" + clip.getCollectionJob().getId() + "/clips";
    }

    private void deleteCommitted(CollectionJobClip clip, User user) {
        jdbcTemplate.update("delete from collection_jobs where id = ?", clip.getCollectionJob().getId());
        userRepository.deleteById(user.getId());
    }

    private CollectionJobClip saveReadyV2Clip(User user) throws Exception {
        CollectionJobClip clip = saveClip(user, 2, ClipEditProjectStatus.READY);
        projectRepository.saveAndFlush(CollectionJobClipProjectV2.builder()
                .clip(clip)
                .sourceS3Uri(clip.getEditS3Uri())
                .document(objectMapper.convertValue(v2Project(), new TypeReference<>() {}))
                .build());
        when(downloadUrlSigner.sign("s3://captus/clips/spike_1.mp4"))
                .thenReturn(new PresignedObjectUrl("https://storage.example/spike_1.mp4", URL_EXPIRES_AT));
        return clip;
    }

    private CollectionJobClip saveClip(User user, Integer version, ClipEditProjectStatus projectStatus) {
        String videoId = UUID.randomUUID().toString();
        CollectionJob job = jobRepository.saveAndFlush(CollectionJob.builder()
                .jobKind(CollectionJobKind.CLIP)
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId(videoId)
                .targetUrl("https://chzzk.naver.com/video/" + videoId)
                .deduplicationKey("CLIP:VOD:CHZZK:" + videoId)
                .build());
        addRequester(job.getId(), user);
        return clipRepository.saveAndFlush(CollectionJobClip.builder()
                .collectionJob(job)
                .clipId("spike_1")
                .spikeSec(10.0).startSec(5.0).endSec(15.0)
                .s3Uri("s3://captus/clips/spike_1.mp4")
                .editS3Uri("s3://captus/clips/spike_1.edit.json")
                .editDocumentVersion(version)
                .editProjectStatus(projectStatus)
                .build());
    }

    private User saveUser() {
        String suffix = UUID.randomUUID().toString();
        return userRepository.save(User.builder()
                .email(suffix + "@example.com").nickname(suffix).role(UserRole.USER).build());
    }

    private void addRequester(UUID jobId, User user) {
        jdbcTemplate.update("""
                insert into collection_job_requesters (collection_job_id, user_id)
                values (?, ?) on conflict do nothing
                """, jobId, user.getId());
    }

    private ObjectNode v2Project() throws Exception {
        try (var resource = getClass().getResourceAsStream("/collection/clip-edit-project-v2.json")) {
            return (ObjectNode) objectMapper.readTree(resource);
        }
    }

    private String v2Body(String title) throws Exception {
        return v2Body(title, 0);
    }

    private String v2Body(String title, long expectedRevision) throws Exception {
        ObjectNode project = v2Project();
        ((ObjectNode) project.at("/document/tracks/1/clips/0")).put("text", title);
        return objectMapper.writeValueAsString(Map.of("project", project, "expectedRevision", expectedRevision));
    }

    private Map<String, Object> legacyProject() {
        return objectMapper.readValue("""
                {
                  "version":1,
                  "canvas":{"width":1080,"height":1920,"fps":30},
                  "durationMs":10000,
                  "assets":{"clip":{"id":"clip","kind":"video","url":"spike_1.mp4",
                    "durationMs":20000,"width":1920,"height":1080}},
                  "tracks":[{"id":"main","kind":"video","clips":[{
                    "id":"main-1","kind":"video","assetId":"clip",
                    "startMs":0,"endMs":10000,"sourceInMs":0,
                    "place":{"x":0,"y":0,"w":1,"h":1}
                  }]}]
                }
                """, new TypeReference<>() {});
    }

    private String endpoint(CollectionJobClip clip, int version) {
        String prefix = version == 0 ? "/api" : "/api/v" + version;
        return "%s/collection-jobs/%s/clips/%s/edit-project"
                .formatted(prefix, clip.getCollectionJob().getId(), clip.getClipId());
    }

    private RequestPostProcessor authenticated(User user) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                AuthenticatedUser.from(user), null, List.of()));
    }
}
