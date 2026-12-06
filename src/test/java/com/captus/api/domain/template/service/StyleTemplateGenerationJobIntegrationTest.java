package com.captus.api.domain.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.template.StyleTemplateFixtures;
import com.captus.api.domain.template.dto.StyleTemplateReferenceImage;
import com.captus.api.domain.template.exception.StyleTemplateException;
import com.captus.api.domain.template.repository.StyleTemplateGenerationJobRepository;
import com.captus.api.domain.template.type.StyleTemplateGenerationStatus;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "spring.rabbitmq.listener.simple.auto-startup=false",
        "app.style-template.generation.poll-interval=1h"
})
@AutoConfigureMockMvc
class StyleTemplateGenerationJobIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private StyleTemplateGenerationJobService service;
    @Autowired private StyleTemplateGenerationJobRepository jobs;
    @Autowired private StyleTemplateGenerationWorker worker;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired @Qualifier("styleTemplateGenerationExecutor") private ThreadPoolTaskExecutor executor;
    @MockitoBean private StyleTemplateGenerationService generator;
    private final List<Long> userIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        when(generator.prepare(any())).thenReturn(new StyleTemplateReferenceImage(90, 160, "image/png", new byte[] {1}));
    }

    @AfterEach
    void cleanUp() {
        await().atMost(Duration.ofSeconds(5)).until(() -> executor.getActiveCount() == 0);
        users.deleteAllById(userIds);
    }

    @Test
    void acceptsBeforeGenerationAndPollsWhileProviderIsBlocked() throws Exception {
        User owner = user();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var template = StyleTemplateFixtures.template();
        when(generator.generate(any(StyleTemplateReferenceImage.class))).thenAnswer(invocation -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return template;
        });
        var response = mockMvc.perform(multipart("/api/style-templates/generate").file(image())
                        .with(authenticated(owner)).with(csrf()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn().getResponse();
        UUID id = UUID.fromString(objectMapper.readTree(response.getContentAsString()).path("jobId").asText());
        verify(generator, never()).generate(any(StyleTemplateReferenceImage.class));
        try {
            worker.dispatch();
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            mockMvc.perform(get(response.getHeader("Location")).with(authenticated(owner)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RUNNING"));
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(service.find(owner.getId(), id).status()).isEqualTo(StyleTemplateGenerationStatus.COMPLETED));
        assertThat(service.find(owner.getId(), id).template()).isEqualTo(template);
        assertImageReleased(id);
        assertThat(jdbc.queryForObject("select count(*) from user_style_templates where user_id = ?",
                Integer.class, owner.getId())).isZero();
    }

    @Test
    void hidesOtherUsersJobsAndMissingJobs() throws Exception {
        User owner = user();
        User other = user();
        var job = service.submit(owner.getId(), image());
        mockMvc.perform(get("/api/style-templates/generations/" + job.jobId()).with(authenticated(other)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("style_template_generation_not_found"));
        mockMvc.perform(get("/api/style-templates/generations/" + UUID.randomUUID()).with(authenticated(owner)))
                .andExpect(status().isNotFound());
    }

    @Test
    void permitsOnlyOneActiveJobPerUserUnderConcurrentRequests() throws Exception {
        User owner = user();
        var start = new CountDownLatch(1);
        try (var requests = Executors.newFixedThreadPool(2)) {
            var results = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int index = 0; index < 2; index++) {
                results.add(requests.submit(() -> {
                    start.await();
                    try {
                        service.submit(owner.getId(), image());
                        return true;
                    } catch (StyleTemplateException exception) {
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                        return false;
                    }
                }));
            }
            start.countDown();
            assertThat(List.of(results.get(0).get(5, TimeUnit.SECONDS), results.get(1).get(5, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
    }

    @Test
    void competingWorkersClaimTheJobOnlyOnce() throws Exception {
        var job = service.submit(user().getId(), image());
        var start = new CountDownLatch(1);
        try (var claimers = Executors.newFixedThreadPool(2)) {
            var first = claimers.submit(() -> { start.await(); return jobs.claim(1, Instant.now()); });
            var second = claimers.submit(() -> { start.await(); return jobs.claim(1, Instant.now()); });
            start.countDown();
            var claimed = new ArrayList<>(first.get(5, TimeUnit.SECONDS));
            claimed.addAll(second.get(5, TimeUnit.SECONDS));
            assertThat(claimed).hasSize(1);
            assertThat(claimed.getFirst().jobId()).isEqualTo(job.jobId());
        }
    }

    @Test
    void persistsProviderFailureAndAllowsAnotherSubmission() {
        User owner = user();
        var job = service.submit(owner.getId(), image());
        when(generator.generate(any(StyleTemplateReferenceImage.class))).thenThrow(
                new StyleTemplateException(HttpStatus.BAD_GATEWAY, "style_template_generation_failed"));
        worker.dispatch();
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            var result = service.find(owner.getId(), job.jobId());
            assertThat(result.status()).isEqualTo(StyleTemplateGenerationStatus.FAILED);
            assertThat(result.errorCode()).isEqualTo("style_template_generation_failed");
        });
        assertImageReleased(job.jobId());
        verify(generator, times(1)).generate(any(StyleTemplateReferenceImage.class));
        assertThat(service.submit(owner.getId(), image()).status()).isEqualTo(StyleTemplateGenerationStatus.QUEUED);
    }

    @Test
    void expiresInterruptedWorkAndIgnoresLateCompletion() {
        User owner = user();
        var job = service.submit(owner.getId(), image());
        jobs.claim(1, Instant.now());
        jobs.expire(Instant.now().plus(Duration.ofMinutes(6)));
        jobs.complete(job.jobId(), StyleTemplateFixtures.template(), Instant.now());
        var result = service.find(owner.getId(), job.jobId());
        assertThat(result.status()).isEqualTo(StyleTemplateGenerationStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo("style_template_generation_timeout");
        assertThat(result.template()).isNull();
        assertImageReleased(job.jobId());
    }

    @Test
    void expiresUnprocessedQueueAndPurgesOldResults() {
        User owner = user();
        var job = service.submit(owner.getId(), image());
        jobs.expire(Instant.now().plus(Duration.ofMinutes(11)));
        assertThat(service.find(owner.getId(), job.jobId()).status()).isEqualTo(StyleTemplateGenerationStatus.FAILED);
        assertImageReleased(job.jobId());
        jobs.expire(Instant.now().plus(Duration.ofHours(25)));
        assertThatThrownBy(() -> service.find(owner.getId(), job.jobId()))
                .isInstanceOf(StyleTemplateException.class).hasMessage("style_template_generation_not_found");
    }

    @Test
    void anotherServiceInstanceCanReadAndProcessPersistedQueue() {
        User owner = user();
        var job = service.submit(owner.getId(), image());
        var anotherRepository = new StyleTemplateGenerationJobRepository(jdbc, objectMapper);
        assertThat(anotherRepository.find(owner.getId(), job.jobId(), Instant.now()).orElseThrow().status())
                .isEqualTo(StyleTemplateGenerationStatus.QUEUED);
        assertThat(anotherRepository.claim(1, Instant.now())).extracting(StyleTemplateGenerationJobRepository.Work::jobId)
                .containsExactly(job.jobId());
    }

    @Test
    void releasingRejectedExecutionMakesWorkAvailableAgain() {
        var job = service.submit(user().getId(), image());
        jobs.claim(1, Instant.now());
        jobs.release(job.jobId(), Instant.now());
        assertThat(jobs.claim(1, Instant.now())).extracting(StyleTemplateGenerationJobRepository.Work::jobId)
                .containsExactly(job.jobId());
    }

    @Test
    void withdrawalDeletesQueuedImageAndJob() {
        User owner = user();
        var job = service.submit(owner.getId(), image());
        users.deleteById(owner.getId());
        assertThat(jobs.find(owner.getId(), job.jobId(), Instant.now())).isEmpty();
    }

    private void assertImageReleased(UUID id) {
        assertThat(jdbc.queryForObject("select image_bytes is null from style_template_generation_jobs where id = ?",
                Boolean.class, id)).isTrue();
    }

    private User user() {
        User user = users.saveAndFlush(User.builder().email(UUID.randomUUID() + "@example.com")
                .nickname("test").role(UserRole.USER).build());
        userIds.add(user.getId());
        return user;
    }

    private RequestPostProcessor authenticated(User user) {
        return authentication(new UsernamePasswordAuthenticationToken(AuthenticatedUser.from(user), null, List.of()));
    }

    private MockMultipartFile image() {
        return new MockMultipartFile("image", "reference.png", "image/png", new byte[] {1});
    }
}
