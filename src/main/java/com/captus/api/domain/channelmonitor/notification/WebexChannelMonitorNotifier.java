package com.captus.api.domain.channelmonitor.notification;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorResponse;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.global.notification.webex.WebexNotificationConfig;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.util.Map;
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
public class WebexChannelMonitorNotifier {

    private final WebexNotificationProperties properties;
    private final RestClient restClient;
    private final TaskExecutor taskExecutor;
    private final UserQueryService users;

    public WebexChannelMonitorNotifier(
            WebexNotificationProperties properties,
            @Qualifier(WebexNotificationConfig.REST_CLIENT_BEAN_NAME) RestClient restClient,
            @Qualifier(WebexNotificationConfig.EXECUTOR_BEAN_NAME) TaskExecutor taskExecutor,
            UserQueryService users) {
        this.properties = properties;
        this.restClient = restClient;
        this.taskExecutor = taskExecutor;
        this.users = users;
    }

    public record Registered(ChannelMonitorResponse monitor) {}

    @TransactionalEventListener
    public void registered(Registered event) {
        var monitor = event.monitor();
        send(() -> post("""
                🟢 [자동 분석 루틴 등록]
                요청자: %s (%d)
                작업: CLIP
                플랫폼: %s
                채널: %s (%s)
                URL: %s
                루틴 ID: %d
                처리: 신규 루틴
                """.formatted(nickname(monitor.userId()), monitor.userId(), monitor.platform(),
                monitor.channelName(), monitor.platformChannelId(), channelUrl(monitor), monitor.id())));
    }

    private void send(Runnable action) {
        if (!properties.enabled()) return;
        try {
            taskExecutor.execute(() -> {
                try {
                    action.run();
                } catch (DataAccessException exception) {
                    log.warn("Webex channel monitor notification lookup failed ({})",
                            exception.getClass().getSimpleName());
                }
            });
        } catch (TaskRejectedException exception) {
            log.warn("Webex channel monitor notification task rejected");
        }
    }

    private void post(String message) {
        try {
            restClient.post().uri(properties.webhookUrl()).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("text", message)).retrieve().toBodilessEntity();
        } catch (RestClientException | IllegalArgumentException exception) {
            // Exception details may contain the secret webhook URL.
            log.warn("Webex channel monitor notification failed ({})", exception.getClass().getSimpleName());
        }
    }

    private String nickname(Long userId) {
        return users.findNickname(userId).orElse("알 수 없는 사용자");
    }

    private String channelUrl(ChannelMonitorResponse monitor) {
        return monitor.platform() == StreamingPlatform.CHZZK
                ? "https://chzzk.naver.com/" + monitor.platformChannelId() + "/videos"
                : "https://www.sooplive.com/station/" + monitor.platformChannelId() + "/vod";
    }
}
