package com.captus.api.domain.collection.config;

import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// 파이프라인도 같은 큐를 인자 없이 durable 로 선언한다 — 인자가 다르면 브로커가 선언을 거부한다.
@Configuration
public class CollectionQueueConfig {

    @Bean
    Queue chatJobRequestQueue(CollectionMessagingProperties properties) {
        return durableQueue(properties.queues().chatRequest());
    }

    @Bean
    Queue chatJobEventQueue(CollectionMessagingProperties properties) {
        return durableQueue(properties.queues().chatEvent());
    }

    @Bean
    Queue clipJobRequestQueue(CollectionMessagingProperties properties) {
        return durableQueue(properties.queues().clipRequest());
    }

    @Bean
    Queue clipJobEventQueue(CollectionMessagingProperties properties) {
        return durableQueue(properties.queues().clipEvent());
    }

    @Bean
    Queue collectionChatAnalysisQueue(CollectionMessagingProperties properties) {
        return durableQueue(properties.queues().chatAnalysis());
    }

    @Bean
    Queue collectionJobEventDlq(CollectionMessagingProperties properties) {
        return durableQueue(properties.queues().eventDlq());
    }

    private Queue durableQueue(String name) {
        return QueueBuilder.durable(name).build();
    }
}
