package com.captus.api.domain.channelmonitor.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.captus.api.domain.channelmonitor.service.ChannelMonitorService;
import com.captus.api.domain.channelmonitor.service.ChannelMonitorWorker;
import com.captus.api.domain.channelmonitor.service.ChannelVideoClient;
import com.captus.api.domain.collection.service.CollectionJobRequestDispatcher;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.scheduling.annotation.EnableScheduling;

class ChannelMonitorSchedulingTest {

    @Test
    void defaultApplicationConfigurationActuallyRunsTheScheduler() {
        var monitors = mock(ChannelMonitorService.class);
        runner(monitors).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ChannelMonitorWorker.class);
            verify(monitors, timeout(3000).atLeastOnce()).claim();
        });
    }

    @Test
    void explicitDisablePreventsScheduling() {
        var monitors = mock(ChannelMonitorService.class);
        runner(monitors).withPropertyValues("app.channel-monitor.enabled=false").run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(ChannelMonitorWorker.class);
            assertThat(context).doesNotHaveBean("channelMonitorScheduler");
            verifyNoInteractions(monitors);
        });
    }

    @Test
    void explicitEnableActuallyRunsTheScheduler() {
        var monitors = mock(ChannelMonitorService.class);
        runner(monitors).withPropertyValues("app.channel-monitor.enabled=true").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ChannelMonitorWorker.class);
            verify(monitors, timeout(3000).atLeastOnce()).claim();
        });
    }

    private ApplicationContextRunner runner(ChannelMonitorService monitors) {
        when(monitors.claim()).thenReturn(Optional.empty());
        when(monitors.pending()).thenReturn(List.of());
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(SchedulingConfiguration.class)
                .withBean(ChannelMonitorService.class, () -> monitors)
                .withBean(ChannelVideoClient.class, () -> mock(ChannelVideoClient.class))
                .withBean(CollectionJobRequestDispatcher.class, () -> mock(CollectionJobRequestDispatcher.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Import({ChannelMonitorConfig.class, ChannelMonitorWorker.class})
    static class SchedulingConfiguration {}
}
