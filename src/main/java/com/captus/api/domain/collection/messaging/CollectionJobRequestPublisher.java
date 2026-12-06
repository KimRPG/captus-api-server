package com.captus.api.domain.collection.messaging;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.dto.PipelineJobRequest;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class CollectionJobRequestPublisher {

    private final ConfirmedQueuePublisher publisher;
    private final CollectionMessagingProperties properties;
    private final PipelineJobRequestFactory requestFactory;
    private final ObjectMapper objectMapper;

    public CollectionJobRequestPublisher(
            ConfirmedQueuePublisher publisher,
            CollectionMessagingProperties properties,
            PipelineJobRequestFactory requestFactory,
            ObjectMapper objectMapper) {
        this.publisher = publisher;
        this.properties = properties;
        this.requestFactory = requestFactory;
        this.objectMapper = objectMapper;
    }

    public CompletableFuture<Void> publish(CollectionJob job) {
        PipelineJobRequest request = requestFactory.create(job);
        Message message =
                MessageBuilder.withBody(serialize(request).getBytes(StandardCharsets.UTF_8))
                        .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                        .setContentEncoding(StandardCharsets.UTF_8.name())
                        .setCorrelationId(job.getId().toString())
                        .build();
        return publisher.send(queue(job.getJobKind()), message);
    }

    private String queue(CollectionJobKind jobKind) {
        return jobKind == CollectionJobKind.CHAT
                ? properties.queues().chatRequest()
                : properties.queues().clipRequest();
    }

    private String serialize(PipelineJobRequest request) {
        try {
            return objectMapper.writeValueAsString(request);
        } catch (JacksonException exception) {
            throw new IllegalStateException("pipeline job request serialization failed", exception);
        }
    }
}
