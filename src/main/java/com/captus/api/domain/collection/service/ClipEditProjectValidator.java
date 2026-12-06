package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class ClipEditProjectValidator {

    private static final int SCHEMA_VERSION = 1;
    private static final int MAX_TRACKS = 100;
    private static final int MAX_CLIPS = 5_000;
    private static final int MAX_TEXT_LENGTH = 5_000;

    private final ObjectMapper objectMapper;

    public void validate(Map<String, Object> project) {
        require(project != null);
        validateDocumentSize(project);
        require(requiredLong(project, "version") == SCHEMA_VERSION);

        Map<?, ?> canvas = requiredObject(project, "canvas");
        require(requiredLong(canvas, "width") > 0);
        require(requiredLong(canvas, "height") > 0);
        require(requiredLong(canvas, "fps") > 0);

        long durationMs = requiredLong(project, "durationMs");
        require(durationMs > 0);
        Map<String, Long> assetDurations = validateAssets(requiredObject(project, "assets"));
        validateTracks(requiredArray(project, "tracks"), durationMs, assetDurations);
        if (project.containsKey("sourceRange")) {
            Map<?, ?> archive = requiredObject(project, "sourceRange");
            requiredText(archive, "clipId");
            Long sourceDuration = assetDurations.get(requiredText(archive, "assetId"));
            require(sourceDuration != null);
            List<?> tracks = requiredArray(archive, "tracks");
            validateTracks(tracks, sourceDuration, assetDurations);
            for (Object value : tracks) {
                Map<?, ?> track = requiredObject(value);
                require("text".equals(requiredKind(track)));
                long previousEnd = 0;
                for (Object item : requiredArray(track, "clips")) {
                    Map<?, ?> clip = requiredObject(item);
                    require(requiredLong(clip, "startMs") >= previousEnd);
                    previousEnd = requiredLong(clip, "endMs");
                }
            }
        }
    }

    private Map<String, Long> validateAssets(Map<?, ?> assets) {
        require(!assets.isEmpty());
        Map<String, Long> assetDurations = new HashMap<>();
        for (Map.Entry<?, ?> entry : assets.entrySet()) {
            require(entry.getKey() instanceof String && !((String) entry.getKey()).isBlank());
            String key = (String) entry.getKey();
            require(entry.getValue() instanceof Map<?, ?>);
            Map<?, ?> asset = (Map<?, ?>) entry.getValue();
            require(key.equals(requiredText(asset, "id")));
            require("video".equals(requiredText(asset, "kind")));
            requireSafeRelativeUrl(requiredText(asset, "url"));
            long durationMs = requiredLong(asset, "durationMs");
            require(durationMs > 0);
            require(requiredLong(asset, "width") > 0);
            require(requiredLong(asset, "height") > 0);
            assetDurations.put(key, durationMs);
        }
        return assetDurations;
    }

    private void validateTracks(
            List<?> tracks, long durationMs, Map<String, Long> assetDurations) {
        require(!tracks.isEmpty() && tracks.size() <= MAX_TRACKS);
        Set<String> trackIds = new HashSet<>();
        Set<String> clipIds = new HashSet<>();
        int clipCount = 0;
        for (Object value : tracks) {
            require(value instanceof Map<?, ?>);
            Map<?, ?> track = (Map<?, ?>) value;
            String trackId = requiredText(track, "id");
            require(trackIds.add(trackId));
            String trackKind = requiredKind(track);
            optionalBoolean(track, "hidden");
            List<?> clips = requiredArray(track, "clips");
            clipCount += clips.size();
            require(clipCount <= MAX_CLIPS);
            for (Object clipValue : clips) {
                validateClip(
                        requiredObject(clipValue),
                        trackKind,
                        durationMs,
                        assetDurations,
                        clipIds);
            }
        }
    }

    private void validateClip(
            Map<?, ?> clip,
            String trackKind,
            long durationMs,
            Map<String, Long> assetDurations,
            Set<String> clipIds) {
        require(clipIds.add(requiredText(clip, "id")));
        String kind = requiredKind(clip);
        require(kind.equals(trackKind));
        long startMs = requiredLong(clip, "startMs");
        long endMs = requiredLong(clip, "endMs");
        require(startMs >= 0 && startMs < endMs && endMs <= durationMs);
        validatePlace(requiredObject(clip, "place"));

        if ("video".equals(kind)) {
            String assetId = requiredText(clip, "assetId");
            Long assetDurationMs = assetDurations.get(assetId);
            require(assetDurationMs != null);
            long sourceInMs = requiredLong(clip, "sourceInMs");
            require(sourceInMs >= 0);
            require(sourceInMs <= assetDurationMs - (endMs - startMs));
            return;
        }

        Object text = clip.get("text");
        require(text instanceof String && ((String) text).length() <= MAX_TEXT_LENGTH);
        requiredText(clip, "styleId");
        Object style = clip.get("style");
        require(style == null || style instanceof Map<?, ?>);
    }

    private void validatePlace(Map<?, ?> place) {
        double x = requiredDouble(place, "x");
        double y = requiredDouble(place, "y");
        double width = requiredDouble(place, "w");
        double height = requiredDouble(place, "h");
        require(x >= 0 && y >= 0 && width > 0 && height > 0);
        require(x + width <= 1.000_001 && y + height <= 1.000_001);
    }

    private String requiredKind(Map<?, ?> value) {
        String kind = requiredText(value, "kind");
        require("video".equals(kind) || "text".equals(kind));
        return kind;
    }

    private void requireSafeRelativeUrl(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        require(!uri.isAbsolute());
        require(!value.startsWith("/") && !value.contains(".."));
    }

    private Map<?, ?> requiredObject(Map<?, ?> parent, String name) {
        return requiredObject(parent.get(name));
    }

    private Map<?, ?> requiredObject(Object value) {
        require(value instanceof Map<?, ?>);
        return (Map<?, ?>) value;
    }

    private List<?> requiredArray(Map<?, ?> parent, String name) {
        Object value = parent.get(name);
        require(value instanceof List<?>);
        return (List<?>) value;
    }

    private String requiredText(Map<?, ?> parent, String name) {
        Object value = parent.get(name);
        require(value instanceof String && !((String) value).isBlank());
        return (String) value;
    }

    private long requiredLong(Map<?, ?> parent, String name) {
        Object value = parent.get(name);
        require(value instanceof Number);
        Number number = (Number) value;
        double doubleValue = number.doubleValue();
        require(Double.isFinite(doubleValue) && doubleValue == Math.rint(doubleValue));
        return number.longValue();
    }

    private double requiredDouble(Map<?, ?> parent, String name) {
        Object value = parent.get(name);
        require(value instanceof Number);
        double result = ((Number) value).doubleValue();
        require(Double.isFinite(result));
        return result;
    }

    private void optionalBoolean(Map<?, ?> parent, String name) {
        Object value = parent.get(name);
        require(value == null || value instanceof Boolean);
    }

    private void validateDocumentSize(Map<String, Object> project) {
        try {
            require(objectMapper.writeValueAsBytes(project).length <= ClipEditDocumentLimits.MAX_DOCUMENT_BYTES);
        } catch (JacksonException exception) {
            throw invalid();
        }
    }

    private void require(boolean condition) {
        if (!condition) {
            throw invalid();
        }
    }

    private InvalidClipEditProjectException invalid() {
        return new InvalidClipEditProjectException();
    }
}
