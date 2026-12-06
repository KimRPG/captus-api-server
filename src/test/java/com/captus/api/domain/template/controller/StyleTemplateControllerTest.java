package com.captus.api.domain.template.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.template.StyleTemplateFixtures;
import com.captus.api.domain.template.entity.UserStyleTemplate;
import com.captus.api.domain.template.repository.UserStyleTemplateRepository;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {"spring.rabbitmq.listener.simple.auto-startup=false"})
@AutoConfigureMockMvc
@Transactional
class StyleTemplateControllerTest {

    private static final String BASE = "/api/style-templates";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private UserStyleTemplateRepository repository;

    @Test
    void savesListsReadsAndDeletesTheUsersOwnTemplates() throws Exception {
        User user = saveUser();
        String first = templateId();
        String second = templateId();

        save(user, first, template(first, "첫 템플릿", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first))
                .andExpect(jsonPath("$.version").value(1));
        save(user, second, template(second, "둘째 템플릿", 3))
                .andExpect(jsonPath("$.version").value(3));

        mockMvc.perform(get(BASE).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(contains(first, second)));
        mockMvc.perform(get(BASE + "/" + first).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.label").value("첫 템플릿"));

        // A replacement always moves past the stored version, even when the client sends an older one.
        save(user, first, template(first, "고친 템플릿", 1))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.label").value("고친 템플릿"));
        save(user, second, template(second, "둘째 템플릿", 10))
                .andExpect(jsonPath("$.version").value(10));

        mockMvc.perform(delete(BASE + "/" + first).with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        // Deleting again is not an error.
        mockMvc.perform(delete(BASE + "/" + first).with(authenticated(user)).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(BASE + "/" + first).with(authenticated(user)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("style_template_not_found"));
        mockMvc.perform(get(BASE).with(authenticated(user)))
                .andExpect(jsonPath("$[*].id").value(contains(second)));
    }

    @Test
    void preservesPlatformIconOrderAndExplicitRemovalAcrossSaveAndRead() throws Exception {
        User user = saveUser();
        String id = templateId();
        Map<String, Object> template = template(id, "아이콘 템플릿", 1);
        template.put("streamerIcons", List.of(StyleTemplateFixtures.platformIcon("platform-youtube"),
                StyleTemplateFixtures.platformIcon("platform-chzzk")));
        save(user, id, template).andExpect(status().isOk())
                .andExpect(jsonPath("$.streamerIcons[*].id").value(contains("platform-youtube", "platform-chzzk")));
        mockMvc.perform(get(BASE + "/" + id).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.streamerIcons[*].id").value(contains("platform-youtube", "platform-chzzk")));
        template.put("streamerIcons", List.of());
        save(user, id, template).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(get(BASE + "/" + id).with(authenticated(user)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.streamerIcons").isEmpty());
    }

    @Test
    void keepsAChatPresetAcrossSaveAndReadAndRejectsAMalformedOne() throws Exception {
        User user = saveUser();
        String id = templateId();
        Map<String, Object> template = template(id, "채팅 템플릿", 1);
        Map<String, Object> chat = StyleTemplateFixtures.chatPreset();
        map(template.get("presets")).put("chat", chat);
        save(user, id, template).andExpect(status().isOk())
                .andExpect(jsonPath("$.presets.chat.id").value("chat-bubble"));
        mockMvc.perform(get(BASE + "/" + id).with(authenticated(user)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.presets.chat.style.boxBorderColor").value("#3D424A"))
                .andExpect(jsonPath("$.presets.title").exists());
        chat.remove("place");
        save(user, id, template).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_style_template"));
        mockMvc.perform(get(BASE + "/" + id).with(authenticated(user)))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.presets.chat.place").exists());
    }

    @Test
    void keepsEachUsersTemplatesApart() throws Exception {
        User owner = saveUser();
        User other = saveUser();
        String id = templateId();
        save(owner, id, template(id, "내 템플릿", null)).andExpect(status().isOk());

        mockMvc.perform(get(BASE).with(authenticated(other)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mockMvc.perform(get(BASE + "/" + id).with(authenticated(other)))
                .andExpect(status().isNotFound());
        // The same ID under another user is that user's own template.
        save(other, id, template(id, "다른 사람 템플릿", null))
                .andExpect(jsonPath("$.version").value(1));
        mockMvc.perform(delete(BASE + "/" + id).with(authenticated(other)).with(csrf()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(BASE + "/" + id).with(authenticated(owner)))
                .andExpect(jsonPath("$.label").value("내 템플릿"));
    }

    @Test
    void incrementsToTheMaximumValidVersion() throws Exception {
        User user = saveUser();
        String id = templateId();
        save(user, id, template(id, "템플릿", Integer.MAX_VALUE - 2))
                .andExpect(status().isOk());
        save(user, id, template(id, "수정", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(Integer.MAX_VALUE - 1));
    }

    @ParameterizedTest
    @CsvSource({
        "2147483646,", "2147483646,1", "2147483646,2147483646",
        "2147483647,", "2147483647,1"
    })
    void rejectsExhaustedVersionsWithoutChangingTheTemplate(int storedVersion, Integer requestedVersion)
            throws Exception {
        User user = saveUser();
        String id = templateId();
        Map<String, Object> original = template(id, "원본", storedVersion);
        // Also cover Integer.MAX_VALUE rows produced by the old increment logic.
        UserStyleTemplate stored = repository.saveAndFlush(UserStyleTemplate.builder()
                .userId(user.getId()).templateId(id).version(storedVersion).template(original).build());

        save(user, id, template(id, "수정", requestedVersion))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("style_template_version_exhausted"));

        assertThat(stored.getVersion()).isEqualTo(storedVersion);
        assertThat(stored.getTemplate()).isEqualTo(original);
    }

    @Test
    void rejectsVersionsAboveTheAllowedMaximum() throws Exception {
        User user = saveUser();
        String id = templateId();
        save(user, id, template(id, "템플릿", Integer.MAX_VALUE))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_style_template"));
        assertThat(repository.findByUserIdAndTemplateId(user.getId(), id)).isEmpty();
    }

    @Test
    void rejectsBuiltInIdsMismatchedBodiesAndInvalidTemplates() throws Exception {
        User user = saveUser();
        String id = templateId();

        save(user, "captus-basic", template("captus-basic", "기본", null))
                .andExpect(status().isNotFound());
        save(user, id, template(templateId(), "다른 ID", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_style_template"));
        Map<String, Object> invalid = template(id, "잘못된 템플릿", null);
        invalid.put("detectedFace", "keep");
        save(user, id, invalid).andExpect(status().isBadRequest());
        save(user, id, template(id, "가".repeat(101), null)).andExpect(status().isBadRequest());
        mockMvc.perform(put(BASE + "/" + id).with(authenticated(user)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_style_template"));
        assertThat(repository.findAllByUserIdOrderByCreatedAtAscIdAsc(user.getId())).isEmpty();
    }

    @Test
    void requiresSignInAndCsrf() throws Exception {
        User user = saveUser();
        String id = templateId();
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(BASE + "/" + id).with(authenticated(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(template(id, "템플릿", null))))
                .andExpect(status().isForbidden());
    }

    private ResultActions save(User user, String id, Map<String, Object> template) throws Exception {
        return mockMvc.perform(put(BASE + "/" + id).with(authenticated(user)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(template)));
    }

    private Map<String, Object> template(String id, String label, Integer version) {
        Map<String, Object> template = StyleTemplateFixtures.template();
        template.put("id", id);
        template.put("label", label);
        if (version == null) {
            template.remove("version");
        } else {
            template.put("version", version);
        }
        return template;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    private static String templateId() {
        return "user:" + UUID.randomUUID();
    }

    private User saveUser() {
        String suffix = UUID.randomUUID().toString();
        return userRepository.save(User.builder()
                .email(suffix + "@example.com").nickname(suffix).role(UserRole.USER).build());
    }

    private RequestPostProcessor authenticated(User user) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                AuthenticatedUser.from(user), null, List.of()));
    }
}
