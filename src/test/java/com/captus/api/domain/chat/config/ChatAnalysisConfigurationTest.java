package com.captus.api.domain.chat.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;

class ChatAnalysisConfigurationTest {

    @Test
    void bindsVodAnalysisSettings() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(BindingConfiguration.class)
                .run(context -> {
                    var properties = context.getBean(ChatAnalysisProperties.class);
                    assertThat(properties.analysisVersion()).isEqualTo("v1");
                    assertThat(properties.windowSeconds()).isEqualTo(60);
                });
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1, 59, 61, 120})
    void rejectsWindowSecondsOtherThanSixty(int windowSeconds) {
        assertThatThrownBy(() -> new ChatAnalysisProperties("v1", windowSeconds))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ChatAnalysisProperties.class)
    static class BindingConfiguration {}
}
