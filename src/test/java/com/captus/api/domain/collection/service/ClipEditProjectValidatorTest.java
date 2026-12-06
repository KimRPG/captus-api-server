package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ClipEditProjectValidatorTest {

    private final ClipEditProjectValidator validator =
            new ClipEditProjectValidator(new ObjectMapper());

    @Test
    void acceptsValidProject() {
        assertThatCode(() -> validator.validate(project(10_000)))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsClipOutsideProjectDuration() {
        assertThatThrownBy(() -> validator.validate(project(10_001)))
                .isInstanceOf(InvalidClipEditProjectException.class);
    }

    @Test
    void acceptsProjectUpToFourMegabytes() {
        Map<String, Object> largeProject = new HashMap<>(project(10_000));
        largeProject.put("padding", "x".repeat(4_000_000));

        assertThatCode(() -> validator.validate(largeProject))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsProjectLargerThanFourMegabytes() {
        Map<String, Object> oversizedProject = new HashMap<>(project(10_000));
        oversizedProject.put("padding", "x".repeat(4_194_304));

        assertThatThrownBy(() -> validator.validate(oversizedProject))
                .isInstanceOf(InvalidClipEditProjectException.class);
    }

    private Map<String, Object> project(long clipEndMs) {
        Map<String, Object> asset =
                Map.of(
                        "id", "source-video",
                        "kind", "video",
                        "url", "spike_10.mp4",
                        "durationMs", 10_000,
                        "width", 1920,
                        "height", 1080);
        Map<String, Object> clip =
                Map.of(
                        "id", "video-clip",
                        "kind", "video",
                        "startMs", 0,
                        "endMs", clipEndMs,
                        "place", Map.of("x", 0, "y", 0, "w", 1, "h", 1),
                        "assetId", "source-video",
                        "sourceInMs", 0);
        Map<String, Object> track =
                Map.of(
                        "id", "video-track",
                        "kind", "video",
                        "clips", List.of(clip));
        return Map.of(
                "version", 1,
                "canvas", Map.of("width", 1080, "height", 1920, "fps", 30),
                "durationMs", 10_000,
                "assets", Map.of("source-video", asset),
                "tracks", List.of(track));
    }
}
