package com.captus.api.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.micrometer.cloudwatch2.CloudWatchMeterRegistry;
import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cloudwatch.CloudWatchAsyncClient;

class CloudWatchMetricsConfigTest {

    @Test
    void exportsOnlyClipCurrentJobGauge() {
        CloudWatchMeterRegistry registry =
                new CloudWatchMetricsConfig()
                        .cloudWatchMeterRegistry(Clock.SYSTEM, mock(CloudWatchAsyncClient.class));

        Gauge.builder("captus.api.jobs.current", () -> 1)
                .tag("kind", "CLIP")
                .tag("status", "QUEUED")
                .register(registry);
        Gauge.builder("captus.api.jobs.current", () -> 1)
                .tag("kind", "CHAT")
                .tag("status", "QUEUED")
                .register(registry);
        Gauge.builder("jvm.memory.used", () -> 1).register(registry);
        registry.counter("captus.api.collection.requests").increment();

        assertThat(registry.getMeters())
                .extracting(meter -> meter.getId().getName())
                .containsExactly("captus.api.jobs.current");
        assertThat(registry.getMeters())
                .extracting(Meter::getId)
                .allSatisfy(
                        id -> {
                            assertThat(id.getTag("kind")).isEqualTo("CLIP");
                            assertThat(id.getTag("status")).isEqualTo("QUEUED");
                        });
        registry.close();
    }
}
