package com.captus.api.domain.template.service;

import com.captus.api.domain.collection.exception.InvalidClipEditProjectException;
import com.captus.api.domain.collection.service.ClipEditProjectV2Validator;
import com.captus.api.domain.template.config.StyleTemplateGenerationProperties;
import com.captus.api.domain.template.dto.StyleTemplateReferenceImage;
import com.captus.api.domain.template.exception.StyleTemplateException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@EnableConfigurationProperties(StyleTemplateGenerationProperties.class)
public class StyleTemplateGenerationService {

    private static final int MAX_IMAGE_BYTES = 30 * 1024 * 1024;
    private static final long MAX_IMAGE_PIXELS = 20_000_000;
    private static final String RESPONSES_URI = "https://api.openai.com/v1/responses";
    private static final Set<String> OPTIONAL_STYLE_FIELDS = Set.of(
            "fontStyle", "textDecoration", "iconSizeEm", "iconGapEm", "accentFontFamily", "accentFontWeight",
            "accentFontStyle", "accentTextDecoration", "accentFontSizeCqh", "accentColor",
            "accentShadowOffsetCqh", "accentShadowBlurCqh", "accentShadowColor", "accentShadowOpacity",
            "accentBoxColor", "accentBoxPadCqh", "accentBoxRadiusCqh", "accentStrokeColor", "accentStrokeWidthCqh");

    private final StyleTemplateGenerationProperties properties;
    private final ClipEditProjectV2Validator validator;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final String instructions;
    private final JsonNode schema;
    private final List<EditorFont> fonts;

    @Autowired
    public StyleTemplateGenerationService(StyleTemplateGenerationProperties properties,
            ClipEditProjectV2Validator validator, ObjectMapper objectMapper) throws IOException {
        this(properties, validator, objectMapper, createRestClient());
    }

    StyleTemplateGenerationService(StyleTemplateGenerationProperties properties,
            ClipEditProjectV2Validator validator, ObjectMapper objectMapper, RestClient restClient)
            throws IOException {
        this.properties = properties;
        this.validator = validator;
        this.objectMapper = objectMapper;
        this.restClient = restClient;
        fonts = objectMapper.readValue(new ClassPathResource("style-templates/generation-fonts.json")
                .getContentAsString(StandardCharsets.UTF_8), new TypeReference<>() {});
        instructions = new ClassPathResource("style-templates/generation-prompt.txt")
                .getContentAsString(StandardCharsets.UTF_8)
                .replace("{{AVAILABLE_FONTS}}", objectMapper.writeValueAsString(fonts));
        schema = objectMapper.readTree(new ClassPathResource("style-templates/generation-schema.json")
                .getContentAsString(StandardCharsets.UTF_8));
    }

    public Map<String, Object> generate(MultipartFile image) {
        return generate(prepare(image));
    }

    public StyleTemplateReferenceImage prepare(MultipartFile image) {
        StyleTemplateReferenceImage reference = readImage(image);
        requireConfiguration();
        return reference;
    }

    private void requireConfiguration() {
        if (properties.apiKey() == null || properties.apiKey().isBlank()) {
            throw new StyleTemplateException(HttpStatus.SERVICE_UNAVAILABLE,
                    "style_template_generation_unavailable");
        }
    }

    public Map<String, Object> generate(StyleTemplateReferenceImage reference) {
        requireConfiguration();
        Map<String, Object> request = Map.of(
                "model", "gpt-6-luna",
                "store", false,
                "max_output_tokens", 6000,
                "instructions", instructions,
                "input", List.of(Map.of("role", "user", "content", List.of(
                        Map.of("type", "input_text", "text", "Extract a reusable style template. Image size: "
                                + reference.width() + " x " + reference.height()
                                + " pixels. Output canvas: 1080 x 1920 (9:16)."),
                        Map.of("type", "input_image", "detail", "high", "image_url",
                                "data:" + reference.mimeType() + ";base64,"
                                        + Base64.getEncoder().encodeToString(reference.bytes()))))),
                "text", Map.of("format", Map.of("type", "json_schema", "name", "style_template",
                        "strict", true, "schema", schema)));
        try {
            JsonNode response = restClient.post().uri(RESPONSES_URI)
                    .headers(headers -> headers.setBearerAuth(properties.apiKey()))
                    .contentType(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class);
            Map<String, Object> template = parseTemplate(response);
            template.put("id", "user:" + UUID.randomUUID());
            template.put("aspect", Map.of("width", 9, "height", 16));
            omitUnsetStyleFields(template);
            validator.validateStyleTemplate(template);
            validateGeneratedDesign(template);
            if (((String) template.get("label")).length() > StyleTemplateService.MAX_LABEL_LENGTH
                    || objectMapper.writeValueAsBytes(template).length > StyleTemplateService.MAX_TEMPLATE_BYTES) {
                throw generationFailed();
            }
            return template;
        } catch (RestClientException | JacksonException | InvalidClipEditProjectException exception) {
            // Provider response bodies can contain user content; expose only our stable error code.
            throw generationFailed();
        }
    }

    private void omitUnsetStyleFields(Map<String, Object> template) {
        if (!(template.get("presets") instanceof Map<?, ?> presets)) throw generationFailed();
        for (Object value : presets.values()) {
            if (!(value instanceof Map<?, ?> preset)
                    || !(preset.get("style") instanceof Map<?, ?> style)) throw generationFailed();
            // Structured Outputs requires every field; the editor represents optional styles by omission.
            style.entrySet().removeIf(entry -> entry.getValue() == null
                    && OPTIONAL_STYLE_FIELDS.contains(entry.getKey()));
        }
    }

    private void validateGeneratedDesign(Map<String, Object> template) {
        for (Object value : ((Map<?, ?>) template.get("presets")).values()) {
            Map<?, ?> preset = (Map<?, ?>) value;
            validateCanvasPlace((Map<?, ?>) preset.get("place"));
            Map<?, ?> style = (Map<?, ?>) preset.get("style");
            validateFont(style.get("fontFamily"), style.get("fontWeight"));
            if (style.containsKey("accentFontFamily") || style.containsKey("accentFontWeight")) {
                validateFont(style.containsKey("accentFontFamily") ? style.get("accentFontFamily") : style.get("fontFamily"),
                        style.containsKey("accentFontWeight") ? style.get("accentFontWeight") : style.get("fontWeight"));
            }
        }
        if (template.get("layout") instanceof Map<?, ?> layout) {
            for (String slot : List.of("main", "face", "mainWithoutFace")) {
                if (layout.get(slot) instanceof Map<?, ?> video) validateCanvasPlace((Map<?, ?>) video.get("place"));
            }
        }
    }

    private void validateFont(Object family, Object weight) {
        double number = ((Number) weight).doubleValue();
        EditorFont font = fonts.stream().filter(entry -> entry.family().equals(family)).findFirst()
                .orElseThrow(StyleTemplateGenerationService::generationFailed);
        boolean available = font.weightRange().size() == 2
                ? number >= font.weightRange().getFirst() && number <= font.weightRange().getLast()
                : font.weights().contains((int) number);
        if (number != Math.rint(number) || !available) throw generationFailed();
    }

    private void validateCanvasPlace(Map<?, ?> place) {
        double x = ((Number) place.get("x")).doubleValue();
        double y = ((Number) place.get("y")).doubleValue();
        double width = ((Number) place.get("w")).doubleValue();
        double height = ((Number) place.get("h")).doubleValue();
        if (x < 0 || y < 0 || x + width > 1 + 1e-9 || y + height > 1 + 1e-9) throw generationFailed();
    }

    private Map<String, Object> parseTemplate(JsonNode response) {
        if (response == null || !"completed".equals(response.path("status").asText())) {
            throw generationFailed();
        }
        String outputText = null;
        for (JsonNode output : response.path("output")) {
            if (!"message".equals(output.path("type").asText())) {
                continue;
            }
            for (JsonNode content : output.path("content")) {
                if ("refusal".equals(content.path("type").asText())) {
                    throw new StyleTemplateException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "style_template_generation_refused");
                }
                if ("output_text".equals(content.path("type").asText())) {
                    if (outputText != null) {
                        throw generationFailed();
                    }
                    outputText = content.path("text").asText();
                }
            }
        }
        if (outputText == null || outputText.isBlank()
                || outputText.getBytes(StandardCharsets.UTF_8).length > StyleTemplateService.MAX_TEMPLATE_BYTES) {
            throw generationFailed();
        }
        Map<String, Object> template = objectMapper.readValue(outputText, new TypeReference<>() {});
        if (template == null || !Set.of("label", "presets", "layout", "hiddenRoles").containsAll(template.keySet())) {
            throw generationFailed();
        }
        return new LinkedHashMap<>(template);
    }

    private StyleTemplateReferenceImage readImage(MultipartFile image) {
        if (image.isEmpty() || image.getSize() > MAX_IMAGE_BYTES) {
            throw invalidImage();
        }
        try {
            byte[] bytes = image.getBytes();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) {
                    throw invalidImage();
                }
                var reader = readers.next();
                try {
                    String format = reader.getFormatName();
                    if (!format.equalsIgnoreCase("png") && !format.equalsIgnoreCase("jpeg")) {
                        throw invalidImage();
                    }
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    if (width <= 0 || height <= 0 || (long) width * height > MAX_IMAGE_PIXELS) {
                        throw invalidImage();
                    }
                    reader.read(0);
                    String mime = format.equalsIgnoreCase("png") ? "image/png" : "image/jpeg";
                    return new StyleTemplateReferenceImage(width, height, mime, bytes);
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException exception) {
            throw invalidImage();
        }
    }

    private static StyleTemplateException invalidImage() {
        return new StyleTemplateException(HttpStatus.BAD_REQUEST, "invalid_style_template_image");
    }

    private static StyleTemplateException generationFailed() {
        return new StyleTemplateException(HttpStatus.BAD_GATEWAY, "style_template_generation_failed");
    }

    private static RestClient createRestClient() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(90));
        return RestClient.builder().requestFactory(factory).build();
    }

    private record EditorFont(String family, String label, List<Integer> weights, List<Integer> weightRange) {}

}
