package com.captus.api.domain.collection.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.CaptusApiServerApplication;
import com.captus.api.domain.channel.entity.Channel;
import com.captus.api.domain.channel.repository.ChannelRepository;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.entity.ChatAnalysisJob;
import com.captus.api.domain.chat.entity.ChatMetricBucket;
import com.captus.api.domain.chat.repository.ChatMetricBucketRepository;
import com.captus.api.domain.chat.repository.ChatAnalysisJobRepository;
import com.captus.api.domain.chat.type.ChatAnalysisSource;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.collection.service.CollectionJobRequestDispatcher;
import com.captus.api.domain.collection.type.ClipEditProjectStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.stream.entity.Stream;
import com.captus.api.domain.stream.repository.StreamRepository;
import com.captus.api.domain.stream.type.StreamStatus;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.objectstorage.ObjectDownloadUrlSigner;
import com.captus.api.global.objectstorage.ObjectStorageClient;
import com.captus.api.global.objectstorage.PresignedObjectUrl;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        classes = CaptusApiServerApplication.class,
        properties = "spring.rabbitmq.listener.simple.auto-startup=false")
@AutoConfigureMockMvc
@Transactional
class CollectionControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private CollectionJobRepository collectionJobRepository;
    @Autowired private CollectionJobRequesterRepository requesterRepository;
    @Autowired private CollectionJobClipRepository clipRepository;
    @Autowired private ChannelRepository channelRepository;
    @Autowired private StreamRepository streamRepository;
    @Autowired private ChatAnalysisJobRepository chatAnalysisJobRepository;
    @Autowired private ChatMetricBucketRepository chatMetricBucketRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private CollectionJobRequestDispatcher requestDispatcher;
    @MockitoBean private CollectionNotificationCoordinator notificationCoordinator;
    @MockitoBean private ObjectDownloadUrlSigner downloadUrlSigner;
    @MockitoBean private ObjectStorageClient objectStorageClient;

    @Test
    void createsVodCollectionAndReusesItOnDuplicateRequest() throws Exception {
        User user = saveUser();
        String body = """
                {"url":"https://chzzk.naver.com/video/14205098"}
                """;

        MvcResult created =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body)
                                        .with(authenticated(user))
                                        .with(csrf()))
                        .andExpect(status().isAccepted())
                        .andExpect(jsonPath("$.status").value("QUEUED"))
                        .andExpect(jsonPath("$.reused").value(false))
                        .andExpect(jsonPath("$.statusUrl").isNotEmpty())
                        .andReturn();
        JsonNode createdBody =
                objectMapper.readTree(
                        created.getResponse().getContentAsString(StandardCharsets.UTF_8));
        String collectionJobId = createdBody.get("collectionJobId").asString();

        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)
                                .with(authenticated(user))
                                .with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.collectionJobId").value(collectionJobId))
                .andExpect(jsonPath("$.reused").value(true));

        verify(requestDispatcher, times(1))
                .dispatch(
                        argThat(
                                job ->
                                        job.getId()
                                                .equals(UUID.fromString(collectionJobId))));
        verify(notificationCoordinator, times(2))
                .requested(
                        argThat(requester -> requester.id().equals(user.getId())),
                        argThat(
                                result ->
                                        result.job()
                                                .getId()
                                                .equals(UUID.fromString(collectionJobId))));
    }

    @Test
    void createsClipJobAndReturnsIncrementalClipResults() throws Exception {
        User user = saveUser();
        MvcResult created =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "url":"https://chzzk.naver.com/video/14344493",
                                                  "job_kind":"CLIP"
                                                }
                                                """)
                                        .with(authenticated(user))
                                        .with(csrf()))
                        .andExpect(status().isAccepted())
                        .andExpect(jsonPath("$.jobKind").value("CLIP"))
                        .andExpect(jsonPath("$.clipsUrl").isNotEmpty())
                        .andReturn();
        UUID jobId =
                UUID.fromString(
                        objectMapper
                                .readTree(
                                        created.getResponse()
                                                .getContentAsString(
                                                        StandardCharsets.UTF_8))
                                .get("collectionJobId")
                                .asString());
        CollectionJob job = collectionJobRepository.findById(jobId).orElseThrow();
        clipRepository.saveAndFlush(
                CollectionJobClip.builder()
                        .collectionJob(job)
                        .clipId("spike_10")
                        .spikeSec(10.0)
                        .startSec(5.0)
                        .endSec(30.0)
                        .title("늙어서 틀챔스에 눈물")
                        .summary("직장에서 은어로 텃세를 겪은 이야기")
                        .score(8)
                        .s3Uri("s3://captus/clips/spike_10.mp4")
                        .editS3Uri("s3://captus/clips/spike_10.edit.json")
                        .editDocumentVersion(1)
                        .editProjectStatus(ClipEditProjectStatus.READY)
                        .thumbnailS3Uri("s3://captus/clips/spike_10.jpg")
                        .build());
        when(downloadUrlSigner.sign("s3://captus/clips/spike_10.mp4"))
                .thenReturn(
                        new PresignedObjectUrl(
                                "https://storage.example/clips/spike_10.mp4?signature=video",
                                Instant.parse("2026-08-10T07:10:00Z")));
        when(downloadUrlSigner.sign("s3://captus/clips/spike_10.edit.json"))
                .thenReturn(
                        new PresignedObjectUrl(
                                "https://storage.example/clips/spike_10.edit.json?signature=edit",
                                Instant.parse("2026-08-10T07:09:00Z")));
        when(downloadUrlSigner.sign("s3://captus/clips/spike_10.jpg"))
                .thenReturn(
                        new PresignedObjectUrl(
                                "https://storage.example/clips/spike_10.jpg?signature=thumbnail",
                                Instant.parse("2026-08-10T07:10:00Z")));

        mockMvc.perform(
                        get("/api/collection-jobs/{jobId}/clips", jobId)
                                .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].clipId").value("spike_10"))
                .andExpect(jsonPath("$[0].title").value("늙어서 틀챔스에 눈물"))
                .andExpect(
                        jsonPath("$[0].summary")
                                .value("직장에서 은어로 텃세를 겪은 이야기"))
                .andExpect(jsonPath("$[0].score").value(8))
                .andExpect(
                        jsonPath("$[0].videoUrl")
                                .value(
                                        "https://storage.example/clips/spike_10.mp4?signature=video"))
                .andExpect(
                        jsonPath("$[0].editMetadataUrl")
                                .value(
                                        "https://storage.example/clips/spike_10.edit.json?signature=edit"))
                .andExpect(
                        jsonPath("$[0].thumbnailUrl")
                                .value(
                                        "https://storage.example/clips/spike_10.jpg?signature=thumbnail"))
                .andExpect(
                        jsonPath("$[0].urlExpiresAt")
                                .value("2026-08-10T07:09:00Z"))
                .andExpect(jsonPath("$[0].s3Uri").doesNotExist())
                .andExpect(jsonPath("$[0].editS3Uri").doesNotExist())
                .andExpect(jsonPath("$[0].thumbnailS3Uri").doesNotExist());

        verify(downloadUrlSigner).sign("s3://captus/clips/spike_10.mp4");
        verify(downloadUrlSigner).sign("s3://captus/clips/spike_10.edit.json");
        verify(downloadUrlSigner).sign("s3://captus/clips/spike_10.jpg");

        verify(requestDispatcher)
                .dispatch(
                        argThat(
                                dispatched ->
                                        dispatched.getId().equals(jobId)
                                                && dispatched
                                                        .getJobKind()
                                                        .name()
                                                        .equals("CLIP")));
    }

    @Test
    void versionedRoutesReuseSameJobAndPreserveVersionInLinks() throws Exception {
        User user = saveUser();
        String body = """
                {"url":"https://chzzk.naver.com/video/14344493","job_kind":"CLIP"}
                """;
        String jobId = null;
        for (String prefix : List.of("/api", "/api/v1", "/api/v2")) {
            MvcResult created = mockMvc.perform(post(prefix + "/collections")
                            .contentType(MediaType.APPLICATION_JSON).content(body)
                            .with(authenticated(user)).with(csrf()))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.reused").value(jobId != null))
                    .andReturn();
            JsonNode response = objectMapper.readTree(created.getResponse().getContentAsString());
            String currentJobId = response.get("collectionJobId").asString();
            if (jobId == null) {
                jobId = currentJobId;
            }
            assertThat(currentJobId).isEqualTo(jobId);
            assertThat(response.get("statusUrl").asString())
                    .isEqualTo(prefix + "/collection-jobs/" + jobId);
            assertThat(response.get("clipsUrl").asString())
                    .isEqualTo(prefix + "/collection-jobs/" + jobId + "/clips");
            mockMvc.perform(get(prefix + "/collection-jobs/{jobId}", jobId)
                            .with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.clipsUrl")
                            .value(prefix + "/collection-jobs/" + jobId + "/clips"));
            mockMvc.perform(get(prefix + "/collection-jobs").with(authenticated(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].clipsUrl")
                            .value(prefix + "/collection-jobs/" + jobId + "/clips"));
        }
        verify(requestDispatcher, times(1)).dispatch(any());
    }

    @Test
    void savesAndReturnsUserClipEditProject() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, "14344494", "spike_10");

        mockMvc.perform(
                        put(
                                        "/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
                                        clip.getCollectionJob().getId(),
                                        clip.getClipId())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(updateEditProjectBody("수정한 제목"))
                                .with(authenticated(user))
                                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").doesNotExist())
                .andExpect(jsonPath("$.updatedAt").isNotEmpty())
                .andExpect(jsonPath("$.project.version").value(1))
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("수정한 제목"));

        mockMvc.perform(
                        get(
                                        "/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
                                        clip.getCollectionJob().getId(),
                                        clip.getClipId())
                                .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.revision").doesNotExist())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("수정한 제목"));

        verifyNoInteractions(objectStorageClient);
    }

    @Test
    void returnsOriginalEditProjectForAnotherRequester() throws Exception {
        User firstUser = saveUser();
        User secondUser = saveUser();
        CollectionJobClip clip = saveClip(firstUser, "14344495", "spike_11");
        addRequester(clip.getCollectionJob().getId(), secondUser);
        when(objectStorageClient.read("captus", "clips/spike_11.edit.json"))
                .thenReturn(editProject("원본 제목").getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(
                        put(
                                        "/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
                                        clip.getCollectionJob().getId(),
                                        clip.getClipId())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(updateEditProjectBody("첫 번째 사용자 제목"))
                                .with(authenticated(firstUser))
                                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").doesNotExist());

        mockMvc.perform(
                        get(
                                        "/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
                                        clip.getCollectionJob().getId(),
                                        clip.getClipId())
                                .with(authenticated(secondUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").doesNotExist())
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("원본 제목"));
    }

    @Test
    void overwritesClipEditProjectWithoutRevision() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, "14344496", "spike_12");
        String endpoint =
                "/api/collection-jobs/%s/clips/%s/edit-project"
                        .formatted(clip.getCollectionJob().getId(), clip.getClipId());

        mockMvc.perform(
                        put(endpoint)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(updateEditProjectBody("첫 저장"))
                                .with(authenticated(user))
                                .with(csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(
                        put(endpoint)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(updateEditProjectBody("최신 저장"))
                                .with(authenticated(user))
                                .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").doesNotExist())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("최신 저장"));

        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("최신 저장"));
    }

    @Test
    void resetsOnlyCurrentUsersSelectedClipAndReturnsOriginalOnNextRead() throws Exception {
        User user = saveUser();
        User otherUser = saveUser();
        CollectionJobClip clip = saveClip(user, "14344501", "spike_reset");
        CollectionJobClip otherClip = saveClip(user, "14344502", "spike_keep");
        addRequester(clip.getCollectionJob().getId(), otherUser);
        String endpoint = "/api/collection-jobs/%s/clips/%s/edit-project"
                .formatted(clip.getCollectionJob().getId(), clip.getClipId());
        String otherEndpoint = "/api/collection-jobs/%s/clips/%s/edit-project"
                .formatted(otherClip.getCollectionJob().getId(), otherClip.getClipId());
        when(objectStorageClient.read("captus", "clips/spike_reset.edit.json"))
                .thenReturn(editProject("원본 제목").getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(updateEditProjectBody("내 수정")))
                .andExpect(status().isOk());
        mockMvc.perform(put(endpoint).with(authenticated(otherUser)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(updateEditProjectBody("다른 사용자 수정")))
                .andExpect(status().isOk());
        mockMvc.perform(put(otherEndpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(updateEditProjectBody("다른 클립 수정")))
                .andExpect(status().isOk());

        mockMvc.perform(delete(endpoint).with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        verifyNoInteractions(objectStorageClient);
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedAt").doesNotExist())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("원본 제목"));
        mockMvc.perform(get(endpoint).with(authenticated(otherUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("다른 사용자 수정"));
        mockMvc.perform(get(otherEndpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("다른 클립 수정"));

        mockMvc.perform(delete(endpoint).with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(updateEditProjectBody("초기화 후 저장")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("초기화 후 저장"));
    }

    @Test
    void resettingAnUneditedClipIsIdempotent() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, "14344503", "spike_unedited");
        String endpoint = "/api/collection-jobs/%s/clips/%s/edit-project"
                .formatted(clip.getCollectionJob().getId(), clip.getClipId());
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(delete(endpoint).with(authenticated(user)).with(csrf()))
                    .andExpect(status().isNoContent());
        }
        verifyNoInteractions(objectStorageClient);
    }

    @Test
    void rejectsResetWithoutAuthenticationOrCsrf() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, "14344504", "spike_secure");
        String endpoint = "/api/collection-jobs/%s/clips/%s/edit-project"
                .formatted(clip.getCollectionJob().getId(), clip.getClipId());
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(updateEditProjectBody("보존할 수정")))
                .andExpect(status().isOk());
        mockMvc.perform(delete(endpoint).with(csrf())).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(endpoint).with(authenticated(user))).andExpect(status().isForbidden());
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("보존할 수정"));
    }

    @Test
    void hidesResetFromNonRequesterAndRejectsMissingClip() throws Exception {
        User user = saveUser();
        User otherUser = saveUser();
        CollectionJobClip clip = saveClip(user, "14344505", "spike_private");
        String endpoint = "/api/collection-jobs/%s/clips/%s/edit-project"
                .formatted(clip.getCollectionJob().getId(), clip.getClipId());
        mockMvc.perform(put(endpoint).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(updateEditProjectBody("보존할 수정")))
                .andExpect(status().isOk());
        mockMvc.perform(delete(endpoint).with(authenticated(otherUser)).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
        mockMvc.perform(delete("/api/collection-jobs/{jobId}/clips/missing/edit-project",
                        clip.getCollectionJob().getId()).with(authenticated(user)).with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/collection-jobs/{jobId}/clips/spike_private/edit-project",
                        UUID.randomUUID()).with(authenticated(user)).with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(endpoint).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.project.tracks[1].clips[0].text").value("보존할 수정"));
    }

    @Test
    void rejectsInvalidClipEditProject() throws Exception {
        User user = saveUser();
        CollectionJobClip clip = saveClip(user, "14344497", "spike_13");

        mockMvc.perform(
                        put(
                                        "/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
                                        clip.getCollectionJob().getId(),
                                        clip.getClipId())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"project":{"version":2}}
                                        """)
                                .with(authenticated(user))
                                .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_edit_project"));
    }

    @Test
    void hidesClipEditProjectFromNonRequester() throws Exception {
        User requester = saveUser();
        User otherUser = saveUser();
        CollectionJobClip clip = saveClip(requester, "14344498", "spike_14");

        mockMvc.perform(
                        get(
                                        "/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
                                        clip.getCollectionJob().getId(),
                                        clip.getClipId())
                                .with(authenticated(otherUser)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
    }

    @Test
    void doesNotPresignClipsForUserWhoDidNotRequestJob() throws Exception {
        User requester = saveUser();
        User otherUser = saveUser();
        MvcResult created =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "url":"https://chzzk.naver.com/video/14344493",
                                                  "job_kind":"CLIP"
                                                }
                                                """)
                                        .with(authenticated(requester))
                                        .with(csrf()))
                        .andReturn();
        UUID jobId =
                UUID.fromString(
                        objectMapper
                                .readTree(
                                        created.getResponse()
                                                .getContentAsString(
                                                        StandardCharsets.UTF_8))
                                .get("collectionJobId")
                                .asString());
        CollectionJob job = collectionJobRepository.findById(jobId).orElseThrow();
        clipRepository.saveAndFlush(
                CollectionJobClip.builder()
                        .collectionJob(job)
                        .clipId("spike_10")
                        .spikeSec(10.0)
                        .startSec(5.0)
                        .endSec(30.0)
                        .s3Uri("s3://captus/clips/spike_10.mp4")
                        .build());

        mockMvc.perform(
                        get("/api/collection-jobs/{jobId}/clips", jobId)
                                .with(authenticated(otherUser)))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"code\":\"not_found\"}"));

        verifyNoInteractions(downloadUrlSigner);
    }

    @Test
    void rejectsClipJobForLiveUrl() throws Exception {
        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "url":"https://chzzk.naver.com/live/bc64d1142877738a7d31f584ae13ea79",
                                          "job_kind":"CLIP"
                                        }
                                        """)
                                .with(authenticated(saveUser()))
                                .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"code\":\"invalid_request\"}"));
    }

    @Test
    void returnsCollectionJobStatus() throws Exception {
        User user = saveUser();
        MvcResult created =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"url":"https://chzzk.naver.com/video/14205098"}
                                                """)
                                        .with(authenticated(user))
                                        .with(csrf()))
                        .andReturn();
        String collectionJobId =
                objectMapper
                        .readTree(
                                created.getResponse()
                                        .getContentAsString(StandardCharsets.UTF_8))
                        .get("collectionJobId")
                        .asString();

        mockMvc.perform(
                        get("/api/collection-jobs/{jobId}", collectionJobId)
                                .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collectionJobId").value(collectionJobId))
                .andExpect(jsonPath("$.status").value("QUEUED"));
    }

    @Test
    void returnsBroadcastInfoInCollectionJobStatus() throws Exception {
        User user = saveUser();
        UUID collectionJobId = requestCollection(user, "14205098");
        Channel channel =
                channelRepository.save(
                        Channel.builder()
                                .platform(StreamingPlatform.CHZZK)
                                .platformChannelId("channel-id")
                                .channelName("채널명")
                                .build());
        Stream stream =
                streamRepository.save(
                        Stream.builder()
                                .channel(channel)
                                .platformStreamId("14205098")
                                .title("방송 제목")
                                .category("게임")
                                .status(StreamStatus.ENDED)
                                .startedAt(Instant.parse("2026-08-20T01:00:00Z"))
                                .endedAt(Instant.parse("2026-08-20T03:36:27Z"))
                                .thumbnailUrl("https://example.com/thumbnail.jpg")
                                .vodUrl("https://chzzk.naver.com/video/14205098")
                                .build());
        ChatAnalysisJob analysisJob =
                chatAnalysisJobRepository.save(
                        ChatAnalysisJob.builder()
                                .stream(stream)
                                .source(ChatAnalysisSource.VOD)
                                .analysisVersion("v1")
                                .build());
        CollectionJob job = collectionJobRepository.findById(collectionJobId).orElseThrow();
        job.startAnalysis(analysisJob.getId());
        collectionJobRepository.saveAndFlush(job);

        mockMvc.perform(
                        get("/api/collection-jobs/{jobId}", collectionJobId)
                                .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.analysisRunId")
                                .value(analysisJob.getId().toString()))
                .andExpect(jsonPath("$.info.platform").value("CHZZK"))
                .andExpect(jsonPath("$.info.videoId").value("14205098"))
                .andExpect(jsonPath("$.info.title").value("방송 제목"))
                .andExpect(jsonPath("$.info.channelId").value("channel-id"))
                .andExpect(jsonPath("$.info.channelName").value("채널명"))
                .andExpect(jsonPath("$.info.duration").value(9_387))
                .andExpect(
                        jsonPath("$.info.thumbnailUrl")
                                .value("https://example.com/thumbnail.jpg"));
    }

    @Test
    void hidesCollectionFailureDetailsFromStatusAndListResponses() throws Exception {
        User user = saveUser();
        MvcResult created =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"url":"https://chzzk.naver.com/video/14205098"}
                                                """)
                                        .with(authenticated(user))
                                        .with(csrf()))
                        .andReturn();
        UUID collectionJobId =
                UUID.fromString(
                        objectMapper
                                .readTree(
                                        created.getResponse()
                                                .getContentAsString(StandardCharsets.UTF_8))
                                .get("collectionJobId")
                                .asString());
        CollectionJob job = collectionJobRepository.findById(collectionJobId).orElseThrow();
        job.fail(
                "collector_failed",
                "stack trace with secret-token and internal-host:9092",
                Instant.parse("2026-08-20T05:00:00Z"));
        collectionJobRepository.saveAndFlush(job);

        mockMvc.perform(
                        get("/api/collection-jobs/{jobId}", collectionJobId)
                                .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.errorCode").value("collector_failed"))
                .andExpect(jsonPath("$.errorMessage").doesNotExist());

        mockMvc.perform(get("/api/collection-jobs").with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].errorCode").value("collector_failed"))
                .andExpect(jsonPath("$.items[0].errorMessage").doesNotExist());
    }

    @Test
    void hidesCollectionJobFromUserWhoDidNotRequestIt() throws Exception {
        User requester = saveUser();
        User otherUser = saveUser();
        MvcResult created =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"url":"https://chzzk.naver.com/video/14205098"}
                                                """)
                                        .with(authenticated(requester))
                                        .with(csrf()))
                        .andReturn();
        String collectionJobId =
                objectMapper
                        .readTree(
                                created.getResponse()
                                        .getContentAsString(StandardCharsets.UTF_8))
                        .get("collectionJobId")
                        .asString();

        mockMvc.perform(
                        get("/api/collection-jobs/{jobId}", collectionJobId)
                                .with(authenticated(otherUser)))
                .andExpect(status().isNotFound())
                .andExpect(content().json("{\"code\":\"not_found\"}"));
    }

    @Test
    void allowsEveryUserWhoRequestedReusableCollectionJob() throws Exception {
        User firstRequester = saveUser();
        User secondRequester = saveUser();
        String body = """
                {"url":"https://chzzk.naver.com/video/14205098"}
                """;
        MvcResult created =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body)
                                        .with(authenticated(firstRequester))
                                        .with(csrf()))
                        .andReturn();
        String collectionJobId =
                objectMapper
                        .readTree(
                                created.getResponse()
                                        .getContentAsString(StandardCharsets.UTF_8))
                        .get("collectionJobId")
                        .asString();

        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body)
                                .with(authenticated(secondRequester))
                                .with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.collectionJobId").value(collectionJobId))
                .andExpect(jsonPath("$.reused").value(true));

        mockMvc.perform(
                        get("/api/collection-jobs/{jobId}", collectionJobId)
                                .with(authenticated(secondRequester)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collectionJobId").value(collectionJobId));
    }

    @Test
    void returnsCollectionJobsRequestedByUser() throws Exception {
        User firstRequester = saveUser();
        User secondRequester = saveUser();
        String sharedRequest = """
                {"url":"https://chzzk.naver.com/video/14205098"}
                """;
        String secondRequest = """
                {"url":"https://chzzk.naver.com/video/14240793"}
                """;
        String firstOnlyRequest = """
                {"url":"https://chzzk.naver.com/video/77777777"}
                """;

        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(sharedRequest)
                                .with(authenticated(firstRequester))
                                .with(csrf()));
        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(firstOnlyRequest)
                                .with(authenticated(firstRequester))
                                .with(csrf()));
        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(sharedRequest)
                                .with(authenticated(secondRequester))
                                .with(csrf()));
        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(secondRequest)
                                .with(authenticated(secondRequester))
                                .with(csrf()));

        mockMvc.perform(
                        get("/api/collection-jobs").with(authenticated(secondRequester)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(
                        jsonPath(
                                "$.items[*].url",
                                containsInAnyOrder(
                                        "https://chzzk.naver.com/video/14205098",
                                        "https://chzzk.naver.com/video/14240793")))
                .andExpect(jsonPath("$.items[*].reused").doesNotExist())
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api", "/api/v1", "/api/v2"})
    void deletesOnlyCurrentUsersHistoryAndPreservesSharedResults(String apiPrefix) throws Exception {
        User user = saveUser();
        User otherUser = saveUser();
        CollectionJobClip clip = saveClip(user, "14205091", "spike_10");
        CollectionJob job = clip.getCollectionJob();
        job.succeed(Instant.now());
        collectionJobRepository.saveAndFlush(job);
        addRequester(job.getId(), otherUser);
        UUID remainingJobId = requestCollection(user, "14205092");

        mockMvc.perform(delete(apiPrefix + "/collection-jobs/{jobId}", job.getId())
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));

        assertThat(requesterRepository.exists(job.getId(), user.getId())).isFalse();
        assertThat(requesterRepository.exists(job.getId(), otherUser.getId())).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from collection_jobs where id = ?", Integer.class, job.getId()))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select s3_uri from collection_job_clips where id = ?", String.class, clip.getId()))
                .isEqualTo(clip.getS3Uri());
        mockMvc.perform(get(apiPrefix + "/collection-jobs").with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].collectionJobId").value(remainingJobId.toString()));
        mockMvc.perform(get(apiPrefix + "/collection-jobs/{jobId}", job.getId())
                        .with(authenticated(user)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(apiPrefix + "/collection-jobs/{jobId}/clips", job.getId())
                        .with(authenticated(user)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(apiPrefix + "/collection-jobs/{jobId}", job.getId())
                        .with(authenticated(otherUser)))
                .andExpect(status().isOk());
        mockMvc.perform(get(apiPrefix + "/collection-jobs").with(authenticated(otherUser)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].collectionJobId").value(job.getId().toString()));
        mockMvc.perform(delete(apiPrefix + "/collection-jobs/{jobId}", job.getId())
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNotFound());
        verifyNoInteractions(objectStorageClient);
    }

    @Test
    void deletesFailedCollectionHistoryWithoutDeletingTheJob() throws Exception {
        User user = saveUser();
        UUID jobId = requestCollection(user, "14205091");
        CollectionJob job = collectionJobRepository.findById(jobId).orElseThrow();
        job.fail("collector_failed", "Collection failed", Instant.now());
        collectionJobRepository.saveAndFlush(job);

        mockMvc.perform(delete("/api/collection-jobs/{jobId}", jobId)
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());

        assertThat(requesterRepository.exists(jobId, user.getId())).isFalse();
        assertThat(collectionJobRepository.existsById(jobId)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = CollectionJobStatus.class,
            names = {"QUEUED", "ACCEPTED", "COLLECTING", "ANALYZING"})
    void rejectsDeletingActiveHistorySoItStillCountsTowardTheLimit(CollectionJobStatus jobStatus)
            throws Exception {
        User user = saveUser();
        CollectionJob job = collectionJobRepository.saveAndFlush(CollectionJob.builder()
                .jobKind(CollectionJobKind.CLIP)
                .type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK)
                .targetId("14205091")
                .targetUrl("https://chzzk.naver.com/video/14205091")
                .deduplicationKey("CLIP:VOD:CHZZK:14205091")
                .status(jobStatus)
                .build());
        addRequester(job.getId(), user);

        mockMvc.perform(delete("/api/collection-jobs/{jobId}", job.getId())
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("collection_job_in_progress"));

        assertThat(requesterRepository.exists(job.getId(), user.getId())).isTrue();
        assertThat(requesterRepository.countActiveJobsByUserId(user.getId())).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api", "/api/v1", "/api/v2"})
    void requiresAuthenticationCsrfAndOwnershipToDeleteHistory(String apiPrefix) throws Exception {
        User user = saveUser();
        User otherUser = saveUser();
        UUID jobId = requestCollection(user, "14205091");

        mockMvc.perform(delete(apiPrefix + "/collection-jobs/{jobId}", jobId).with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete(apiPrefix + "/collection-jobs/{jobId}", jobId)
                        .with(authenticated(user)))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(apiPrefix + "/collection-jobs/{jobId}", jobId)
                        .with(authenticated(otherUser)).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
        mockMvc.perform(delete(apiPrefix + "/collection-jobs/{jobId}", UUID.randomUUID())
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNotFound());

        assertThat(requesterRepository.exists(jobId, user.getId())).isTrue();
    }

    @Test
    void restoresHistoryAndReusesCompletedJobWhenRequestedAgain() throws Exception {
        User user = saveUser();
        UUID jobId = requestCollection(user, "14205091");
        CollectionJob job = collectionJobRepository.findById(jobId).orElseThrow();
        job.succeed(Instant.now());
        collectionJobRepository.saveAndFlush(job);

        mockMvc.perform(delete("/api/collection-jobs/{jobId}", jobId)
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(requesterRepository.exists(jobId, user.getId())).isFalse();

        mockMvc.perform(post("/api/collections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"url":"https://chzzk.naver.com/video/14205091"}
                                """)
                        .with(authenticated(user)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collectionJobId").value(jobId.toString()))
                .andExpect(jsonPath("$.reused").value(true));

        assertThat(requesterRepository.exists(jobId, user.getId())).isTrue();
        mockMvc.perform(get("/api/collection-jobs").with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].collectionJobId").value(jobId.toString()));
        verify(requestDispatcher, times(1)).dispatch(any());
    }

    @Test
    void returnsNextCollectionJobsFromCursorWithoutNewerInsertions() throws Exception {
        User user = saveUser();
        UUID oldest = requestCollection(user, "14205091");
        finishCollection(oldest);
        UUID middle = requestCollection(user, "14205092");
        finishCollection(middle);
        UUID newest = requestCollection(user, "14205093");
        updateRequestedAt(oldest, user, Instant.parse("2026-08-20T01:00:00Z"));
        updateRequestedAt(middle, user, Instant.parse("2026-08-20T02:00:00Z"));
        updateRequestedAt(newest, user, Instant.parse("2026-08-20T03:00:00Z"));

        MvcResult firstPage =
                mockMvc.perform(
                                get("/api/collection-jobs")
                                        .param("size", "2")
                                        .with(authenticated(user)))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items", hasSize(2)))
                        .andExpect(
                                jsonPath("$.items[0].collectionJobId")
                                        .value(newest.toString()))
                        .andExpect(
                                jsonPath("$.items[1].collectionJobId")
                                        .value(middle.toString()))
                        .andExpect(jsonPath("$.hasNext").value(true))
                        .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                        .andReturn();
        String nextCursor =
                objectMapper
                        .readTree(
                                firstPage.getResponse()
                                        .getContentAsString(StandardCharsets.UTF_8))
                        .get("nextCursor")
                        .asString();

        UUID insertedAfterFirstPage = requestCollection(user, "14205094");
        updateRequestedAt(
                insertedAfterFirstPage,
                user,
                Instant.parse("2026-08-20T04:00:00Z"));

        mockMvc.perform(
                        get("/api/collection-jobs")
                                .param("size", "2")
                                .param("cursor", nextCursor)
                                .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(
                        jsonPath("$.items[0].collectionJobId")
                                .value(oldest.toString()))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void rejectsCollectionRequestWhenUserAlreadyHasTwoActiveJobs() throws Exception {
        User user = saveUser();
        requestCollection(user, "14205091");
        requestCollection(user, "14205092");

        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"url":"https://chzzk.naver.com/video/14205093"}
                                        """)
                                .with(authenticated(user))
                                .with(csrf()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("active_job_limit_exceeded"));
    }

    @Test
    void rejectsInvalidCollectionJobCursorAndSize() throws Exception {
        User user = saveUser();

        mockMvc.perform(
                        get("/api/collection-jobs")
                                .param("cursor", "invalid-cursor")
                                .with(authenticated(user)))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"code\":\"invalid_request\"}"));

        mockMvc.perform(
                        get("/api/collection-jobs")
                                .param("size", "101")
                                .with(authenticated(user)))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"code\":\"invalid_request\"}"));
    }

    @Test
    void rejectsInvalidTargetId() throws Exception {
        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"url":"https://example.com/video/14205098"}
                                        """)
                                .with(authenticated(saveUser()))
                                .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(content().json("{\"code\":\"invalid_request\"}"));
    }

    @Test
    void rejectsUnauthenticatedCollectionRequest() throws Exception {
        mockMvc.perform(
                        post("/api/collections")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"url":"https://chzzk.naver.com/video/14205098"}
                                        """)
                                .with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().json("{\"code\":\"unauthorized\"}"));
    }

    @Test
    void optionallySortsClipsBySpikeBucketChatCount() throws Exception {
        User user = saveUser();
        CollectionJob job = saveClip(user, "chat-sort", "spike_10").getCollectionJob();
        for (double spike : new double[] {59.9, 60, 70, 120, 180, 240}) {
            clipRepository.save(CollectionJobClip.builder()
                    .collectionJob(job).clipId("spike_" + spike).spikeSec(spike)
                    .startSec(spike).endSec(spike + 10).build());
        }
        Channel channel = channelRepository.save(Channel.builder()
                .platform(StreamingPlatform.CHZZK).platformChannelId("chat-sort")
                .channelName("채널").build());
        Stream stream = streamRepository.save(Stream.builder().channel(channel)
                .platformStreamId("chat-sort").title("정렬 테스트").category("게임")
                .status(StreamStatus.ENDED)
                .startedAt(Instant.parse("2026-08-20T01:00:00Z")).build());
        ChatAnalysisJob analysis = chatAnalysisJobRepository.save(ChatAnalysisJob.builder()
                .stream(stream).source(ChatAnalysisSource.VOD).analysisVersion("v1").build());
        job.linkAnalysis(analysis.getId());
        saveChatBucket(analysis, 0, 60, 5);
        saveChatBucket(analysis, 60, 60, 20);
        saveChatBucket(analysis, 120, 60, 20);
        saveChatBucket(analysis, 240, 60, 0);
        // 다른 시간 단위와 다른 분석 실행은 JOIN 대상이 아니다.
        saveChatBucket(analysis, 0, 30, 999);
        ChatAnalysisJob otherAnalysis = chatAnalysisJobRepository.save(ChatAnalysisJob.builder()
                .stream(stream).source(ChatAnalysisSource.VOD).analysisVersion("v2").build());
        saveChatBucket(otherAnalysis, 0, 60, 999);
        clipRepository.flush();

        mockMvc.perform(get("/api/collection-jobs/{jobId}/clips", job.getId())
                        .with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(7)))
                .andExpect(jsonPath("$[0].clipId").value("spike_10"))
                .andExpect(jsonPath("$[1].spikeSec").value(59.9))
                .andExpect(jsonPath("$[0].chatCount").doesNotExist());
        mockMvc.perform(get("/api/collection-jobs/{jobId}/clips", job.getId())
                        .param("sort", "chatCount").with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$", hasSize(7)))
                .andExpect(jsonPath("$[0].spikeSec").value(60.0))
                .andExpect(jsonPath("$[0].chatCount").value(20))
                .andExpect(jsonPath("$[1].spikeSec").value(70.0))
                .andExpect(jsonPath("$[2].spikeSec").value(120.0))
                .andExpect(jsonPath("$[3].spikeSec").value(10.0))
                .andExpect(jsonPath("$[3].chatCount").value(5))
                .andExpect(jsonPath("$[4].spikeSec").value(59.9))
                .andExpect(jsonPath("$[5].spikeSec").value(240.0))
                .andExpect(jsonPath("$[5].chatCount").value(0))
                .andExpect(jsonPath("$[6].spikeSec").value(180.0))
                .andExpect(jsonPath("$[6].chatCount").doesNotExist());
    }

    @Test
    void chatCountSortPreservesUnanalyzedClipsAndAccessControl() throws Exception {
        User owner = saveUser();
        CollectionJob job = saveClip(owner, "chat-sort-unlinked", "spike_10").getCollectionJob();
        mockMvc.perform(get("/api/collection-jobs/{jobId}/clips", job.getId())
                        .param("sort", "chatCount").with(authenticated(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].clipId").value("spike_10"))
                .andExpect(jsonPath("$[0].chatCount").doesNotExist());
        mockMvc.perform(get("/api/collection-jobs/{jobId}/clips", job.getId())
                        .param("sort", "chatCount").with(authenticated(saveUser())))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/collection-jobs/{jobId}/clips", job.getId())
                        .param("sort", "unknown").with(authenticated(owner)))
                .andExpect(status().isBadRequest());
    }

    private void saveChatBucket(ChatAnalysisJob analysis, int offset, int window, int count) {
        chatMetricBucketRepository.saveAndFlush(ChatMetricBucket.builder()
                .analysisJob(analysis).stream(analysis.getStream())
                .bucketOffsetSeconds(offset).windowSeconds(window).messageCount(count)
                .donationCount(0).donationAmountSum(0L).build());
    }

    private User saveUser() {
        String suffix = UUID.randomUUID().toString();
        return userRepository.save(
                User.builder()
                        .email(suffix + "@example.com")
                        .nickname(suffix)
                        .role(UserRole.USER)
                        .build());
    }

    private CollectionJobClip saveClip(User user, String videoId, String clipId) {
        CollectionJob job =
                collectionJobRepository.saveAndFlush(
                        CollectionJob.builder()
                                .jobKind(CollectionJobKind.CLIP)
                                .type(CollectionType.VOD)
                                .platform(StreamingPlatform.CHZZK)
                                .targetId(videoId)
                                .targetUrl("https://chzzk.naver.com/video/" + videoId)
                                .deduplicationKey("CLIP:VOD:CHZZK:" + videoId)
                                .build());
        addRequester(job.getId(), user);
        return clipRepository.saveAndFlush(
                CollectionJobClip.builder()
                        .collectionJob(job)
                        .clipId(clipId)
                        .spikeSec(10.0)
                        .startSec(5.0)
                        .endSec(15.0)
                        .title("생성 제목")
                        .summary("생성 요약")
                        .score(8)
                        .s3Uri("s3://captus/clips/" + clipId + ".mp4")
                        .editS3Uri("s3://captus/clips/" + clipId + ".edit.json")
                        .build());
    }

    private void addRequester(UUID collectionJobId, User user) {
        jdbcTemplate.update(
                """
                insert into collection_job_requesters (collection_job_id, user_id)
                values (?, ?)
                on conflict do nothing
                """,
                collectionJobId,
                user.getId());
    }

    private String updateEditProjectBody(String title) {
        return """
                {"project":%s}
                """
                .formatted(editProject(title));
    }

    private String editProject(String title) {
        return """
                {
                  "version":1,
                  "canvas":{"width":1080,"height":1920,"fps":30},
                  "durationMs":10000,
                  "assets":{
                    "clip":{
                      "id":"clip",
                      "kind":"video",
                      "url":"spike.mp4",
                      "durationMs":120000,
                      "width":1280,
                      "height":720
                    }
                  },
                  "tracks":[
                    {
                      "id":"v1",
                      "kind":"video",
                      "role":"main",
                      "label":"V1",
                      "clips":[{
                        "id":"main-1",
                        "kind":"video",
                        "assetId":"clip",
                        "startMs":0,
                        "endMs":10000,
                        "sourceInMs":5000,
                        "place":{"x":0.0,"y":0.37,"w":1.0,"h":0.31640625}
                      }]
                    },
                    {
                      "id":"t1",
                      "kind":"text",
                      "role":"title",
                      "label":"T1",
                      "clips":[{
                        "id":"title-1",
                        "kind":"text",
                        "text":"%s",
                        "styleId":"title-impact",
                        "startMs":0,
                        "endMs":10000,
                        "place":{"x":0.04,"y":0.22,"w":0.92,"h":0.06}
                      }]
                    }
                  ]
                }
                """
                .formatted(title);
    }

    private UUID requestCollection(User user, String videoId) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/collections")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"url":"https://chzzk.naver.com/video/%s"}
                                                """
                                                        .formatted(videoId))
                                        .with(authenticated(user))
                                        .with(csrf()))
                        .andExpect(status().isAccepted())
                        .andReturn();
        return UUID.fromString(
                objectMapper
                        .readTree(
                                result.getResponse()
                                        .getContentAsString(StandardCharsets.UTF_8))
                        .get("collectionJobId")
                        .asString());
    }

    private void finishCollection(UUID collectionJobId) {
        jdbcTemplate.update(
                "update collection_jobs set status = 'SUCCESS' where id = ?", collectionJobId);
    }

    private void updateRequestedAt(UUID collectionJobId, User user, Instant requestedAt) {
        jdbcTemplate.update(
                """
                update collection_job_requesters
                set requested_at = ?
                where collection_job_id = ? and user_id = ?
                """,
                requestedAt.atOffset(ZoneOffset.UTC),
                collectionJobId,
                user.getId());
    }

    private RequestPostProcessor authenticated(User user) {
        AuthenticatedUser principal = AuthenticatedUser.from(user);
        return authentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }
}
