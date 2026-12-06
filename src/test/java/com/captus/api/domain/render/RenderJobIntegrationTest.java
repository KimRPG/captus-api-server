package com.captus.api.domain.render;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.captus.api.domain.render.exception.RenderJobException;
import com.captus.api.domain.render.service.RenderJobService;
import com.captus.api.domain.render.type.RenderJobStatus;
import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.OauthLoginService;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.persistence.EntityNotFoundException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
        properties = {
            "spring.rabbitmq.listener.simple.auto-startup=false",
            "app.render.internal-token=render-integration-test-token-000000000000",
            "app.render.renderer-origin="
        })
@AutoConfigureMockMvc
class RenderJobIntegrationTest {

    private static final String TOKEN = "render-integration-test-token-000000000000";
    @Autowired private RenderJobService service;
    @Autowired private UserRepository users;
    @Autowired private OauthAccountRepository accounts;
    @Autowired private OauthLoginService loginService;
    @Autowired private CollectionJobRepository collections;
    @Autowired private CollectionJobClipRepository clips;
    @Autowired private CollectionJobRequesterRepository requesters;
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    private User user;
    private User other;
    private CollectionJobClip clip;

    @BeforeEach
    void setUp() {
        user = saveUser();
        other = saveUser();
        String target = UUID.randomUUID().toString();
        CollectionJob collection =
                collections.saveAndFlush(
                        CollectionJob.builder()
                                .jobKind(CollectionJobKind.CLIP)
                                .status(CollectionJobStatus.SUCCESS)
                                .type(CollectionType.VOD)
                                .platform(StreamingPlatform.CHZZK)
                                .targetId(target)
                                .targetUrl("https://chzzk.naver.com/video/" + target)
                                .deduplicationKey("CLIP:VOD:CHZZK:" + target)
                                .build());
        requesters.add(collection.getId(), user.getId());
        clip =
                clips.saveAndFlush(
                        CollectionJobClip.builder()
                                .collectionJob(collection)
                                .clipId("clip-1")
                                .spikeSec(10.0)
                                .startSec(0.0)
                                .endSec(20.0)
                                .build());
    }

    @Test
    void migratedSoopLoginPreservesUserCountAndRenderHistoryAfterNicknameChange() throws Exception {
        String stableId = "soop" + UUID.randomUUID().toString().replace("-", "");
        String originalNickname = user.getNickname();
        String originalEmail = "soop_기존방송국_" + stableId + "@oauth.captus.local";
        user.updateEmail(originalEmail);
        users.saveAndFlush(user);
        accounts.saveAndFlush(OauthAccount.builder().user(user).provider(OauthProvider.SOOP)
                .providerId(originalNickname).build());
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        service.create(request);
        long userCount = users.count();

        // The migration adds the stable ID to the same user before the new login code runs.
        accounts.saveAndFlush(OauthAccount.builder().user(user).provider(OauthProvider.SOOP)
                .providerId(stableId).build());
        long accountCount = accounts.count();
        String imageUrl = "https://stimg.sooplive.com/LOGO/so/" + stableId + "/" + stableId + ".jpg";
        User loggedIn = loginService.login(new OauthProfile(OauthProvider.SOOP, stableId,
                "변경된 숲 닉네임", imageUrl, "soop_" + stableId + "@oauth.captus.local"));

        assertThat(loggedIn.getId()).isEqualTo(user.getId());
        assertThat(loggedIn.getNickname()).isEqualTo("변경된 숲 닉네임");
        assertThat(loggedIn.getEmail()).isEqualTo(originalEmail);
        assertThat(users.count()).isEqualTo(userCount);
        assertThat(accounts.count()).isEqualTo(accountCount);
        assertThat(accounts.findByProviderAndProviderId(OauthProvider.SOOP, originalNickname)
                .orElseThrow().getUser().getId()).isEqualTo(loggedIn.getId());
        mvc.perform(get("/api/render-jobs").with(asUser(loggedIn)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].jobId").value(request.jobId().toString()));
        mvc.perform(get("/api/render-jobs/" + request.jobId() + "/document").with(asUser(loggedIn)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void sameRequestIsReusedAndChangedInputIsRejected() {
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        var first = service.create(request);
        var second = service.create(request);
        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.record().job().jobId()).isEqualTo(request.jobId());
        assertThatThrownBy(
                        () ->
                                service.create(
                                        request(request.jobId(), user.getId(), "b".repeat(64))))
                .isInstanceOfSatisfying(
                        RenderJobException.class,
                        error -> assertThat(error.getStatus()).isEqualTo(409));
        assertThat(service.document(user.getId(), request.jobId())).isEqualTo(request.document());
    }

    @Test
    void simultaneousSameRequestHasOnlyOneCreationOwner() throws Exception {
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        var results = concurrent(request, request);
        assertThat(
                        results.stream()
                                .filter(RenderJobService.Creation.class::isInstance)
                                .map(RenderJobService.Creation.class::cast)
                                .filter(RenderJobService.Creation::created)
                                .count())
                .isOne();
        assertThat(results).allMatch(RenderJobService.Creation.class::isInstance);
    }

    @Test
    void simultaneousDifferentRequestsLeaveOneActiveJob() throws Exception {
        var results =
                concurrent(
                        request(UUID.randomUUID(), user.getId(), "a".repeat(64)),
                        request(UUID.randomUUID(), user.getId(), "b".repeat(64)));
        assertThat(results.stream().filter(RenderJobService.Creation.class::isInstance).count())
                .isOne();
        assertThat(
                        results.stream()
                                .filter(RenderJobException.class::isInstance)
                                .map(RenderJobException.class::cast)
                                .findFirst()
                                .orElseThrow()
                                .getStatus())
                .isEqualTo(429);
        assertThat(service.history(user.getId(), null, null, 0, 20)).hasSize(1);
    }

    @Test
    void unauthorizedClipAndForeignJobCannotBeAccessed() {
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        service.create(request);
        assertThatThrownBy(
                        () ->
                                service.create(
                                        request(UUID.randomUUID(), other.getId(), "a".repeat(64))))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.record(other.getId(), request.jobId()))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.document(other.getId(), request.jobId()))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(service.history(other.getId(), null, null, 0, 20)).isEmpty();
    }

    @Test
    void staleUpdatesCannotRegressProgressOrTerminalStateAndCompletionReleasesSlot() {
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        service.create(request);
        assertThat(
                        service.update(
                                user.getId(),
                                request.jobId(),
                                update(0, RenderJobStatus.RENDERING, .7, null)))
                .isTrue();
        assertThat(
                        service.update(
                                user.getId(),
                                request.jobId(),
                                update(0, RenderJobStatus.RENDERING, .1, null)))
                .isFalse();
        assertThat(
                        service.update(
                                user.getId(),
                                request.jobId(),
                                update(1, RenderJobStatus.RENDERING, .1, null)))
                .isTrue();
        assertThat(service.status(user.getId(), request.jobId()).progress()).isEqualTo(.7);
        assertThat(
                        service.update(
                                user.getId(),
                                request.jobId(),
                                update(
                                        2,
                                        RenderJobStatus.SUCCEEDED,
                                        1,
                                        "renders/lambda-id/out.mp4")))
                .isTrue();
        assertThat(
                        service.update(
                                user.getId(),
                                request.jobId(),
                                update(3, RenderJobStatus.RENDERING, .8, null)))
                .isFalse();
        assertThat(service.active(user.getId())).isNull();
        assertThat(service.status(user.getId(), request.jobId()).completedAt()).isNotNull();
        assertThat(
                        service.create(request(UUID.randomUUID(), user.getId(), "b".repeat(64)))
                                .created())
                .isTrue();
    }

    @Test
    void webhookCanAttachRenderIdAfterAmbiguousInvocationButCannotChangeIt() {
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        service.create(request);
        assertThat(
                        service.update(
                                user.getId(),
                                request.jobId(),
                                new UpdateRenderJobRequest(
                                        0L,
                                        RenderJobStatus.SUBMISSION_UNKNOWN,
                                        0.0,
                                        "preparing",
                                        null,
                                        null,
                                        null)))
                .isTrue();
        assertThat(service.active(user.getId())).isEqualTo(request.jobId());
        assertThat(
                        service.update(
                                user.getId(),
                                request.jobId(),
                                update(
                                        1,
                                        RenderJobStatus.SUCCEEDED,
                                        1,
                                        "renders/lambda-id/out.mp4")))
                .isTrue();
        assertThat(service.record(user.getId(), request.jobId()).job().renderId())
                .isEqualTo("lambda-id");
    }

    @Test
    void arbitraryOutputKeyAndChangedRenderIdAreRejected() {
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        service.create(request);
        service.update(
                user.getId(), request.jobId(), update(0, RenderJobStatus.RENDERING, .2, null));
        assertThatThrownBy(
                        () ->
                                service.update(
                                        user.getId(),
                                        request.jobId(),
                                        update(
                                                1,
                                                RenderJobStatus.SUCCEEDED,
                                                1,
                                                "renders/other/out.mp4")))
                .isInstanceOf(RenderJobException.class);
        assertThatThrownBy(
                        () ->
                                service.update(
                                        user.getId(),
                                        request.jobId(),
                                        new UpdateRenderJobRequest(
                                                1L,
                                                RenderJobStatus.RENDERING,
                                                .3,
                                                "rendering",
                                                null,
                                                "other-id",
                                                null)))
                .isInstanceOf(RenderJobException.class);
        assertThat(service.record(user.getId(), request.jobId()).job().renderId())
                .isEqualTo("lambda-id");
    }

    @Test
    void internalMutationsRequireMachineTokenEvenWithUserSession() throws Exception {
        var body =
                mapper.writeValueAsString(request(UUID.randomUUID(), user.getId(), "a".repeat(64)));
        mvc.perform(
                        post("/internal/render-jobs")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/internal/render-jobs")
                                .with(asUser(user))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(
                        post("/internal/render-jobs")
                                .header("X-Captus-Render-Token", TOKEN)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/internal/render-jobs/active").param("userId", user.getId().toString()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void publicReadApiIsOwnerOnlyNoStoreAndDoesNotExposeEngineOrDocumentInLists() throws Exception {
        var request = request(UUID.randomUUID(), user.getId(), "a".repeat(64));
        service.create(request);
        mvc.perform(get("/api/render-jobs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/render-jobs").header("X-Captus-Render-Token", TOKEN))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/render-jobs").with(asUser(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].jobId").value(request.jobId().toString()))
                .andExpect(jsonPath("$[0].renderId").doesNotExist())
                .andExpect(jsonPath("$[0].document").doesNotExist())
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get("/api/render-jobs/" + request.jobId() + "/document").with(asUser(other)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/render-jobs/" + request.jobId() + "/document").with(asUser(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(
                        put("/api/render-jobs/" + request.jobId())
                                .with(asUser(user))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isForbidden());
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor asUser(User user) {
        return authentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        AuthenticatedUser.from(user), null, List.of()));
    }

    private List<Object> concurrent(CreateRenderJobRequest first, CreateRenderJobRequest second)
            throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var futures =
                    List.of(first, second).stream()
                            .map(
                                    request ->
                                            executor.submit(
                                                    () -> {
                                                        barrier.await(5, TimeUnit.SECONDS);
                                                        try {
                                                            return (Object) service.create(request);
                                                        } catch (RenderJobException exception) {
                                                            return exception;
                                                        }
                                                    }))
                            .toList();
            return List.of(
                    futures.get(0).get(10, TimeUnit.SECONDS),
                    futures.get(1).get(10, TimeUnit.SECONDS));
        }
    }

    private UpdateRenderJobRequest update(
            long version, RenderJobStatus status, double progress, String outKey) {
        return new UpdateRenderJobRequest(
                version,
                status,
                progress,
                status == RenderJobStatus.SUCCEEDED ? "done" : "rendering",
                null,
                "lambda-id",
                outKey);
    }

    private CreateRenderJobRequest request(UUID id, Long userId, String hash) {
        return new CreateRenderJobRequest(
                id,
                userId,
                clip.getCollectionJob().getId(),
                clip.getClipId(),
                hash,
                Map.of("version", 1, "tracks", List.of(Map.of("text", "요청 시점 편집본"))),
                "ap-northeast-2",
                "remotion-render-test",
                "remotionlambda-test");
    }

    private User saveUser() {
        String suffix = UUID.randomUUID().toString();
        return users.saveAndFlush(
                User.builder()
                        .email(suffix + "@example.com")
                        .nickname(suffix)
                        .role(UserRole.USER)
                        .build());
    }
}
