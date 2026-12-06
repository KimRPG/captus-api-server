package com.captus.api.domain.collection.controller;

import com.captus.api.domain.collection.dto.ClipEditProjectV2Response;
import com.captus.api.domain.collection.dto.CollectionJobClipResponse;
import com.captus.api.domain.collection.dto.UpdateClipEditProjectV2Request;
import com.captus.api.domain.collection.service.CollectionJobClipEditV2Facade;
import com.captus.api.domain.collection.service.CollectionJobClipResponseAssembler;
import com.captus.api.domain.collection.service.CollectionJobClipService;
import com.captus.api.global.security.AuthenticatedUser;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v2/collection-jobs/{jobId}/clips")
@RequiredArgsConstructor
public class CollectionV2Controller {

    private final CollectionJobClipEditV2Facade editService;
    private final CollectionJobClipService clipService;
    private final CollectionJobClipResponseAssembler assembler;

    @GetMapping
    public ResponseEntity<List<CollectionJobClipResponse>> clips(
            @PathVariable UUID jobId,
            @RequestParam(defaultValue = "spikeSec") String sort,
            @AuthenticationPrincipal AuthenticatedUser user) {
        List<CollectionJobClipResponse> clips = switch (sort) {
            case "spikeSec" -> clipService.findAll(jobId, user.id()).stream()
                    .map(clip -> assembler.assemble(clip, null, 2)).toList();
            case "chatCount" -> clipService.findAllWithChatCount(jobId, user.id()).stream()
                    .map(result -> assembler.assemble(result.getClip(), result.getChatCount(), 2))
                    .toList();
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "sort must be spikeSec or chatCount");
        };
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(clips);
    }

    @GetMapping("/{clipId}/edit-project")
    public ResponseEntity<ClipEditProjectV2Response> project(
            @PathVariable UUID jobId, @PathVariable String clipId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(editService.find(jobId, clipId, user.id()));
    }

    @PutMapping("/{clipId}/edit-project")
    public ResponseEntity<ClipEditProjectV2Response> update(
            @PathVariable UUID jobId, @PathVariable String clipId,
            @RequestBody UpdateClipEditProjectV2Request request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(editService.update(jobId, clipId, user.id(), request));
    }

    @DeleteMapping("/{clipId}/edit-project")
    public ResponseEntity<Void> reset(
            @PathVariable UUID jobId, @PathVariable String clipId,
            @RequestParam Long expectedRevision,
            @AuthenticationPrincipal AuthenticatedUser user) {
        editService.reset(jobId, clipId, user.id(), expectedRevision);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
