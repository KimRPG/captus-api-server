package com.captus.api.domain.user.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

class OauthConfigurationResourceTest {

    @Test
    void applicationOptionallyImportsLocalOauthSecretConfig() {
        Properties properties = loadYaml("application.yaml");

        assertThat(properties)
                .containsEntry(
                        "spring.config.import[0]", "optional:classpath:application-secret.yaml")
                .containsEntry(
                        "spring.config.import[1]", "optional:file:./.env[.properties]");
    }

    @Test
    void gitIgnoresLocalOauthSecretConfig() throws IOException {
        assertThat(Files.readAllLines(Path.of(".gitignore")))
                .contains("/src/main/resources/application-secret.yaml");
    }

    @Test
    void applicationConfiguresDevelopmentSessionCookie() {
        Properties properties = loadYaml("application.yaml");

        assertThat(properties)
                .containsEntry("server.servlet.session.timeout", "24h")
                .containsEntry("server.servlet.session.cookie.same-site", "lax")
                .containsEntry("server.servlet.session.cookie.path", "/");
        assertThat(properties.get("server.servlet.session.cookie.http-only")).isEqualTo(true);
        assertThat(properties.get("server.servlet.session.cookie.secure")).isEqualTo(false);
    }

    @Test
    void productionConfigOverridesOnlySessionCookieSecurity() {
        Properties properties = loadYaml("application-prod.yaml");

        assertThat(properties.get("server.servlet.session.cookie.secure")).isEqualTo(true);
        assertThat(properties.keySet())
                .filteredOn(
                        propertyName ->
                                propertyName.toString().startsWith("server.servlet.session"))
                .containsExactly("server.servlet.session.cookie.secure");
    }

    private Properties loadYaml(String resourceName) {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new ClassPathResource(resourceName));
        return factory.getObject();
    }
}
