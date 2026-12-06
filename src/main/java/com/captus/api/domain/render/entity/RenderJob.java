package com.captus.api.domain.render.entity;

import com.captus.api.domain.collection.entity.CollectionJobClip;
import com.captus.api.domain.render.dto.CreateRenderJobRequest;
import com.captus.api.domain.render.dto.UpdateRenderJobRequest;
import com.captus.api.domain.render.exception.RenderJobException;
import com.captus.api.domain.render.type.RenderJobStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "render_jobs")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RenderJob {

    @Id private UUID id;

    @Column(nullable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "collection_job_clip_id", nullable = false)
    private CollectionJobClip clip;

    @Column(nullable = false, length = 64)
    private String inputHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private RenderJobStatus status;

    @Column(nullable = false)
    private double progress;

    @Column(nullable = false, length = 20)
    private String stage;

    @Column(length = 500)
    private String message;

    @Column(nullable = false, length = 50)
    private String region;

    @Column(nullable = false, length = 200)
    private String functionName;

    @Column(nullable = false, length = 63)
    private String bucketName;

    @Column(length = 200)
    private String renderId;

    @Column(length = 1000)
    private String outKey;

    @Column(nullable = false)
    private long version;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(nullable = false)
    private Instant lastCheckedAt;

    private Instant completedAt;

    public static RenderJob create(
            CreateRenderJobRequest request, CollectionJobClip clip, Instant now) {
        RenderJob job = new RenderJob();
        job.id = request.jobId();
        job.userId = request.userId();
        job.clip = clip;
        job.inputHash = request.inputHash();
        job.region = request.region();
        job.functionName = request.functionName();
        job.bucketName = request.bucketName();
        job.status = RenderJobStatus.STARTING;
        job.stage = "preparing";
        job.createdAt = now;
        job.updatedAt = now;
        job.lastCheckedAt = now;
        return job;
    }

    public boolean update(UpdateRenderJobRequest request, Instant now) {
        if (request.version() == null || request.version() != version || status.terminal()) {
            return false;
        }
        require(
                request.status() != null
                        && request.progress() != null
                        && Double.isFinite(request.progress())
                        && request.progress() >= 0
                        && request.progress() <= 1);
        require(
                request.stage() != null
                        && Set.of("preparing", "rendering", "encoding", "done", "error")
                                .contains(request.stage()));
        require(request.message() == null || request.message().length() <= 500);
        String nextRenderId = request.renderId() == null ? renderId : request.renderId();
        require(nextRenderId == null || nextRenderId.matches("[A-Za-z0-9-]{1,200}"));
        require(renderId == null || renderId.equals(nextRenderId));
        require(request.status() != RenderJobStatus.STARTING);
        require(
                status != RenderJobStatus.RENDERING
                        || request.status() != RenderJobStatus.SUBMISSION_UNKNOWN);
        require(request.status() != RenderJobStatus.RENDERING || nextRenderId != null);
        if (request.status() == RenderJobStatus.SUCCEEDED) {
            require(
                    nextRenderId != null
                            && ("renders/" + nextRenderId + "/out.mp4").equals(request.outKey())
                            && "done".equals(request.stage()));
        } else {
            require(request.outKey() == null);
            require(
                    request.status() == RenderJobStatus.FAILED
                            ? "error".equals(request.stage())
                            : !Set.of("done", "error").contains(request.stage()));
        }
        renderId = nextRenderId;
        status = request.status();
        progress =
                status == RenderJobStatus.SUCCEEDED
                        ? 1
                        : Math.max(progress, Math.min(.99, request.progress()));
        stage = request.stage();
        message = request.message();
        outKey = request.outKey();
        updatedAt = now;
        completedAt = status.terminal() ? now : null;
        version++;
        return true;
    }

    private void require(boolean condition) {
        if (!condition) {
            throw new RenderJobException(400, "INVALID_RENDER_UPDATE", "잘못된 렌더 상태 변경이에요.");
        }
    }
}
