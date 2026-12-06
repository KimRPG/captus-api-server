package com.captus.api.domain.channelmonitor.controller;

import com.captus.api.domain.channelmonitor.dto.ChannelMonitorResponse;
import com.captus.api.domain.channelmonitor.dto.ChannelMonitorVideoResponse;
import com.captus.api.domain.channelmonitor.service.ChannelMonitorService;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/users/me/channel-monitors")
@RequiredArgsConstructor
public class ChannelMonitorController {

    private final ChannelMonitorService service;

    @PostMapping
    public ChannelMonitorResponse subscribe(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.subscribe(user.id(), user.platform());
    }

    @GetMapping
    public ResponseEntity<List<ChannelMonitorResponse>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.list(user.id()));
    }

    @PutMapping("/{id}")
    public ChannelMonitorResponse update(@AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id, @RequestBody UpdateRequest request) {
        if (request.enabled() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "enabled_required");
        return service.setEnabled(id, user.id(), request.enabled());
    }

    @GetMapping("/{id}/videos")
    public ResponseEntity<List<ChannelMonitorVideoResponse>> videos(@AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long id, @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.videos(id, user.id(), beforeId, size));
    }

    public record UpdateRequest(Boolean enabled) {}
}
