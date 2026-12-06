package com.captus.api.domain.channelmonitor.service;

import com.captus.api.domain.collection.service.CollectionJobRequestDispatcher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.channel-monitor", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ChannelMonitorWorker {

    private static final int PAGES_PER_TICK = 20;
    private final ChannelMonitorService monitors;
    private final ChannelVideoClient videos;
    private final CollectionJobRequestDispatcher dispatcher;

    @Scheduled(fixedDelay = 60_000, scheduler = "channelMonitorScheduler")
    public void runOnce() {
        for (int page = 0; page < PAGES_PER_TICK; page++) {
            var claimed = monitors.claim();
            if (claimed.isEmpty()) break;
            var monitor = claimed.get();
            try {
                monitors.acceptPage(monitor, videos.fetch(monitor.platform(), monitor.platformChannelId(), monitor.scanPage()));
            } catch (RuntimeException exception) {
                monitors.pollFailed(monitor);
                log.warn("Channel lookup failed monitor={} cause={}", monitor.id(), exception.getClass().getSimpleName());
            }
        }
        for (Long id : monitors.pending()) {
            try {
                var result = monitors.submit(id);
                // The transaction has committed before publishing to the existing RabbitMQ pipeline.
                if (result.isPresent() && !result.get().reused()) dispatcher.dispatch(result.get().job());
            } catch (RuntimeException exception) {
                monitors.failed(id);
                log.warn("Automatic analysis request failed video={} cause={}", id, exception.getClass().getSimpleName());
            }
        }
    }
}
