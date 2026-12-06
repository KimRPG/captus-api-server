package com.captus.api.domain.collection.controller;

import com.captus.api.domain.collection.dto.ClipJobClaimRequest;
import com.captus.api.domain.collection.dto.ClipJobExecutionResponse;
import com.captus.api.domain.collection.dto.ClipJobHeartbeatRequest;
import com.captus.api.domain.collection.dto.ClipJobLeaseResponse;
import com.captus.api.domain.collection.service.ClipJobExecutionService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/clip-jobs")
public class ClipJobExecutionController {

    private final ClipJobExecutionService executionService;

    @GetMapping("/{jobId}/attempts/{attemptId}")
    public ClipJobExecutionResponse findExecution(
            @PathVariable UUID jobId, @PathVariable UUID attemptId) {
        return executionService.findExecution(jobId, attemptId);
    }

    @PostMapping("/{jobId}/claim")
    public ClipJobLeaseResponse claim(
            @PathVariable UUID jobId, @RequestBody ClipJobClaimRequest request) {
        return executionService.claim(jobId, request);
    }

    @PostMapping("/{jobId}/heartbeat")
    public ClipJobLeaseResponse heartbeat(
            @PathVariable UUID jobId, @RequestBody ClipJobHeartbeatRequest request) {
        return executionService.heartbeat(jobId, request);
    }
}
