package com.captus.api.domain.channelmonitor.service;

import java.time.Instant;
import java.util.List;

public record ChannelVideoPage(List<Video> videos, boolean hasNext, Instant newestPublishedAt) {

    public record Video(String id, String title, String url, Instant publishedAt, boolean ready,
            String thumbnailUrl, Long durationSeconds, Long viewCount, String channelName, Boolean adult) {

        public Video(String id, String title, String url, Instant publishedAt, boolean ready) {
            this(id, title, url, publishedAt, ready, null, null, null, null, null);
        }
    }
}
