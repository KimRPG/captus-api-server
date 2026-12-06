package com.captus.api.domain.channelmonitor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channel.service.ChannelProvisioner;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.config.ChannelMonitorConfig;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorResponse;
import com.captus.api.domain.channelmonitor.repository.ChannelMonitorRepository;
import com.captus.api.domain.channelmonitor.notification.WebexChannelMonitorNotifier.Registered;
import com.captus.api.domain.collection.config.ClipWorkerProperties;
import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.messaging.CollectionJobRequestPublisher;
import com.captus.api.domain.collection.messaging.ConfirmedQueuePublisher;
import com.captus.api.domain.collection.messaging.PipelineJobRequestFactory;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.collection.service.CollectionJobRegistrationService;
import com.captus.api.domain.collection.service.CollectionJobRequestDispatcher;
import com.captus.api.domain.collection.service.CollectionJobStateService;
import com.captus.api.domain.collection.service.CollectionTarget;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionType;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.service.UserLockService;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.testcontainers.containers.RabbitMQContainer;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

@DataJpaTest(properties = "app.channel-monitor.max-outstanding-jobs=1")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ChannelMonitorConfig.class, ChannelMonitorRepository.class, ChannelMonitorService.class,
    CollectionJobRegistrationService.class, CollectionJobRequesterRepository.class,
    CollectionJobStateService.class,
    UserLockService.class, UserQueryService.class, ChannelProvisioner.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@RecordApplicationEvents
class ChannelMonitorIntegrationTest {

    private static final Instant START = Instant.parse("2026-11-06T01:00:00Z");
    @Autowired private ChannelMonitorService monitors;
    @Autowired private OauthAccountRepository accounts;
    @Autowired private UserRepository users;
    @Autowired private CollectionJobRepository jobs;
    @Autowired private CollectionJobRequesterRepository requesters;
    @Autowired private CollectionJobRegistrationService registrations;
    @Autowired private CollectionJobStateService state;
    @Autowired private ApplicationEvents events;
    @Autowired private org.springframework.context.ApplicationEventPublisher applicationEvents;
    @MockitoSpyBean private ChannelMonitorRepository repository;
    @MockitoBean private Clock clock;
    @MockitoBean private CollectionMetrics metrics;
    @MockitoBean private ClipWorkerProperties workerProperties;
    private final List<Long> userIds = new ArrayList<>();
    private final Set<String> videoIds = new HashSet<>();

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(START);
    }

    @AfterEach
    void cleanUp() {
        users.deleteAllById(userIds);
        jobs.deleteAllById(jobs.findAll().stream().filter(j -> videoIds.contains(j.getTargetId())).map(CollectionJob::getId).toList());
    }

    @Test
    void registrationIsIdempotentAndOnlyNewVideosAreRecorded() {
        var monitor = monitor();
        when(clock.instant()).thenReturn(START.plusSeconds(10));
        assertThat(monitors.subscribe(monitor.userId(), OauthProvider.CHZZK).startedAt()).isEqualTo(START);
        var old = video(START.minusSeconds(1), true);
        var fresh = video(START.plusSeconds(1), true);
        var claimed = monitors.claim().orElseThrow();
        monitors.acceptPage(claimed, new ChannelVideoPage(List.of(old, fresh, fresh), false, fresh.publishedAt()));
        assertThat(monitors.list(monitor.userId())).hasSize(1);
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).hasSize(1);
        assertThat(monitors.pending()).hasSize(1);
        assertThat(events.stream(Registered.class)).hasSize(1);
    }

    @Test
    void resumeDoesNotNotifyAsNewRegistration() {
        var monitor = monitor();
        monitors.setEnabled(monitor.id(), monitor.userId(), false);
        monitors.subscribe(monitor.userId(), OauthProvider.CHZZK);
        monitors.setEnabled(monitor.id(), monitor.userId(), false);
        monitors.setEnabled(monitor.id(), monitor.userId(), true);
        assertThat(events.stream(Registered.class)).hasSize(1);
    }

    @Test
    void resumesPaginationAfterCrashAndFencesExpiredPoller() {
        var monitor = monitor();
        var first = monitors.claim().orElseThrow();
        assertThat(monitors.claim()).isEmpty();
        monitors.acceptPage(first, new ChannelVideoPage(List.of(video(START, true)), true, START));
        var crashed = monitors.claim().orElseThrow();
        assertThat(crashed.scanPage()).isEqualTo(1);
        when(clock.instant()).thenReturn(START.plusSeconds(121));
        var replacement = monitors.claim().orElseThrow();
        assertThat(replacement.scanPage()).isEqualTo(1);
        monitors.acceptPage(crashed, new ChannelVideoPage(List.of(video(START, true)), false, START));
        monitors.pollFailed(crashed);
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).hasSize(1);
        monitors.acceptPage(replacement, new ChannelVideoPage(List.of(video(START, true)), false, START));
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).hasSize(2);
        assertThat(monitors.list(monitor.userId()).getFirst().scanPage()).isZero();
    }

    @Test
    void failedPageDoesNotAdvanceCursor() {
        monitor();
        var first = monitors.claim().orElseThrow();
        monitors.acceptPage(first, new ChannelVideoPage(List.of(), true, START));
        var second = monitors.claim().orElseThrow();
        monitors.pollFailed(second);
        assertThat(monitors.claim()).isEmpty();
        when(clock.instant()).thenReturn(START.plusSeconds(61));
        assertThat(monitors.claim().orElseThrow().scanPage()).isEqualTo(1);
    }

    @Test
    void processingVideoBecomesReadyOnLaterScan() {
        var monitor = monitor();
        var processing = video(START, false);
        monitors.acceptPage(monitors.claim().orElseThrow(), new ChannelVideoPage(List.of(processing), false, START));
        assertThat(monitors.pending()).isEmpty();
        when(clock.instant()).thenReturn(START.plusSeconds(301));
        var ready = new ChannelVideoPage.Video(processing.id(), processing.title(), processing.url(), processing.publishedAt(), true);
        monitors.acceptPage(monitors.claim().orElseThrow(), new ChannelVideoPage(List.of(ready), false, START));
        assertThat(monitors.pending()).hasSize(1);
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).hasSize(1);
    }

    @Test
    void pauseDiscardsInflightPollAndPreventsNewRequests() {
        var monitor = monitor();
        var claimed = monitors.claim().orElseThrow();
        monitors.setEnabled(monitor.id(), monitor.userId(), false);
        monitors.acceptPage(claimed, new ChannelVideoPage(List.of(video(START, true)), false, START));
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).isEmpty();
        assertThat(monitors.claim()).isEmpty();
        monitors.setEnabled(monitor.id(), monitor.userId(), true);
        long videoId = discover(monitor);
        monitors.setEnabled(monitor.id(), monitor.userId(), false);
        assertThat(monitors.submit(videoId)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void resumeSkipsPausePeriodAndRestartsFromFirstPage(boolean viaSubscribe) {
        var monitor = monitor();
        var original = video(START, true);
        monitors.acceptPage(monitors.claim().orElseThrow(),
                new ChannelVideoPage(List.of(original), true, START));
        var staleClaim = monitors.claim().orElseThrow();
        assertThat(staleClaim.scanPage()).isEqualTo(1);
        when(clock.instant()).thenReturn(START.plusSeconds(10));
        monitors.setEnabled(monitor.id(), monitor.userId(), false);
        var missed = List.of(video(START.plusSeconds(20), true),
                video(START.plusSeconds(30), true), video(START.plusSeconds(40), true));
        Instant resumedAt = START.plusSeconds(60);
        when(clock.instant()).thenReturn(resumedAt);
        var resumed = viaSubscribe ? monitors.subscribe(monitor.userId(), OauthProvider.CHZZK)
                : monitors.setEnabled(monitor.id(), monitor.userId(), true);
        assertThat(resumed.id()).isEqualTo(monitor.id());
        assertThat(resumed.startedAt()).isEqualTo(resumedAt);
        assertThat(resumed.scanPage()).isZero();
        monitors.acceptPage(staleClaim, new ChannelVideoPage(missed, false, missed.getLast().publishedAt()));
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20))
                .extracting(video -> video.platformVideoId()).containsExactly(original.id());

        when(clock.instant()).thenReturn(resumedAt.plusSeconds(10));
        var repeated = viaSubscribe ? monitors.subscribe(monitor.userId(), OauthProvider.CHZZK)
                : monitors.setEnabled(monitor.id(), monitor.userId(), true);
        assertThat(repeated.startedAt()).isEqualTo(resumedAt);
        var fresh = video(resumedAt.plusSeconds(1), true);
        var page = new ArrayList<>(missed);
        page.add(fresh);
        monitors.acceptPage(monitors.claim().orElseThrow(), new ChannelVideoPage(page, false, fresh.publishedAt()));
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20))
                .extracting(video -> video.platformVideoId()).containsExactly(fresh.id(), original.id());
        var freshId = monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst().id();
        assertThat(monitors.submit(freshId)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void resumeRefreshesPreviouslyDiscoveredVideos(boolean viaSubscribe) {
        var monitor = monitor();
        var processing = video(START, false);
        var adultProcessing = video(START.plusSeconds(1), false);
        monitors.acceptPage(monitors.claim().orElseThrow(),
                new ChannelVideoPage(List.of(processing, adultProcessing), false, adultProcessing.publishedAt()));
        var before = monitors.videos(monitor.id(), monitor.userId(), null, 20);
        assertThat(before).extracting(video -> video.status()).containsOnly("WAITING_VIDEO");
        long videoId = before.getLast().id();
        monitors.setEnabled(monitor.id(), monitor.userId(), false);
        when(clock.instant()).thenReturn(START.plusSeconds(60));
        if (viaSubscribe) monitors.subscribe(monitor.userId(), OauthProvider.CHZZK);
        else monitors.setEnabled(monitor.id(), monitor.userId(), true);

        var ready = new ChannelVideoPage.Video(processing.id(), "Ready title", processing.url(), START, true);
        var adult = withAdult(new ChannelVideoPage.Video(adultProcessing.id(), "Adult title",
                adultProcessing.url(), adultProcessing.publishedAt(), true), true);
        var missed = video(START.plusSeconds(30), true);
        monitors.acceptPage(monitors.claim().orElseThrow(),
                new ChannelVideoPage(List.of(missed, adult, ready), false, missed.publishedAt()));
        var refreshed = monitors.videos(monitor.id(), monitor.userId(), null, 20);
        assertThat(refreshed).extracting(video -> video.id()).containsExactlyElementsOf(
                before.stream().map(video -> video.id()).toList());
        assertThat(refreshed).extracting(video -> video.title()).containsExactly("Adult title", "Ready title");
        assertThat(refreshed).extracting(video -> video.status()).containsExactly("SKIPPED_ADULT", "PENDING");
        assertThat(monitors.pending()).containsExactly(videoId);
        var result = monitors.submit(videoId).orElseThrow();

        when(clock.instant()).thenReturn(START.plusSeconds(361));
        monitors.acceptPage(monitors.claim().orElseThrow(),
                new ChannelVideoPage(List.of(processing), false, START));
        var submitted = monitors.videos(monitor.id(), monitor.userId(), null, 20).getLast();
        assertThat(submitted.collectionJobId()).isEqualTo(result.job().getId());
        assertThat(submitted.title()).isEqualTo("Ready title");
        assertThat(repository.video(videoId, false).orElseThrow().ready()).isTrue();
    }

    @Test
    void resumeContinuesPastCutoffToRefreshWaitingVideoOnOlderPage() {
        var monitor = monitor();
        var processing = video(START, false);
        monitors.acceptPage(monitors.claim().orElseThrow(), new ChannelVideoPage(List.of(processing), false, START));
        long videoId = monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst().id();
        monitors.setEnabled(monitor.id(), monitor.userId(), false);
        when(clock.instant()).thenReturn(START.plusSeconds(60));
        monitors.setEnabled(monitor.id(), monitor.userId(), true);

        var missed = video(START.plusSeconds(30), true);
        monitors.acceptPage(monitors.claim().orElseThrow(),
                new ChannelVideoPage(List.of(missed), true, missed.publishedAt()));
        var olderPage = monitors.claim().orElseThrow();
        assertThat(olderPage.scanPage()).isEqualTo(1);
        var ready = new ChannelVideoPage.Video(processing.id(), processing.title(), processing.url(), START, true);
        monitors.acceptPage(olderPage, new ChannelVideoPage(List.of(ready), true, START));
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).hasSize(1);
        assertThat(monitors.pending()).containsExactly(videoId);
        assertThat(monitors.submit(videoId)).isPresent();

        var lastPage = monitors.claim().orElseThrow();
        var older = video(START.minusSeconds(30), true);
        monitors.acceptPage(lastPage, new ChannelVideoPage(List.of(older), true, older.publishedAt()));
        assertThat(monitors.claim()).isEmpty();
        assertThat(monitors.list(monitor.userId()).getFirst().scanPage()).isZero();
    }

    @Test
    void removingLoginAccountStopsQueuedRequestsAndPreventsResume() {
        var monitor = monitor();
        long videoId = discover(monitor);
        accounts.deleteAll(accounts.findByUserIdAndProvider(monitor.userId(), OauthProvider.CHZZK));
        assertThat(monitors.pending()).isEmpty();
        when(clock.instant()).thenReturn(START.plusSeconds(301));
        assertThat(monitors.claim()).isEmpty();
        assertThat(monitors.submit(videoId)).isEmpty();
        assertThat(monitors.list(monitor.userId()).getFirst().enabled()).isFalse();
        assertThatThrownBy(() -> monitors.setEnabled(monitor.id(), monitor.userId(), true)).hasMessageContaining("channel_login_account_required");
    }

    @Test
    void anotherUsersLoginAccountCannotAuthorizeExistingMonitor() {
        var monitor = monitor();
        long videoId = discover(monitor);
        accounts.deleteAll(accounts.findByUserIdAndProvider(monitor.userId(), OauthProvider.CHZZK));
        var other = users.saveAndFlush(User.builder().email(UUID.randomUUID() + "@example.com")
                .nickname("Other").role(UserRole.USER).build());
        userIds.add(other.getId());
        accounts.saveAndFlush(OauthAccount.builder().user(other).provider(OauthProvider.CHZZK)
                .providerId(monitor.platformChannelId()).build());
        when(clock.instant()).thenReturn(START.plusSeconds(301));
        assertThat(monitors.claim()).isEmpty();
        assertThat(monitors.pending()).isEmpty();
        assertThat(monitors.submit(videoId)).isEmpty();
        assertThat(monitors.list(monitor.userId()).getFirst().enabled()).isFalse();
        assertThatThrownBy(() -> monitors.setEnabled(monitor.id(), monitor.userId(), true)).hasMessageContaining("channel_login_account_required");
    }

    @Test
    void automaticWorkDoesNotConsumeManualAllowance() {
        var monitor = monitor();
        manual(monitor.userId());
        manual(monitor.userId());
        var result = monitors.submit(discover(monitor)).orElseThrow();
        assertThat(result.job().isAutomaticallyRequested()).isTrue();
        assertThat(requesters.exists(result.job().getId(), monitor.userId())).isTrue();
        assertThat(requesters.countActiveJobsByUserId(monitor.userId())).isEqualTo(2);
        assertThat(monitors.submit(repository.videos(monitor.id(), null, 5, 20).getFirst().id())).isEmpty();
    }

    @Test
    void globalLimitDefersNewJobsWithoutCountingAsFailureAndRecoversAfterCompletion() {
        var first = monitor();
        long firstVideo = discover(first);
        var second = monitor();
        long secondVideo = discover(second);
        var active = monitors.submit(firstVideo).orElseThrow().job();
        assertThat(monitors.submit(secondVideo)).isEmpty();
        assertThat(repository.video(secondVideo, false).orElseThrow().attempts()).isZero();
        active.succeed(START);
        jobs.saveAndFlush(active);
        when(clock.instant()).thenReturn(START.plusSeconds(61));
        assertThat(monitors.submit(secondVideo)).isPresent();
    }

    @Test
    void reusesExistingSuccessfulJobEvenWhenAutomaticBudgetIsFull() {
        var first = monitor();
        monitors.submit(discover(first)).orElseThrow();
        var second = monitor();
        CollectionJob completed = manual(second.userId());
        completed.succeed(START);
        jobs.saveAndFlush(completed);
        var detected = new ChannelVideoPage.Video(completed.getTargetId(), "Existing", completed.getTargetUrl(), START, true);
        monitors.acceptPage(monitors.claim().orElseThrow(), new ChannelVideoPage(List.of(detected), false, START));
        long id = monitors.videos(second.id(), second.userId(), null, 20).getFirst().id();
        var reused = monitors.submit(id).orElseThrow();
        assertThat(reused.reused()).isTrue();
        assertThat(reused.job().getId()).isEqualTo(completed.getId());
        assertThat(requesters.isManuallyRequested(completed.getId(), second.userId())).isTrue();
    }

    @Test
    void linkFailureRollsBackJobAndRequesterAndCanBeRetried() {
        var monitor = monitor();
        long id = discover(monitor);
        String platformId = repository.video(id, false).orElseThrow().platformVideoId();
        doThrow(new IllegalStateException("Simulated DB failure")).doCallRealMethod()
                .when(repository).attach(eq(id), any(UUID.class));
        assertThatThrownBy(() -> monitors.submit(id)).hasMessageContaining("Simulated DB failure");
        assertThat(jobs.findByDeduplicationKey("CLIP:VOD:CHZZK:" + platformId)).isEmpty();
        assertThat(repository.video(id, false).orElseThrow().jobId()).isNull();
        monitors.failed(id);
        when(clock.instant()).thenReturn(START.plusSeconds(61));
        assertThat(monitors.submit(id)).isPresent();
    }

    @Test
    void removedHistoryIsNotReattachedAndDoesNotShowOnChannelList() {
        var monitor = monitor();
        long id = discover(monitor);
        var job = monitors.submit(id).orElseThrow().job();
        job.succeed(START);
        jobs.saveAndFlush(job);
        requesters.delete(job.getId(), monitor.userId());
        assertThat(monitors.submit(id)).isEmpty();
        when(clock.instant()).thenReturn(START.plusSeconds(301));
        var repeated = new ChannelVideoPage.Video(job.getTargetId(), "Same", job.getTargetUrl(), START, true);
        monitors.acceptPage(monitors.claim().orElseThrow(), new ChannelVideoPage(List.of(repeated), false, START));
        assertThat(monitors.pending()).isEmpty();
        assertThat(requesters.exists(job.getId(), monitor.userId())).isFalse();
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).isEmpty();
    }

    @Test
    void concurrentInstancesCannotExceedGlobalBudget() throws Exception {
        long first = discover(monitor());
        long second = discover(monitor());
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> { start.await(); return monitors.submit(first).isPresent(); });
            var b = executor.submit(() -> { start.await(); return monitors.submit(second).isPresent(); });
            start.countDown();
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(repository.outstandingJobs()).isOne();
    }

    @Test
    void requestFailuresAreBounded() {
        long id = discover(monitor());
        for (int attempt = 0; attempt < 5; attempt++) monitors.failed(id);
        when(clock.instant()).thenReturn(START.plusSeconds(61));
        assertThat(monitors.pending()).isEmpty();
        assertThat(monitors.submit(id)).isEmpty();
    }

    @Test
    void workerDiscoversAndDispatchesOnlyAfterJobAndHistoryHaveCommitted() {
        var monitor = monitor();
        var client = mock(ChannelVideoClient.class);
        var dispatcher = mock(CollectionJobRequestDispatcher.class);
        when(client.fetch(monitor.platform(), monitor.platformChannelId(), 0))
                .thenReturn(new ChannelVideoPage(List.of(video(START, true)), false, START));
        doAnswer(invocation -> {
            CollectionJob job = invocation.getArgument(0);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(jobs.findById(job.getId())).isPresent();
            assertThat(requesters.exists(job.getId(), monitor.userId())).isTrue();
            assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst().collectionJobId())
                    .isEqualTo(job.getId());
            return null;
        }).when(dispatcher).dispatch(any(CollectionJob.class));
        var worker = new ChannelMonitorWorker(monitors, client, dispatcher);

        worker.runOnce();
        worker.runOnce();

        verify(dispatcher, times(1)).dispatch(any(CollectionJob.class));
        assertThat(requesters.countActiveJobsByUserId(monitor.userId())).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @NullSource
    void workerDoesNotDispatchAdultVideos(Boolean adult) {
        var monitor = monitor();
        var client = mock(ChannelVideoClient.class);
        var dispatcher = mock(CollectionJobRequestDispatcher.class);
        var video = withAdult(video(START, true), adult);
        when(client.fetch(monitor.platform(), monitor.platformChannelId(), 0))
                .thenReturn(new ChannelVideoPage(List.of(video), false, START));
        new ChannelMonitorWorker(monitors, client, dispatcher).runOnce();
        var discovered = monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst();
        assertThat(discovered.adult()).isEqualTo(adult);
        if (Boolean.TRUE.equals(adult)) {
            assertThat(discovered.status()).isEqualTo("SKIPPED_ADULT");
            assertThat(discovered.collectionJobId()).isNull();
            assertThat(monitors.pending()).isEmpty();
            assertThat(monitors.submit(discovered.id())).isEmpty();
            assertThat(jobs.findAll()).noneMatch(job -> job.getTargetId().equals(video.id()));
            verifyNoInteractions(dispatcher, metrics);
        } else {
            assertThat(discovered.collectionJobId()).isNotNull();
            verify(dispatcher).dispatch(any(CollectionJob.class));
        }
    }

    @Test
    void adultUpdateBlocksAlreadySelectedPendingVideoAndMissingGradeDoesNotClearBlock() {
        var monitor = monitor();
        var video = withAdult(video(START, true), false);
        repository.saveVideo(monitor.id(), video, START, true);
        Long selected = monitors.pending().getFirst();
        repository.saveVideo(monitor.id(), withAdult(video, true), START.plusSeconds(1), true);
        repository.saveVideo(monitor.id(), withAdult(video, null), START.plusSeconds(2), true);
        assertThat(monitors.pending()).isEmpty();
        assertThat(monitors.submit(selected)).isEmpty();
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst().status()).isEqualTo("SKIPPED_ADULT");
        verifyNoInteractions(metrics);
        repository.saveVideo(monitor.id(), withAdult(video, false), START.plusSeconds(3), true);
        assertThat(monitors.submit(selected)).isPresent();
    }

    @Test
    void adultVideoDoesNotReuseExistingCompletedJob() {
        var monitor = monitor();
        var video = withAdult(video(START, true), true);
        var job = registrations.register(new CollectionTarget(CollectionType.VOD, StreamingPlatform.CHZZK,
                video.id(), video.url()), CollectionJobKind.CLIP, monitor.userId()).job();
        job.succeed(START);
        jobs.saveAndFlush(job);
        repository.saveVideo(monitor.id(), video, START, true);
        var discovered = monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst();
        assertThat(monitors.submit(discovered.id())).isEmpty();
        assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst().collectionJobId()).isNull();
    }

    @Test
    void workerRecordsLookupFailureAndWaitsBeforeRetrying() {
        var monitor = monitor();
        var client = mock(ChannelVideoClient.class);
        var dispatcher = mock(CollectionJobRequestDispatcher.class);
        when(client.fetch(monitor.platform(), monitor.platformChannelId(), 0))
                .thenThrow(new IllegalStateException("Platform unavailable"));
        var worker = new ChannelMonitorWorker(monitors, client, dispatcher);

        worker.runOnce();
        worker.runOnce();

        var failed = monitors.list(monitor.userId()).getFirst();
        assertThat(failed.lastError()).isEqualTo("video_list_unavailable");
        assertThat(failed.scanPage()).isZero();
        verify(client, times(1)).fetch(monitor.platform(), monitor.platformChannelId(), 0);
        verifyNoInteractions(dispatcher);
    }

    @Test
    void discoveredVideoIsPublishedToRabbitMqAndRecordedAsPublished() {
        String queue = "channel-monitor-clip-request";
        try (var broker = new RabbitMQContainer("rabbitmq:4.1-management-alpine");
                var publicationExecutor = Executors.newSingleThreadExecutor()) {
            broker.start();
            var connectionFactory = new CachingConnectionFactory(broker.getHost(), broker.getAmqpPort());
            connectionFactory.setUsername(broker.getAdminUsername());
            connectionFactory.setPassword(broker.getAdminPassword());
            connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
            connectionFactory.setPublisherReturns(true);
            try {
                new RabbitAdmin(connectionFactory).declareQueue(QueueBuilder.durable(queue).build());
                var template = new RabbitTemplate(connectionFactory);
                template.setMandatory(true);
                var messaging = new CollectionMessagingProperties(
                        new CollectionMessagingProperties.Queues("chat-request", "chat-event", queue, "clip-event", "collection.chat.analysis", "dlq"),
                        Duration.ofSeconds(30), Duration.ofMinutes(1), Duration.ofMinutes(5), 5);
                var mapper = new ObjectMapper();
                var publisher = new CollectionJobRequestPublisher(new ConfirmedQueuePublisher(template), messaging, new PipelineJobRequestFactory(), mapper);
                var dispatcher = new CollectionJobRequestDispatcher(publisher, state, messaging, metrics, applicationEvents, publicationExecutor);
                var monitor = monitor();
                var video = video(START, true);
                var client = mock(ChannelVideoClient.class);
                when(client.fetch(monitor.platform(), monitor.platformChannelId(), 0))
                        .thenReturn(new ChannelVideoPage(List.of(video), false, START));
                var worker = new ChannelMonitorWorker(monitors, client, dispatcher);

                worker.runOnce();
                var message = template.receive(queue, 10_000);
                assertThat(message).isNotNull();
                var jobId = monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst().collectionJobId();
                var payload = mapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
                assertThat(message.getMessageProperties().getCorrelationId()).isEqualTo(jobId.toString());
                assertThat(payload.path("job_id").asString()).isEqualTo(jobId.toString());
                assertThat(payload.path("event_type").asString()).isEqualTo("clip.job.request");
                assertThat(payload.path("video_url").asString()).isEqualTo(video.url());
                assertThat(requesters.exists(jobId, monitor.userId())).isTrue();
                assertThat(requesters.findUserIds(jobId)).containsExactly(monitor.userId());
                assertThat(requesters.countActiveJobsByUserId(monitor.userId())).isZero();
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                        assertThat(jobs.findById(jobId).orElseThrow().getRequestPublishedAt()).isEqualTo(START));

                when(clock.instant()).thenReturn(START.plusSeconds(301));
                worker.runOnce();
                assertThat(monitors.videos(monitor.id(), monitor.userId(), null, 20)).hasSize(1);
                assertThat(template.receive(queue, 500)).isNull();
            } finally {
                connectionFactory.destroy();
            }
        }
    }

    private ChannelMonitorResponse monitor() {
        String identifier = UUID.randomUUID().toString();
        var user = users.saveAndFlush(User.builder().email(identifier + "@example.com")
                .nickname("Owner").role(UserRole.USER).build());
        userIds.add(user.getId());
        accounts.saveAndFlush(OauthAccount.builder().user(user).provider(OauthProvider.CHZZK)
                .providerId(identifier).build());
        return monitors.subscribe(user.getId(), OauthProvider.CHZZK);
    }

    private long discover(ChannelMonitorResponse monitor) {
        var claimed = monitors.claim().orElseThrow();
        assertThat(claimed.id()).isEqualTo(monitor.id());
        monitors.acceptPage(claimed, new ChannelVideoPage(List.of(video(START, true)), false, START));
        return monitors.videos(monitor.id(), monitor.userId(), null, 20).getFirst().id();
    }

    private ChannelVideoPage.Video video(Instant publishedAt, boolean ready) {
        String id = Long.toUnsignedString(UUID.randomUUID().getMostSignificantBits());
        videoIds.add(id);
        return new ChannelVideoPage.Video(id, "Video", "https://chzzk.naver.com/video/" + id, publishedAt, ready);
    }

    private ChannelVideoPage.Video withAdult(ChannelVideoPage.Video video, Boolean adult) {
        return new ChannelVideoPage.Video(video.id(), video.title(), video.url(), video.publishedAt(),
                video.ready(), video.thumbnailUrl(), video.durationSeconds(), video.viewCount(), video.channelName(), adult);
    }

    private CollectionJob manual(Long userId) {
        var video = video(START, true);
        return registrations.register(new CollectionTarget(CollectionType.VOD, StreamingPlatform.CHZZK,
                video.id(), video.url()), CollectionJobKind.CLIP, userId).job();
    }
}
