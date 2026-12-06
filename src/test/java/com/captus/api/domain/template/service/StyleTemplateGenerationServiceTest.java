package com.captus.api.domain.template.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.collection.service.ClipEditProjectV2Validator;
import com.captus.api.domain.template.StyleTemplateFixtures;
import com.captus.api.domain.template.config.StyleTemplateGenerationProperties;
import com.captus.api.domain.template.exception.StyleTemplateException;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

class StyleTemplateGenerationServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ClipEditProjectV2Validator validator = new ClipEditProjectV2Validator(objectMapper);
    private MockRestServiceServer server;
    private RestClient restClient;
    private StyleTemplateGenerationService service;

    @BeforeEach
    void setUp() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        service = new StyleTemplateGenerationService(
                new StyleTemplateGenerationProperties("test-key"), validator, objectMapper, restClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void sendsImageToLunaAndReturnsASaveableDraft(String format) throws Exception {
        byte[] bytes = image(format);
        Map<String, Object> generated = generatedTemplate();
        generated.remove("id");
        generated.remove("version");
        generated.remove("aspect");
        server.expect(requestTo("https://api.openai.com/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(request -> {
                    var body = objectMapper.readTree(((MockClientHttpRequest) request).getBodyAsString());
                    assertThat(body.path("model").asText()).isEqualTo("gpt-6-luna");
                    assertThat(body.path("store").asBoolean()).isFalse();
                    assertThat(body.at("/text/format/strict").asBoolean()).isTrue();
                    assertThat(body.at("/text/format/schema/properties/presets").isObject()).isTrue();
                    assertThat(body.path("instructions").asText()).contains("1080 x 1920", "RIDIBatang", "Galmuri9")
                            .doesNotContain("{{AVAILABLE_FONTS}}");
                    assertThat(body.at("/text/format/schema/properties").has("streamerIcons")).isFalse();
                    assertThat(body.at("/input/0/content/1/image_url").asText())
                            .isEqualTo("data:image/" + format + ";base64,"
                                    + Base64.getEncoder().encodeToString(bytes));
                })
                .andRespond(withSuccess(completed(objectMapper.writeValueAsString(generated)),
                        MediaType.APPLICATION_JSON));

        // Actual bytes determine the type, not the untrusted file name or content-type.
        Map<String, Object> template = service.generate(
                new MockMultipartFile("image", "wrong.txt", "text/plain", bytes));

        assertThat((String) template.get("id")).matches("user:[0-9a-f-]{36}");
        assertThat(template).containsOnlyKeys("id", "aspect", "label", "presets", "layout", "hiddenRoles");
        assertThat(template.get("aspect")).isEqualTo(Map.of("width", 9, "height", 16));
        assertThat(template.get("presets")).isEqualTo(generated.get("presets"));
        validator.validateStyleTemplate(template);
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"160,90", "100,100", "90,125"})
    void alwaysProducesPortraitAspectForOtherReferenceShapes(int width, int height) throws Exception {
        expectResponse(completed(objectMapper.writeValueAsString(generatedTemplate())));
        var template = service.generate(upload(image("png", width, height)));
        assertThat(template.get("aspect")).isEqualTo(Map.of("width", 9, "height", 16));
        server.verify();
    }

    @Test
    void preservesLastLineAccentsAndOmitsNullOptionalStyles() throws Exception {
        var generated = objectMapper.valueToTree(generatedTemplate());
        var style = (tools.jackson.databind.node.ObjectNode) generated.at("/presets/title/style");
        style.put("accentFontFamily", "BM JUA");
        style.put("accentFontWeight", 400);
        style.put("accentColor", "#FFD400");
        style.putNull("accentFontSizeCqh");
        style.putNull("accentStrokeColor");
        style.putNull("fontStyle");
        expectResponse(completed(objectMapper.writeValueAsString(generated)));

        var result = objectMapper.valueToTree(service.generate(upload(image("png"))));
        assertThat(result.at("/presets/title/style/accentFontFamily").asText()).isEqualTo("BM JUA");
        assertThat(result.at("/presets/title/style/accentFontWeight").asInt()).isEqualTo(400);
        assertThat(result.at("/presets/title/style/accentColor").asText()).isEqualTo("#FFD400");
        assertThat(result.at("/presets/title/style").has("accentFontSizeCqh")).isFalse();
        assertThat(result.at("/presets/title/style").has("accentStrokeColor")).isFalse();
        assertThat(result.at("/presets/title/style").has("fontStyle")).isFalse();
        server.verify();
    }

    @ParameterizedTest
    @CsvSource({"BM JUA,700", "SB Aggro,800", "Unknown Font,400", "Pretendard Variable,921", "Paperlogy,450"})
    void rejectsFontsAndWeightsUnavailableInEditor(String family, int weight) throws Exception {
        var generated = objectMapper.valueToTree(generatedTemplate());
        var style = (tools.jackson.databind.node.ObjectNode) generated.at("/presets/title/style");
        style.put("fontFamily", family).put("fontWeight", weight);
        expectResponse(completed(objectMapper.writeValueAsString(generated)));
        assertGenerationFailed();
    }

    @ParameterizedTest
    @ValueSource(ints = {45, 550, 920})
    void acceptsRealVariableFontWeightRange(int weight) throws Exception {
        var generated = objectMapper.valueToTree(generatedTemplate());
        var style = (tools.jackson.databind.node.ObjectNode) generated.at("/presets/title/style");
        style.put("fontFamily", "Pretendard Variable").put("fontWeight", weight);
        expectResponse(completed(objectMapper.writeValueAsString(generated)));
        var result = objectMapper.valueToTree(service.generate(upload(image("png"))));
        assertThat(result.at("/presets/title/style/fontWeight").asInt()).isEqualTo(weight);
        server.verify();
    }

    @Test
    void rejectsAccentFamilyWhenInheritedWeightIsUnavailable() throws Exception {
        var generated = objectMapper.valueToTree(generatedTemplate());
        ((tools.jackson.databind.node.ObjectNode) generated.at("/presets/title/style"))
                .put("accentFontFamily", "BM JUA").putNull("accentFontWeight");
        expectResponse(completed(objectMapper.writeValueAsString(generated)));
        assertGenerationFailed();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/presets/title/place", "/layout/main/place", "/layout/face/place"})
    void rejectsRectanglesExtendingBeyondOutputCanvas(String path) throws Exception {
        var generated = objectMapper.valueToTree(generatedTemplate());
        ((tools.jackson.databind.node.ObjectNode) generated.at(path)).put("x", 0.8).put("w", 0.3);
        expectResponse(completed(objectMapper.writeValueAsString(generated)));
        assertGenerationFailed();
    }

    @ParameterizedTest
    @ValueSource(strings = {"reference", "fontMatch", "notes", "detectedFace", "streamerIcons", "version"})
    void rejectsTopLevelFieldsOutsideEditorTemplate(String field) throws Exception {
        var generated = objectMapper.valueToTree(generatedTemplate());
        ((tools.jackson.databind.node.ObjectNode) generated).put(field, "unsupported");
        expectResponse(completed(objectMapper.writeValueAsString(generated)));
        assertGenerationFailed();
    }

    @Test
    void promptAndSchemaShareTheEditorFontCatalog() throws Exception {
        var fonts = objectMapper.readTree(new ClassPathResource("style-templates/generation-fonts.json")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        var schema = objectMapper.readTree(new ClassPathResource("style-templates/generation-schema.json")
                .getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        var expected = new java.util.ArrayList<String>();
        fonts.forEach(font -> expected.add(font.path("family").asText()));
        var actual = new java.util.ArrayList<String>();
        schema.at("/$defs/style/properties/fontFamily/enum").forEach(font -> actual.add(font.asText()));
        assertThat(actual).containsExactlyElementsOf(expected).hasSize(11);
    }

    @Test
    void rejectsEmptyOversizedAndSpoofedImagesBeforeCallingProvider() {
        for (byte[] bytes : List.of(new byte[0], new byte[30 * 1024 * 1024 + 1], "not an image".getBytes())) {
            assertThatThrownBy(() -> service.generate(upload(bytes)))
                    .isInstanceOf(StyleTemplateException.class)
                    .hasMessage("invalid_style_template_image");
        }
        server.verify();
    }

    @Test
    void acceptsImageAtThirtyMegabyteLimit() throws Exception {
        byte[] bytes = Arrays.copyOf(image("png"), 30 * 1024 * 1024);
        expectResponse(completed(objectMapper.writeValueAsString(generatedTemplate())));

        Map<String, Object> template = service.generate(upload(bytes));

        validator.validateStyleTemplate(template);
        server.verify();
    }

    @Test
    void rejectsUnsupportedAndTruncatedImages() throws Exception {
        for (byte[] bytes : List.of(image("gif"), Arrays.copyOf(image("png"), 40))) {
            assertThatThrownBy(() -> service.generate(upload(bytes)))
                    .isInstanceOf(StyleTemplateException.class)
                    .hasMessage("invalid_style_template_image");
        }
        server.verify();
    }

    @Test
    void rejectsImageDimensionsBeforeDecodingPixels() throws Exception {
        byte[] bytes = image("png");
        // PNG IHDR width/height: a tiny upload claiming 65536 x 65536 pixels.
        java.nio.ByteBuffer.wrap(bytes).putInt(16, 65_536).putInt(20, 65_536);
        assertThatThrownBy(() -> service.generate(upload(bytes)))
                .isInstanceOf(StyleTemplateException.class).hasMessage("invalid_style_template_image");
        server.verify();
    }

    @Test
    void missingKeyDoesNotDisableTheApplicationOrCallProvider() throws Exception {
        var unconfigured = new StyleTemplateGenerationService(
                new StyleTemplateGenerationProperties(""), validator, objectMapper, restClient);
        assertThatThrownBy(() -> unconfigured.generate(upload(image("png"))))
                .isInstanceOfSatisfying(StyleTemplateException.class, exception ->
                        assertThat(exception.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "{}", "[]", "not-json",
        "{\"label\":\"bad\",\"presets\":{}}"})
    void rejectsInvalidGeneratedTemplates(String output) throws Exception {
        expectResponse(completed(output));
        assertGenerationFailed();
    }

    @Test
    void rejectsSemanticallyInvalidTemplateEvenWhenItIsJson() throws Exception {
        var template = generatedTemplate();
        template.put("hiddenRoles", List.of("caption"));
        expectResponse(completed(objectMapper.writeValueAsString(template)));
        assertGenerationFailed();
    }

    @Test
    void rejectsDraftThatWouldExceedSaveLabelLimit() throws Exception {
        var template = generatedTemplate();
        template.put("label", "가".repeat(101));
        expectResponse(completed(objectMapper.writeValueAsString(template)));
        assertGenerationFailed();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "not-json",
        "{\"status\":\"incomplete\",\"output\":[]}",
        "{\"status\":\"completed\",\"output\":[]}"})
    void rejectsIncompleteAndMalformedProviderResponses(String response) throws Exception {
        expectResponse(response);
        assertGenerationFailed();
    }

    @Test
    void reportsRefusalWithoutExposingProviderContent() throws Exception {
        expectResponse("""
                {"status":"completed","output":[{"type":"message","content":[
                  {"type":"refusal","refusal":"private provider detail"}]}]}
                """);
        assertThatThrownBy(() -> service.generate(upload(image("png"))))
                .isInstanceOfSatisfying(StyleTemplateException.class, exception -> {
                    assertThat(exception.getCode()).isEqualTo("style_template_generation_refused");
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                });
        server.verify();
    }

    @Test
    void hidesProviderErrors() throws Exception {
        server.expect(requestTo("https://api.openai.com/v1/responses"))
                .andRespond(withServerError().body("private provider detail"));
        assertGenerationFailed();
    }

    @Test
    void handlesTimeoutWithoutRetryingABillableRequest() throws Exception {
        server.expect(requestTo("https://api.openai.com/v1/responses"))
                .andRespond(withException(new SocketTimeoutException("timeout")));
        assertGenerationFailed();
    }

    private Map<String, Object> generatedTemplate() {
        Map<String, Object> template = StyleTemplateFixtures.template();
        template.keySet().retainAll(java.util.Set.of("label", "presets", "layout", "hiddenRoles"));
        template.putIfAbsent("hiddenRoles", List.of());
        return template;
    }

    private void assertGenerationFailed() throws Exception {
        assertThatThrownBy(() -> service.generate(upload(image("png"))))
                .isInstanceOf(StyleTemplateException.class)
                .hasMessage("style_template_generation_failed");
        server.verify();
    }

    private void expectResponse(String body) {
        server.expect(requestTo("https://api.openai.com/v1/responses"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    private String completed(String text) {
        return objectMapper.writeValueAsString(Map.of("status", "completed", "output", List.of(
                Map.of("type", "reasoning"),
                Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", text))))));
    }

    private MockMultipartFile upload(byte[] bytes) {
        return new MockMultipartFile("image", "reference.png", "image/png", bytes);
    }

    private byte[] image(String format) throws Exception {
        return image(format, 90, 160);
    }

    private byte[] image(String format, int width, int height) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, output);
        return output.toByteArray();
    }
}
