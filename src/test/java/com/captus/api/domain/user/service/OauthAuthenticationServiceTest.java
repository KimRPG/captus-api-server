package com.captus.api.domain.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;

import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.exception.InvalidOauthStateException;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.service.oauth.OauthProviderClient;
import com.captus.api.domain.user.service.oauth.OauthProviderClientRegistry;
import com.captus.api.domain.user.service.oauth.OauthProviderException;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import com.captus.api.global.security.SessionAuthenticationService;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

@ExtendWith(MockitoExtension.class)
class OauthAuthenticationServiceTest {

    @Mock private OauthStateService stateService;
    @Mock private OauthProviderClientRegistry registry;
    @Mock private OauthProviderClient providerClient;
    @Mock private OauthLoginService loginService;
    @Mock private SessionAuthenticationService sessionAuthenticationService;

    private OauthAuthenticationService service;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;
    private MockHttpSession session;

    @BeforeEach
    void setUp() {
        service =
                new OauthAuthenticationService(
                        stateService, registry, loginService, sessionAuthenticationService);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        session = (MockHttpSession) request.getSession(true);
    }

    @Test
    void issuesStateAndBuildsProviderAuthorizationUri() {
        URI authorizationUri = URI.create("https://nid.naver.com/oauth2.0/authorize?state=state-1");
        given(stateService.issue(session, OauthProvider.CHZZK)).willReturn("state-1");
        given(registry.get(OauthProvider.CHZZK)).willReturn(providerClient);
        given(providerClient.authorizationUri("state-1")).willReturn(authorizationUri);

        assertThat(service.authorizationUri(OauthProvider.CHZZK, session))
                .isEqualTo(authorizationUri);
    }

    @Test
    void validatesStateFetchesProfileAndCreatesSessionAuthentication() {
        OauthProfile profile =
                new OauthProfile(
                        OauthProvider.CHZZK,
                        "channel-1",
                        "사용자",
                        "https://ssl.pstatic.net/chzzk/profile.png");
        User user =
                User.builder()
                        .email("chzzk_channel-1@oauth.captus.local")
                        .nickname("사용자")
                        .role(UserRole.USER)
                        .build();
        given(registry.get(OauthProvider.CHZZK)).willReturn(providerClient);
        given(providerClient.fetchProfile("code-1", "state-1")).willReturn(profile);
        given(loginService.login(profile)).willReturn(user);

        service.authenticate(
                OauthProvider.CHZZK, "code-1", "state-1", request, response);

        InOrder order =
                inOrder(
                        stateService,
                        registry,
                        providerClient,
                        loginService,
                        sessionAuthenticationService);
        then(stateService)
                .should(order)
                .validateAndConsume(session, OauthProvider.CHZZK, "state-1");
        then(registry).should(order).get(OauthProvider.CHZZK);
        then(providerClient).should(order).fetchProfile("code-1", "state-1");
        then(loginService).should(order).login(profile);
        then(sessionAuthenticationService)
                .should(order)
                .authenticate(
                        user,
                        OauthProvider.CHZZK,
                        "https://ssl.pstatic.net/chzzk/profile.png",
                        request,
                        response);
    }

    @Test
    void validatesStateBeforeRejectingBlankAuthorizationCode() {
        assertThatThrownBy(
                        () ->
                                service.authenticate(
                                        OauthProvider.KAKAO, " ", "state-1", request, response))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("OAuth authorization code가 없습니다.");

        then(stateService)
                .should()
                .validateAndConsume(session, OauthProvider.KAKAO, "state-1");
        then(registry).should(never()).get(OauthProvider.KAKAO);
    }

    @Test
    void validatesStateBeforeRejectingNullAuthorizationCode() {
        assertThatThrownBy(
                        () ->
                                service.authenticate(
                                        OauthProvider.KAKAO,
                                        null,
                                        "state-1",
                                        request,
                                        response))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("OAuth authorization code가 없습니다.");

        then(stateService)
                .should()
                .validateAndConsume(session, OauthProvider.KAKAO, "state-1");
        then(registry).shouldHaveNoInteractions();
        then(providerClient).shouldHaveNoInteractions();
        then(loginService).shouldHaveNoInteractions();
        then(sessionAuthenticationService).shouldHaveNoInteractions();
    }

    @Test
    void doesNotCreateSessionWhenCallbackHasNoSession() {
        MockHttpServletRequest requestWithoutSession = new MockHttpServletRequest();
        willThrow(new InvalidOauthStateException())
                .given(stateService)
                .validateAndConsume(null, OauthProvider.KAKAO, "state-1");

        assertThatThrownBy(
                        () ->
                                service.authenticate(
                                        OauthProvider.KAKAO,
                                        " ",
                                        "state-1",
                                        requestWithoutSession,
                                        response))
                .isInstanceOf(InvalidOauthStateException.class);

        then(stateService)
                .should()
                .validateAndConsume(null, OauthProvider.KAKAO, "state-1");
        assertThat(requestWithoutSession.getSession(false)).isNull();
        then(registry).shouldHaveNoInteractions();
        then(providerClient).shouldHaveNoInteractions();
        then(loginService).shouldHaveNoInteractions();
        then(sessionAuthenticationService).shouldHaveNoInteractions();
    }

    @Test
    void validatesStateWithoutUsingProviderForDeniedCallback() {
        service.validateState(OauthProvider.KAKAO, "state-1", request);

        then(stateService)
                .should()
                .validateAndConsume(session, OauthProvider.KAKAO, "state-1");
        then(registry).shouldHaveNoInteractions();
    }
}
