package com.captus.api.domain.collection.service;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.config.ClipWorkerSecurityConfig;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.dto.ClipJobClaimRequest;
import com.captus.api.domain.collection.dto.ClipJobHeartbeatRequest;
import com.captus.api.domain.collection.dto.ClipJobLeaseResponse;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.collection.exception.ClipJobClaimConflictException;
import com.captus.api.domain.collection.repository.CollectionJobClipRepository;
import com.captus.api.domain.collection.repository.CollectionJobExecutionRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobExecutionStatus;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.type.CollectionType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///clip_execution?TC_DAEMON=true",
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "app.collection.worker.internal-token=clip-worker-integration-test-token-000000",
        "app.collection.worker.lease-duration=90s"
})
@AutoConfigureMockMvc
class ClipJobExecutionIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-09-18T00:00:00Z");
    private static final String TOKEN = "clip-worker-integration-test-token-000000";

    @Autowired private ClipJobExecutionService service;
    @Autowired private CollectionJobStateService stateService;
    @Autowired private CollectionMessagingProperties messagingProperties;
    @Autowired private CollectionJobRepository jobs;
    @Autowired private CollectionJobExecutionRepository executions;
    @Autowired private CollectionJobClipRepository clips;
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @MockitoBean private Clock clock;
    @MockitoBean private CollectionJobReconciler reconciler;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
    }

    @Test
    void automaticRecoveryIsDisabledUntilWorkerRollout() {
        UUID jobId = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED).getId();
        service.claim(jobId, claim("worker"));
        when(clock.instant()).thenReturn(NOW.plusSeconds(3600));
        assertThat(stateService.reserveDispatchAttempt(jobId, messagingProperties)).isNull();
        CollectionJob unclaimed = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED);
        unclaimed.markRequestPublished(NOW);
        jobs.saveAndFlush(unclaimed);
        assertThat(stateService.reserveDispatchAttempt(unclaimed.getId(), messagingProperties)).isNull();
    }

    @Test
    void concurrentClaimsHaveOnlyOneOwner() throws Exception {
        UUID jobId = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED).getId();
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, SECONDS);
                return service.claim(jobId, claim("worker-a"));
            });
            var second = executor.submit(() -> {
                barrier.await(5, SECONDS);
                return service.claim(jobId, claim("worker-b"));
            });
            int successes = 0;
            int conflicts = 0;
            for (var result : List.of(first, second)) {
                try {
                    ClipJobLeaseResponse response = result.get(10, SECONDS);
                    assertThat(jobs.findById(jobId).orElseThrow().getCurrentAttemptId())
                            .isEqualTo(response.attemptId());
                    successes++;
                } catch (ExecutionException exception) {
                    assertThat(exception.getCause()).isInstanceOf(ClipJobClaimConflictException.class);
                    conflicts++;
                }
            }
            assertThat(successes).isOne();
            assertThat(conflicts).isOne();
        }
    }

    @Test
    void retriesSameClaimWithoutExtendingLease() {
        UUID jobId = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED).getId();
        ClipJobClaimRequest request = claim("worker-a");
        ClipJobLeaseResponse first = service.claim(jobId, request);
        when(clock.instant()).thenReturn(NOW.plusSeconds(20));

        assertThat(service.claim(jobId, request)).isEqualTo(first);
        assertThatThrownBy(() -> service.claim(jobId,
                new ClipJobClaimRequest("worker-b", request.claimRequestId())))
                .isInstanceOf(ClipJobClaimConflictException.class);
    }

    @Test
    void renewsOnlyTheCurrentOwnersLease() {
        UUID jobId = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED).getId();
        ClipJobLeaseResponse first = service.claim(jobId, claim("worker-a"));
        when(clock.instant()).thenReturn(NOW.plusSeconds(20));

        assertThatThrownBy(() -> service.heartbeat(jobId,
                new ClipJobHeartbeatRequest("worker-b", first.attemptId())))
                .isInstanceOf(ClipJobClaimConflictException.class);
        assertThatThrownBy(() -> service.heartbeat(jobId,
                new ClipJobHeartbeatRequest("worker-a", UUID.randomUUID())))
                .isInstanceOf(ClipJobClaimConflictException.class);
        ClipJobLeaseResponse renewed = service.heartbeat(jobId,
                new ClipJobHeartbeatRequest("worker-a", first.attemptId()));

        assertThat(renewed.leaseExpiresAt()).isEqualTo(NOW.plusSeconds(110));
        assertThat(executions.findById(first.attemptId()).orElseThrow().getLastHeartbeatAt())
                .isEqualTo(NOW.plusSeconds(20));
    }

    @Test
    void expiredLeaseCannotBeRevivedAndCanBeClaimedWithNewRequest() {
        UUID jobId = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED).getId();
        ClipJobClaimRequest request = claim("worker-a");
        ClipJobLeaseResponse first = service.claim(jobId, request);
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));

        assertThatThrownBy(() -> service.heartbeat(jobId,
                new ClipJobHeartbeatRequest("worker-a", first.attemptId())))
                .isInstanceOf(ClipJobClaimConflictException.class);
        assertThatThrownBy(() -> service.claim(jobId, request))
                .isInstanceOf(ClipJobClaimConflictException.class);

        ClipJobLeaseResponse second = service.claim(jobId, claim("worker-b"));
        assertThat(second.attemptId()).isNotEqualTo(first.attemptId());
        assertThat(executions.findById(first.attemptId()).orElseThrow().getStatus())
                .isEqualTo(CollectionJobExecutionStatus.EXPIRED);
        assertThat(jobs.findById(jobId).orElseThrow().getCurrentAttemptId())
                .isEqualTo(second.attemptId());
        assertThatThrownBy(() -> service.heartbeat(jobId,
                new ClipJobHeartbeatRequest("worker-a", first.attemptId())))
                .isInstanceOf(ClipJobClaimConflictException.class);
        assertThatThrownBy(() -> service.claim(jobId, request))
                .isInstanceOf(ClipJobClaimConflictException.class);
    }

    @Test
    void takingOverExpiredExecutionDiscardsPreviousAttemptClips() {
        CollectionJob job = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED);
        service.claim(job.getId(), claim("worker-a"));
        CollectionJobClip clip = CollectionJobClip.builder()
                .collectionJob(job).clipId("spike_10").build();
        clip.update(10, 5, 15, "title", "summary", 1, null, null, null);
        clips.saveAndFlush(clip);
        when(clock.instant()).thenReturn(NOW.plusSeconds(90));

        service.claim(job.getId(), claim("worker-b"));

        assertThat(clips.findAllByCollectionJobIdOrderBySpikeSecAsc(job.getId())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = CollectionJobStatus.class, names = {"SUCCESS", "FAILED"})
    void terminalJobsRejectClaimsAndHeartbeats(CollectionJobStatus terminalStatus) {
        CollectionJob job = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED);
        ClipJobLeaseResponse lease = service.claim(job.getId(), claim("worker-a"));
        job = jobs.findById(job.getId()).orElseThrow();
        if (terminalStatus == CollectionJobStatus.SUCCESS) {
            job.succeed(NOW);
        } else {
            job.fail("failed", NOW);
        }
        UUID jobId = jobs.saveAndFlush(job).getId();
        assertThatThrownBy(() -> service.claim(jobId, claim("worker-b")))
                .isInstanceOf(ClipJobClaimConflictException.class);
        assertThatThrownBy(() -> service.heartbeat(jobId,
                new ClipJobHeartbeatRequest("worker-a", lease.attemptId())))
                .isInstanceOf(ClipJobClaimConflictException.class);
    }

    @Test
    void refusesToTakeOverLegacyActiveJobs() {
        UUID jobId = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.ANALYZING).getId();
        assertThatThrownBy(() -> service.claim(jobId, claim("worker-a")))
                .isInstanceOf(ClipJobClaimConflictException.class);
    }

    @Test
    void rejectsChatAndLiveJobs() {
        UUID chatJobId = saveJob(CollectionJobKind.CHAT, CollectionJobStatus.QUEUED).getId();
        assertThatThrownBy(() -> service.claim(chatJobId, claim("worker-a")))
                .isInstanceOf(IllegalArgumentException.class);
        CollectionJob live = CollectionJob.builder()
                .jobKind(CollectionJobKind.CLIP).type(CollectionType.LIVE)
                .platform(StreamingPlatform.CHZZK).targetId("live").targetUrl("https://example.com/live")
                .build();
        UUID liveJobId = jobs.saveAndFlush(live).getId();
        assertThatThrownBy(() -> service.claim(liveJobId, claim("worker-a")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void httpContractRequiresInternalTokenAndReturnsLeaseAndConflict() throws Exception {
        UUID jobId = saveJob(CollectionJobKind.CLIP, CollectionJobStatus.QUEUED).getId();
        String path = "/internal/clip-jobs/" + jobId + "/claim";
        String body = mapper.writeValueAsString(claim("worker-a"));
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).header(ClipWorkerSecurityConfig.TOKEN_HEADER, "incorrect")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).header(ClipWorkerSecurityConfig.TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("attemptId").isNotEmpty())
                .andExpect(jsonPath("leaseExpiresAt").value(NOW.plusSeconds(90).toString()));
        mvc.perform(post(path).header(ClipWorkerSecurityConfig.TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(claim("worker-b"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("code").value("lease_conflict"));
        UUID attemptId = jobs.findById(jobId).orElseThrow().getCurrentAttemptId();
        mvc.perform(post("/internal/clip-jobs/" + jobId + "/heartbeat")
                        .header(ClipWorkerSecurityConfig.TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(
                                new ClipJobHeartbeatRequest("worker-a", attemptId))))
                .andExpect(status().isOk());
    }

    @Test
    void httpContractRejectsInvalidInputAndMissingJob() throws Exception {
        String path = "/internal/clip-jobs/" + UUID.randomUUID() + "/claim";
        for (String body : List.of("{}", "{\"workerId\":\"worker-a\"}",
                mapper.writeValueAsString(claim(" ")),
                mapper.writeValueAsString(claim("a".repeat(201))))) {
            mvc.perform(post(path).header(ClipWorkerSecurityConfig.TOKEN_HEADER, TOKEN)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(path).header(ClipWorkerSecurityConfig.TOKEN_HEADER, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(claim("worker-a"))))
                .andExpect(status().isNotFound());
    }

    private ClipJobClaimRequest claim(String workerId) {
        return new ClipJobClaimRequest(workerId, UUID.randomUUID());
    }

    private CollectionJob saveJob(CollectionJobKind kind, CollectionJobStatus status) {
        String target = UUID.randomUUID().toString();
        return jobs.saveAndFlush(CollectionJob.builder()
                .jobKind(kind).status(status).type(CollectionType.VOD)
                .platform(StreamingPlatform.CHZZK).targetId(target)
                .targetUrl("https://chzzk.naver.com/video/" + target).build());
    }
}
