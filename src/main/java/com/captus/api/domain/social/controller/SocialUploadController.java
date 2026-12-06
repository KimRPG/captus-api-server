package com.captus.api.domain.social.controller;

import com.captus.api.domain.social.dto.CreateSocialUploadRequest;
import com.captus.api.domain.social.dto.SocialUploadResponse;
import com.captus.api.domain.social.service.SocialUploadService;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/social/uploads")
@RequiredArgsConstructor
public class SocialUploadController {
    private final SocialUploadService service;

    // Accepted, not done: the dispatcher picks the rows up and streams them to each platform.
    @PostMapping
    public ResponseEntity<List<SocialUploadResponse>> create(
            @AuthenticationPrincipal AuthenticatedUser user, @RequestBody CreateSocialUploadRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.create(user.id(), request));
    }

    @GetMapping
    public List<SocialUploadResponse> list(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) UUID renderJobId, @RequestParam(defaultValue = "0") int page) {
        return service.list(user.id(), renderJobId, page);
    }

    @GetMapping("/{id}")
    public SocialUploadResponse get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        return service.get(user.id(), id);
    }

    @PostMapping("/{id}/retry")
    public ResponseEntity<SocialUploadResponse> retry(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(service.retry(user.id(), id));
    }
}
