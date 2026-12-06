package com.captus.api.domain.collection.service;

import com.captus.api.domain.channel.type.StreamingPlatform;
import com.captus.api.domain.collection.type.CollectionType;
import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class CollectionTargetParser {

    private static final Pattern CHZZK_VOD_PATH =
            Pattern.compile("/video/(?<videoId>[0-9]+)/?");
    private static final Pattern SOOP_VOD_PATH =
            Pattern.compile("/player/(?<videoId>[0-9]+)/?");

    public CollectionTarget parse(String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("url must not be blank");
        }
        String normalizedUrl = url.strip();
        URI uri = parseUri(normalizedUrl);
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null
                || host == null
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("unsupported collection url");
        }

        String normalizedHost = host.toLowerCase(Locale.ROOT);
        String path = uri.getRawPath();
        CollectionTarget target =
                switch (normalizedHost) {
                    case "chzzk.naver.com", "m.chzzk.naver.com" -> parseChzzk(path);
                    case "vod.sooplive.com" -> parseSoopVod(path, normalizedUrl);
                    default -> null;
                };
        if (target == null) {
            throw new IllegalArgumentException("unsupported collection url");
        }
        return target;
    }

    private URI parseUri(String url) {
        try {
            return URI.create(url);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("unsupported collection url", exception);
        }
    }

    private CollectionTarget parseChzzk(String path) {
        Matcher vodMatcher = CHZZK_VOD_PATH.matcher(path);
        if (vodMatcher.matches()) {
            return new CollectionTarget(
                    CollectionType.VOD,
                    StreamingPlatform.CHZZK,
                    vodMatcher.group("videoId"),
                    "https://chzzk.naver.com/video/"
                            + vodMatcher.group("videoId"));
        }
        return null;
    }

    private CollectionTarget parseSoopVod(String path, String url) {
        Matcher matcher = SOOP_VOD_PATH.matcher(path);
        if (!matcher.matches()) {
            return null;
        }
        return new CollectionTarget(
                CollectionType.VOD,
                StreamingPlatform.SOOP,
                matcher.group("videoId"),
                url);
    }
}
