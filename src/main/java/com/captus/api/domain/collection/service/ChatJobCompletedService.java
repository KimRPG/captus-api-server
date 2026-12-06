package com.captus.api.domain.collection.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.chat.service.analysis.vod.VodChatAnalysisRequest;
import com.captus.api.domain.chat.service.analysis.vod.VodChatAnalysisService;
import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.dto.PipelineBroadcastPayload;
import com.captus.api.domain.collection.dto.PipelineChatCompletedEvent;
import com.captus.api.domain.collection.dto.PipelineClipChatReadyEvent;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
public class ChatJobCompletedService {

    private final CollectionJobEventService eventService;
    private final VodChatAnalysisService analysisService;
    private final CollectionAnalysisCoordinator analysisCoordinator;
    private final ObjectMapper objectMapper;
    private final CollectionNotificationCoordinator notificationCoordinator;

    public void complete(CollectionJobEventMessage message) {
        PipelineChatCompletedEvent event = convert(message);
        if (event.s3Uri() == null || event.broadcast() == null) {
            eventService.completeChatWithoutAnalysis(message, event);
            notificationCoordinator.completed(message.jobId(), event.broadcast());
            return;
        }
        if (eventService.beginChatCompletion(message)) {
            analyze(message, analysisRequest(event.platform(), event.broadcast(), event.s3Uri(),
                    "chat completed"), event.broadcast());
        }
    }

    public void completeClipChat(CollectionJobEventMessage message) {
        PipelineClipChatReadyEvent event = convertClipChatReady(message);
        if (eventService.beginClipChatAnalysis(message)) {
            analyze(message, analysisRequest(event.platform(), event.broadcast(), event.s3Uri(),
                    "clip chat-ready"), event.broadcast());
        }
    }

    private void analyze(
            CollectionJobEventMessage message,
            VodChatAnalysisRequest request,
            PipelineBroadcastPayload broadcast) {
        UUID jobId = message.jobId();
        UUID attemptId = message.attemptId();
        UUID analysisJobId = analysisCoordinator.prepareVod(
                jobId, attemptId, () -> analysisService.prepare(request));
        if (analysisJobId == null) {
            return;
        }
        analysisService.analyze(analysisJobId, request,
                saveResult -> analysisCoordinator.saveVodAnalysis(jobId, attemptId, saveResult));
        if (analysisCoordinator.succeedVod(jobId, attemptId)) {
            notificationCoordinator.completed(jobId, broadcast);
        }
        eventService.recordProcessed(message);
    }

    private PipelineChatCompletedEvent convert(CollectionJobEventMessage message) {
        try {
            return objectMapper.treeToValue(
                    message.payload(), PipelineChatCompletedEvent.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "chat completed event conversion failed", exception);
        }
    }

    private PipelineClipChatReadyEvent convertClipChatReady(
            CollectionJobEventMessage message) {
        try {
            return objectMapper.treeToValue(
                    message.payload(), PipelineClipChatReadyEvent.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "clip chat-ready event conversion failed", exception);
        }
    }

    private VodChatAnalysisRequest analysisRequest(
            String platformValue,
            PipelineBroadcastPayload broadcast,
            String s3Uri,
            String eventName) {
        StreamingPlatform platform;
        try {
            platform =
                    StreamingPlatform.valueOf(
                            platformValue.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "unsupported " + eventName + " platform: " + platformValue,
                    exception);
        }
        return new VodChatAnalysisRequest(
                platform,
                broadcast.toChatBroadcastPayload(),
                s3Uri);
    }
}
