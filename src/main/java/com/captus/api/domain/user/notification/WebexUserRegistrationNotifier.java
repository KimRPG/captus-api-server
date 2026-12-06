package com.captus.api.domain.user.notification;

import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.global.notification.webex.WebexNotificationConfig;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Slf4j
@Component
public class WebexUserRegistrationNotifier {

    private final WebexNotificationProperties properties;
    private final RestClient restClient;
    private final TaskExecutor taskExecutor;

    public WebexUserRegistrationNotifier(
            WebexNotificationProperties properties,
            @Qualifier(WebexNotificationConfig.REST_CLIENT_BEAN_NAME)
                    RestClient restClient,
            @Qualifier(WebexNotificationConfig.EXECUTOR_BEAN_NAME)
                    TaskExecutor taskExecutor) {
        this.properties = properties;
        this.restClient = restClient;
        this.taskExecutor = taskExecutor;
    }

    public void registered(User user, OauthProvider provider) {
        if (!properties.enabled()) {
            return;
        }
        String userId = user.getId() == null ? "확인 불가" : user.getId().toString();
        try {
            taskExecutor.execute(
                    () -> post(userId, registrationMessage(user, userId, provider)));
        } catch (TaskRejectedException exception) {
            log.warn("Webex notification task rejected for user {}", userId);
        }
    }

    private void post(String userId, String message) {
        try {
            restClient
                    .post()
                    .uri(properties.webhookUrl())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("text", message))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException | IllegalArgumentException exception) {
            // Do not log exception details because they may contain the secret webhook URL.
            log.warn(
                    "Webex notification failed for user {} ({})",
                    userId,
                    exception.getClass().getSimpleName());
        }
    }

    private String registrationMessage(
            User user, String userId, OauthProvider provider) {
        return """
                🎉🟢 [신규 회원가입]
                사용자: %s (%s)
                이메일: %s
                로그인 제공자: %s
                """
                .formatted(user.getNickname(), userId, user.getEmail(), provider);
    }
}
