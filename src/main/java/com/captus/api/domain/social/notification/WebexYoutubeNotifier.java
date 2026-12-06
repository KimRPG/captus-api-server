package com.captus.api.domain.social.notification;

import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.global.notification.webex.WebexNotificationConfig;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.util.Map;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Slf4j
@Component
public class WebexYoutubeNotifier {

    private final WebexNotificationProperties properties;
    private final RestClient restClient;
    private final TaskExecutor taskExecutor;
    private final UserQueryService userQueryService;

    public WebexYoutubeNotifier(
            WebexNotificationProperties properties,
            @Qualifier(WebexNotificationConfig.REST_CLIENT_BEAN_NAME) RestClient restClient,
            @Qualifier(WebexNotificationConfig.EXECUTOR_BEAN_NAME) TaskExecutor taskExecutor,
            UserQueryService userQueryService) {
        this.properties = properties;
        this.restClient = restClient;
        this.taskExecutor = taskExecutor;
        this.userQueryService = userQueryService;
    }

    public record AccountConnected(Long userId, Long connectionId, String channelName, String channelId) {}

    public record VideoUploaded(Long userId, Long uploadId, Long connectionId, String title, String videoUrl) {}

    @TransactionalEventListener
    public void connected(AccountConnected event) {
        send(event.userId(), nickname -> """
                🟢 [유튜브 계정 연결 완료]
                사용자: %s (ID: %s)
                연결 ID: %s
                채널: %s (%s)
                """.formatted(nickname, event.userId(), event.connectionId(), event.channelName(), event.channelId()));
    }

    @TransactionalEventListener
    public void uploaded(VideoUploaded event) {
        send(event.userId(), nickname -> """
                🟢 [유튜브 영상 업로드 완료]
                사용자: %s (ID: %s)
                업로드 ID: %s
                연결 ID: %s
                제목: %s
                영상: %s
                """.formatted(nickname, event.userId(), event.uploadId(), event.connectionId(), event.title(), event.videoUrl()));
    }

    private void send(Long userId, Function<String, String> message) {
        if (!properties.enabled()) {
            return;
        }
        try {
            taskExecutor.execute(() -> post(userId, message));
        } catch (TaskRejectedException exception) {
            log.warn("Webex YouTube notification task rejected for user {}", userId);
        }
    }

    private void post(Long userId, Function<String, String> message) {
        try {
            String nickname = userQueryService.findNickname(userId)
                    .orElse("알 수 없는 사용자");
            restClient.post()
                    .uri(properties.webhookUrl())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("text", message.apply(nickname)))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException | DataAccessException | IllegalArgumentException exception) {
            // Do not log exception details because they may contain the secret webhook URL.
            log.warn("Webex YouTube notification failed for user {} ({})",
                    userId, exception.getClass().getSimpleName());
        }
    }
}
