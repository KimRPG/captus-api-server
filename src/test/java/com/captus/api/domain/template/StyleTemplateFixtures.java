package com.captus.api.domain.template;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

public final class StyleTemplateFixtures {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private StyleTemplateFixtures() {
    }

    /** The editor's built-in catalog, dumped from editor-core BUILTIN_STYLE_TEMPLATES. */
    public static List<Map<String, Object>> builtInTemplates() {
        try (InputStream input = StyleTemplateFixtures.class
                .getResourceAsStream("/style-templates/builtin.json")) {
            return OBJECT_MAPPER.readValue(input, new TypeReference<>() {});
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public static Map<String, Object> platformIcon(String id) {
        return new java.util.LinkedHashMap<>(Map.of(
                "id", id, "kind", "image", "label", id, "width", 24, "height", 24));
    }

    /**
     * A chat bubble look as templates carry it ({@code presets.chat}), shaped like editor-core's
     * DEFAULT_CHAT_PRESET. Mutable, including its style and place.
     */
    public static Map<String, Object> chatPreset() {
        Map<String, Object> style = new java.util.LinkedHashMap<>(Map.of(
                "fontFamily", "Paperlogy", "fontWeight", 800, "fontSizeCqh", 3.4, "color", "#17191C",
                "lineHeight", 1.25, "shadowOffsetCqh", 0, "shadowBlurCqh", 0, "shadowColor", "#000000",
                "shadowOpacity", 0, "boxColor", "#FFFFFF"));
        style.putAll(Map.of("boxPadCqh", 1.1, "boxRadiusCqh", 1.4, "boxBorderColor", "#3D424A",
                "boxBorderWidthCqh", 0.4, "boxDepthColor", "#2B2E34", "boxDepthCqh", 0.5,
                "boxGlowColor", "#3D424A", "boxGlowOpacity", 0, "boxGlowBlurCqh", 2.2, "iconSizeEm", 1.2));
        style.put("iconGapEm", 0.45);
        return new java.util.LinkedHashMap<>(Map.of(
                "id", "chat-bubble", "version", 1, "style", style,
                "place", new java.util.LinkedHashMap<>(Map.of("x", 0.04, "y", 0.15, "w", 0.92, "h", 0.2))));
    }

    /** A fresh, mutable copy of the first built-in template. */
    public static Map<String, Object> template() {
        return builtInTemplates().getFirst();
    }
}
