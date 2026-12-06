package com.captus.api.domain.collection.service;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import java.math.BigDecimal;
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
public class ClipEditProjectV2Validator {

    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
    private static final int MAX_ITEMS = 5_000;
    private static final int MAX_TRACKS = 100;
    private static final int MAX_TEXT_LENGTH = 5_000;
    private static final Set<String> STATIC_SOURCES =
            Set.of("/platform/chzzk.svg", "/platform/soop.svg", "/platform/youtube.svg");
    private static final Set<String> PLATFORM_ICON_IDS =
            Set.of("platform-chzzk", "platform-soop", "platform-youtube");
    private static final Set<String> TEXT_ROLES = Set.of("title", "streamer-name", "caption");
    // A template's presets and a document's template text: the three roles, plus the chat bubble look.
    private static final Set<String> TEMPLATE_PRESET_KEYS = Set.of("title", "streamer-name", "caption", "chat");
    private static final Set<String> REQUIRED_STYLE_FIELDS = Set.of(
            "fontFamily", "fontWeight", "fontSizeCqh", "color", "lineHeight",
            "shadowOffsetCqh", "shadowBlurCqh", "shadowColor", "shadowOpacity",
            "boxColor", "boxPadCqh", "boxRadiusCqh");

    private final ObjectMapper objectMapper;

    public void validate(Map<String, Object> project) {
        require(project != null);
        try {
            require(objectMapper.writeValueAsBytes(project).length <= ClipEditDocumentLimits.MAX_DOCUMENT_BYTES);
        } catch (JacksonException exception) {
            throw new InvalidClipEditProjectException();
        }
        keys(project, "version", "document", "mediaSources");
        require(integer(project, "version", 2) == 2);
        Map<?, ?> document = object(project.get("document"));
        validateDocument(document);
        Map<?, ?> assets = object(document.get("assets"));
        Map<?, ?> sources = object(project.get("mediaSources"));
        require(sources.keySet().equals(assets.keySet()));
        for (Map.Entry<?, ?> entry : sources.entrySet()) {
            String source = text(entry.getValue(), false);
            if (STATIC_SOURCES.contains(source)) {
                require("image".equals(object(assets.get(entry.getKey())).get("kind")));
                continue;
            }
            require(!source.startsWith("/") && source.matches("[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)*"));
            for (String segment : source.split("/")) {
                require(!segment.equals(".") && !segment.equals(".."));
            }
        }
    }

    /**
     * A user's saved style template, with the same fields as editor-core's {@code StyleTemplate}.
     * A missing version reads as 1, as the editor parses it.
     */
    public void validateStyleTemplate(Map<String, Object> template) {
        require(template != null);
        keys(template, "id", "version", "label", "aspect", "presets", "hiddenRoles", "layout", "background",
                "detectedFace", "streamerIcons");
        identifier(template.get("id"));
        if (template.containsKey("version")) {
            integer(template, "version", 1);
        }
        require(!text(template.get("label"), true).isEmpty());
        if (template.containsKey("aspect")) {
            Map<?, ?> aspect = object(template.get("aspect"));
            keys(aspect, "width", "height");
            integer(aspect, "width", 1);
            integer(aspect, "height", 1);
        }
        templatePresets(object(template.get("presets")));
        if (template.containsKey("streamerIcons")) {
            streamerIcons(template.get("streamerIcons"));
        }
        if (template.containsKey("hiddenRoles")) {
            hiddenRoles(template.get("hiddenRoles"));
        }
        if (template.containsKey("layout")) {
            templateLayout(object(template.get("layout")));
        }
        templateBackground(template);
        if (template.containsKey("detectedFace")) {
            choice(template.get("detectedFace"), "add", "remove");
        }
    }

    private void validateDocument(Map<?, ?> document) {
        keys(document, "version", "canvas", "durationMs", "assets", "transcripts", "tracks", "template");
        require(integer(document, "version", 2) == 2);
        if (document.containsKey("template")) {
            template(object(document.get("template")));
        }
        Map<?, ?> canvas = object(document.get("canvas"));
        keys(canvas, "width", "height", "fps", "background");
        integer(canvas, "width", 1);
        integer(canvas, "height", 1);
        require(number(canvas, "fps") > 0);
        if (canvas.containsKey("background")) {
            color(canvas.get("background"), false);
        }
        long duration = integer(document, "durationMs", 1);
        Map<?, ?> assets = object(document.get("assets"));
        validateAssets(assets);
        Map<?, ?> transcripts = object(document.get("transcripts"));
        validateTranscripts(transcripts, assets);
        List<?> tracks = array(document.get("tracks"));
        require(tracks.size() <= MAX_TRACKS);
        Map<String, Map<?, ?>> clips = new HashMap<>();
        Set<String> trackIds = new HashSet<>();
        Set<String> trackRoles = new HashSet<>();
        for (Object value : tracks) {
            Map<?, ?> track = object(value);
            require(trackIds.add(identifier(track.get("id"))));
            text(track.get("label"), true);
            bool(track.get("locked"));
            bool(track.get("hidden"));
            String kind = choice(track.get("kind"), "video", "audio", "image", "text", "caption");
            if (kind.equals("caption")) {
                keys(track, "id", "kind", "label", "locked", "hidden", "transcriptId",
                        "sourceClipIds", "appearance", "cueOverrides");
                continue;
            }
            keys(track, "id", "kind", "label", "locked", "hidden", "role", "clips");
            String role = null;
            if (track.containsKey("role")) {
                require(kind.equals("text"));
                role = choice(track.get("role"), "title", "streamer-name");
                require(trackRoles.add(role));
            }
            long previousEnd = 0;
            for (Object item : array(track.get("clips"))) {
                Map<?, ?> clip = object(item);
                require(clips.put(identifier(clip.get("id")), clip) == null);
                require(clips.size() <= MAX_ITEMS && kind.equals(clip.get("kind")));
                long start = integer(clip, "startMs", 0);
                long length = integer(clip, "durationMs", 1);
                require(start >= previousEnd && start <= duration - length);
                previousEnd = start + length;
                validateClip(clip, kind, role, length, assets);
            }
        }
        for (Map<?, ?> clip : clips.values()) {
            if (clip.containsKey("linkedToClipId")) {
                validateLinkedClip(clip, clips);
            }
        }
        for (Object value : tracks) {
            Map<?, ?> track = object(value);
            if ("caption".equals(track.get("kind"))) {
                validateCaption(track, assets, transcripts, clips);
            }
        }
    }

    private void validateAssets(Map<?, ?> assets) {
        for (Map.Entry<?, ?> entry : assets.entrySet()) {
            Map<?, ?> asset = object(entry.getValue());
            require(identifier(entry.getKey()).equals(identifier(asset.get("id"))));
            text(asset.get("label"), true);
            String kind = choice(asset.get("kind"), "video", "audio", "image");
            switch (kind) {
                case "video" -> keys(asset, "id", "kind", "label", "durationMs", "width", "height", "streamerRegion");
                case "audio" -> keys(asset, "id", "kind", "label", "durationMs");
                case "image" -> keys(asset, "id", "kind", "label", "width", "height");
                default -> throw new InvalidClipEditProjectException();
            }
            if (!kind.equals("image")) {
                integer(asset, "durationMs", 1);
            }
            if (!kind.equals("audio")) {
                integer(asset, "width", 1);
                integer(asset, "height", 1);
            }
            if (asset.containsKey("streamerRegion")) {
                sourceRectangle(object(asset.get("streamerRegion")), asset);
            }
        }
    }

    private void validateTranscripts(Map<?, ?> transcripts, Map<?, ?> assets) {
        int cueCount = 0;
        for (Map.Entry<?, ?> entry : transcripts.entrySet()) {
            Map<?, ?> transcript = object(entry.getValue());
            keys(transcript, "id", "assetId", "cues");
            require(identifier(entry.getKey()).equals(identifier(transcript.get("id"))));
            Map<?, ?> asset = object(assets.get(identifier(transcript.get("assetId"))));
            require(!"image".equals(asset.get("kind")));
            long duration = integer(asset, "durationMs", 1);
            Set<String> cueIds = new HashSet<>();
            for (Object value : array(transcript.get("cues"))) {
                require(++cueCount <= MAX_ITEMS);
                Map<?, ?> cue = object(value);
                keys(cue, "id", "startMs", "endMs", "text");
                require(cueIds.add(identifier(cue.get("id"))));
                sourceRange(cue, duration);
                text(cue.get("text"), true);
            }
        }
    }

    private void validateClip(Map<?, ?> clip, String kind, String trackRole, long duration, Map<?, ?> assets) {
        switch (kind) {
            case "video" -> keys(clip, "id", "kind", "startMs", "durationMs", "assetId", "sourceInMs",
                    "place", "crop", "opacity", "gain", "linkedToClipId");
            case "audio" -> keys(clip, "id", "kind", "startMs", "durationMs", "assetId", "sourceInMs",
                    "gain", "fadeInMs", "fadeOutMs");
            case "image" -> keys(clip, "id", "kind", "startMs", "durationMs", "assetId", "place", "opacity");
            case "text" -> keys(clip, "id", "kind", "startMs", "durationMs", "text", "appearance", "role", "icons",
                    "variant");
            default -> throw new InvalidClipEditProjectException();
        }
        if (kind.equals("text")) {
            text(clip.get("text"), true);
            appearance(object(clip.get("appearance")));
            // Legacy documents keep title/streamer-name on the clip; new documents put them on the track.
            if (clip.containsKey("role")) {
                require(trackRole == null);
                choice(clip.get("role"), "title", "streamer-name", "caption");
            }
            boolean chat = clip.containsKey("variant");
            if (chat) {
                // A chat bubble is independent text: no track or clip role, and at least one icon.
                choice(clip.get("variant"), "chat");
                require(trackRole == null && !clip.containsKey("role") && clip.containsKey("icons")
                        && !array(clip.get("icons")).isEmpty());
            }
            if (clip.containsKey("icons")) {
                require(chat || "streamer-name".equals(clip.get("role")) || "streamer-name".equals(trackRole));
                Set<String> icons = new HashSet<>();
                for (Object value : array(clip.get("icons"))) {
                    String assetId = identifier(value);
                    require(icons.add(assetId) && "image".equals(object(assets.get(assetId)).get("kind")));
                }
            }
            return;
        }
        Map<?, ?> asset = object(assets.get(identifier(clip.get("assetId"))));
        require(kind.equals(asset.get("kind")));
        if (!kind.equals("image")) {
            require(integer(clip, "sourceInMs", 0) <= integer(asset, "durationMs", 1) - duration);
            range(clip, "gain", 0, 1);
        }
        if (!kind.equals("audio")) {
            rectangle(object(clip.get("place")));
            range(clip, "opacity", 0, 1);
        }
        if (kind.equals("audio")) {
            require(integer(clip, "fadeInMs", 0) <= duration);
            require(integer(clip, "fadeOutMs", 0) <= duration);
        }
        if (clip.containsKey("crop")) {
            sourceRectangle(object(clip.get("crop")), asset);
        }
    }

    private void validateLinkedClip(Map<?, ?> clip, Map<String, Map<?, ?>> clips) {
        Map<?, ?> parent = object(clips.get(identifier(clip.get("linkedToClipId"))));
        require("video".equals(parent.get("kind")) && !parent.get("id").equals(clip.get("id")));
        require(!parent.containsKey("linkedToClipId") && parent.get("assetId").equals(clip.get("assetId")));
        long start = integer(clip, "startMs", 0);
        long parentStart = integer(parent, "startMs", 0);
        require(integer(clip, "sourceInMs", 0) - start == integer(parent, "sourceInMs", 0) - parentStart);
        require(start >= parentStart);
        require(start + integer(clip, "durationMs", 1) <= parentStart + integer(parent, "durationMs", 1));
    }

    private void validateCaption(Map<?, ?> track, Map<?, ?> assets, Map<?, ?> transcripts,
            Map<String, Map<?, ?>> clips) {
        Map<?, ?> transcript = object(transcripts.get(identifier(track.get("transcriptId"))));
        Map<?, ?> asset = object(assets.get(transcript.get("assetId")));
        long sourceDuration = integer(asset, "durationMs", 1);
        appearance(object(track.get("appearance")));
        Set<String> sourceIds = new HashSet<>();
        List<?> sourceClipIds = array(track.get("sourceClipIds"));
        require(!sourceClipIds.isEmpty());
        for (Object value : sourceClipIds) {
            String sourceId = identifier(value);
            require(sourceIds.add(sourceId));
            Map<?, ?> clip = object(clips.get(sourceId));
            require(Set.of("video", "audio").contains(clip.get("kind")));
            require(transcript.get("assetId").equals(clip.get("assetId")));
            require(!clip.containsKey("linkedToClipId"));
        }
        Set<String> cueIds = new HashSet<>();
        for (Object value : array(transcript.get("cues"))) {
            cueIds.add(identifier(object(value).get("id")));
        }
        int overrideCount = 0;
        for (Map.Entry<?, ?> entry : object(track.get("cueOverrides")).entrySet()) {
            require(sourceIds.contains(identifier(entry.getKey())));
            for (Map.Entry<?, ?> cueEntry : object(entry.getValue()).entrySet()) {
                require(++overrideCount <= MAX_ITEMS);
                String cueId = identifier(cueEntry.getKey());
                Map<?, ?> override = object(cueEntry.getValue());
                keys(override, "style", "place", "text", "deleted", "range");
                appearanceOverride(override);
                if (override.containsKey("text")) {
                    text(override.get("text"), true);
                }
                if (override.containsKey("deleted")) {
                    bool(override.get("deleted"));
                }
                require(cueIds.contains(cueId) || (override.containsKey("text") && override.containsKey("range")));
                if (override.containsKey("range")) {
                    Map<?, ?> cueRange = object(override.get("range"));
                    keys(cueRange, "startMs", "endMs");
                    sourceRange(cueRange, sourceDuration);
                }
            }
        }
    }

    private void template(Map<?, ?> template) {
        keys(template, "id", "version", "label", "presets", "text", "layout", "background", "hiddenRoles",
                "streamerIcons", "streamerIconsKept", "streamerIconsOverride");
        // Without an applied template, only current role defaults remain.
        boolean applied = template.containsKey("id");
        require(applied == template.containsKey("version") && applied == template.containsKey("presets"));
        if (!applied) {
            keys(template, "text", "streamerIconsOverride");
        } else {
            identifier(template.get("id"));
            integer(template, "version", 1);
            templatePresets(object(template.get("presets")));
        }
        if (template.containsKey("label")) {
            require(!text(template.get("label"), true).isEmpty());
        }
        if (template.containsKey("streamerIcons")) {
            streamerIcons(template.get("streamerIcons"));
        }
        if (template.containsKey("streamerIconsKept")) {
            // The list a template without icons kept as its baseline; never alongside the template's own.
            require(!template.containsKey("streamerIcons"));
            streamerIcons(template.get("streamerIconsKept"));
        }
        if (template.containsKey("streamerIconsOverride")) {
            streamerIcons(template.get("streamerIconsOverride"));
        }
        Map<?, ?> text = object(template.get("text"));
        keys(text, TEMPLATE_PRESET_KEYS);
        for (Object value : text.values()) {
            appearance(object(value));
        }
        if (template.containsKey("layout")) {
            templateLayout(object(template.get("layout")));
        }
        if (template.containsKey("hiddenRoles")) {
            hiddenRoles(template.get("hiddenRoles"));
        }
        templateBackground(template);
    }

    /** A background stands in for a layout's only when a template has no video layout. */
    private void templateBackground(Map<?, ?> template) {
        if (!template.containsKey("background")) {
            return;
        }
        require(!template.containsKey("layout"));
        color(template.get("background"), false);
    }

    /** Portable icon snapshots refer only to the host's built-in catalog, never URLs. */
    private void streamerIcons(Object value) {
        List<?> icons = array(value);
        require(icons.size() <= PLATFORM_ICON_IDS.size());
        Set<String> ids = new HashSet<>();
        for (Object item : icons) {
            Map<?, ?> icon = object(item);
            keys(icon, "id", "kind", "label", "width", "height");
            String id = identifier(icon.get("id"));
            require(PLATFORM_ICON_IDS.contains(id) && ids.add(id));
            choice(icon.get("kind"), "image");
            text(icon.get("label"), true);
            // Applying a template adds these assets under the same rules as the media service.
            require(integer(icon, "width", 1) == 24 && integer(icon, "height", 1) == 24);
        }
    }

    /** Every role has a preset; a chat bubble look is there only when the template carries one. */
    private void templatePresets(Map<?, ?> presets) {
        keys(presets, TEMPLATE_PRESET_KEYS);
        require(presets.keySet().containsAll(TEXT_ROLES));
        for (Object value : presets.values()) {
            preset(object(value));
        }
    }

    private void templateLayout(Map<?, ?> layout) {
        keys(layout, "background", "main", "face", "mainWithoutFace");
        color(layout.get("background"), false);
        videoSlot(object(layout.get("main")));
        videoSlot(object(layout.get("face")));
        if (layout.containsKey("mainWithoutFace")) {
            videoSlot(object(layout.get("mainWithoutFace")));
        }
    }

    private void hiddenRoles(Object value) {
        Set<String> roles = new HashSet<>();
        for (Object role : array(value)) {
            require(roles.add(choice(role, "title", "streamer-name")));
        }
    }

    private void videoSlot(Map<?, ?> slot) {
        keys(slot, "place", "fit");
        rectangle(object(slot.get("place")));
        choice(slot.get("fit"), "contain", "cover");
    }

    private void preset(Map<?, ?> preset) {
        keys(preset, "id", "version", "style", "place");
        identifier(preset.get("id"));
        integer(preset, "version", 1);
        style(object(preset.get("style")), false);
        rectangle(object(preset.get("place")));
    }

    private void appearance(Map<?, ?> appearance) {
        keys(appearance, "preset", "overrides");
        preset(object(appearance.get("preset")));
        Map<?, ?> overrides = object(appearance.get("overrides"));
        keys(overrides, "style", "place");
        appearanceOverride(overrides);
    }

    private void appearanceOverride(Map<?, ?> overrides) {
        if (overrides.containsKey("style")) {
            style(object(overrides.get("style")), true);
        }
        if (overrides.containsKey("place")) {
            rectangle(object(overrides.get("place")));
        }
    }

    private void style(Map<?, ?> style, boolean partial) {
        require(partial || style.keySet().containsAll(REQUIRED_STYLE_FIELDS));
        for (Map.Entry<?, ?> entry : style.entrySet()) {
            String field = identifier(entry.getKey());
            Object value = entry.getValue();
            switch (field) {
                case "fontFamily", "accentFontFamily" -> text(value, false);
                case "fontWeight", "accentFontWeight" -> range(style, field, 1, 1000);
                case "fontStyle", "accentFontStyle" -> choice(value, "normal", "italic");
                case "textDecoration", "accentTextDecoration" -> choice(value, "none", "underline");
                case "color", "shadowColor", "strokeColor", "boxBorderColor", "boxDepthColor", "boxGlowColor",
                        "accentColor", "accentShadowColor", "accentStrokeColor" -> color(value, false);
                case "boxColor", "accentBoxColor" -> color(value, true);
                case "fontSizeCqh", "lineHeight", "iconSizeEm", "accentFontSizeCqh" -> require(number(style, field) > 0);
                case "shadowOffsetCqh", "shadowBlurCqh", "boxPadCqh", "boxRadiusCqh", "boxBorderWidthCqh", "boxDepthCqh",
                        "boxGlowBlurCqh", "iconGapEm", "strokeWidthCqh",
                        "accentShadowOffsetCqh", "accentShadowBlurCqh", "accentBoxPadCqh", "accentBoxRadiusCqh",
                        "accentStrokeWidthCqh" -> require(number(style, field) >= 0);
                case "shadowOpacity", "boxGlowOpacity", "accentShadowOpacity" -> range(style, field, 0, 1);
                case "animationIn" -> choice(value, "none", "fade", "pop", "slide-up");
                case "animationOut" -> choice(value, "none", "fade");
                case "animationInMs", "animationOutMs" -> require(integer(style, field, 1) <= 10_000);
                default -> throw new InvalidClipEditProjectException();
            }
        }
    }

    private void rectangle(Map<?, ?> rectangle) {
        keys(rectangle, "x", "y", "w", "h");
        number(rectangle, "x");
        number(rectangle, "y");
        require(number(rectangle, "w") > 0 && number(rectangle, "h") > 0);
    }

    private void sourceRectangle(Map<?, ?> rectangle, Map<?, ?> asset) {
        rectangle(rectangle);
        double x = number(rectangle, "x");
        double y = number(rectangle, "y");
        require(x >= 0 && y >= 0);
        require(x + number(rectangle, "w") <= number(asset, "width"));
        require(y + number(rectangle, "h") <= number(asset, "height"));
    }

    private void sourceRange(Map<?, ?> range, long duration) {
        long start = integer(range, "startMs", 0);
        long end = integer(range, "endMs", 0);
        require(start < end && end <= duration);
    }

    private Map<?, ?> object(Object value) {
        require(value instanceof Map<?, ?>);
        Map<?, ?> result = (Map<?, ?>) value;
        require(result.size() <= MAX_ITEMS && !result.containsKey("__proto__"));
        return result;
    }

    private List<?> array(Object value) {
        require(value instanceof List<?>);
        List<?> result = (List<?>) value;
        require(result.size() <= MAX_ITEMS);
        return result;
    }

    private String text(Object value, boolean allowEmpty) {
        require(value instanceof String);
        String result = (String) value;
        require(result.length() <= MAX_TEXT_LENGTH && (allowEmpty || !result.isBlank()));
        return result;
    }

    private String identifier(Object value) {
        String result = text(value, false);
        require(!result.equals("__proto__"));
        return result;
    }

    private String choice(Object value, String... choices) {
        String result = text(value, false);
        require(Set.of(choices).contains(result));
        return result;
    }

    private void keys(Map<?, ?> value, String... allowed) {
        keys(value, Set.of(allowed));
    }

    private void keys(Map<?, ?> value, Set<String> allowed) {
        require(allowed.containsAll(value.keySet()));
    }

    private double number(Map<?, ?> value, String field) {
        require(value.get(field) instanceof Number);
        double result = ((Number) value.get(field)).doubleValue();
        require(Double.isFinite(result));
        return result;
    }

    private long integer(Map<?, ?> value, String field, long minimum) {
        double result = number(value, field);
        require(result >= minimum && result <= MAX_SAFE_INTEGER && result == Math.rint(result));
        try {
            long exact = new BigDecimal(value.get(field).toString()).longValueExact();
            require(exact >= minimum && exact <= MAX_SAFE_INTEGER);
            return exact;
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new InvalidClipEditProjectException();
        }
    }

    private void range(Map<?, ?> value, String field, double minimum, double maximum) {
        double result = number(value, field);
        require(result >= minimum && result <= maximum);
    }

    private void color(Object value, boolean box) {
        String result = text(value, false);
        require(box ? result.equals("transparent") || result.matches("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")
                : result.matches("#[0-9a-fA-F]{6}"));
    }

    private void bool(Object value) {
        require(value instanceof Boolean);
    }

    private void require(boolean condition) {
        if (!condition) {
            throw new InvalidClipEditProjectException();
        }
    }
}
