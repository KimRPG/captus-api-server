package com.captus.api.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;

class SessionAuthenticationServiceTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void changesSessionIdBeforeSavingSecurityContext() {
        User user =
                User.builder()
                        .id(1L)
                        .email("chzzk_channel-1@oauth.captus.local")
                        .nickname("사용자")
                        .role(UserRole.USER)
                        .build();
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.getSession(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        SecurityContextRepository repository = mock(SecurityContextRepository.class);
        SessionAuthenticationStrategy strategy = mock(SessionAuthenticationStrategy.class);
        SessionAuthenticationService service =
                new SessionAuthenticationService(repository, strategy);

        service.authenticate(
                user,
                OauthProvider.CHZZK,
                "https://ssl.pstatic.net/chzzk/profile.png",
                request,
                response);

        InOrder order = inOrder(strategy, repository);
        then(strategy)
                .should(order)
                .onAuthentication(any(Authentication.class), same(request), same(response));
        then(repository)
                .should(order)
                .saveContext(any(SecurityContext.class), same(request), same(response));
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication.getPrincipal())
                .isEqualTo(
                        new AuthenticatedUser(
                                1L,
                                "chzzk_channel-1@oauth.captus.local",
                                "사용자",
                                UserRole.USER,
                                "https://ssl.pstatic.net/chzzk/profile.png",
                                OauthProvider.CHZZK,
                                user.getCreatedAt()));
        assertThat(authentication.getAuthorities())
                .extracting("authority")
                .containsExactly("ROLE_USER");
    }

    @Test
    void rotatesSessionIdClearsCsrfTokenAndPersistsAuthentication() {
        User user =
                User.builder()
                        .id(1L)
                        .email("chzzk_channel-1@oauth.captus.local")
                        .nickname("사용자")
                        .role(UserRole.USER)
                        .build();
        MockHttpServletRequest request = new MockHttpServletRequest();
        String originalSessionId = request.getSession(true).getId();
        MockHttpServletResponse response = new MockHttpServletResponse();
        HttpSessionCsrfTokenRepository csrfTokenRepository =
                new HttpSessionCsrfTokenRepository();
        csrfTokenRepository.saveToken(
                csrfTokenRepository.generateToken(request), request, response);
        SecurityContextRepository securityContextRepository =
                new HttpSessionSecurityContextRepository();
        SessionAuthenticationStrategy strategy =
                new CompositeSessionAuthenticationStrategy(
                        List.of(
                                new ChangeSessionIdAuthenticationStrategy(),
                                new CsrfAuthenticationStrategy(csrfTokenRepository)));
        SessionAuthenticationService service =
                new SessionAuthenticationService(securityContextRepository, strategy);

        service.authenticate(
                user,
                OauthProvider.CHZZK,
                "https://ssl.pstatic.net/chzzk/profile.png",
                request,
                response);

        assertThat(request.getSession().getId()).isNotEqualTo(originalSessionId);
        assertThat(csrfTokenRepository.loadToken(request)).isNull();
        assertThat(securityContextRepository.containsContext(request)).isTrue();
        assertThat(
                        securityContextRepository
                                .loadDeferredContext(request)
                                .get()
                                .getAuthentication()
                                .getPrincipal())
                .isEqualTo(
                        AuthenticatedUser.from(
                                user,
                                OauthProvider.CHZZK,
                                "https://ssl.pstatic.net/chzzk/profile.png"));
    }
}
