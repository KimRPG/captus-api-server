package com.captus.api.domain.collection.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

class WebexNotificationConfigurationTest {

    @Test
    void loadsWebexSettingsFromIgnoredDotEnv() throws IOException {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource("application.yaml"));
        Properties properties = factory.getObject();

        assertThat(properties)
                .containsEntry(
                        "spring.config.import[1]",
                        "optional:file:./.env[.properties]")
                .containsEntry(
                        "app.notification.webex.webhook-url",
                        "${WEBEX_COLLECTION_WEBHOOK_URL:}")
                .containsEntry(
                        "app.notification.webex.completion-timeout",
                        "${WEBEX_COLLECTION_COMPLETION_TIMEOUT:10m}");
        assertThat(Files.readAllLines(Path.of(".gitignore"))).contains("/.env");
    }
}
