package com.captus.api.domain.render.controller;

import com.captus.api.domain.render.dto.RenderJobResponse;
import com.captus.api.domain.render.service.RenderJobService;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/render-jobs")
@RequiredArgsConstructor
public class RenderController {

    private final RenderJobService service;

    @GetMapping
    public ResponseEntity<List<RenderJobResponse>> history(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) UUID collectionJobId,
            @RequestParam(required = false) String clipId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return noStore(service.history(user.id(), collectionJobId, clipId, page, size));
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<RenderJobResponse> status(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID jobId) {
        return noStore(service.status(user.id(), jobId));
    }

    @GetMapping("/{jobId}/document")
    public ResponseEntity<Map<String, Object>> document(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID jobId) {
        return noStore(service.document(user.id(), jobId));
    }

    private <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
