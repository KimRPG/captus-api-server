package com.captus.api.domain.collection.messaging;

import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.AmqpMessageReturnedException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.AmqpNackReceivedException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ConfirmedQueuePublisher {

    private final RabbitTemplate rabbitTemplate;

    public CompletableFuture<Void> send(String queue, Message message) {
        CorrelationData correlation = new CorrelationData();
        rabbitTemplate.send("", queue, message, correlation);
        // 브로커가 publisher confirm 을 돌려줘야 발행 성공이다. 라우팅되지 않은 메시지는 ack 전에 반송된다.
        return correlation
                .getFuture()
                .thenApply(
                        confirm -> {
                            if (correlation.getReturned() != null) {
                                throw new AmqpMessageReturnedException(
                                        "message was not routed to " + queue,
                                        correlation.getReturned());
                            }
                            if (!confirm.ack()) {
                                throw new AmqpNackReceivedException(
                                        "broker rejected message to " + queue + ": " + confirm.reason(),
                                        message);
                            }
                            return null;
                        });
    }
}
