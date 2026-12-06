package com.captus.api.domain.template.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.template.dto.StyleTemplateGenerationJobResponse;
import com.captus.api.domain.template.exception.StyleTemplateException;
import com.captus.api.domain.template.service.StyleTemplateGenerationJobService;
import com.captus.api.domain.template.service.StyleTemplateService;
import com.captus.api.domain.template.type.StyleTemplateGenerationStatus;
import com.captus.api.domain.user.config.OauthProperties;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import com.captus.api.global.security.SecurityConfig;
import jakarta.servlet.http.Part;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;

@WebMvcTest(StyleTemplateController.class)
@Import({SecurityConfig.class, StyleTemplateGenerationControllerTest.MultipartConfiguration.class})
@EnableConfigurationProperties(OauthProperties.class)
class StyleTemplateGenerationControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private StyleTemplateService service;
    @MockitoBean private StyleTemplateGenerationJobService generationJobs;

    @Test
    void returnsUploadSizeErrorBeforeControllerSelection() throws Exception {
        mockMvc.perform(context -> {
                    var request = new MockHttpServletRequest(context, "POST", "/api/style-templates/generate") {
                        @Override
                        public Collection<Part> getParts() {
                            // Servlet containers reject oversized uploads while parsing the parts.
                            throw new IllegalStateException("Multipart request size exceeded the configured maximum");
                        }
                    };
                    request.setContentType("multipart/form-data; boundary=test-boundary");
                    return csrf().postProcessRequest(authenticated().postProcessRequest(request));
                })
                .andExpect(result -> {
                    assertThat(result.getHandler()).isNull();
                    assertThat(result.getResolvedException()).isInstanceOf(MaxUploadSizeExceededException.class);
                })
                .andExpect(status().is(413))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Type", MediaType.APPLICATION_JSON_VALUE))
                .andExpect(jsonPath("$.code").value("style_template_image_too_large"));
        verifyNoInteractions(generationJobs, service);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class MultipartConfiguration {
        @Bean
        StandardServletMultipartResolver multipartResolver() {
            return new StandardServletMultipartResolver();
        }
    }

    @Test
    void returnsAcceptedJobWithoutSaving() throws Exception {
        UUID jobId = UUID.randomUUID();
        var job = new StyleTemplateGenerationJobResponse(jobId, StyleTemplateGenerationStatus.QUEUED,
                null, null, Instant.now(), Instant.now());
        when(generationJobs.submit(eq(1L), any())).thenReturn(job);
        mockMvc.perform(multipart("/api/style-templates/generate").file(image())
                        .with(authenticated()).with(csrf()))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Location", "/api/style-templates/generations/" + jobId))
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.status").value("QUEUED"));
        verifyNoInteractions(service);
    }

    @Test
    void requiresAuthentication() throws Exception {
        mockMvc.perform(multipart("/api/style-templates/generate").file(image()).with(csrf()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(generationJobs, service);
    }

    @Test
    void requiresCsrf() throws Exception {
        mockMvc.perform(multipart("/api/style-templates/generate").file(image()).with(authenticated()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(generationJobs, service);
    }

    @Test
    void requiresImagePart() throws Exception {
        mockMvc.perform(multipart("/api/style-templates/generate").with(authenticated()).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_style_template_image"));
        verifyNoInteractions(generationJobs, service);
    }

    @Test
    void returnsGenerationErrorContract() throws Exception {
        when(generationJobs.submit(eq(1L), any())).thenThrow(new StyleTemplateException(
                HttpStatus.TOO_MANY_REQUESTS, "style_template_generation_in_progress"));
        mockMvc.perform(multipart("/api/style-templates/generate").file(image())
                        .with(authenticated()).with(csrf()))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("style_template_generation_in_progress"));
        verifyNoInteractions(service);
    }

    @Test
    void returnsJobStatusForTheAuthenticatedOwner() throws Exception {
        UUID jobId = UUID.randomUUID();
        when(generationJobs.find(1L, jobId)).thenReturn(new StyleTemplateGenerationJobResponse(
                jobId, StyleTemplateGenerationStatus.RUNNING, null, null, Instant.now(), Instant.now()));
        mockMvc.perform(get("/api/style-templates/generations/" + jobId).with(authenticated()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void statusRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/style-templates/generations/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(generationJobs);
    }

    private RequestPostProcessor authenticated() {
        var principal = new AuthenticatedUser(1L, "user@example.com", "user", UserRole.USER,
                null, null, Instant.now());
        return authentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private MockMultipartFile image() {
        return new MockMultipartFile("image", "reference.png", "image/png", new byte[] {1});
    }
}
