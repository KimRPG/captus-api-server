package com.captus.api.domain.render.controller;

import com.captus.api.domain.render.dto.CreateRenderJobRequest;
import com.captus.api.domain.render.dto.RenderJobRecord;
import com.captus.api.domain.render.dto.UpdateRenderJobRequest;
import com.captus.api.domain.render.service.RenderJobService;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/render-jobs")
@RequiredArgsConstructor
public class RenderInternalController {

    private final RenderJobService service;

    @PostMapping
    public ResponseEntity<RenderJobService.Creation> create(
            @RequestBody CreateRenderJobRequest request) {
        return noStore(service.create(request));
    }

    @GetMapping("/{jobId}")
    public ResponseEntity<RenderJobRecord> get(
            @PathVariable UUID jobId, @RequestParam Long userId) {
        return noStore(service.record(userId, jobId));
    }

    public record ActiveJob(UUID jobId) {}

    @GetMapping("/active")
    public ResponseEntity<ActiveJob> active(@RequestParam Long userId) {
        return noStore(new ActiveJob(service.active(userId)));
    }

    @PutMapping("/{jobId}")
    public ResponseEntity<Map<String, Boolean>> update(
            @PathVariable UUID jobId,
            @RequestParam Long userId,
            @RequestBody UpdateRenderJobRequest request) {
        return noStore(Map.of("updated", service.update(userId, jobId, request)));
    }

    private <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
