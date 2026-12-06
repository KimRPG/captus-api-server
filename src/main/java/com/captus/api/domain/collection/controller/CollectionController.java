package com.captus.api.domain.collection.controller;

import com.captus.api.domain.chat.service.ChatAnalysisJobQueryService;
import com.captus.api.domain.collection.dto.ClipEditProjectResponse;
import com.captus.api.domain.collection.dto.ClipEditSourceResponse;
import com.captus.api.domain.collection.dto.CollectionJobClipResponse;
import com.captus.api.domain.collection.dto.CollectionJobCursor;
import com.captus.api.domain.collection.dto.CollectionJobResponse;
import com.captus.api.domain.collection.dto.CollectionJobSliceResponse;
import com.captus.api.domain.collection.dto.CollectionJobSummaryResponse;
import com.captus.api.domain.collection.dto.CollectionRequest;
import com.captus.api.domain.collection.dto.UpdateClipEditProjectRequest;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import com.captus.api.domain.collection.service.CollectionJobClipEditService;
import com.captus.api.domain.collection.service.CollectionJobClipResponseAssembler;
import com.captus.api.domain.collection.service.CollectionJobClipService;
import com.captus.api.domain.collection.service.CollectionJobSlice;
import com.captus.api.domain.collection.service.CollectionJobStateService;
import com.captus.api.domain.collection.service.CollectionRequestResult;
import com.captus.api.domain.collection.service.CollectionRequestService;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.stream.dto.BroadcastInfoResponse;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class CollectionController {

    private final CollectionRequestService requestService;
    private final CollectionJobStateService stateService;
    private final CollectionJobClipService clipService;
    private final CollectionJobClipEditService clipEditService;
    private final CollectionJobClipResponseAssembler clipResponseAssembler;
    private final ChatAnalysisJobQueryService chatAnalysisJobQueryService;
    private final CollectionNotificationCoordinator notificationCoordinator;

    @PostMapping({"/api/collections", "/api/v1/collections", "/api/v2/collections"})
    public ResponseEntity<CollectionJobResponse> collect(
            @RequestBody CollectionRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            HttpServletRequest servletRequest) {
        CollectionRequestResult result =
                requestService.request(
                        request.url(), request.resolvedJobKind(), user.id());
        notificationCoordinator.requested(user, result);
        return response(result, apiPrefix(servletRequest));
    }

    @GetMapping({"/api/collection-jobs/{jobId}", "/api/v1/collection-jobs/{jobId}",
            "/api/v2/collection-jobs/{jobId}"})
    public CollectionJobResponse job(
            @PathVariable UUID jobId,
            @AuthenticationPrincipal AuthenticatedUser user,
            HttpServletRequest servletRequest) {
        CollectionJob job = stateService.find(jobId, user.id());
        return CollectionJobResponse.from(job, false, broadcastInfo(job), apiPrefix(servletRequest));
    }

    @DeleteMapping({"/api/collection-jobs/{jobId}", "/api/v1/collection-jobs/{jobId}",
            "/api/v2/collection-jobs/{jobId}"})
    public ResponseEntity<Void> deleteHistory(
            @PathVariable UUID jobId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        stateService.deleteHistory(jobId, user.id());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping({"/api/collection-jobs", "/api/v1/collection-jobs", "/api/v2/collection-jobs"})
    public CollectionJobSliceResponse jobs(
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user,
            HttpServletRequest servletRequest) {
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
        CollectionJobCursor decodedCursor = CollectionJobCursor.decode(cursor);
        CollectionJobSlice slice =
                stateService.findByRequester(
                        user.id(),
                        decodedCursor == null ? null : decodedCursor.requestedAt(),
                        decodedCursor == null ? null : decodedCursor.collectionJobId(),
                        size);
        List<CollectionJobSummaryResponse> items =
                slice.jobs().stream()
                        .map(
                                job ->
                                        CollectionJobSummaryResponse.from(
                                                job, broadcastInfo(job), apiPrefix(servletRequest)))
                        .toList();
        String nextCursor =
                slice.hasNext()
                        ? new CollectionJobCursor(
                                        slice.nextRequestedAt(),
                                        slice.nextCollectionJobId())
                                .encode()
                        : null;
        return new CollectionJobSliceResponse(items, nextCursor, slice.hasNext());
    }

    @GetMapping({"/api/collection-jobs/{jobId}/clips", "/api/v1/collection-jobs/{jobId}/clips"})
    public ResponseEntity<List<CollectionJobClipResponse>> clips(
            @PathVariable UUID jobId,
            @RequestParam(defaultValue = "spikeSec") String sort,
            @AuthenticationPrincipal AuthenticatedUser user) {
        List<CollectionJobClipResponse> clips =
                switch (sort) {
                    case "spikeSec" -> clipService.findAll(jobId, user.id()).stream()
                            .map(clipResponseAssembler::assemble)
                            .toList();
                    case "chatCount" -> clipService.findAllWithChatCount(jobId, user.id()).stream()
                            .map(result -> clipResponseAssembler.assemble(
                                    result.getClip(), result.getChatCount()))
                            .toList();
                    default -> throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "sort must be spikeSec or chatCount");
                };
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(clips);
    }

    @GetMapping({"/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
            "/api/v1/collection-jobs/{jobId}/clips/{clipId}/edit-project"})
    public ResponseEntity<ClipEditProjectResponse> clipEditProject(
            @PathVariable UUID jobId,
            @PathVariable String clipId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(clipEditService.find(jobId, clipId, user.id()));
    }

    @GetMapping({"/api/collection-jobs/{jobId}/clips/{clipId}/edit-source",
            "/api/v1/collection-jobs/{jobId}/clips/{clipId}/edit-source"})
    public ResponseEntity<ClipEditSourceResponse> clipEditSource(
            @PathVariable UUID jobId,
            @PathVariable String clipId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(clipEditService.source(jobId, clipId, user.id()));
    }

    @PutMapping({"/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
            "/api/v1/collection-jobs/{jobId}/clips/{clipId}/edit-project"})
    public ResponseEntity<ClipEditProjectResponse> updateClipEditProject(
            @PathVariable UUID jobId,
            @PathVariable String clipId,
            @RequestBody UpdateClipEditProjectRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(clipEditService.update(jobId, clipId, user.id(), request));
    }

    @DeleteMapping({"/api/collection-jobs/{jobId}/clips/{clipId}/edit-project",
            "/api/v1/collection-jobs/{jobId}/clips/{clipId}/edit-project"})
    public ResponseEntity<Void> resetClipEditProject(
            @PathVariable UUID jobId,
            @PathVariable String clipId,
            @AuthenticationPrincipal AuthenticatedUser user) {
        clipEditService.reset(jobId, clipId, user.id());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    private ResponseEntity<CollectionJobResponse> response(
            CollectionRequestResult result, String apiPrefix) {
        HttpStatus status =
                result.job().getStatus() == CollectionJobStatus.SUCCESS
                        ? HttpStatus.OK
                        : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status)
                .body(CollectionJobResponse.from(result.job(), result.reused(), null, apiPrefix));
    }

    private String apiPrefix(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.startsWith("/api/v2/")) {
            return "/api/v2";
        }
        if (path.startsWith("/api/v1/")) {
            return "/api/v1";
        }
        return "/api";
    }

    private BroadcastInfoResponse broadcastInfo(CollectionJob job) {
        return job.getAnalysisJobId() == null
                ? null
                : chatAnalysisJobQueryService
                        .findBroadcastInfo(job.getAnalysisJobId())
                        .orElse(null);
    }
}
