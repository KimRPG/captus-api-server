package com.captus.api.domain.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.domain.template.StyleTemplateFixtures;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.ObjectMapper;

class StyleTemplateValidatorTest {

    private final ClipEditProjectV2Validator validator =
            new ClipEditProjectV2Validator(new ObjectMapper());

    @Test
    void acceptsEveryBuiltInTemplate() {
        for (Map<String, Object> template : StyleTemplateFixtures.builtInTemplates()) {
            assertThatCode(() -> validator.validateStyleTemplate(template))
                    .as((String) template.get("id")).doesNotThrowAnyException();
        }
    }

    @Test
    void acceptsTextOnlyTemplatesWithHiddenRolesAndNoVersion() {
        Map<String, Object> template = template();
        template.remove("layout");
        template.remove("aspect");
        template.remove("detectedFace");
        template.remove("version");
        template.put("hiddenRoles", List.of("title", "streamer-name"));
        assertThatCode(() -> validator.validateStyleTemplate(template)).doesNotThrowAnyException();
    }

    @Test
    void acceptsBackgroundOnlyTemplate() {
        Map<String, Object> template = template();
        template.remove("layout");
        template.put("background", "#336699");
        assertThatCode(() -> validator.validateStyleTemplate(template)).doesNotThrowAnyException();
    }

    @Test
    void acceptsOrderedPortableIconsAndExplicitEmptyListWithoutMutatingThem() {
        Map<String, Object> template = template();
        List<Map<String, Object>> icons = List.of(
                StyleTemplateFixtures.platformIcon("platform-youtube"),
                StyleTemplateFixtures.platformIcon("platform-chzzk"));
        template.put("streamerIcons", icons);
        assertThatCode(() -> validator.validateStyleTemplate(template)).doesNotThrowAnyException();
        assertThat(template.get("streamerIcons")).isEqualTo(icons);
        template.put("streamerIcons", List.of());
        assertThatCode(() -> validator.validateStyleTemplate(template)).doesNotThrowAnyException();
    }

    @Test
    void acceptsBoxEffectStyleFieldsInPresets() {
        Map<String, Object> template = template();
        for (Object preset : map(template.get("presets")).values()) {
            map(map(preset).get("style")).putAll(Map.of(
                    "boxBorderColor", "#0082FF", "boxBorderWidthCqh", 0.4,
                    "boxDepthColor", "#005bb3", "boxDepthCqh", 0,
                    "boxGlowColor", "#0082FF", "boxGlowOpacity", 1, "boxGlowBlurCqh", 2.2));
        }
        assertThatCode(() -> validator.validateStyleTemplate(template)).doesNotThrowAnyException();
    }

    @Test
    void builtInTemplatesHaveNoChatPreset() {
        for (Map<String, Object> template : StyleTemplateFixtures.builtInTemplates()) {
            assertThat(map(template.get("presets"))).as((String) template.get("id")).doesNotContainKey("chat");
        }
    }

    @Test
    void acceptsEveryBuiltInTemplateWithAChatPreset() {
        for (Map<String, Object> template : StyleTemplateFixtures.builtInTemplates()) {
            map(template.get("presets")).put("chat", StyleTemplateFixtures.chatPreset());
            assertThatCode(() -> validator.validateStyleTemplate(template))
                    .as((String) template.get("id")).doesNotThrowAnyException();
        }
    }

    @Test
    void acceptsChatPresetInTextOnlyTemplateWithoutVersion() {
        Map<String, Object> template = template();
        template.remove("layout");
        template.remove("aspect");
        template.remove("detectedFace");
        template.remove("version");
        map(template.get("presets")).put("chat", StyleTemplateFixtures.chatPreset());
        assertThatCode(() -> validator.validateStyleTemplate(template)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}={1}")
    @MethodSource("invalidBoxEffectFields")
    void rejectsInvalidBoxEffectStyleFields(String field, Object value) {
        Map<String, Object> template = template();
        Map<String, Object> style = map(map(map(template.get("presets")).get("caption")).get("style"));
        style.put(field, value);
        assertThatThrownBy(() -> validator.validateStyleTemplate(template))
                .isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidBoxEffectFields() {
        return Stream.of(
                Arguments.of("boxBorderColor", "blue"),
                Arguments.of("boxBorderColor", "#0082FF80"),
                Arguments.of("boxDepthColor", "transparent"),
                Arguments.of("boxGlowColor", "#08F"),
                Arguments.of("boxBorderWidthCqh", -0.1),
                Arguments.of("boxDepthCqh", -1),
                Arguments.of("boxGlowBlurCqh", "2"),
                Arguments.of("boxGlowOpacity", -0.01),
                Arguments.of("boxGlowOpacity", 1.5),
                Arguments.of("boxGlowOpacity", null));
    }

    @ParameterizedTest(name = "invalid icon: {0}")
    @MethodSource("invalidIcons")
    void rejectsInvalidIconSnapshots(String name, Object icons) {
        Map<String, Object> template = template();
        template.put("streamerIcons", icons);
        assertThatThrownBy(() -> validator.validateStyleTemplate(template))
                .isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidIcons() {
        return Stream.of(
                Arguments.of("null", null),
                Arguments.of("not a list", Map.of()),
                Arguments.of("unknown ID", List.of(StyleTemplateFixtures.platformIcon("unknown"))),
                Arguments.of("duplicate ID", List.of(StyleTemplateFixtures.platformIcon("platform-chzzk"),
                        StyleTemplateFixtures.platformIcon("platform-chzzk"))),
                Arguments.of("wrong kind", List.of(changedIcon("kind", "video"))),
                Arguments.of("URL", List.of(changedIcon("url", "https://example.com/icon.svg"))),
                Arguments.of("missing label", List.of(changedIcon("label", null))),
                Arguments.of("non-catalog size", List.of(changedIcon("width", 32))),
                Arguments.of("zero width", List.of(changedIcon("width", 0))),
                Arguments.of("fractional height", List.of(changedIcon("height", 1.5))),
                Arguments.of("string width", List.of(changedIcon("width", "24"))));
    }

    private static Map<String, Object> changedIcon(String key, Object value) {
        Map<String, Object> icon = StyleTemplateFixtures.platformIcon("platform-chzzk");
        if (value == null) icon.remove(key);
        else icon.put(key, value);
        return icon;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTemplates")
    void rejectsInvalidTemplates(String name, Consumer<Map<String, Object>> change) {
        Map<String, Object> template = template();
        change.accept(template);
        assertThatThrownBy(() -> validator.validateStyleTemplate(template))
                .isInstanceOf(InvalidClipEditProjectException.class);
    }

    static Stream<Arguments> invalidTemplates() {
        return Stream.of(
                invalid("unknown field", template -> template.put("owner", "me")),
                invalid("empty label", template -> template.put("label", "")),
                invalid("missing presets", template -> template.remove("presets")),
                invalid("missing role preset", template -> map(template.get("presets")).remove("caption")),
                invalid("zero version", template -> template.put("version", 0)),
                invalid("fractional aspect", template -> map(template.get("aspect")).put("width", 1.5)),
                invalid("caption hidden", template -> template.put("hiddenRoles", List.of("caption"))),
                invalid("repeated hidden role", template -> template.put("hiddenRoles", List.of("title", "title"))),
                invalid("unknown detected face", template -> template.put("detectedFace", "keep")),
                invalid("translucent background",
                        template -> map(template.get("layout")).put("background", "#00000080")),
                invalid("background beside layout", template -> template.put("background", "#336699")),
                invalid("translucent template background", template -> {
                    template.remove("layout");
                    template.put("background", "#00000080");
                }),
                invalid("chat hidden", template -> template.put("hiddenRoles", List.of("chat"))),
                invalid("chat hidden beside a role", template -> template.put("hiddenRoles",
                        List.of("streamer-name", "chat"))),
                invalid("null chat preset", template -> map(template.get("presets")).put("chat", null)),
                invalid("non-object chat preset", template -> map(template.get("presets")).put("chat", "chat-bubble")),
                invalid("chat preset missing id", template -> chat(template).remove("id")),
                invalid("chat preset missing version", template -> chat(template).remove("version")),
                invalid("chat preset missing style", template -> chat(template).remove("style")),
                invalid("chat preset missing place", template -> chat(template).remove("place")),
                invalid("chat preset missing a required style field",
                        template -> map(chat(template).get("style")).remove("fontFamily")),
                invalid("chat preset with bad style color",
                        template -> map(chat(template).get("style")).put("boxDepthColor", "transparent")),
                invalid("chat preset with bad font weight",
                        template -> map(chat(template).get("style")).put("fontWeight", 0)),
                invalid("chat preset with unknown style field",
                        template -> map(chat(template).get("style")).put("bubbleTail", true)),
                invalid("chat preset with unknown field", template -> chat(template).put("platform", "chzzk")),
                invalid("chat preset with zero version", template -> chat(template).put("version", 0)),
                invalid("chat preset with blank id", template -> chat(template).put("id", " ")),
                invalid("chat preset with empty place",
                        template -> chat(template).put("place", Map.of("x", 0, "y", 0, "w", 1, "h", 0))),
                invalid("chat preset in place of a role preset", template -> {
                    chat(template);
                    map(template.get("presets")).remove("title");
                }),
                invalid("unknown fifth preset", template -> {
                    chat(template);
                    map(template.get("presets")).put("header", StyleTemplateFixtures.chatPreset());
                }));
    }

    /** Adds a chat preset to the template and returns it for changes. */
    private static Map<String, Object> chat(Map<String, Object> template) {
        Map<String, Object> preset = StyleTemplateFixtures.chatPreset();
        map(template.get("presets")).put("chat", preset);
        return preset;
    }

    private static Arguments invalid(String name, Consumer<Map<String, Object>> change) {
        return Arguments.of(name, change);
    }

    private static Map<String, Object> template() {
        return StyleTemplateFixtures.template();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }
}
