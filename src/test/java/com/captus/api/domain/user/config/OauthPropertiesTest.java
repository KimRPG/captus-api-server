package com.captus.api.domain.user.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.TestConfiguration;

class OauthPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(BindingConfiguration.class)
            .withPropertyValues(
                    "app.oauth.frontend-origin=https://frontend.example.com",
                    "app.oauth.success-redirect-uri=https://frontend.example.com/oauth/success",
                    "app.oauth.failure-redirect-uri=https://frontend.example.com/oauth/failure",
                    "app.oauth.chzzk.client-id=chzzk-client-id",
                    "app.oauth.chzzk.client-secret=chzzk-client-secret",
                    "app.oauth.chzzk.callback-uri=https://api.example.com/chzzk/callback",
                    "app.oauth.kakao.client-id=kakao-client-id",
                    "app.oauth.kakao.client-secret=kakao-client-secret",
                    "app.oauth.kakao.callback-uri=https://api.example.com/kakao/callback");

    @Test
    void bindsOauthSettingsUsingRelaxedPropertyNames() {
        contextRunner.run(context -> {
            var properties = context.getBean(OauthProperties.class);
            assertThat(properties.frontendOrigin()).isEqualTo("https://frontend.example.com");
            assertThat(properties.successRedirectUri())
                    .isEqualTo(URI.create("https://frontend.example.com/oauth/success"));
            assertThat(properties.failureRedirectUri())
                    .isEqualTo(URI.create("https://frontend.example.com/oauth/failure"));
            assertThat(properties.chzzk().clientId()).isEqualTo("chzzk-client-id");
            assertThat(properties.chzzk().clientSecret()).isEqualTo("chzzk-client-secret");
            assertThat(properties.chzzk().callbackUri())
                    .isEqualTo(URI.create("https://api.example.com/chzzk/callback"));
            assertThat(properties.kakao().clientId()).isEqualTo("kakao-client-id");
            assertThat(properties.kakao().clientSecret()).isEqualTo("kakao-client-secret");
            assertThat(properties.kakao().callbackUri())
                    .isEqualTo(URI.create("https://api.example.com/kakao/callback"));
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OauthProperties.class)
    static class BindingConfiguration {}
}
