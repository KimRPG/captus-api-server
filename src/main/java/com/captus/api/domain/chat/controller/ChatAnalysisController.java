package com.captus.api.domain.chat.controller;

import com.captus.api.domain.chat.dto.ChatAnalysisJobResponse;
import com.captus.api.domain.chat.service.ChatAnalysisAccessPolicy;
import com.captus.api.domain.chat.service.ChatDashboardService;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ChatAnalysisController {

    private final ChatDashboardService dashboardService;
    private final ChatAnalysisAccessPolicy accessPolicy;

    public ChatAnalysisController(
            ChatDashboardService dashboardService,
            ChatAnalysisAccessPolicy accessPolicy) {
        this.dashboardService = dashboardService;
        this.accessPolicy = accessPolicy;
    }

    @GetMapping("/api/chat-analysis/{analysisRunId}")
    public ChatAnalysisJobResponse job(
            @PathVariable UUID analysisRunId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        accessPolicy.requireAnalysisRequester(analysisRunId, user.id());
        return dashboardService.job(analysisRunId);
    }
}
