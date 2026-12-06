package com.captus.api.domain.user.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.captus.api.CaptusApiServerApplication;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.exception.InvalidOauthStateException;
import com.captus.api.domain.user.service.OauthAuthenticationService;
import com.captus.api.domain.user.service.oauth.OauthProviderException;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.SessionAuthenticationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.ReflectionTestUtils;

@SpringBootTest(
        classes = CaptusApiServerApplication.class,
        properties = {
            "app.oauth.success-redirect-uri=http://localhost:3000/oauth/success",
            "app.oauth.failure-redirect-uri=http://localhost:3000/oauth/failure"
        })
@AutoConfigureMockMvc
class OauthControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private SessionAuthenticationService sessionAuthenticationService;

    @MockitoBean private OauthAuthenticationService authenticationService;

    @Test
    void redirectsToChzzkAuthorizationUri() throws Exception {
        given(
                        authenticationService.authorizationUri(
                                eq(OauthProvider.CHZZK), any()))
                .willReturn(
                        URI.create(
                                "https://chzzk.naver.com/account-interlock?state=state-1"));

        mockMvc.perform(get("/api/auth/oauth/chzzk"))
                .andExpect(status().isFound())
                .andExpect(
                        redirectedUrl(
                                "https://chzzk.naver.com/account-interlock?state=state-1"));
    }

    @Test
    void resolvesKakaoProviderPath() throws Exception {
        given(
                        authenticationService.authorizationUri(
                                eq(OauthProvider.KAKAO), any()))
                .willReturn(URI.create("https://kauth.kakao.com/oauth/authorize?state=state-2"));

        mockMvc.perform(get("/api/auth/oauth/kakao"))
                .andExpect(status().isFound())
                .andExpect(
                        redirectedUrl(
                                "https://kauth.kakao.com/oauth/authorize?state=state-2"));
    }

    @Test
    void keepsAuthenticationInSessionAfterSuccessfulCallback() throws Exception {
        MockHttpSession session = new MockHttpSession();
        User user =
                User.builder()
                        .id(1L)
                        .email("chzzk_channel-1@oauth.captus.local")
                        .nickname("사용자")
                        .role(UserRole.USER)
                        .build();
        ReflectionTestUtils.setField(user, "createdAt", Instant.parse("2026-01-02T03:04:05Z"));
        willAnswer(
                        invocation -> {
                            HttpServletRequest request = invocation.getArgument(3);
                            HttpServletResponse response = invocation.getArgument(4);
                            sessionAuthenticationService.authenticate(
                                    user,
                                    OauthProvider.CHZZK,
                                    "https://ssl.pstatic.net/chzzk/profile.png",
                                    request,
                                    response);
                            return null;
                        })
                .given(authenticationService)
                .authenticate(
                        eq(OauthProvider.CHZZK),
                        eq("code-1"),
                        eq("state-1"),
                        any(HttpServletRequest.class),
                        any(HttpServletResponse.class));

        mockMvc.perform(
                        get("/api/auth/oauth/chzzk/callback")
                                .param("code", "code-1")
                                .param("state", "state-1")
                                .session(session))
                .andExpect(status().isFound())
                .andExpect(redirectedUrl("http://localhost:3000/oauth/success"));

        mockMvc.perform(get("/api/users/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.nickname").value("사용자"))
                .andExpect(
                        jsonPath("$.profileImageUrl")
                                .value("https://ssl.pstatic.net/chzzk/profile.png"))
                .andExpect(jsonPath("$.platform").value("CHZZK"))
                .andExpect(jsonPath("$.createdAt").value("2026-01-02T03:04:05Z"));
    }

    @Test
    void validatesStateBeforeRedirectingProviderDenied() throws Exception {
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(
                        get("/api/auth/oauth/chzzk/callback")
                                .param("error", "access_denied")
                                .param("state", "state-1")
                                .session(session))
                .andExpect(status().isFound())
                .andExpect(
                        redirectedUrl(
                                "http://localhost:3000/oauth/failure?code=oauth_denied"));

        then(authenticationService)
                .should()
                .validateState(eq(OauthProvider.CHZZK), eq("state-1"), any());
        then(authenticationService).should(never()).authenticate(any(), any(), any(), any(), any());
    }

    @Test
    void rejectsInvalidStateBeforeProviderDeniedRedirect() throws Exception {
        willThrow(new InvalidOauthStateException())
                .given(authenticationService)
                .validateState(eq(OauthProvider.CHZZK), eq("wrong-state"), any());

        mockMvc.perform(
                        get("/api/auth/oauth/chzzk/callback")
                                .param("error", "access_denied")
                                .param("state", "wrong-state"))
                .andExpect(status().isFound())
                .andExpect(
                        redirectedUrl(
                                "http://localhost:3000/oauth/failure?code=invalid_oauth_state"));
    }

    @Test
    void redirectsInvalidStateWithFixedCode() throws Exception {
        willThrow(new InvalidOauthStateException())
                .given(authenticationService)
                .authenticate(
                        eq(OauthProvider.CHZZK),
                        eq("code-1"),
                        eq("wrong-state"),
                        any(HttpServletRequest.class),
                        any(HttpServletResponse.class));

        mockMvc.perform(
                        get("/api/auth/oauth/chzzk/callback")
                                .param("code", "code-1")
                                .param("state", "wrong-state"))
                .andExpect(status().isFound())
                .andExpect(
                        redirectedUrl(
                                "http://localhost:3000/oauth/failure?code=invalid_oauth_state"));
    }

    @Test
    void redirectsProviderFailureWithoutExceptionDetail() throws Exception {
        willThrow(new OauthProviderException("provider failed: secret-token"))
                .given(authenticationService)
                .authenticate(
                        eq(OauthProvider.KAKAO),
                        eq("code-2"),
                        eq("state-2"),
                        any(HttpServletRequest.class),
                        any(HttpServletResponse.class));

        mockMvc.perform(
                        get("/api/auth/oauth/kakao/callback")
                                .param("code", "code-2")
                                .param("state", "state-2"))
                .andExpect(status().isFound())
                .andExpect(
                        redirectedUrl(
                                "http://localhost:3000/oauth/failure?code=oauth_provider_error"))
                .andExpect(content().string(""));
    }

    @Test
    void redirectsUnexpectedFailureWithFixedCode() throws Exception {
        willThrow(new IllegalStateException("database password leaked"))
                .given(authenticationService)
                .authenticate(
                        eq(OauthProvider.KAKAO),
                        eq("code-2"),
                        eq("state-2"),
                        any(HttpServletRequest.class),
                        any(HttpServletResponse.class));

        mockMvc.perform(
                        get("/api/auth/oauth/kakao/callback")
                                .param("code", "code-2")
                                .param("state", "state-2"))
                .andExpect(status().isFound())
                .andExpect(
                        redirectedUrl(
                                "http://localhost:3000/oauth/failure?code=oauth_login_failed"))
                .andExpect(content().string(""));
    }

    @Test
    void rejectsUnsupportedProvider() throws Exception {
        mockMvc.perform(get("/api/auth/oauth/unsupported")).andExpect(status().isBadRequest());
    }
}
