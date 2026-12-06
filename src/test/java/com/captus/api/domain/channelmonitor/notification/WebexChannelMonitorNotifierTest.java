package com.captus.api.domain.channelmonitor.notification;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorResponse;
import com.captus.api.domain.channelmonitor.notification.WebexChannelMonitorNotifier.Registered;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListenerFactory;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

class WebexChannelMonitorNotifierTest {

    private static final String WEBHOOK_URL = "https://example.com/webhook";
    private final UserQueryService users = mock(UserQueryService.class);
    private MockRestServiceServer server;
    private RestClient restClient;
    private AnnotationConfigApplicationContext context;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        when(users.findNickname(7L)).thenReturn(Optional.of("홍길동"));
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        context = new AnnotationConfigApplicationContext();
        context.registerBean(TransactionalEventListenerFactory.class);
        context.registerBean(WebexChannelMonitorNotifier.class,
                () -> notifier(WEBHOOK_URL, new SyncTaskExecutor()));
        context.refresh();
        transactions = new TransactionTemplate(new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() { return new Object(); }
            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {}
            @Override
            protected void doCommit(DefaultTransactionStatus status) {}
            @Override
            protected void doRollback(DefaultTransactionStatus status) {}
        });
    }

    @AfterEach
    void close() {
        server.verify();
        context.close();
    }

    @ParameterizedTest
    @EnumSource(value = StreamingPlatform.class, names = {"CHZZK", "SOOP"})
    void registrationSendsExistingStyleOnlyAfterCommit(StreamingPlatform platform) {
        transactions.executeWithoutResult(status -> {
            context.publishEvent(registered(platform));
            server.verify();
            server.expect(requestTo(WEBHOOK_URL)).andExpect(method(HttpMethod.POST))
                    .andExpect(jsonPath("$.text", containsString("🟢 [자동 분석 루틴 등록]")))
                    .andExpect(jsonPath("$.text", containsString("요청자: 홍길동 (7)")))
                    .andExpect(jsonPath("$.text", containsString("작업: CLIP")))
                    .andExpect(jsonPath("$.text", containsString("플랫폼: " + platform)))
                    .andExpect(jsonPath("$.text", containsString("채널: 캡터스 (owner)")))
                    .andExpect(jsonPath("$.text", containsString(platform == StreamingPlatform.CHZZK
                            ? "https://chzzk.naver.com/owner/videos" : "https://www.sooplive.com/station/owner/vod")))
                    .andExpect(jsonPath("$.text", containsString("루틴 ID: 3")))
                    .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        });
    }

    @Test
    void rollbackSendsNeitherNotification() {
        transactions.executeWithoutResult(status -> {
            context.publishEvent(registered(StreamingPlatform.SOOP));
            status.setRollbackOnly();
        });
        verifyNoInteractions(users);
    }

    @Test
    void disabledWebhookDoesNotScheduleOrQuery() {
        var executor = mock(TaskExecutor.class);
        var notifier = notifier("", executor);
        notifier.registered(registered(StreamingPlatform.SOOP));
        verifyNoInteractions(executor, users);
    }

    @Test
    void webhookFailureDoesNotFailCommittedOperation() {
        server.expect(requestTo(WEBHOOK_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatCode(() -> transactions.executeWithoutResult(status -> context.publishEvent(registered(StreamingPlatform.SOOP))))
                .doesNotThrowAnyException();
    }

    @Test
    void lookupFailureDoesNotFailCommittedOperation() {
        when(users.findNickname(7L)).thenThrow(new DataAccessResourceFailureException("unavailable"));
        assertThatCode(() -> transactions.executeWithoutResult(status -> context.publishEvent(registered(StreamingPlatform.SOOP))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectedNotificationDoesNotFailOperation() {
        var notifier = notifier(WEBHOOK_URL, task -> { throw new TaskRejectedException("full"); });
        assertThatCode(() -> notifier.registered(registered(StreamingPlatform.SOOP))).doesNotThrowAnyException();
    }

    private Registered registered(StreamingPlatform platform) {
        return new Registered(new ChannelMonitorResponse(3L, 4L, 7L, platform, "owner", "캡터스", true, true,
                Instant.EPOCH, null, Instant.EPOCH, 0, null, null, null));
    }

    private WebexChannelMonitorNotifier notifier(String url, TaskExecutor executor) {
        return new WebexChannelMonitorNotifier(new WebexNotificationProperties(url, Duration.ofMinutes(10)),
                restClient, executor, users);
    }
}
