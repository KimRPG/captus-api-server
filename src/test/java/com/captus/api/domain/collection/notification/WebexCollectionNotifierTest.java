package com.captus.api.domain.collection.notification;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class WebexCollectionNotifierTest {

    private static final String WEBHOOK_URL = "https://example.com/webhook";

    private MockRestServiceServer server;
    private WebexCollectionNotifier notifier;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        notifier =
                new WebexCollectionNotifier(
                        new WebexNotificationProperties(
                                WEBHOOK_URL, Duration.ofMinutes(10)),
                        builder.build(),
                        new SyncTaskExecutor(), mock(CollectionJobRequesterRepository.class), mock(UserQueryService.class));
    }

    @Test
    void sendsBroadcastOwnerAndTitleOnCompletion() {
        expectMessage("✅🟢 [수집 완료]", "방송인: 캡투스 (channel-id)");

        notifier.notifyCompleted(
                context(),
                new CollectionBroadcastDetails(
                        "캡투스", "channel-id", "방송 제목", "게임"));

        server.verify();
    }

    @Test
    void sendsRedFailurePrefixAndErrorAfterTimeout() {
        expectMessage("🔴🚨 [수집 실패]", "오류 내용: collector failed");
        CollectionJob failedJob =
                CollectionJob.builder()
                        .id(context().jobId())
                        .status(CollectionJobStatus.FAILED)
                        .errorCode("pipeline_error")
                        .errorMessage("collector failed")
                        .build();

        notifier.notifyTimedOut(
                context(), failedJob, Duration.ofMinutes(10));

        server.verify();
    }

    @Test
    void distinguishesStillRunningJobAsDelayedAfterTimeout() {
        expectMessage("🔴⏰ [수집 지연]", "현재 상태: QUEUED");
        CollectionJob queuedJob =
                CollectionJob.builder()
                        .id(context().jobId())
                        .status(CollectionJobStatus.QUEUED)
                        .build();

        notifier.notifyTimedOut(
                context(), queuedJob, Duration.ofMinutes(10));

        server.verify();
    }

    private void expectMessage(String firstContent, String secondContent) {
        server.expect(once(), requestTo(WEBHOOK_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.text", containsString(firstContent)))
                .andExpect(jsonPath("$.text", containsString(secondContent)))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
    }

    private CollectionNotificationContext context() {
        return new CollectionNotificationContext(
                7L,
                "홍길동",
                UUID.fromString("5a495d4e-7617-4cce-9bb2-2313b125951d"),
                CollectionJobKind.CLIP,
                StreamingPlatform.CHZZK,
                "14344493",
                "https://chzzk.naver.com/video/14344493",
                false);
    }
}
