package com.captus.api.domain.user.notification;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class WebexUserRegistrationNotifierTest {

    private static final String WEBHOOK_URL = "https://example.com/webhook";

    private MockRestServiceServer server;
    private RestClient restClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
    }

    @Test
    void sendsUserAndProviderForNewRegistration() {
        server.expect(once(), requestTo(WEBHOOK_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(
                        jsonPath(
                                "$.text",
                                containsString("🎉🟢 [신규 회원가입]")))
                .andExpect(jsonPath("$.text", containsString("사용자: 홍길동 (7)")))
                .andExpect(
                        jsonPath(
                                "$.text", containsString("이메일: user@example.com")))
                .andExpect(jsonPath("$.text", containsString("로그인 제공자: KAKAO")))
                .andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        WebexUserRegistrationNotifier notifier = notifier(WEBHOOK_URL);

        notifier.registered(user(), OauthProvider.KAKAO);

        server.verify();
    }

    @Test
    void skipsNotificationWhenWebhookIsNotConfigured() {
        WebexUserRegistrationNotifier notifier = notifier("");

        notifier.registered(user(), OauthProvider.KAKAO);

        server.verify();
    }

    @Test
    void doesNotFailRegistrationWhenWebhookRequestFails() {
        server.expect(once(), requestTo(WEBHOOK_URL))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        WebexUserRegistrationNotifier notifier = notifier(WEBHOOK_URL);

        assertThatCode(() -> notifier.registered(user(), OauthProvider.KAKAO))
                .doesNotThrowAnyException();

        server.verify();
    }

    private WebexUserRegistrationNotifier notifier(String webhookUrl) {
        return new WebexUserRegistrationNotifier(
                new WebexNotificationProperties(
                        webhookUrl, Duration.ofMinutes(10)),
                restClient,
                new SyncTaskExecutor());
    }

    private User user() {
        return User.builder()
                .id(7L)
                .email("user@example.com")
                .nickname("홍길동")
                .role(UserRole.USER)
                .build();
    }
}
