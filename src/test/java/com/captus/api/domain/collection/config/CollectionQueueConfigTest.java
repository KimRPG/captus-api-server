package com.captus.api.domain.collection.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;

class CollectionQueueConfigTest {

    private final CollectionMessagingProperties properties =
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
    private final CollectionQueueConfig config = new CollectionQueueConfig();

    @Test
    void declaresDurableQueuesWithoutArgumentsSharedWithPipeline() {
        List<Queue> queues =
                List.of(
                        config.chatJobRequestQueue(properties),
                        config.chatJobEventQueue(properties),
                        config.clipJobRequestQueue(properties),
                        config.clipJobEventQueue(properties),
                        config.collectionChatAnalysisQueue(properties),
                        config.collectionJobEventDlq(properties));

        assertThat(queues)
                .extracting(Queue::getName)
                .containsExactly(
                        "chat.job.request",
                        "chat.job.event",
                        "clip.job.request",
                        "clip.job.event",
                        "collection.chat.analysis",
                        "collection.job.event.dlq");
        assertThat(queues)
                .allSatisfy(
                        queue -> {
                            assertThat(queue.isDurable()).isTrue();
                            assertThat(queue.isExclusive()).isFalse();
                            assertThat(queue.isAutoDelete()).isFalse();
                            assertThat(queue.getArguments()).isEmpty();
                        });
    }
}
