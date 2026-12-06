package com.captus.api.domain.channelmonitor.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

@Component
public class ChannelVideoClient {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final RestClient client;

    @Autowired
    public ChannelVideoClient() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    ChannelVideoClient(RestClient client) {
        this.client = client;
    }

    public ChannelVideoPage fetch(StreamingPlatform platform, String channelId, int page) {
        return fetch(platform, channelId, page, false);
    }

    public ChannelVideoPage fetchRecentBroadcasts(StreamingPlatform platform, String channelId) {
        return fetch(platform, channelId, 0, true);
    }

    private ChannelVideoPage fetch(StreamingPlatform platform, String channelId, int page, boolean replaysOnly) {
        var builder = platform == StreamingPlatform.CHZZK
                ? UriComponentsBuilder.fromUriString("https://api.chzzk.naver.com")
                        .pathSegment("service", "v1", "channels", channelId, "videos")
                        .queryParam("sortType", "LATEST").queryParam("pagingType", "PAGE")
                        .queryParam("page", page).queryParam("size", 30)
                : UriComponentsBuilder.fromUriString("https://chapi.sooplive.com")
                        .pathSegment("api", channelId, "vods", "review")
                        .queryParam("page", page + 1).queryParam("orderby", "reg_date");
        if (platform == StreamingPlatform.CHZZK && replaysOnly) builder.queryParam("videoType", "REPLAY");
        URI uri = builder.build().encode().toUri();
        JsonNode root = client.get().uri(uri).header("User-Agent", "Mozilla/5.0")
                .retrieve().body(JsonNode.class);
        if (root == null) throw new IllegalStateException("Empty video list response");
        return platform == StreamingPlatform.CHZZK ? chzzk(root, channelId, page) : soop(root, channelId, page);
    }

    private ChannelVideoPage chzzk(JsonNode root, String channelId, int page) {
        JsonNode content = root.path("content");
        if (root.path("code").asInt() != 200 || !content.path("data").isArray()
                || content.path("page").asInt(-1) != page || !content.has("totalPages")) {
            throw new IllegalStateException("Invalid CHZZK video list response");
        }
        var videos = new ArrayList<ChannelVideoPage.Video>();
        Instant newest = null;
        for (JsonNode item : content.path("data")) {
            Instant published = item.path("publishDateAt").asLong(0) > 0
                    ? Instant.ofEpochMilli(item.path("publishDateAt").asLong())
                    : publishedAt(item.path("publishDate").asString(""));
            newest = newest == null || published.isAfter(newest) ? published : newest;
            if (!channelId.equals(item.path("channel").path("channelId").asString(""))) {
                throw new IllegalStateException("CHZZK channel mismatch");
            }
            if (!item.path("paidProductId").isMissingNode() && !item.path("paidProductId").isNull()) continue;
            if (!item.path("blindType").isMissingNode() && !item.path("blindType").isNull()) continue;
            String id = videoId(item.path("videoNo"));
            videos.add(new ChannelVideoPage.Video(id, item.path("videoTitle").asString(""),
                    "https://chzzk.naver.com/video/" + id, published,
                    item.path("duration").asLong(0) > 0 && !item.path("videoId").asString("").isBlank(),
                    thumbnail(item.path("thumbnailImageUrl")), number(item.path("duration")),
                    number(item.path("readCount")), item.path("channel").path("channelName").asString(null),
                    item.path("adult").isBoolean() ? item.path("adult").asBoolean() : null));
        }
        return page(videos, page + 1 < content.path("totalPages").asInt(), newest);
    }

    private ChannelVideoPage soop(JsonNode root, String channelId, int page) {
        JsonNode meta = root.path("meta");
        if (!root.path("data").isArray() || meta.path("current_page").asInt(-1) != page + 1
                || !meta.has("last_page")) {
            throw new IllegalStateException("Invalid SOOP video list response");
        }
        var videos = new ArrayList<ChannelVideoPage.Video>();
        Instant newest = null;
        for (JsonNode item : root.path("data")) {
            Instant published = publishedAt(item.path("reg_date").asString(""));
            newest = newest == null || published.isAfter(newest) ? published : newest;
            // The channel feed also includes fan-made clips owned by other accounts.
            if (!channelId.equals(item.path("user_id").asString(""))) continue;
            JsonNode video = item.path("ucc");
            if (item.path("auth_no").asInt() != 101 || video.path("paid_ppv").asBoolean(false)
                    || "Y".equals(item.path("copyright").path("del_flag").asString("N"))) continue;
            String id = videoId(item.path("title_no"));
            videos.add(new ChannelVideoPage.Video(id, item.path("title_name").asString(""),
                    "https://vod.sooplive.com/player/" + id, published,
                    "SUCCEED".equals(video.path("flag").asString(""))
                            && video.path("total_file_duration").asLong(0) > 0,
                    thumbnail(video.path("thumb")), durationSeconds(video.path("total_file_duration")),
                    number(item.path("count").path("read_cnt")), item.path("user_nick").asString(null),
                    soopAdult(video.path("grade"))));
        }
        return page(videos, page + 1 < meta.path("last_page").asInt(), newest);
    }

    private ChannelVideoPage page(ArrayList<ChannelVideoPage.Video> videos, boolean hasNext, Instant newest) {
        if (newest == null && hasNext) throw new IllegalStateException("Empty intermediate video page");
        return new ChannelVideoPage(videos, hasNext, newest);
    }

    private String videoId(JsonNode value) {
        String id = value.asString("");
        if (!id.matches("[0-9]+")) throw new IllegalStateException("Invalid video ID");
        return id;
    }

    private Long number(JsonNode value) {
        long number = value.asLong(-1);
        return number < 0 ? null : number;
    }

    private Boolean soopAdult(JsonNode grade) {
        return switch (grade.asString("")) {
            case "0" -> false;
            case "19" -> true;
            default -> null;
        };
    }

    private Long durationSeconds(JsonNode milliseconds) {
        Long value = number(milliseconds);
        return value == null ? null : value / 1000;
    }

    private String thumbnail(JsonNode value) {
        String url = value.asString("");
        if (url.startsWith("//")) return "https:" + url;
        return url.startsWith("https://") || url.startsWith("http://") ? url : null;
    }

    private Instant publishedAt(String value) {
        return LocalDateTime.parse(value, DATE_FORMAT).atZone(SEOUL).toInstant();
    }
}
