package com.captus.api.domain.collection.config;

import com.captus.api.domain.collection.messaging.CollectionJobEventFailureRecoverer;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.amqp.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CollectionJobEventListenerConfig {

    public static final String FACTORY_BEAN_NAME =
            "collectionJobEventRabbitListenerContainerFactory";

    private static final long RETRY_INTERVAL_MILLIS = 1_000L;
    private static final int MAX_RETRIES = 2;

    @Bean(name = FACTORY_BEAN_NAME)
    SimpleRabbitListenerContainerFactory collectionJobEventRabbitListenerContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory,
            CollectionJobEventFailureRecoverer failureRecoverer) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setAdviceChain(
                RetryInterceptorBuilder.stateless()
                        .maxRetries(MAX_RETRIES)
                        .backOffOptions(RETRY_INTERVAL_MILLIS, 1.0, RETRY_INTERVAL_MILLIS)
                        .recoverer(failureRecoverer)
                        .build());
        // DLQ 발행 또는 DB 커밋에 실패하면 원본을 다시 전달받는다.
        factory.setDefaultRequeueRejected(true);
        return factory;
    }
}
