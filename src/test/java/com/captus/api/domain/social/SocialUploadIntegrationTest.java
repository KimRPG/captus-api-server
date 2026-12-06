package com.captus.api.domain.social;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.render.dto.CreateRenderJobRequest;
import com.captus.api.domain.render.dto.UpdateRenderJobRequest;
import com.captus.api.domain.render.service.RenderJobService;
import com.captus.api.domain.render.type.RenderJobStatus;
import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import com.captus.api.domain.social.repository.SocialUploadRepository;
import com.captus.api.domain.social.service.upload.PublishRequest;
import com.captus.api.domain.social.service.upload.PublishedVideo;
import com.captus.api.domain.social.service.upload.RenderVideoSources;
import com.captus.api.domain.social.service.upload.SocialUploadException;
import com.captus.api.domain.social.service.upload.SocialUploadQueue;
import com.captus.api.domain.social.service.upload.SocialUploadWorker;
import com.captus.api.domain.social.service.upload.UploadSession;
import com.captus.api.domain.social.service.upload.VideoSource;
import com.captus.api.domain.social.service.upload.YoutubeVideoPublisher;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.domain.social.type.SocialUploadStatus;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

// Not @Transactional: the worker commits in its own short transactions, like production.
@SpringBootTest(properties = {
    "app.social.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
    "app.social.upload.enabled=false",
    "app.render.internal-token=render-integration-test-token-000000000000",
    "app.render.renderer-origin=",
    "spring.rabbitmq.listener.simple.auto-startup=false"
})
@AutoConfigureMockMvc
class SocialUploadIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired SocialConnectionRepository connections;
    @Autowired SocialUploadRepository uploads;
    @Autowired CollectionJobRepository collections;
    @Autowired CollectionJobClipRepository clips;
    @Autowired CollectionJobRequesterRepository requesters;
    @Autowired RenderJobService renderJobs;
    @Autowired SocialUploadQueue queue;
    @Autowired SocialUploadWorker worker;
    @Autowired com.captus.api.domain.social.service.upload.SocialUploadStore store;
    @Autowired com.captus.api.domain.social.service.SocialConnectionWriter writer;
    @MockitoBean YoutubeVideoPublisher youtube;
    @MockitoBean RenderVideoSources sources;

    private User owner;
    private UUID renderJobId;

    @BeforeEach
    void setUp() {
        when(youtube.provider()).thenReturn(SocialProvider.YOUTUBE);
        when(sources.open(anyString(), anyString(), anyString())).thenReturn(mock(VideoSource.class));
        owner = user();
        renderJobId = succeededRender(owner);
    }

    @Test
    void queuesOneUploadPerAccountAndReusesTheSameRequest() throws Exception {
        var main = connection(owner, SocialProvider.YOUTUBE);
        var shorts = connection(owner, SocialProvider.YOUTUBE);
        var body = body(UUID.randomUUID(), renderJobId, List.of(main.getId(), shorts.getId()), "Clip");

        String first = mvc.perform(post("/api/social/uploads").with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("QUEUED"))
                .andExpect(jsonPath("$[0].provider").value("YOUTUBE"))
                .andExpect(jsonPath("$[0].resumeUri").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String second = mvc.perform(post("/api/social/uploads").with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);
        mvc.perform(get("/api/social/uploads").with(as(owner)).param("renderJobId", renderJobId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void rejectsForeignResourcesInvalidMetadataAndUnsupportedPlatforms() throws Exception {
        var mine = connection(owner, SocialProvider.YOUTUBE);
        User other = user();
        var theirs = connection(other, SocialProvider.YOUTUBE);

        expectError(body(UUID.randomUUID(), renderJobId, List.of(theirs.getId()), "Clip"), 404, "social_connection_not_found");
        expectError(body(UUID.randomUUID(), succeededRender(other), List.of(mine.getId()), "Clip"), 404, "render_job_not_found");
        expectError(body(UUID.randomUUID(), renderJobId, List.of(mine.getId()), "<script>"), 400, "invalid_social_upload_request");
        expectError(body(UUID.randomUUID(), renderJobId, List.of(mine.getId(), mine.getId()), "Clip"), 400, "invalid_social_upload_request");
        var instagram = connection(owner, SocialProvider.INSTAGRAM);
        expectError(body(UUID.randomUUID(), renderJobId, List.of(instagram.getId()), "Clip"), 400, "social_provider_upload_unsupported");
        mvc.perform(post("/api/social/uploads").with(as(owner))
                        .contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), renderJobId, List.of(mine.getId()), "Clip")))
                .andExpect(status().isForbidden());
    }

    @Test
    void workerPublishesWithTheStoredTokenAndRecordsTheVideo() throws Exception {
        var account = connection(owner, SocialProvider.YOUTUBE);
        Long id = create(account);
        when(youtube.publish(any(), any(), any())).thenAnswer(invocation -> {
            UploadSession session = invocation.getArgument(2);
            session.resumeUriCreated("https://upload.example.com/session");
            session.progressed(5, 10);
            assertThat(session.resumeUri()).isEqualTo("https://upload.example.com/session");
            return new PublishedVideo("video-id", "https://youtu.be/video-id");
        });

        assertThat(queue.claim(50, Duration.ofMinutes(5))).contains(id);
        worker.run(id);

        verify(youtube).publish(argThat((PublishRequest request) -> request.accessToken().equals("access-secret")
                && request.title().equals("Clip")), any(), any());
        mvc.perform(get("/api/social/uploads/{id}", id).with(as(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"))
                .andExpect(jsonPath("$.progress").value(1.0))
                .andExpect(jsonPath("$.videoUrl").value("https://youtu.be/video-id"));
    }

    @Test
    void transientFailuresBackOffAndPermanentFailuresWaitForManualRetry() throws Exception {
        var account = connection(owner, SocialProvider.YOUTUBE);
        Long transientId = create(account);
        when(youtube.publish(any(), any(), any()))
                .thenThrow(new SocialUploadException("youtube_upload_unavailable", true))
                .thenThrow(new SocialUploadException("youtube_quota_exceeded", false));

        assertThat(queue.claim(50, Duration.ofMinutes(5))).contains(transientId);
        worker.run(transientId);
        var queued = uploads.findById(transientId).orElseThrow();
        assertThat(queued.getStatus()).isEqualTo(SocialUploadStatus.QUEUED);
        assertThat(queued.getErrorCode()).isEqualTo("youtube_upload_unavailable");
        assertThat(queued.getAvailableAt()).isAfter(Instant.now());

        Long permanentId = create(account);
        assertThat(queue.claim(50, Duration.ofMinutes(5))).contains(permanentId);
        worker.run(permanentId);
        mvc.perform(get("/api/social/uploads/{id}", permanentId).with(as(owner)))
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.errorCode").value("youtube_quota_exceeded"));

        mvc.perform(post("/api/social/uploads/{id}/retry", permanentId).with(as(owner)).with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("QUEUED"));
        mvc.perform(post("/api/social/uploads/{id}/retry", permanentId).with(as(owner)).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("social_upload_not_retryable"));
        mvc.perform(post("/api/social/uploads/{id}/retry", permanentId).with(as(user())).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void reauthorizationBlocksNewUploadsAndRetriesUntilUserReconnects() throws Exception {
        var account = connection(owner, SocialProvider.YOUTUBE);
        Long id = create(account);
        assertThat(queue.claim(50, Duration.ofMinutes(5))).contains(id);
        store.failed(id, "social_reauth_required", false);
        account.requireReauthorization(Instant.now());
        connections.saveAndFlush(account);
        expectError(body(UUID.randomUUID(), renderJobId, List.of(account.getId()), "New clip"),
                409, "social_reauth_required");
        mvc.perform(post("/api/social/uploads/{id}/retry", id).with(as(owner)).with(csrf()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("social_reauth_required"));
        writer.save(owner.getId(), SocialProvider.YOUTUBE,
                new com.captus.api.domain.social.service.oauth.SocialAuthorization(account.getProviderAccountId(),
                        "Channel", null, "new-token", "new-refresh", Instant.now().plusSeconds(3600), null, "upload"), account.getId());
        // Reconnecting must never publish or automatically enqueue previously failed uploads.
        assertThat(uploads.findById(id).orElseThrow().getStatus()).isEqualTo(SocialUploadStatus.FAILED);
        mvc.perform(post("/api/social/uploads/{id}/retry", id).with(as(owner)).with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("QUEUED"));
    }

    private Long create(SocialConnection account) throws Exception {
        String response = mvc.perform(post("/api/social/uploads").with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(UUID.randomUUID(), renderJobId, List.of(account.getId()), "Clip")))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(response).path(0).path("id").asLong();
    }

    private void expectError(String body, int status, String code) throws Exception {
        mvc.perform(post("/api/social/uploads").with(as(owner)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
    }

    private String body(UUID requestId, UUID renderJob, List<Long> connectionIds, String title) {
        return mapper.writeValueAsString(Map.of(
                "requestId", requestId, "renderJobId", renderJob, "connectionIds", connectionIds,
                "title", title, "description", "Summary", "visibility", "UNLISTED"));
    }

    private UUID succeededRender(User user) {
        String target = UUID.randomUUID().toString();
        CollectionJob collection = collections.saveAndFlush(CollectionJob.builder()
                .jobKind(CollectionJobKind.CLIP).status(CollectionJobStatus.SUCCESS).type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK).targetId(target)
                .targetUrl("https://chzzk.naver.com/video/" + target)
                .deduplicationKey("CLIP:VOD:CHZZK:" + target).build());
        requesters.add(collection.getId(), user.getId());
        CollectionJobClip clip = clips.saveAndFlush(CollectionJobClip.builder().collectionJob(collection)
                .clipId("clip-1").spikeSec(10.0).startSec(0.0).endSec(20.0).build());
        UUID id = UUID.randomUUID();
        renderJobs.create(new CreateRenderJobRequest(id, user.getId(), collection.getId(), clip.getClipId(),
                "a".repeat(64), Map.of("version", 1), "ap-northeast-2", "remotion-render-test", "remotionlambda-test"));
        renderJobs.update(user.getId(), id, new UpdateRenderJobRequest(
                0L, RenderJobStatus.SUCCEEDED, 1.0, "done", null, "lambda-id", "renders/lambda-id/out.mp4"));
        return id;
    }

    private SocialConnection connection(User user, SocialProvider provider) {
        return connections.saveAndFlush(SocialConnection.builder().userId(user.getId()).provider(provider)
                .providerAccountId(UUID.randomUUID().toString()).displayName("Channel")
                .accessToken("access-secret").refreshToken("refresh-secret").grantedScopes("upload").build());
    }

    private User user() {
        return users.saveAndFlush(User.builder().email(UUID.randomUUID() + "@example.com")
                .nickname("Tester").role(UserRole.USER).build());
    }

    private RequestPostProcessor as(User user) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedUser(user.getId(), user.getEmail(), user.getNickname(), UserRole.USER,
                        null, OauthProvider.GOOGLE, Instant.now()), null, List.of()));
    }
}
