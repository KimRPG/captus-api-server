package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.dto.CollectionJobEventMessage;
import com.captus.api.domain.collection.dto.PipelineClipCompletedEvent;
import com.captus.api.domain.collection.notification.CollectionNotificationCoordinator;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class ClipJobCompletedService {

    private final CollectionJobEventService eventService;
    private final ObjectMapper objectMapper;
    private final CollectionNotificationCoordinator notificationCoordinator;

    public ClipJobCompletedService(
            CollectionJobEventService eventService,
            ObjectMapper objectMapper,
            CollectionNotificationCoordinator notificationCoordinator) {
        this.eventService = eventService;
        this.objectMapper = objectMapper;
        this.notificationCoordinator = notificationCoordinator;
    }

    public void complete(CollectionJobEventMessage message) {
        PipelineClipCompletedEvent event = convert(message);
        if (eventService.completeClip(message, event)) {
            notificationCoordinator.completed(message.jobId(), event.broadcast());
        }
    }

    private PipelineClipCompletedEvent convert(CollectionJobEventMessage message) {
        try {
            return objectMapper.treeToValue(
                    message.payload(), PipelineClipCompletedEvent.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "clip completed event conversion failed", exception);
        }
    }
}
