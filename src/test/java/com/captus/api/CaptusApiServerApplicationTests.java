package com.captus.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class CaptusApiServerApplicationTests {

    @Test
    void collectionListenersStayStopped(@Autowired RabbitListenerEndpointRegistry registry) {
        assertThat(registry.getListenerContainers()).isNotEmpty().allMatch(container -> !container.isRunning());
    }

}
