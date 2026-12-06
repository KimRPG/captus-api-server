package com.captus.api.domain.collection.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.captus.api.domain.collection.config.CollectionMessagingProperties;
import com.captus.api.domain.collection.dto.PipelineJobRequest;
import com.captus.api.domain.collection.entity.CollectionJob;
import com.captus.api.domain.collection.type.CollectionJobKind;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.AmqpNackReceivedException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import tools.jackson.databind.ObjectMapper;

class CollectionJobRequestPublisherTest {

    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final PipelineJobRequestFactory requestFactory = mock(PipelineJobRequestFactory.class);
    private final ObjectMapper objectMapper = mock(ObjectMapper.class);
    private final CollectionJob job = mock(CollectionJob.class);
    private final UUID jobId = UUID.randomUUID();
    private CollectionJobRequestPublisher publisher;

    @BeforeEach
    void setUp() throws Exception {
        PipelineJobRequest request = mock(PipelineJobRequest.class);
        when(job.getId()).thenReturn(jobId);
        when(job.getJobKind()).thenReturn(CollectionJobKind.CHAT);
        when(requestFactory.create(job)).thenReturn(request);
        when(objectMapper.writeValueAsString(request)).thenReturn("{\"job_id\":\"job\"}");
        CollectionMessagingProperties properties =
                new CollectionMessagingProperties(
                        new CollectionMessagingProperties.Queues(
                                "chat.job.request",
                                "chat.job.event",
                                "clip.job.request",
                                "clip.job.event",
                                "collection.chat.analysis",
                                "collection.job.event.dlq"),
                        Duration.ofSeconds(30),
                        Duration.ofMinutes(1),
                        Duration.ofMinutes(15),
                        10);
        publisher =
                new CollectionJobRequestPublisher(
                        new ConfirmedQueuePublisher(rabbitTemplate), properties, requestFactory, objectMapper);
    }

    @Test
    void publishesJsonToRequestQueueWithJobIdAsCorrelationId() {
        confirmWith(true);

        publisher.publish(job).join();

        ArgumentCaptor<Message> message = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate)
                .send(eq(""), eq("chat.job.request"), message.capture(), any(CorrelationData.class));
        assertThat(new String(message.getValue().getBody(), StandardCharsets.UTF_8))
                .isEqualTo("{\"job_id\":\"job\"}");
        assertThat(message.getValue().getMessageProperties().getCorrelationId())
                .isEqualTo(jobId.toString());
        assertThat(message.getValue().getMessageProperties().getContentType())
                .isEqualTo("application/json");
    }

    @Test
    void failsWhenBrokerDoesNotConfirm() {
        confirmWith(false);

        assertThatThrownBy(() -> publisher.publish(job).join())
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(AmqpNackReceivedException.class);
    }

    private void confirmWith(boolean ack) {
        doAnswer(
                        invocation -> {
                            invocation
                                    .getArgument(3, CorrelationData.class)
                                    .getFuture()
                                    .complete(new CorrelationData.Confirm(ack, ack ? null : "nack"));
                            return null;
                        })
                .when(rabbitTemplate)
                .send(any(String.class), any(String.class), any(Message.class), any(CorrelationData.class));
    }
}
