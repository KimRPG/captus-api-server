package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.domain.template.StyleTemplateFixtures;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

class ClipEditProjectV2ValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ClipEditProjectV2Validator validator =
            new ClipEditProjectV2Validator(objectMapper);

    @Test
    void acceptsNativePythonProjectWithMultipleCutsAndSourceCaptions() {
        // Synthetic output from captus-clip 0ca7677 edit_v2.build_from_probe().
        assertThatCode(() -> validator.validate(project())).doesNotThrowAnyException();
    }

    @Test
    void acceptsNegativePlacementFractionalFpsAndEmptyText() {
        Map<String, Object> project = project();
        map(firstClip(project).get("place")).putAll(Map.of("x", -0.2, "y", -1, "w", 3));
        map(document(project).get("canvas")).put("fps", 29.97);
        textClip(project).put("text", "");
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @Test
    void acceptsEmptyDocumentAsEditorSchemaAllows() {
        Map<String, Object> project = project();
        document(project).putAll(Map.of("assets", Map.of(), "transcripts", Map.of(), "tracks", List.of()));
        project.put("mediaSources", Map.of());
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @Test
    void acceptsAudioImageLinkedVideoAndManualCaptionOverrides() {
        Map<String, Object> project = project();
        assets(project).put("music", Map.of("id", "music", "kind", "audio", "label", "Music", "durationMs", 20_000));
        sources(project).put("music", "music.mp3");
        tracks(project).add(track("music-track", "audio", Map.of(
                "id", "music-clip", "kind", "audio", "assetId", "music", "startMs", 0,
                "sourceInMs", 0, "durationMs", 7000, "gain", 0.5, "fadeInMs", 0, "fadeOutMs", 1000)));
        tracks(project).add(track("icon-track", "image", Map.of(
                "id", "icon", "kind", "image", "assetId", "platform-chzzk", "startMs", 0,
                "durationMs", 7000, "opacity", 1, "place", Map.of("x", 0, "y", 0, "w", 1, "h", 1))));
        Map<String, Object> linked = new HashMap<>(firstClip(project));
        linked.put("id", "face");
        linked.put("linkedToClipId", "main-1");
        linked.put("crop", Map.of("x", 1440, "y", 540, "w", 480, "h", 540));
        tracks(project).add(track("face-track", "video", linked));
        captionTrack(project).put("cueOverrides", Map.of("main-1", Map.of("manual-cue", Map.of(
                "text", "Manual caption", "range", Map.of("startMs", 2000, "endMs", 3000),
                "style", Map.of("fontStyle", "italic", "animationIn", "pop", "animationInMs", 250)))));
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @Test
    void acceptsSourceCuesWithoutTimelineOrderConstraint() {
        Map<String, Object> project = project();
        List<Object> cues = list(transcript(project).get("cues"));
        Object first = cues.removeFirst();
        cues.add(first);
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validTemplateChanges")
    void acceptsValidTemplate(String name, Consumer<Map<String, Object>> change) {
        Map<String, Object> project = roleTrackProject();
        change.accept(project);
        assertThatCode(() -> validator.validate(project)).as(name).doesNotThrowAnyException();
    }

    static Stream<Arguments> validTemplateChanges() {
        return Stream.of(
                valid("icon override without applied template", project -> document(project).put("template",
                        Map.of("text", Map.of(), "streamerIconsOverride", List.of(
                                StyleTemplateFixtures.platformIcon("platform-youtube"))))),
                valid("empty icon override", project -> document(project).put("template",
                        Map.of("text", Map.of(), "streamerIconsOverride", List.of()))),
                valid("icon baseline and changed order", project -> applied(project).putAll(Map.of(
                        "streamerIcons", List.of(StyleTemplateFixtures.platformIcon("platform-youtube"),
                                StyleTemplateFixtures.platformIcon("platform-chzzk")),
                        "streamerIconsOverride", List.of(StyleTemplateFixtures.platformIcon("platform-chzzk"))))),
                valid("empty icon baseline", project -> applied(project).put("streamerIcons", List.of())),
                valid("kept icon list of a template without icons", project -> applied(project).put(
                        "streamerIconsKept", List.of(StyleTemplateFixtures.platformIcon("platform-chzzk")))),
                valid("background of a template without a layout", project -> applied(project)
                        .put("background", "#336699")),
                valid("text only", project -> document(project).put("template",
                        Map.of("text", Map.of("caption", appearance(project))))),
                valid("empty text object", project -> document(project).put("template",
                        Map.of("text", Map.of()))),
                valid("id, version and presets with text", project -> applied(project)
                        .put("text", Map.of("title", appearance(project)))),
                valid("all three text roles", project -> applied(project).put("text", Map.of(
                        "title", appearance(project),
                        "streamer-name", appearance(project),
                        "caption", appearance(project)))),
                valid("full record", project -> applied(project).putAll(Map.of(
                        "version", 2, "label", "Stream highlight",
                        "text", Map.of("title", appearance(project), "caption", appearance(project)),
                        "layout", layout(true), "hiddenRoles", List.of("title", "streamer-name")))),
                valid("layout without mainWithoutFace", project -> applied(project).put("layout", layout(false))),
                valid("layout with mainWithoutFace", project -> applied(project).put("layout", layout(true))),
                valid("empty hidden roles", project -> applied(project).put("hiddenRoles", List.of())),
                valid("chat preset beside the role presets", project -> applied(project)
                        .put("presets", presetsWithChat(project))),
                valid("chat appearance only, without a template ID", project -> document(project).put("template",
                        Map.of("text", Map.of("chat", chatAppearance())))),
                valid("chat appearance and icon override without a template ID", project -> document(project)
                        .put("template", Map.of("text", Map.of("chat", chatAppearance(), "caption", appearance(project)),
                                "streamerIconsOverride", List.of()))),
                valid("chat appearance without a chat preset", project -> applied(project)
                        .put("text", Map.of("chat", chatAppearance()))),
                valid("chat appearance with empty overrides", project -> applied(project).put("text", Map.of(
                        "chat", Map.of("preset", StyleTemplateFixtures.chatPreset(), "overrides", Map.of())))),
                valid("chat preset and appearance with every role", project -> applied(project).putAll(Map.of(
                        "presets", presetsWithChat(project),
                        "text", Map.of("title", appearance(project), "streamer-name", appearance(project),
                                "caption", appearance(project), "chat", chatAppearance())))),
                valid("chat in a full record", project -> applied(project).putAll(Map.of(
                        "version", 2, "label", "Stream highlight", "presets", presetsWithChat(project),
                        "text", Map.of("chat", chatAppearance()),
                        "layout", layout(true), "hiddenRoles", List.of("title", "streamer-name")))));
    }

    @Test
    void acceptsDocumentWithoutTemplate() {
        Map<String, Object> project = roleTrackProject();
        assertThat(document(project)).doesNotContainKey("template");
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTemplateChanges")
    void rejectsInvalidTemplate(String name, Consumer<Map<String, Object>> change) {
        Map<String, Object> project = roleTrackProject();
        change.accept(project);
        assertThatThrownBy(() -> validator.validate(project))
                .as(name).isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidTemplateChanges() {
        return Stream.of(
                invalid("icon baseline without template ID", project -> document(project).put("template",
                        Map.of("text", Map.of(), "streamerIcons", List.of()))),
                invalid("unknown icon override", project -> applied(project).put("streamerIconsOverride",
                        List.of(StyleTemplateFixtures.platformIcon("unknown")))),
                invalid("invalid baseline icon dimensions", project -> applied(project).put("streamerIcons",
                        List.of(Map.of("id", "platform-chzzk", "kind", "image", "label", "Icon", "width", 0, "height", 24)))),
                invalid("null icon override", project -> applied(project).put("streamerIconsOverride", null)),
                invalid("kept icons without template ID", project -> document(project).put("template",
                        Map.of("text", Map.of(), "streamerIconsKept", List.of()))),
                invalid("kept icons beside template icons", project -> applied(project).putAll(Map.of(
                        "streamerIcons", List.of(), "streamerIconsKept", List.of()))),
                invalid("unknown kept icon", project -> applied(project).put("streamerIconsKept",
                        List.of(StyleTemplateFixtures.platformIcon("unknown")))),
                invalid("background without template ID", project -> document(project).put("template",
                        Map.of("text", Map.of(), "background", "#336699"))),
                invalid("background beside layout", project -> applied(project).putAll(Map.of(
                        "layout", layout(false), "background", "#336699"))),
                invalid("translucent template background", project -> applied(project)
                        .put("background", "#00000080")),
                invalid("id without version", project -> applied(project).remove("version")),
                invalid("version without id", project -> applied(project).remove("id")),
                invalid("id without presets", project -> applied(project).remove("presets")),
                invalid("presets without id", project -> document(project).put("template",
                        Map.of("presets", presets(project), "text", Map.of()))),
                invalid("presets without id and version", project -> {
                    Map<String, Object> template = applied(project);
                    template.remove("id");
                    template.remove("version");
                }),
                invalid("missing text", project -> applied(project).remove("text")),
                invalid("empty template", project -> document(project).put("template", Map.of())),
                invalid("non-object text", project -> document(project).put("template",
                        Map.of("text", List.of(appearance(project))))),
                invalid("null text", project -> applied(project).put("text", null)),
                invalid("unknown role", project -> document(project).put("template",
                        Map.of("text", Map.of("main", appearance(project))))),
                invalid("unknown role beside known role", project -> document(project).put("template",
                        Map.of("text", Map.of("title", appearance(project), "header", appearance(project))))),
                invalid("appearance missing preset style", project -> {
                    Map<String, Object> preset = new HashMap<>(map(appearance(project).get("preset")));
                    preset.remove("style");
                    document(project).put("template", Map.of("text", Map.of("caption",
                            Map.of("preset", preset, "overrides", Map.of()))));
                }),
                invalid("appearance missing overrides", project -> document(project).put("template",
                        Map.of("text", Map.of("title", Map.of("preset", appearance(project).get("preset")))))),
                invalid("appearance with unknown field", project -> {
                    Map<String, Object> appearance = new HashMap<>(appearance(project));
                    appearance.put("role", "title");
                    document(project).put("template", Map.of("text", Map.of("title", appearance)));
                }),
                invalid("appearance override with invalid color", project -> document(project).put("template",
                        Map.of("text", Map.of("streamer-name", Map.of("preset", appearance(project).get("preset"),
                                "overrides", Map.of("style", Map.of("color", "red"))))))),
                invalid("non-object role value", project -> document(project).put("template",
                        Map.of("text", Map.of("title", "default")))),
                invalid("extra key", project -> applied(project).put("aspect", Map.of("width", 9, "height", 16))),
                invalid("extra key without id", project -> document(project).put("template",
                        Map.of("text", Map.of(), "textDefaults", Map.of()))),
                invalid("null template", project -> document(project).put("template", null)),
                invalid("string template", project -> document(project).put("template", "stream-highlight")),
                invalid("array template", project -> document(project).put("template",
                        List.of(Map.of("text", Map.of())))),
                invalid("empty id", project -> applied(project).put("id", "")),
                invalid("blank id", project -> applied(project).put("id", "  ")),
                invalid("non-string id", project -> applied(project).put("id", 7)),
                invalid("zero version", project -> applied(project).put("version", 0)),
                invalid("negative version", project -> applied(project).put("version", -1)),
                invalid("fractional version", project -> applied(project).put("version", 1.5)),
                invalid("string version", project -> applied(project).put("version", "1")),
                invalid("unreleased textDefaults field", project -> document(project).put("textDefaults",
                        Map.of("caption", appearance(project)))),
                invalid("presets missing a role", project -> {
                    Map<String, Object> presets = presets(project);
                    presets.remove("streamer-name");
                    applied(project).put("presets", presets);
                }),
                invalid("presets with an extra role", project -> {
                    Map<String, Object> presets = presets(project);
                    presets.put("header", appearance(project).get("preset"));
                    applied(project).put("presets", presets);
                }),
                invalid("empty presets", project -> applied(project).put("presets", Map.of())),
                invalid("non-object presets", project -> applied(project).put("presets", List.of())),
                invalid("preset missing style", project -> {
                    Map<String, Object> preset = new HashMap<>(map(appearance(project).get("preset")));
                    preset.remove("style");
                    Map<String, Object> presets = presets(project);
                    presets.put("title", preset);
                    applied(project).put("presets", presets);
                }),
                invalid("preset with bad version", project -> {
                    Map<String, Object> preset = new HashMap<>(map(appearance(project).get("preset")));
                    preset.put("version", 0);
                    Map<String, Object> presets = presets(project);
                    presets.put("caption", preset);
                    applied(project).put("presets", presets);
                }),
                invalid("preset with unknown field", project -> {
                    Map<String, Object> preset = new HashMap<>(map(appearance(project).get("preset")));
                    preset.put("label", "Title");
                    Map<String, Object> presets = presets(project);
                    presets.put("streamer-name", preset);
                    applied(project).put("presets", presets);
                }),
                invalid("label without id", project -> document(project).put("template",
                        Map.of("label", "Stream highlight", "text", Map.of()))),
                invalid("empty label", project -> applied(project).put("label", "")),
                invalid("non-string label", project -> applied(project).put("label", 7)),
                invalid("layout without id", project -> document(project).put("template",
                        Map.of("text", Map.of(), "layout", layout(false)))),
                invalid("layout extra key", project -> {
                    Map<String, Object> layout = layout(false);
                    layout.put("aspect", Map.of("width", 9, "height", 16));
                    applied(project).put("layout", layout);
                }),
                invalid("layout bad color", project -> {
                    Map<String, Object> layout = layout(false);
                    layout.put("background", "#00000080");
                    applied(project).put("layout", layout);
                }),
                invalid("layout missing background", project -> {
                    Map<String, Object> layout = layout(false);
                    layout.remove("background");
                    applied(project).put("layout", layout);
                }),
                invalid("layout missing face", project -> {
                    Map<String, Object> layout = layout(true);
                    layout.remove("face");
                    applied(project).put("layout", layout);
                }),
                invalid("layout bad fit", project -> {
                    Map<String, Object> layout = layout(false);
                    layout.put("main", Map.of("place", Map.of("x", 0, "y", 0, "w", 1, "h", 1), "fit", "fill"));
                    applied(project).put("layout", layout);
                }),
                invalid("layout slot extra key", project -> {
                    Map<String, Object> layout = layout(false);
                    layout.put("face", Map.of("place", Map.of("x", 0, "y", 0, "w", 1, "h", 1), "fit", "cover",
                            "opacity", 1));
                    applied(project).put("layout", layout);
                }),
                invalid("layout malformed place", project -> {
                    Map<String, Object> layout = layout(true);
                    layout.put("mainWithoutFace", Map.of("place", Map.of("x", 0, "y", 0, "w", 0, "h", 1),
                            "fit", "contain"));
                    applied(project).put("layout", layout);
                }),
                invalid("layout place with unknown field", project -> {
                    Map<String, Object> layout = layout(false);
                    layout.put("main", Map.of("place", Map.of("x", 0, "y", 0, "w", 1, "h", 1, "r", 0),
                            "fit", "contain"));
                    applied(project).put("layout", layout);
                }),
                invalid("hidden roles without id", project -> document(project).put("template",
                        Map.of("text", Map.of(), "hiddenRoles", List.of("title")))),
                invalid("hidden caption role", project -> applied(project)
                        .put("hiddenRoles", List.of("title", "caption"))),
                invalid("duplicate hidden roles", project -> applied(project)
                        .put("hiddenRoles", List.of("title", "title"))),
                invalid("non-array hidden roles", project -> applied(project).put("hiddenRoles", "title")),
                invalid("non-string hidden role", project -> applied(project).put("hiddenRoles", List.of(1))),
                invalid("hidden chat role", project -> applied(project).put("hiddenRoles", List.of("chat"))),
                invalid("hidden chat role beside title", project -> applied(project)
                        .put("hiddenRoles", List.of("title", "chat"))),
                invalid("null chat preset", project -> applied(project).put("presets",
                        with(presets(project), "chat", null))),
                invalid("non-object chat preset", project -> applied(project).put("presets",
                        with(presets(project), "chat", "chat-bubble"))),
                invalid("chat preset missing id", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatPreset("id", null)))),
                invalid("chat preset missing version", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatPreset("version", null)))),
                invalid("chat preset missing style", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatPreset("style", null)))),
                invalid("chat preset missing place", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatPreset("place", null)))),
                invalid("chat preset missing a required style field", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatStyle("boxColor", null)))),
                invalid("chat preset with bad style color", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatStyle("boxBorderColor", "red")))),
                invalid("chat preset with bad glow opacity", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatStyle("boxGlowOpacity", 1.5)))),
                invalid("chat preset with unknown style field", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatStyle("bubbleTail", true)))),
                invalid("chat preset with unknown field", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatPreset("platform", "chzzk")))),
                invalid("chat preset with zero version", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatPreset("version", 0)))),
                invalid("chat preset with empty place", project -> applied(project).put("presets",
                        with(presets(project), "chat", changedChatPreset("place", Map.of("x", 0, "y", 0, "w", 0, "h", 1))))),
                invalid("chat preset in place of a role preset", project -> {
                    Map<String, Object> presets = presetsWithChat(project);
                    presets.remove("caption");
                    applied(project).put("presets", presets);
                }),
                invalid("chat preset as the only preset", project -> applied(project).put("presets",
                        Map.of("chat", StyleTemplateFixtures.chatPreset()))),
                invalid("unknown fifth preset", project -> applied(project).put("presets",
                        with(presetsWithChat(project), "header", appearance(project).get("preset")))),
                invalid("chat presets without template ID", project -> document(project).put("template",
                        Map.of("presets", presetsWithChat(project), "text", Map.of("chat", chatAppearance())))),
                invalid("chat presets without version", project -> {
                    Map<String, Object> template = applied(project);
                    template.put("presets", presetsWithChat(project));
                    template.remove("version");
                }),
                invalid("template ID without presets beside chat text", project -> {
                    Map<String, Object> template = applied(project);
                    template.remove("presets");
                    template.put("text", Map.of("chat", chatAppearance()));
                }),
                invalid("label beside chat text without template ID", project -> document(project).put("template",
                        Map.of("label", "Chat", "text", Map.of("chat", chatAppearance())))),
                invalid("null chat appearance", project -> applied(project).put("text",
                        with(new HashMap<>(), "chat", null))),
                invalid("non-object chat appearance", project -> applied(project).put("text",
                        Map.of("chat", "chat-bubble"))),
                invalid("chat appearance missing preset", project -> applied(project).put("text",
                        Map.of("chat", Map.of("overrides", Map.of())))),
                invalid("chat appearance missing overrides", project -> applied(project).put("text",
                        Map.of("chat", Map.of("preset", StyleTemplateFixtures.chatPreset())))),
                invalid("chat appearance with unknown field", project -> applied(project).put("text",
                        Map.of("chat", with(chatAppearance(), "icons", List.of("platform-chzzk"))))),
                invalid("chat appearance with malformed preset", project -> applied(project).put("text",
                        Map.of("chat", with(chatAppearance(), "preset", changedChatStyle("color", "#FFF"))))),
                invalid("chat appearance with null preset", project -> applied(project).put("text",
                        Map.of("chat", with(chatAppearance(), "preset", null)))),
                invalid("chat appearance override with bad style value", project -> applied(project).put("text",
                        Map.of("chat", with(chatAppearance(), "overrides",
                                Map.of("style", Map.of("boxGlowOpacity", -0.1)))))),
                invalid("chat appearance override with unknown field", project -> applied(project).put("text",
                        Map.of("chat", with(chatAppearance(), "overrides", Map.of("variant", "chat"))))),
                invalid("unknown fifth text key", project -> applied(project).put("text", Map.of(
                        "title", appearance(project), "streamer-name", appearance(project),
                        "caption", appearance(project), "chat", chatAppearance(), "header", appearance(project)))),
                invalid("unknown text key beside chat without template ID", project -> document(project)
                        .put("template", Map.of("text", Map.of("chat", chatAppearance(), "chats", chatAppearance())))));
    }

    @Test
    void acceptsProjectUpToFourMegabytes() {
        Map<String, Object> project = project();
        padTranscript(project, 800);
        assertThat(objectMapper.writeValueAsBytes(project).length).isBetween(4_000_000, 4_194_304);
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @Test
    void rejectsProjectLargerThanFourMegabytes() {
        Map<String, Object> project = project();
        padTranscript(project, 840);
        assertThat(objectMapper.writeValueAsBytes(project).length).isGreaterThan(4_194_304);
        assertThatThrownBy(() -> validator.validate(project)).isInstanceOf(InvalidClipEditProjectException.class);
    }

    @Test
    void acceptsTextRoleTracksWithStreamerIcons() {
        Map<String, Object> project = roleTrackProject();
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @Test
    void acceptsCaptionRoleOnTextClipOutsideRoleTracks() {
        Map<String, Object> project = roleTrackProject();
        Map<String, Object> clip = new HashMap<>(textClip(project));
        clip.put("id", "caption-text");
        clip.put("role", "caption");
        tracks(project).add(track("caption-text-track", "text", clip));
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidRoleTrackChanges")
    void rejectsInvalidRoleTrack(String name, Consumer<Map<String, Object>> change) {
        Map<String, Object> project = roleTrackProject();
        change.accept(project);
        assertThatThrownBy(() -> validator.validate(project))
                .as(name).isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidRoleTrackChanges() {
        return Stream.of(
                invalid("role on video track", project -> tracks(project).getFirst().put("role", "title")),
                invalid("unknown track role", project -> trackById(project, "title").put("role", "caption")),
                invalid("chat track role", project -> trackById(project, "title").put("role", "chat")),
                invalid("chat clip role", project -> {
                    Map<String, Object> clip = new HashMap<>(textClip(project));
                    clip.put("id", "plain-2");
                    clip.put("role", "chat");
                    tracks(project).add(track("plain-text", "text", clip));
                }),
                invalid("duplicate title track", project -> trackById(project, "streamer").put("role", "title")),
                invalid("duplicate streamer track", project -> {
                    Map<String, Object> clip = new HashMap<>(textClip(project));
                    clip.put("id", "name-2");
                    Map<String, Object> track = new HashMap<>(track("streamer-2", "text", clip));
                    track.put("role", "streamer-name");
                    tracks(project).add(track);
                }),
                invalid("clip role in role track", project -> textClip(project).put("role", "caption")),
                invalid("icons outside streamer track", project -> {
                    Map<String, Object> clip = new HashMap<>(streamerClip(project));
                    clip.put("id", "name-2");
                    tracks(project).add(track("plain-text", "text", clip));
                }),
                invalid("icons on plain role-less text", project -> {
                    Map<String, Object> clip = new HashMap<>(textClip(project));
                    clip.put("id", "plain-2");
                    clip.put("icons", List.of("platform-chzzk"));
                    tracks(project).add(track("plain-text", "text", clip));
                }),
                invalid("icons on title track", project -> textClip(project).put("icons", List.of("platform-chzzk"))));
    }

    @Test
    void acceptsChatBubbleOnRoleLessTextTrack() {
        Map<String, Object> project = roleTrackProject();
        tracks(project).add(track("chat-track", "text", chatClip()));
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @Test
    void acceptsChatBubblesBesideLegacyClipRoles() {
        Map<String, Object> project = project();
        Map<String, Object> second = chatClip();
        second.put("id", "chat-2");
        second.put("icons", List.of("platform-chzzk", "platform-youtube"));
        assets(project).put("platform-youtube", Map.of(
                "id", "platform-youtube", "kind", "image", "label", "YouTube", "width", 24, "height", 24));
        sources(project).put("platform-youtube", "/platform/youtube.svg");
        tracks(project).add(track("chat-track", "text", chatClip()));
        tracks(project).add(track("chat-track-2", "text", second));
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidChatChanges")
    void rejectsInvalidChatBubble(String name, Consumer<Map<String, Object>> change) {
        Map<String, Object> project = roleTrackProject();
        Map<String, Object> chat = chatClip();
        tracks(project).add(track("chat-track", "text", chat));
        change.accept(project);
        assertThatThrownBy(() -> validator.validate(project))
                .as(name).isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidChatChanges() {
        return Stream.of(
                invalid("on title track", project -> moveChat(project, "title")),
                invalid("on streamer name track", project -> moveChat(project, "streamer")),
                invalid("with caption role", project -> chat(project).put("role", "caption")),
                invalid("with legacy streamer name role", project -> chat(project).put("role", "streamer-name")),
                invalid("with legacy title role", project -> chat(project).put("role", "title")),
                invalid("with chat role", project -> chat(project).put("role", "chat")),
                invalid("without icons", project -> chat(project).remove("icons")),
                invalid("with empty icons", project -> chat(project).put("icons", List.of())),
                invalid("with null icons", project -> chat(project).put("icons", null)),
                invalid("with duplicate icons", project -> chat(project).put("icons",
                        List.of("platform-chzzk", "platform-chzzk"))),
                invalid("with video icon", project -> chat(project).put("icons", List.of("clip"))),
                invalid("with unknown icon", project -> chat(project).put("icons", List.of("platform-soop"))),
                invalid("unknown variant", project -> chat(project).put("variant", "bubble")),
                invalid("uppercase variant", project -> chat(project).put("variant", "Chat")),
                invalid("null variant", project -> chat(project).put("variant", null)),
                invalid("non-string variant", project -> chat(project).put("variant", true)),
                invalid("variant on non-text clip", project -> firstClip(project).put("variant", "chat")));
    }

    @ParameterizedTest(name = "{0} {1}={2}")
    @MethodSource("validBoxEffectFields")
    void acceptsBoxEffectStyleFields(String target, String field, Object value) {
        Map<String, Object> project = roleTrackProject();
        styleTarget(project, target).put(field, value);
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    static Stream<Arguments> validBoxEffectFields() {
        Map<String, List<Object>> values = Map.of(
                "boxBorderColor", List.of("#00FFA3", "#00ffa3"),
                "boxBorderWidthCqh", List.of(0, 0.4),
                "boxDepthColor", List.of("#00B372"),
                "boxDepthCqh", List.of(0, 0.5),
                "boxGlowColor", List.of("#FF0033"),
                "boxGlowOpacity", List.of(0, 0.35, 1),
                "boxGlowBlurCqh", List.of(0, 2.2));
        return STYLE_TARGETS.stream().flatMap(target -> values.entrySet().stream().flatMap(entry ->
                entry.getValue().stream().map(value -> Arguments.of(target, entry.getKey(), value))));
    }

    @ParameterizedTest(name = "{0} {1}={2}")
    @MethodSource("invalidBoxEffectFields")
    void rejectsInvalidBoxEffectStyleFields(String target, String field, Object value) {
        Map<String, Object> project = roleTrackProject();
        styleTarget(project, target).put(field, value);
        assertThatThrownBy(() -> validator.validate(project)).isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidBoxEffectFields() {
        List<Object> badColors = new ArrayList<>(List.of("red", "#FFF", "#00FFA380", "transparent", "00FFA3", 0));
        badColors.add(null);
        List<Object> badSizes = new ArrayList<>(List.of(-0.1, -1, "0.4", Double.NaN, Double.POSITIVE_INFINITY));
        badSizes.add(null);
        List<Object> badOpacities = new ArrayList<>(List.of(-0.1, 1.01, 2, "0.5"));
        badOpacities.add(null);
        Map<String, List<Object>> values = Map.of(
                "boxBorderColor", badColors,
                "boxDepthColor", badColors,
                "boxGlowColor", badColors,
                "boxBorderWidthCqh", badSizes,
                "boxDepthCqh", badSizes,
                "boxGlowBlurCqh", badSizes,
                "boxGlowOpacity", badOpacities);
        return STYLE_TARGETS.stream().flatMap(target -> values.entrySet().stream().flatMap(entry ->
                entry.getValue().stream().map(value -> Arguments.of(target, entry.getKey(), value))));
    }

    @Test
    void acceptsBoxEffectFieldsInDocumentTemplateRecord() {
        Map<String, Object> project = roleTrackProject();
        boxEffects(style(project));
        boxEffects(map(map(appearance(project).get("overrides")).get("style")));
        applied(project).put("text", Map.of("title", appearance(project)));
        assertThatCode(() -> validator.validate(project)).doesNotThrowAnyException();
    }

    @Test
    void rejectsInvalidBoxEffectFieldInDocumentTemplateRecord() {
        Map<String, Object> project = roleTrackProject();
        Map<String, Object> template = applied(project);
        Map<String, Object> preset = new HashMap<>(map(appearance(project).get("preset")));
        Map<String, Object> style = new HashMap<>(map(preset.get("style")));
        style.put("boxGlowOpacity", 1.5);
        preset.put("style", style);
        Map<String, Object> presets = presets(project);
        presets.put("caption", preset);
        template.put("presets", presets);
        assertThatThrownBy(() -> validator.validate(project)).isInstanceOf(InvalidClipEditProjectException.class);
    }

    private static final List<String> STYLE_TARGETS =
            List.of("clip preset", "clip override", "caption preset", "cue override");

    /** A mutable style map at the named place in the project. */
    private static Map<String, Object> styleTarget(Map<String, Object> project, String target) {
        return switch (target) {
            case "clip preset" -> style(project);
            case "clip override" -> map(map(appearance(project).get("overrides")).get("style"));
            case "caption preset" -> map(map(map(captionTrack(project).get("appearance")).get("preset")).get("style"));
            case "cue override" -> {
                Map<String, Object> style = new HashMap<>();
                captionTrack(project).put("cueOverrides", Map.of("main-1", Map.of("cue-1", Map.of("style", style))));
                yield style;
            }
            default -> throw new IllegalArgumentException(target);
        };
    }

    private static void boxEffects(Map<String, Object> style) {
        style.putAll(Map.of(
                "boxBorderColor", "#00FFA3", "boxBorderWidthCqh", 0.4,
                "boxDepthColor", "#00B372", "boxDepthCqh", 0.5,
                "boxGlowColor", "#00FFA3", "boxGlowOpacity", 0, "boxGlowBlurCqh", 2.2));
    }

    /**
     * A chat bubble as editor-core's addChatClip makes it: role-less text with a platform icon,
     * styled by createChatPreset. Not yet on a track.
     */
    private static Map<String, Object> chatClip() {
        Map<String, Object> style = new HashMap<>(Map.of(
                "fontFamily", "Paperlogy", "fontWeight", 800, "fontSizeCqh", 3.4, "color", "#17191C",
                "lineHeight", 1.25, "shadowOffsetCqh", 0, "shadowBlurCqh", 0, "shadowColor", "#000000",
                "shadowOpacity", 0, "boxColor", "#FFFFFF"));
        style.putAll(Map.of("boxPadCqh", 1.1, "boxRadiusCqh", 1.4, "iconSizeEm", 1.2, "iconGapEm", 0.45,
                "animationIn", "pop", "animationInMs", 300, "animationOut", "fade", "animationOutMs", 200));
        boxEffects(style);
        Map<String, Object> clip = new HashMap<>(Map.of(
                "id", "chat-1", "kind", "text", "startMs", 1000, "durationMs", 2000, "text", "lol",
                "appearance", Map.of(
                        "preset", Map.of("id", "chat-bubble-platform-chzzk", "version", 1, "style", style,
                                "place", Map.of("x", 0.04, "y", 0.15, "w", 0.92, "h", 0.2)),
                        "overrides", new HashMap<>(Map.of("style", new HashMap<>(Map.of("boxGlowOpacity", 0.6))))),
                "icons", List.of("platform-chzzk")));
        clip.put("variant", "chat");
        return clip;
    }

    private static Map<String, Object> chat(Map<String, Object> project) {
        return map(list(trackById(project, "chat-track").get("clips")).getFirst());
    }

    /** Moves the chat bubble onto another track, after that track's clip. */
    private static void moveChat(Map<String, Object> project, String trackId) {
        Map<String, Object> clip = chat(project);
        tracks(project).remove(trackById(project, "chat-track"));
        Map<String, Object> target = trackById(project, trackId);
        Map<String, Object> existing = map(list(target.get("clips")).getFirst());
        existing.put("durationMs", 1000);
        target.put("clips", List.of(existing, clip));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidDocumentChanges")
    void rejectsInvalidDocument(String name, Consumer<Map<String, Object>> change) {
        Map<String, Object> project = project();
        change.accept(project);
        assertThatThrownBy(() -> validator.validate(project))
                .as(name).isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidDocumentChanges() {
        return Stream.of(
                invalid("v1 envelope", project -> project.put("version", 1)),
                invalid("v1 document", project -> document(project).put("version", 1)),
                invalid("runtime URLs in envelope", project -> project.put("mediaUrls", Map.of())),
                invalid("runtime URL in asset", project -> asset(project).put("url", "https://example.com/signed.mp4")),
                invalid("reserved asset key", project -> assets(project).put("__proto__", asset(project))),
                invalid("asset key mismatch", project -> asset(project).put("id", "other")),
                invalid("missing media source", project -> sources(project).remove("clip")),
                invalid("unknown media source", project -> sources(project).put("unknown", "video.mp4")),
                invalid("icon as video source", project -> sources(project).put("clip", "/platform/chzzk.svg")),
                invalid("zero document duration", project -> document(project).put("durationMs", 0)),
                invalid("zero clip duration", project -> firstClip(project).put("durationMs", 0)),
                invalid("zero source duration", project -> asset(project).put("durationMs", 0)),
                invalid("zero frame rate", project -> map(document(project).get("canvas")).put("fps", 0)),
                invalid("zero video width", project -> asset(project).put("width", 0)),
                invalid("zero place width", project -> map(firstClip(project).get("place")).put("w", 0)),
                invalid("negative timeline start", project -> firstClip(project).put("startMs", -1)),
                invalid("fractional timeline start", project -> firstClip(project).put("startMs", 0.5)),
                invalid("non-finite timeline start", project -> firstClip(project).put("startMs", Double.NaN)),
                invalid("non-finite placement", project -> map(firstClip(project).get("place")).put("x", Double.POSITIVE_INFINITY)),
                invalid("unsafe integer", project -> document(project).put("durationMs", 9_007_199_254_740_992L)),
                invalid("rounded fractional integer", project -> document(project).put("durationMs", new BigDecimal("9007199254740991.1"))),
                invalid("unknown asset reference", project -> firstClip(project).put("assetId", "missing")),
                invalid("wrong asset kind", project -> firstClip(project).put("assetId", "platform-chzzk")),
                invalid("source range overflow", project -> firstClip(project).put("sourceInMs", 19000)),
                invalid("timeline overflow", project -> firstClip(project).put("durationMs", 7001)),
                invalid("same-track overlap", project -> videoClips(project).get(1).put("startMs", 2999)),
                invalid("duplicate clip ID", project -> videoClips(project).get(1).put("id", "main-1")),
                invalid("duplicate track ID", project -> tracks(project).add(tracks(project).getFirst())),
                invalid("track kind mismatch", project -> firstClip(project).put("kind", "audio")),
                invalid("crop outside source", project -> firstClip(project).put("crop", Map.of("x", -1, "y", 0, "w", 10, "h", 10))),
                invalid("region outside source", project -> asset(project).put("streamerRegion", Map.of("x", 1920, "y", 0, "w", 10, "h", 10))),
                invalid("unknown linked video", project -> firstClip(project).put("linkedToClipId", "missing")),
                invalid("self-linked video", project -> firstClip(project).put("linkedToClipId", "main-1")),
                invalid("unsynchronized linked video", project -> videoClips(project).get(1).put("linkedToClipId", "main-1")),
                invalid("invalid opacity", project -> firstClip(project).put("opacity", 1.01)),
                invalid("invalid gain", project -> firstClip(project).put("gain", -0.1)),
                invalid("unknown transcript", project -> captionTrack(project).put("transcriptId", "missing")),
                invalid("image transcript", project -> transcript(project).put("assetId", "platform-chzzk")),
                invalid("duplicate caption bindings", project -> captionTrack(project).put("sourceClipIds", List.of("main-1", "main-1"))),
                invalid("missing caption binding", project -> captionTrack(project).put("sourceClipIds", List.of("missing"))),
                invalid("duplicate cue ID", project -> list(transcript(project).get("cues")).add(list(transcript(project).get("cues")).getFirst())),
                invalid("invalid cue range", project -> map(list(transcript(project).get("cues")).getFirst()).put("endMs", 2000)),
                invalid("cue outside source", project -> map(list(transcript(project).get("cues")).getFirst()).put("endMs", 20001)),
                invalid("override unbound source", project -> captionTrack(project).put("cueOverrides", Map.of("missing", Map.of()))),
                invalid("incomplete inserted cue", project -> captionTrack(project).put("cueOverrides", Map.of("main-1", Map.of("manual", Map.of("text", "Text"))))),
                invalid("invalid text role", project -> textClip(project).put("role", "header")),
                invalid("title icons", project -> textClip(project).put("icons", List.of("platform-chzzk"))),
                invalid("missing preset style", project -> preset(project).remove("style")),
                invalid("missing required style", project -> style(project).remove("fontFamily")),
                invalid("invalid style enum", project -> style(project).put("fontStyle", "oblique")),
                invalid("invalid style color", project -> style(project).put("color", "red")),
                invalid("invalid animation duration", project -> style(project).put("animationInMs", 10001)),
                invalid("unknown style field", project -> style(project).put("background", "red")),
                invalid("explicit null optional field", project -> style(project).put("animationIn", null)),
                invalid("oversized text", project -> textClip(project).put("text", "x".repeat(5001))),
                invalid("too many tracks", project -> document(project).put("tracks", new ArrayList<>(java.util.Collections.nCopies(101, tracks(project).getFirst())))),
                invalid("unknown document field", project -> document(project).put("padding", "x")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/video.mp4", "s3://bucket/video.mp4", "//host/video.mp4",
            "/video.mp4", "../video.mp4", "folder/../video.mp4", "./video.mp4", "video.mp4?token=secret",
            "video.mp4#fragment", "%2e%2e/video.mp4", "folder\\video.mp4", "/platform/unknown.svg"})
    void rejectsUntrustedMediaSource(String source) {
        Map<String, Object> project = project();
        sources(project).put("clip", source);
        assertThatThrownBy(() -> validator.validate(project)).isInstanceOf(InvalidClipEditProjectException.class);
    }

    private static Arguments valid(String name, Consumer<Map<String, Object>> change) {
        return Arguments.of(name, change);
    }

    private static Arguments invalid(String name, Consumer<Map<String, Object>> change) {
        return Arguments.of(name, change);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> project() {
        return objectMapper.readValue(getClass().getResourceAsStream("/collection/clip-edit-project-v2.json"), Map.class);
    }

    private static Map<String, Object> track(String id, String kind, Map<String, Object> clip) {
        return Map.of("id", id, "kind", kind, "label", id, "locked", false, "hidden", false, "clips", List.of(clip));
    }

    private static Map<String, Object> document(Map<String, Object> project) {
        return map(project.get("document"));
    }

    private static Map<String, Object> assets(Map<String, Object> project) {
        return map(document(project).get("assets"));
    }

    private static Map<String, Object> asset(Map<String, Object> project) {
        return map(assets(project).get("clip"));
    }

    private static Map<String, Object> sources(Map<String, Object> project) {
        return map(project.get("mediaSources"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> tracks(Map<String, Object> project) {
        return (List<Map<String, Object>>) document(project).get("tracks");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> videoClips(Map<String, Object> project) {
        return (List<Map<String, Object>>) tracks(project).getFirst().get("clips");
    }

    private static Map<String, Object> firstClip(Map<String, Object> project) {
        return videoClips(project).getFirst();
    }

    private static Map<String, Object> textClip(Map<String, Object> project) {
        return map(list(tracks(project).stream().filter(track -> "title".equals(track.get("id")))
                .findFirst().orElseThrow().get("clips")).getFirst());
    }

    private static Map<String, Object> trackById(Map<String, Object> project, String id) {
        return tracks(project).stream().filter(track -> id.equals(track.get("id"))).findFirst().orElseThrow();
    }

    private static Map<String, Object> streamerClip(Map<String, Object> project) {
        return map(list(trackById(project, "streamer").get("clips")).getFirst());
    }

    private Map<String, Object> roleTrackProject() {
        Map<String, Object> project = project();
        trackById(project, "title").put("role", "title");
        trackById(project, "streamer").put("role", "streamer-name");
        textClip(project).remove("role");
        streamerClip(project).remove("role");
        return project;
    }

    /** Puts an applied template with an empty text map on the document and returns it for changes. */
    private static Map<String, Object> applied(Map<String, Object> project) {
        Map<String, Object> template = new HashMap<>(Map.of(
                "id", "stream-highlight", "version", 1, "presets", presets(project), "text", Map.of()));
        document(project).put("template", template);
        return template;
    }

    private static Map<String, Object> presets(Map<String, Object> project) {
        Object preset = appearance(project).get("preset");
        return new HashMap<>(Map.of("title", preset, "streamer-name", preset, "caption", preset));
    }

    /** The role presets plus a chat bubble look. */
    private static Map<String, Object> presetsWithChat(Map<String, Object> project) {
        return with(presets(project), "chat", StyleTemplateFixtures.chatPreset());
    }

    /** A chat bubble appearance as {@code text.chat} holds it. */
    private static Map<String, Object> chatAppearance() {
        return new HashMap<>(Map.of("preset", StyleTemplateFixtures.chatPreset(),
                "overrides", Map.of("style", Map.of("boxGlowOpacity", 0.6))));
    }

    /** The chat preset with one field changed; {@code null} removes it. */
    private static Map<String, Object> changedChatPreset(String key, Object value) {
        Map<String, Object> preset = StyleTemplateFixtures.chatPreset();
        if (value == null) preset.remove(key);
        else preset.put(key, value);
        return preset;
    }

    /** The chat preset with one style field changed; {@code null} removes it. */
    private static Map<String, Object> changedChatStyle(String key, Object value) {
        Map<String, Object> preset = StyleTemplateFixtures.chatPreset();
        Map<String, Object> style = map(preset.get("style"));
        if (value == null) style.remove(key);
        else style.put(key, value);
        return preset;
    }

    /** The map with {@code key} set, allowing a {@code null} value. */
    private static Map<String, Object> with(Map<String, Object> value, String key, Object entry) {
        Map<String, Object> result = new HashMap<>(value);
        result.put(key, entry);
        return result;
    }

    private static Map<String, Object> layout(boolean withMainWithoutFace) {
        Map<String, Object> layout = new HashMap<>(Map.of(
                "background", "#101010",
                "main", Map.of("place", Map.of("x", 0, "y", 0.4, "w", 1, "h", 0.6), "fit", "cover"),
                "face", Map.of("place", Map.of("x", 0, "y", 0, "w", 1, "h", 0.4), "fit", "contain")));
        if (withMainWithoutFace) {
            layout.put("mainWithoutFace", Map.of("place", Map.of("x", 0, "y", 0, "w", 1, "h", 1), "fit", "cover"));
        }
        return layout;
    }

    private static Map<String, Object> appearance(Map<String, Object> project) {
        return map(textClip(project).get("appearance"));
    }

    private static void padTranscript(Map<String, Object> project, int count) {
        List<Object> cues = list(transcript(project).get("cues"));
        for (int index = 0; index < count; index++) {
            cues.add(Map.of("id", "padding-" + index, "startMs", 0, "endMs", 1000, "text", "x".repeat(5000)));
        }
    }

    private static Map<String, Object> captionTrack(Map<String, Object> project) {
        return tracks(project).stream().filter(track -> "caption".equals(track.get("kind"))).findFirst().orElseThrow();
    }

    private static Map<String, Object> transcript(Map<String, Object> project) {
        return map(map(document(project).get("transcripts")).get("speech"));
    }

    private static Map<String, Object> preset(Map<String, Object> project) {
        return map(map(textClip(project).get("appearance")).get("preset"));
    }

    private static Map<String, Object> style(Map<String, Object> project) {
        return map(preset(project).get("style"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return (List<Object>) value;
    }
}
