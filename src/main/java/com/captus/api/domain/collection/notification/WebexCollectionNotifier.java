package com.captus.api.domain.collection.notification;

import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.collection.repository.CollectionJobRequesterRepository;
import com.captus.api.domain.user.service.UserQueryService;
import com.captus.api.global.notification.webex.WebexNotificationConfig;
import com.captus.api.global.notification.webex.WebexNotificationProperties;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.context.event.EventListener;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Slf4j
@Component
public class WebexCollectionNotifier {

    private final WebexNotificationProperties properties;
    private final RestClient restClient;
    private final TaskExecutor taskExecutor;
    private final CollectionJobRequesterRepository requesters;
    private final UserQueryService users;

    public WebexCollectionNotifier(
            WebexNotificationProperties properties,
            @Qualifier(WebexNotificationConfig.REST_CLIENT_BEAN_NAME)
                    RestClient restClient,
            @Qualifier(WebexNotificationConfig.EXECUTOR_BEAN_NAME)
                    TaskExecutor taskExecutor,
            CollectionJobRequesterRepository requesters,
            UserQueryService users) {
        this.properties = properties;
        this.restClient = restClient;
        this.taskExecutor = taskExecutor;
        this.requesters = requesters;
        this.users = users;
    }

    @EventListener
    public void published(CollectionRequestPublished event) {
        if (!properties.enabled()) return;
        try {
            taskExecutor.execute(() -> {
                try {
                    String requesterLabel = requesters.findUserIds(event.jobId()).stream()
                            .map(id -> users.findNickname(id).orElse("알 수 없는 사용자") + " (" + id + ")")
                            .collect(Collectors.joining(", "));
                    post(event.jobId().toString(), requestedMessage(event,
                            requesterLabel.isEmpty() ? "확인 불가" : requesterLabel));
                } catch (DataAccessException exception) {
                    log.warn("Webex publication notification lookup failed for job {} ({})",
                            event.jobId(), exception.getClass().getSimpleName());
                }
            });
        } catch (TaskRejectedException exception) {
            log.warn("Webex notification task rejected for job {}", event.jobId());
        }
    }

    void notifyCompleted(
            CollectionNotificationContext context,
            CollectionBroadcastDetails broadcast) {
        send(context.jobId().toString(), completedMessage(context, broadcast));
    }

    void notifyTimedOut(
            CollectionNotificationContext context,
            CollectionJob job,
            Duration completionTimeout) {
        send(
                context.jobId().toString(),
                timedOutMessage(context, job, completionTimeout));
    }

    private void send(String jobId, String message) {
        if (!properties.enabled()) {
            return;
        }
        try {
            taskExecutor.execute(() -> post(jobId, message));
        } catch (TaskRejectedException exception) {
            log.warn("Webex notification task rejected for job {}", jobId);
        }
    }

    private void post(String jobId, String message) {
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
                    "Webex notification failed for job {} ({})",
                    jobId,
                    exception.getClass().getSimpleName());
        }
    }

    private String requestedMessage(CollectionRequestPublished event, String requesterLabel) {
        return """
                🟡 [수집 요청]
                요청자: %s
                작업: %s
                플랫폼: %s
                방송 ID: %s
                URL: %s
                Job ID: %s
                처리: %s · %s
                """
                .formatted(
                        requesterLabel,
                        event.jobKind(),
                        event.platform(),
                        event.targetId(),
                        event.targetUrl(),
                        event.jobId(),
                        event.automatic() ? "자동 분석" : "수동 분석",
                        event.republished() ? "RabbitMQ 재발행 완료" : "RabbitMQ 발행 완료");
    }

    private String completedMessage(
            CollectionNotificationContext context,
            CollectionBroadcastDetails broadcast) {
        return """
                ✅🟢 [수집 완료]
                요청자: %s (%d)
                방송인: %s
                방송 제목: %s
                카테고리: %s
                플랫폼: %s
                URL: %s
                Job ID: %s
                """
                .formatted(
                        context.username(),
                        context.userId(),
                        channelLabel(broadcast),
                        valueOrUnavailable(broadcast.title()),
                        valueOrUnavailable(broadcast.category()),
                        context.platform(),
                        context.targetUrl(),
                        context.jobId());
    }

    private String timedOutMessage(
            CollectionNotificationContext context,
            CollectionJob job,
            Duration completionTimeout) {
        boolean failed = job != null && job.getStatus() == CollectionJobStatus.FAILED;
        String headline =
                failed ? "🔴🚨 [수집 실패]" : "🔴⏰ [수집 지연]";
        return """
                %s
                요청자: %s (%d)
                경과: %d분 내 완료되지 않음
                현재 상태: %s
                오류 코드: %s
                오류 내용: %s
                플랫폼: %s
                URL: %s
                Job ID: %s
                """
                .formatted(
                        headline,
                        context.username(),
                        context.userId(),
                        completionTimeout.toMinutes(),
                        job == null ? "JOB_NOT_FOUND" : job.getStatus(),
                        job == null ? "-" : valueOrUnavailable(job.getErrorCode()),
                        job == null
                                ? "Job을 찾을 수 없음"
                                : valueOrUnavailable(job.getErrorMessage()),
                        context.platform(),
                        context.targetUrl(),
                        context.jobId());
    }

    private String channelLabel(CollectionBroadcastDetails broadcast) {
        String channelName = valueOrUnavailable(broadcast.channelName());
        if (broadcast.channelId() == null || broadcast.channelId().isBlank()) {
            return channelName;
        }
        return channelName + " (" + broadcast.channelId() + ")";
    }

    private String valueOrUnavailable(String value) {
        return value == null || value.isBlank() ? "확인 불가" : value;
    }
}
