package com.captus.api.domain.collection.notification;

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
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class CollectionPublicationNotificationTest {

    private static final String WEBHOOK_URL = "https://example.com/webhook";
    private final UserQueryService users = mock(UserQueryService.class);
    private final CollectionJobRequesterRepository repository = mock(CollectionJobRequesterRepository.class);
    private final UUID jobId = UUID.randomUUID();
    private MockRestServiceServer server;
    private RestClient restClient;
    private AnnotationConfigApplicationContext context;

    @BeforeEach
    void setUp() {
        when(users.findNickname(7L)).thenReturn(Optional.of("홍길동"));
        when(repository.findUserIds(jobId)).thenReturn(List.of(7L));
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        context = new AnnotationConfigApplicationContext();
        context.registerBean(WebexCollectionNotifier.class,
                () -> notifier(WEBHOOK_URL, new SyncTaskExecutor()));
        context.refresh();
    }

    @AfterEach
    void close() {
        server.verify();
        context.close();
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void publicationSendsJobDetailsOnPublishSuccess(boolean automatic, boolean republished) {
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(jsonPath("$.text", containsString("🟡 [수집 요청]")))
                .andExpect(jsonPath("$.text", containsString("요청자: 홍길동 (7)")))
                .andExpect(jsonPath("$.text", containsString("작업: CLIP")))
                .andExpect(jsonPath("$.text", containsString("플랫폼: CHZZK")))
                .andExpect(jsonPath("$.text", containsString("방송 ID: 123")))
                .andExpect(jsonPath("$.text", containsString("URL: https://chzzk.naver.com/video/123")))
                .andExpect(jsonPath("$.text", containsString("Job ID: " + jobId)))
                .andExpect(jsonPath("$.text", containsString("처리: " + (automatic ? "자동 분석" : "수동 분석") + " · "
                        + (republished ? "RabbitMQ 재발행 완료" : "RabbitMQ 발행 완료"))))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        context.publishEvent(published(automatic, republished));
    }

    @Test
    void sharedJobSendsOneMessageWithAllRequesters() {
        when(repository.findUserIds(jobId)).thenReturn(List.of(7L, 8L));
        when(users.findNickname(8L)).thenReturn(Optional.of("김캡터스"));
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(jsonPath("$.text", containsString("요청자: 홍길동 (7), 김캡터스 (8)")))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        context.publishEvent(published(false, false));
    }

    @Test
    void disabledWebhookDoesNotScheduleOrQuery() {
        var executor = mock(TaskExecutor.class);
        var notifier = notifier("", executor);
        notifier.published(published(false, false));
        verifyNoInteractions(executor, users, repository);
    }

    @Test
    void missingRecipientStillReportsSuccessfulPublication() {
        when(repository.findUserIds(jobId)).thenReturn(List.of());
        server.expect(requestTo(WEBHOOK_URL))
                .andExpect(jsonPath("$.text", containsString("요청자: 확인 불가")))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        context.publishEvent(published(false, false));
        verifyNoInteractions(users);
    }

    @Test
    void webhookFailureDoesNotFailCommittedOperation() {
        server.expect(requestTo(WEBHOOK_URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertThatCode(() -> context.publishEvent(published(false, false)))
                .doesNotThrowAnyException();
    }

    @Test
    void lookupFailureDoesNotFailCommittedOperation() {
        when(repository.findUserIds(jobId)).thenThrow(new DataAccessResourceFailureException("unavailable"));
        assertThatCode(() -> context.publishEvent(published(false, false)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectedNotificationDoesNotFailOperation() {
        var notifier = notifier(WEBHOOK_URL, task -> { throw new TaskRejectedException("full"); });
        assertThatCode(() -> notifier.published(published(false, false))).doesNotThrowAnyException();
    }

    private CollectionRequestPublished published(boolean automatic, boolean republished) {
        return new CollectionRequestPublished(jobId, CollectionJobKind.CLIP, StreamingPlatform.CHZZK,
                "123", "https://chzzk.naver.com/video/123", automatic, republished);
    }

    private WebexCollectionNotifier notifier(String url, TaskExecutor executor) {
        return new WebexCollectionNotifier(new WebexNotificationProperties(url, Duration.ofMinutes(10)),
                restClient, executor, repository, users);
    }
}
