package com.captus.api.domain.social.controller;

import com.captus.api.domain.social.dto.SocialConnectionResponse;
import com.captus.api.domain.social.service.SocialConnectionService;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/social/connections")
@RequiredArgsConstructor
public class SocialConnectionController {
    private final SocialConnectionService service;

    @GetMapping
    public List<SocialConnectionResponse> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.list(user.id());
    }

    @GetMapping("/{id}")
    public SocialConnectionResponse get(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        return service.get(user.id(), id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> disconnect(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable Long id) {
        service.disconnect(user.id(), id);
        return ResponseEntity.noContent().build();
    }
}
