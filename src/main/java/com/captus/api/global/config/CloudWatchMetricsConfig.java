package com.captus.api.global.config;

import io.micrometer.cloudwatch2.CloudWatchConfig;
import io.micrometer.cloudwatch2.CloudWatchMeterRegistry;
import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.cloudwatch.CloudWatchAsyncClient;

/**
 * ECS 오토스케일링 알람용으로 CLIP 작업 수 게이지만 CloudWatch에 내보낸다. 커스텀 지표는 시계열마다
 * 과금되므로 나머지(CHAT·JVM·HTTP 등)는 내보내지 않는다. 리전과 자격 증명은 AWS SDK 기본 체인
 * (AWS_REGION 환경 변수, 인스턴스 역할)을 따른다.
 */
@Configuration
@ConditionalOnProperty("app.metrics.cloudwatch.enabled")
public class CloudWatchMetricsConfig {

    static final String EXPORTED_METER = "captus.api.jobs.current";
    static final String EXPORTED_KIND = "CLIP";

    @Bean
    CloudWatchAsyncClient cloudWatchAsyncClient() {
        return CloudWatchAsyncClient.create();
    }

    @Bean
    CloudWatchMeterRegistry cloudWatchMeterRegistry(
            Clock clock, CloudWatchAsyncClient cloudWatchAsyncClient) {
        CloudWatchConfig config =
                key ->
                        switch (key) {
                            case "cloudwatch.namespace" -> "Captus/Api";
                            case "cloudwatch.step" -> "PT1M";
                            default -> null;
                        };
        CloudWatchMeterRegistry registry =
                new CloudWatchMeterRegistry(config, clock, cloudWatchAsyncClient);
        registry.config()
                .meterFilter(
                        MeterFilter.denyUnless(
                                id ->
                                        id.getName().equals(EXPORTED_METER)
                                                && EXPORTED_KIND.equals(id.getTag("kind"))));
        return registry;
    }
}
