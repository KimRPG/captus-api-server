package com.captus.api.domain.social.notification;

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

import com.captus.api.domain.social.notification.WebexYoutubeNotifier.AccountConnected;
import com.captus.api.domain.social.notification.WebexYoutubeNotifier.VideoUploaded;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.event.TransactionalEventListenerFactory;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.web.client.RestClient;

class WebexYoutubeNotifierTest {
    private static final String WEBHOOK_URL = "https://example.com/webhook";
    private final AccountConnected connected = new AccountConnected(7L, 3L, "캡터스", "channel-id");
    private final VideoUploaded uploaded = new VideoUploaded(7L, 9L, 3L, "하이라이트", "https://youtu.be/video-id");
    private MockRestServiceServer server;
    private RestClient restClient;
    private AnnotationConfigApplicationContext context;
    private TransactionTemplate transactions;
    private final UserQueryService userQueryService = mock(UserQueryService.class);

    @BeforeEach
    void setUp() {
        when(userQueryService.findNickname(7L)).thenReturn(Optional.of("홍길동"));
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        context = new AnnotationConfigApplicationContext();
        context.registerBean(TransactionalEventListenerFactory.class);
        context.registerBean(WebexYoutubeNotifier.class,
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
        context.close();
    }

    @Test
    void sendsConnectionOnlyAfterCommit() {
        transactions.executeWithoutResult(status -> {
            context.publishEvent(connected);
            server.verify();
            server.expect(requestTo(WEBHOOK_URL))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(jsonPath("$.text", containsString("유튜브 계정 연결 완료")))
                    .andExpect(jsonPath("$.text", containsString("사용자: 홍길동 (ID: 7)")))
                    .andExpect(jsonPath("$.text", containsString("캡터스 (channel-id)")))
                    .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        });
        server.verify();
    }

    @Test
    void sendsVideoDetailsAfterCommit() {
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(jsonPath("$.text", containsString("유튜브 영상 업로드 완료")))
                .andExpect(jsonPath("$.text", containsString("사용자: 홍길동 (ID: 7)")))
                .andExpect(jsonPath("$.text", containsString("업로드 ID: 9")))
                .andExpect(jsonPath("$.text", containsString("연결 ID: 3")))
                .andExpect(jsonPath("$.text", containsString("하이라이트")))
                .andExpect(jsonPath("$.text", containsString("https://youtu.be/video-id")))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        transactions.executeWithoutResult(status -> context.publishEvent(uploaded));
        server.verify();
    }

    @Test
    void skipsBothNotificationsOnRollback() {
        transactions.executeWithoutResult(status -> {
            context.publishEvent(connected);
            context.publishEvent(uploaded);
            status.setRollbackOnly();
        });
        server.verify();
    }

    @Test
    void skipsNotificationsWithoutWebhookConfiguration() {
        TaskExecutor executor = mock(TaskExecutor.class);
        WebexYoutubeNotifier notifier = notifier("", executor);
        notifier.connected(connected);
        notifier.uploaded(uploaded);
        verifyNoInteractions(executor, userQueryService);
        server.verify();
    }

    @Test
    void webhookFailureDoesNotFailSuccessfulTransaction() {
        server.expect(requestTo(WEBHOOK_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatCode(() -> transactions.executeWithoutResult(status -> context.publishEvent(uploaded)))
                .doesNotThrowAnyException();
        server.verify();
    }

    @Test
    void executorRejectionDoesNotEscape() {
        WebexYoutubeNotifier notifier = notifier(WEBHOOK_URL, task -> {
            throw new TaskRejectedException("full");
        });
        assertThatCode(() -> notifier.connected(connected)).doesNotThrowAnyException();
        server.verify();
    }

    @Test
    void retainsUserIdWhenUserWasDeletedBeforeNotification() {
        when(userQueryService.findNickname(7L)).thenReturn(Optional.empty());
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(jsonPath("$.text", containsString("사용자: 알 수 없는 사용자 (ID: 7)")))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        transactions.executeWithoutResult(status -> context.publishEvent(uploaded));
        server.verify();
    }

    @Test
    void nicknameLookupFailureDoesNotFailSuccessfulTransaction() {
        when(userQueryService.findNickname(7L)).thenThrow(new DataAccessResourceFailureException("unavailable"));
        assertThatCode(() -> transactions.executeWithoutResult(status -> context.publishEvent(connected)))
                .doesNotThrowAnyException();
        server.verify();
    }

    private WebexYoutubeNotifier notifier(String url, TaskExecutor executor) {
        return new WebexYoutubeNotifier(
                new WebexNotificationProperties(url, Duration.ofMinutes(10)), restClient, executor, userQueryService);
    }
}
