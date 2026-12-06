package com.captus.api.domain.channelmonitor.controller;

import com.captus.api.domain.channelmonitor.dto.ChannelVideosResponse;
import com.captus.api.domain.channelmonitor.service.UserChannelVideoService;
import com.captus.api.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class UserChannelVideoController {

    private final UserChannelVideoService service;

    @GetMapping("/api/users/me/channel-videos")
    public ResponseEntity<ChannelVideosResponse> videos(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.get(user.id(), user.platform()));
    }
}
