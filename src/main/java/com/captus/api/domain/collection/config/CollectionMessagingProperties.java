package com.captus.api.domain.collection.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.collection.messaging")
public record CollectionMessagingProperties(
        Queues queues,
        Duration reconcileInterval,
        Duration publishRetryAfter,
        Duration staleJobAfter,
        int maxDispatchAttempts) {

    public CollectionMessagingProperties {
        if (queues == null) {
            throw new IllegalArgumentException("collection RabbitMQ queues must be configured");
        }
        if (reconcileInterval == null
                || reconcileInterval.isZero()
                || reconcileInterval.isNegative()) {
            throw new IllegalArgumentException(
                    "collection messaging reconcile interval must be positive");
        }
        if (publishRetryAfter == null
                || publishRetryAfter.isZero()
                || publishRetryAfter.isNegative()) {
            throw new IllegalArgumentException(
                    "collection messaging publish retry delay must be positive");
        }
        if (staleJobAfter == null
                || staleJobAfter.isZero()
                || staleJobAfter.isNegative()) {
            throw new IllegalArgumentException(
                    "collection messaging stale job delay must be positive");
        }
        if (maxDispatchAttempts < 1) {
            throw new IllegalArgumentException(
                    "collection messaging max dispatch attempts must be positive");
        }
    }

    public record Queues(
            String chatRequest,
            String chatEvent,
            String clipRequest,
            String clipEvent,
            String chatAnalysis,
            String eventDlq) {

        public Queues {
            if (chatRequest == null || chatRequest.isBlank()) {
                throw new IllegalArgumentException("chat request queue must be configured");
            }
            if (clipRequest == null || clipRequest.isBlank()) {
                throw new IllegalArgumentException("clip request queue must be configured");
            }
            if (chatEvent == null || chatEvent.isBlank()) {
                throw new IllegalArgumentException("chat event queue must be configured");
            }
            if (clipEvent == null || clipEvent.isBlank()) {
                throw new IllegalArgumentException("clip event queue must be configured");
            }
            if (chatAnalysis == null || chatAnalysis.isBlank()) {
                throw new IllegalArgumentException("chat analysis queue must be configured");
            }
            if (eventDlq == null || eventDlq.isBlank()) {
                throw new IllegalArgumentException("collection event DLQ must be configured");
            }
        }
    }
}
