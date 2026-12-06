package com.captus.api.domain.chat.controller;

import com.captus.api.domain.chat.dto.ChatDashboardResponse;
import com.captus.api.domain.chat.dto.ChatMetricBucketResponse;
import com.captus.api.domain.chat.service.ChatAnalysisAccessPolicy;
import com.captus.api.domain.chat.service.ChatDashboardService;
import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChatDashboardController {

    private final ChatDashboardService dashboardService;
    private final ChatAnalysisAccessPolicy accessPolicy;

    public ChatDashboardController(
            ChatDashboardService dashboardService,
            ChatAnalysisAccessPolicy accessPolicy) {
        this.dashboardService = dashboardService;
        this.accessPolicy = accessPolicy;
    }

    @GetMapping("/api/streams/{streamId}/dashboard")
    public ChatDashboardResponse dashboard(
            @PathVariable Long streamId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        accessPolicy.requireStreamRequester(streamId, user.id());
        return dashboardService.dashboard(streamId);
    }

    @GetMapping("/api/streams/{platform}/{videoId}/dashboard")
    public ChatDashboardResponse dashboard(
            @PathVariable String platform,
            @PathVariable String videoId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        StreamingPlatform streamingPlatform = toPlatform(platform);
        accessPolicy.requireStreamRequester(streamingPlatform, videoId, user.id());
        return dashboardService.dashboard(streamingPlatform, videoId);
    }

    @GetMapping("/api/streams/{streamId}/chat-metrics")
    public List<ChatMetricBucketResponse> chatMetrics(
            @PathVariable Long streamId,
            @RequestParam(required = false) Integer from,
            @RequestParam(required = false) Integer to,
            @AuthenticationPrincipal AuthenticatedUser user) {
        accessPolicy.requireStreamRequester(streamId, user.id());
        return dashboardService.chatMetrics(streamId, from, to);
    }

    @GetMapping("/api/streams/{platform}/{videoId}/chat-metrics")
    public List<ChatMetricBucketResponse> chatMetrics(
            @PathVariable String platform,
            @PathVariable String videoId,
            @RequestParam(required = false) Integer from,
            @RequestParam(required = false) Integer to,
            @AuthenticationPrincipal AuthenticatedUser user) {
        StreamingPlatform streamingPlatform = toPlatform(platform);
        accessPolicy.requireStreamRequester(streamingPlatform, videoId, user.id());
        return dashboardService.chatMetrics(streamingPlatform, videoId, from, to);
    }

    private StreamingPlatform toPlatform(String platform) {
        return StreamingPlatform.fromJson(platform);
    }
}
