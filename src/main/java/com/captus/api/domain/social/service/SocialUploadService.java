package com.captus.api.domain.social.service;

import com.captus.api.domain.render.dto.RenderOutput;
import com.captus.api.domain.render.service.RenderJobService;
import com.captus.api.domain.social.dto.CreateSocialUploadRequest;
import com.captus.api.domain.social.dto.SocialUploadResponse;
import com.captus.api.domain.social.entity.SocialConnection;
import com.captus.api.domain.social.entity.SocialUpload;
import com.captus.api.domain.social.repository.SocialConnectionRepository;
import com.captus.api.domain.social.repository.SocialUploadRepository;
import com.captus.api.domain.social.service.upload.SocialVideoPublishers;
import com.captus.api.domain.social.type.SocialConnectionStatus;
import com.captus.api.domain.social.type.SocialUploadStatus;
import com.captus.api.domain.user.service.UserLockService;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SocialUploadService {
    private static final int PAGE_SIZE = 20;
    private static final int MAX_CONNECTIONS = 10;
    private static final int TITLE_LIMIT = 100;
    private static final int DESCRIPTION_LIMIT = 5000;

    private final SocialUploadRepository uploads;
    private final SocialConnectionRepository connections;
    private final RenderJobService renderJobs;
    private final SocialVideoPublishers publishers;
    private final UserLockService userLockService;
    private final Clock clock;

    @Transactional
    public List<SocialUploadResponse> create(Long userId, CreateSocialUploadRequest request) {
        validate(request);
        // Serializes double submits so the requestId check below is race free.
        userLockService.lock(userId);
        var existing = uploads.findByUserIdAndRequestIdOrderById(userId, request.requestId());
        if (!existing.isEmpty()) return responses(existing);

        RenderOutput output = renderJobs.output(request.renderJobId())
                .filter(job -> job.userId().equals(userId))
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "render_job_not_found"));
        if (!output.ready()) throw error(HttpStatus.CONFLICT, "render_job_not_ready");
        Map<Long, SocialConnection> owned = connections.findAllById(request.connectionIds()).stream()
                .filter(connection -> connection.getUserId().equals(userId))
                .collect(Collectors.toMap(SocialConnection::getId, Function.identity()));
        if (owned.size() != request.connectionIds().size()) {
            throw error(HttpStatus.NOT_FOUND, "social_connection_not_found");
        }
        if (owned.values().stream().anyMatch(connection -> connection.getStatus() == SocialConnectionStatus.REAUTH_REQUIRED)) {
            throw error(HttpStatus.CONFLICT, "social_reauth_required");
        }
        if (owned.values().stream().anyMatch(connection -> !publishers.supports(connection.getProvider()))) {
            throw error(HttpStatus.BAD_REQUEST, "social_provider_upload_unsupported");
        }

        String description = request.description() == null ? "" : request.description().trim();
        var created = uploads.saveAllAndFlush(request.connectionIds().stream()
                .map(id -> SocialUpload.queue(userId, request.requestId(), output.jobId(), owned.get(id),
                        request.title().trim(), description, request.visibility(),
                        Boolean.TRUE.equals(request.madeForKids()), clock.instant()))
                .toList());
        return responses(created);
    }

    public List<SocialUploadResponse> list(Long userId, UUID renderJobId, int page) {
        if (page < 0) throw error(HttpStatus.BAD_REQUEST, "invalid_social_upload_request");
        var pageable = PageRequest.of(page, PAGE_SIZE);
        return responses(renderJobId == null
                ? uploads.findByUserIdOrderByIdDesc(userId, pageable)
                : uploads.findByUserIdAndRenderJobIdOrderByIdDesc(userId, renderJobId, pageable));
    }

    public SocialUploadResponse get(Long userId, Long id) {
        return responses(List.of(owned(userId, id))).getFirst();
    }

    @Transactional
    public SocialUploadResponse retry(Long userId, Long id) {
        SocialUpload upload = owned(userId, id);
        if (upload.getStatus() != SocialUploadStatus.FAILED || upload.getSocialConnectionId() == null) {
            throw error(HttpStatus.CONFLICT, "social_upload_not_retryable");
        }
        var connection = connections.findById(upload.getSocialConnectionId())
                .filter(c -> c.getUserId().equals(userId))
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "social_connection_not_found"));
        if (connection.getStatus() == SocialConnectionStatus.REAUTH_REQUIRED) {
            throw error(HttpStatus.CONFLICT, "social_reauth_required");
        }
        upload.requeue(clock.instant());
        return responses(List.of(upload)).getFirst();
    }

    private SocialUpload owned(Long userId, Long id) {
        return uploads.findByIdAndUserId(id, userId)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "social_upload_not_found"));
    }

    private List<SocialUploadResponse> responses(List<SocialUpload> rows) {
        Map<UUID, String> thumbnails = thumbnails(rows.stream().map(SocialUpload::getRenderJobId).distinct().toList());
        return rows.stream()
                .map(row -> SocialUploadResponse.from(row, thumbnails.get(row.getRenderJobId())))
                .toList();
    }

    private Map<UUID, String> thumbnails(List<UUID> renderJobIds) {
        try {
            return renderJobs.thumbnailUrls(renderJobIds);
        } catch (RuntimeException exception) {
            // A thumbnail signing failure must not hide the upload status itself.
            return Map.of();
        }
    }

    private static void validate(CreateSocialUploadRequest request) {
        boolean valid = request != null && request.requestId() != null && request.renderJobId() != null
                && request.visibility() != null && request.connectionIds() != null
                && !request.connectionIds().isEmpty() && request.connectionIds().size() <= MAX_CONNECTIONS
                && request.connectionIds().stream().allMatch(Objects::nonNull)
                && request.connectionIds().stream().distinct().count() == request.connectionIds().size()
                && validText(request.title(), TITLE_LIMIT) && !request.title().isBlank()
                && (request.description() == null || validText(request.description(), DESCRIPTION_LIMIT));
        if (!valid) throw error(HttpStatus.BAD_REQUEST, "invalid_social_upload_request");
    }

    // YouTube rejects angle brackets in titles and descriptions.
    private static boolean validText(String value, int limit) {
        return value != null && value.trim().length() <= limit && value.indexOf('<') < 0 && value.indexOf('>') < 0;
    }

    private static ResponseStatusException error(HttpStatus status, String code) {
        return new ResponseStatusException(status, code);
    }
}
