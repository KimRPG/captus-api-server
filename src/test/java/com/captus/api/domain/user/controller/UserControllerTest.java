package com.captus.api.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.domain.user.service.OauthAuthenticationService;
import com.captus.api.global.security.SecurityConfig;
import com.captus.api.domain.user.service.UserWithdrawalService;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.AuthenticatedUser;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WebMvcTest(controllers = {UserController.class, OauthController.class})
@Import(SecurityConfig.class)
class UserControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockitoBean private UserWithdrawalService withdrawalService;
    @MockitoBean private OauthAuthenticationService authenticationService;

    @Test
    void returnsCurrentUserWithoutSensitiveFields() throws Exception {
        AuthenticatedUser principal =
                new AuthenticatedUser(
                        1L,
                        "chzzk_channel-1@oauth.captus.local",
                        "사용자",
                        UserRole.USER,
                        "https://ssl.pstatic.net/chzzk/profile.png",
                        OauthProvider.CHZZK,
                        Instant.parse("2026-01-02T03:04:05Z"));

        mockMvc.perform(
                        get("/api/users/me")
                                .with(
                                        authentication(
                                                UsernamePasswordAuthenticationToken.authenticated(
                                                        principal, null, List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.email").value("chzzk_channel-1@oauth.captus.local"))
                .andExpect(jsonPath("$.nickname").value("사용자"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(
                        jsonPath("$.profileImageUrl")
                                .value("https://ssl.pstatic.net/chzzk/profile.png"))
                .andExpect(jsonPath("$.platform").value("CHZZK"))
                .andExpect(jsonPath("$.createdAt").value("2026-01-02T03:04:05Z"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void returnsCsrfToken() throws Exception {
        mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN"))
                .andExpect(jsonPath("$.parameterName").value("_csrf"))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void rejectsLogoutWithoutCsrfToken() throws Exception {
        mockMvc.perform(post("/api/auth/logout").with(user("user")))
                .andExpect(status().isForbidden());
    }

    @Test
    void logsOutWithIssuedCsrfTokenAndInvalidatesSession() throws Exception {
        MvcResult csrfResult = mockMvc.perform(get("/api/auth/csrf")).andReturn();
        String csrfResponse = csrfResult.getResponse().getContentAsString();
        MockHttpSession session = (MockHttpSession) csrfResult.getRequest().getSession(false);

        mockMvc.perform(
                        post("/api/auth/logout")
                                .session(session)
                                .with(user("user"))
                                .header(
                                        jsonString(csrfResponse, "headerName"),
                                        jsonString(csrfResponse, "token")))
                .andExpect(status().isNoContent());

        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void rejectsWithdrawalWithoutCsrfToken() throws Exception {
        mockMvc.perform(delete("/api/users/me").with(user("user")))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsWithdrawalWithoutAuthentication() throws Exception {
        mockMvc.perform(delete("/api/users/me").with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void withdrawsCurrentUserAndInvalidatesSession() throws Exception {
        AuthenticatedUser principal =
                new AuthenticatedUser(
                        1L,
                        "withdraw@example.com",
                        "탈퇴 사용자",
                        UserRole.USER,
                        null,
                        OauthProvider.KAKAO,
                        Instant.parse("2026-01-02T03:04:05Z"));
        MvcResult csrfResult = mockMvc.perform(get("/api/auth/csrf")).andReturn();
        String csrfResponse = csrfResult.getResponse().getContentAsString();
        MockHttpSession session = (MockHttpSession) csrfResult.getRequest().getSession(false);

        mockMvc.perform(
                        delete("/api/users/me")
                                .session(session)
                                .with(
                                        authentication(
                                                UsernamePasswordAuthenticationToken.authenticated(
                                                        principal, null, List.of())))
                                .header(
                                        jsonString(csrfResponse, "headerName"),
                                        jsonString(csrfResponse, "token")))
                .andExpect(status().isNoContent())
                .andExpect(
                        header().string(
                                "Clear-Site-Data", "\"cache\", \"cookies\", \"storage\""));

        verify(withdrawalService).withdraw(1L);
        assertThat(session.isInvalid()).isTrue();
    }

    private String jsonString(String json, String field) {
        Matcher matcher = Pattern.compile("\"" + field + "\":\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
