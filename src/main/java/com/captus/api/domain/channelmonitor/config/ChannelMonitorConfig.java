package com.captus.api.domain.channelmonitor.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@ConditionalOnProperty(prefix = "app.channel-monitor", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChannelMonitorConfig {

    @Bean
    ThreadPoolTaskScheduler channelMonitorScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("channel-monitor-");
        return scheduler;
    }
}
