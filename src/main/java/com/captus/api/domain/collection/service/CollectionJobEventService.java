package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.dto.PipelineBroadcastPayload;
import com.captus.api.domain.collection.dto.PipelineChatCompletedEvent;
import com.captus.api.domain.collection.dto.PipelineClipCompletedEvent;
import com.captus.api.domain.collection.dto.PipelineClipPayload;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.entity.CollectionJobEventInbox;
import com.captus.api.domain.collection.metrics.CollectionMetrics;
import com.captus.api.domain.collection.repository.CollectionJobEventInboxRepository;
import com.captus.api.domain.collection.repository.CollectionJobRepository;
import com.captus.api.domain.collection.type.CollectionJobKind;
import com.captus.api.domain.collection.type.CollectionJobProgressStage;
import com.captus.api.domain.collection.type.CollectionJobStatus;
import com.captus.api.domain.stream.service.VodStreamProvisioner;
import jakarta.persistence.EntityNotFoundException;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class CollectionJobEventService {

    private final CollectionJobRepository jobRepository;
    private final CollectionJobEventInboxRepository inboxRepository;
    private final CollectionJobClipService clipService;
    private final VodStreamProvisioner streamProvisioner;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final CollectionMetrics collectionMetrics;

    public CollectionJobEventService(
            CollectionJobRepository jobRepository,
            CollectionJobEventInboxRepository inboxRepository,
            CollectionJobClipService clipService,
            VodStreamProvisioner streamProvisioner,
            ObjectMapper objectMapper,
            Clock clock,
            CollectionMetrics collectionMetrics) {
        this.jobRepository = jobRepository;
        this.inboxRepository = inboxRepository;
        this.clipService = clipService;
        this.streamProvisioner = streamProvisioner;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.collectionMetrics = collectionMetrics;
    }

    @Transactional
    public void applyLifecycle(CollectionJobEventMessage event) {
        if (inboxRepository.existsById(event.eventId())) {
            return;
        }
        CollectionJob job = collectionJob(event.jobId());
        if (inboxRepository.existsById(event.eventId())
                || !job.acceptsAttempt(event.attemptId(), clock.instant(), false)) {
            return;
        }
        CollectionJobKind eventJobKind = eventJobKind(event.eventType());
        requireJobKind(job, eventJobKind);
        validateEcho(job, event.payload());
        CollectionJobStatus previousStatus = job.getStatus();
        switch (event.eventType()) {
            case "chat.job.accepted", "clip.job.accepted" ->
                    job.accept(event.occurredAt());
            case "chat.job.stage", "clip.job.stage" ->
                    applyStage(job, event, eventJobKind);
            case "chat.job.failed", "clip.job.failed" ->
                    applyFailure(job, event);
            default -> throw new IllegalArgumentException(
                    "unsupported lifecycle event: " + event.eventType());
        }
        collectionMetrics.recordTerminalTransition(job, previousStatus);
        recordInbox(event);
    }

    @Transactional
    public boolean beginChatCompletion(CollectionJobEventMessage event) {
        return beginChatAnalysis(event, CollectionJobKind.CHAT);
    }

    @Transactional
    public boolean beginClipChatAnalysis(CollectionJobEventMessage event) {
        return beginChatAnalysis(event, CollectionJobKind.CLIP);
    }

    private boolean beginChatAnalysis(
            CollectionJobEventMessage event, CollectionJobKind jobKind) {
        if (inboxRepository.existsById(event.eventId())) {
            return false;
        }
        CollectionJob job = collectionJob(event.jobId());
        if (inboxRepository.existsById(event.eventId())
                || !job.acceptsAttempt(event.attemptId(), clock.instant(), true)) {
            return false;
        }
        requireJobKind(job, jobKind);
        validateEcho(job, event.payload());
        job.beginAnalysis(event.occurredAt());
        return true;
    }

    @Transactional
    public void completeChatWithoutAnalysis(
            CollectionJobEventMessage message, PipelineChatCompletedEvent event) {
        if (inboxRepository.existsById(message.eventId())) {
            return;
        }
        CollectionJob job = collectionJob(message.jobId());
        requireJobKind(job, CollectionJobKind.CHAT);
        validateEcho(job, message.payload());
        validatePlatform(job, event.platform());
        provisionStream(job, event.broadcast());
        CollectionJobStatus previousStatus = job.getStatus();
        job.completeEvent(message.occurredAt());
        collectionMetrics.recordTerminalTransition(job, previousStatus);
        recordInbox(message);
    }

    @Transactional
    public boolean completeClip(
            CollectionJobEventMessage message,
            PipelineClipCompletedEvent event) {
        if (inboxRepository.existsById(message.eventId())) {
            return false;
        }
        CollectionJob job = collectionJob(message.jobId());
        if (inboxRepository.existsById(message.eventId())
                || !job.acceptsAttempt(message.attemptId(), clock.instant(), false)) {
            return false;
        }
        requireJobKind(job, CollectionJobKind.CLIP);
        validateEcho(job, message.payload());
        validatePlatform(job, event.platform());
        provisionStream(job, event.broadcast());
        clipService.upsert(job, event.clips());
        if (job.getCurrentExecution() != null) {
            job.getCurrentExecution().succeed(clock.instant());
        }
        CollectionJobStatus previousStatus = job.getStatus();
        if (hasCompletedChatAnalysis(job)) {
            job.completeEvent(message.occurredAt());
        } else {
            job.beginAnalysis(message.occurredAt());
        }
        collectionMetrics.recordTerminalTransition(job, previousStatus);
        recordInbox(message);
        return job.getStatus() == CollectionJobStatus.SUCCESS;
    }

    @Transactional
    public void recordProcessed(CollectionJobEventMessage event) {
        CollectionJob job = collectionJob(event.jobId());
        boolean completedCurrentAttempt = job.getStatus() == CollectionJobStatus.SUCCESS
                && Objects.equals(job.getCurrentAttemptId(), event.attemptId());
        if ((!job.acceptsAttempt(event.attemptId(), clock.instant(), true) && !completedCurrentAttempt)
                || inboxRepository.existsById(event.eventId())) {
            return;
        }
        recordInbox(event);
    }

    @Transactional
    public void failEventHandling(UUID jobId, UUID attemptId, String eventType, String errorMessage) {
        CollectionJob job = jobRepository.findByIdForUpdate(jobId).orElse(null);
        if (job == null || job.isTerminal()
                || !job.acceptsAttempt(attemptId, clock.instant(),
                        "clip.job.chat-ready".equals(eventType))) {
            return;
        }
        if (job.getCurrentExecution() != null
                && job.getCurrentExecution().isActiveAt(clock.instant())) {
            job.getCurrentExecution().fail(clock.instant());
        }
        CollectionJobStatus previousStatus = job.getStatus();
        job.fail(
                "event_consumer_failed",
                errorMessage,
                clock.instant());
        collectionMetrics.recordTerminalTransition(job, previousStatus);
    }

    private void applyStage(
            CollectionJob job,
            CollectionJobEventMessage event,
            CollectionJobKind eventJobKind) {
        CollectionJobProgressStage stage =
                parseStage(requiredText(event.payload(), "stage"));
        if (eventJobKind == CollectionJobKind.CHAT
                && stage != CollectionJobProgressStage.COLLECTING) {
            throw new IllegalArgumentException("chat job supports COLLECTING stage only");
        }
        int done = requiredInt(event.payload(), "done");
        int total = requiredInt(event.payload(), "total");
        if (done < 0 || total < 0 || done > total) {
            throw new IllegalArgumentException("invalid collection job progress");
        }
        job.progress(stage, done, total, event.occurredAt());
        JsonNode clip = event.payload().get("clip");
        if (clip != null && !clip.isNull()) {
            if (eventJobKind != CollectionJobKind.CLIP
                    || stage != CollectionJobProgressStage.PROCESSING) {
                throw new IllegalArgumentException(
                        "clip result requires clip PROCESSING stage");
            }
            clipService.upsert(job, List.of(convertClip(clip)));
        }
    }

    private void applyFailure(CollectionJob job, CollectionJobEventMessage event) {
        if (job.getStatus() == CollectionJobStatus.SUCCESS
                || job.getStatus() == CollectionJobStatus.FAILED) {
            return;
        }
        if (job.getCurrentExecution() != null) {
            job.getCurrentExecution().fail(clock.instant());
        }
        job.fail(
                requiredText(event.payload(), "error_code"),
                requiredText(event.payload(), "message"),
                event.occurredAt());
    }

    private CollectionJob collectionJob(UUID jobId) {
        return jobRepository
                .findByIdForUpdate(jobId)
                .orElseThrow(
                        () ->
                                new EntityNotFoundException(
                                        "Collection job not found: " + jobId));
    }

    private void requireJobKind(CollectionJob job, CollectionJobKind eventJobKind) {
        if (job.getJobKind() != eventJobKind) {
            throw new IllegalArgumentException(
                    "event does not match collection job kind");
        }
    }

    private CollectionJobKind eventJobKind(String eventType) {
        if (eventType.startsWith("chat.job.")) {
            return CollectionJobKind.CHAT;
        }
        if (eventType.startsWith("clip.job.")) {
            return CollectionJobKind.CLIP;
        }
        throw new IllegalArgumentException("unsupported collection job event type");
    }

    private void validateEcho(CollectionJob job, JsonNode payload) {
        JsonNode contentMode = payload.get("content_mode");
        if (contentMode != null
                && !job.getType().name().equals(requiredText(payload, "content_mode"))) {
            throw new IllegalArgumentException("event content_mode does not match collection job");
        }
        JsonNode videoUrl = payload.get("video_url");
        if (videoUrl != null
                && !job.getTargetUrl().equals(requiredText(payload, "video_url"))) {
            throw new IllegalArgumentException("event video_url does not match collection job");
        }
        JsonNode platform = payload.get("platform");
        if (platform != null) {
            validatePlatform(job, requiredText(payload, "platform"));
        }
    }

    private void validatePlatform(CollectionJob job, String platform) {
        if (!job.getPlatform()
                .name()
                .toLowerCase(Locale.ROOT)
                .equals(platform.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("event platform does not match collection job");
        }
    }

    private boolean hasCompletedChatAnalysis(CollectionJob job) {
        return job.hasCompletedChatAnalysis();
    }

    private void provisionStream(
            CollectionJob job, PipelineBroadcastPayload broadcast) {
        if (broadcast == null) {
            return;
        }
        streamProvisioner.provision(
                job.getPlatform(),
                job.getTargetId(),
                broadcast.toVodStreamMetadata());
    }

    private PipelineClipPayload convertClip(JsonNode clip) {
        try {
            return objectMapper.treeToValue(clip, PipelineClipPayload.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("clip event conversion failed", exception);
        }
    }

    private void recordInbox(CollectionJobEventMessage event) {
        inboxRepository.save(
                CollectionJobEventInbox.builder()
                        .eventId(event.eventId())
                        .collectionJobId(event.jobId())
                        .eventType(event.eventType())
                        .attemptId(event.attemptId())
                        .processedAt(clock.instant())
                        .build());
    }

    private CollectionJobProgressStage parseStage(String stage) {
        try {
            return CollectionJobProgressStage.valueOf(stage);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("unsupported collection job stage: " + stage, exception);
        }
    }

    private String requiredText(JsonNode payload, String name) {
        JsonNode value = payload.get(name);
        if (value == null || !value.isTextual() || value.asString().isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value.asString();
    }

    private int requiredInt(JsonNode payload, String name) {
        JsonNode value = payload.get(name);
        if (value == null || !value.isIntegralNumber()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value.asInt();
    }
}
