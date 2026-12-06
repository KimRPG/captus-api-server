package com.captus.api.domain.user.service;

import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.service.oauth.OauthProviderClientRegistry;
import com.captus.api.domain.user.service.oauth.OauthProviderException;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.global.security.SessionAuthenticationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OauthAuthenticationService {

    private final OauthStateService stateService;
    private final OauthProviderClientRegistry registry;
    private final OauthLoginService loginService;
    private final SessionAuthenticationService sessionAuthenticationService;

    public URI authorizationUri(OauthProvider provider, HttpSession session) {
        String state = stateService.issue(session, provider);
        return registry.get(provider).authorizationUri(state);
    }

    public void authenticate(
            OauthProvider provider,
            String code,
            String state,
            HttpServletRequest request,
            HttpServletResponse response) {
        stateService.validateAndConsume(request.getSession(false), provider, state);
        if (code == null || code.isBlank()) {
            throw new OauthProviderException("OAuth authorization code가 없습니다.");
        }
        OauthProfile profile = registry.get(provider).fetchProfile(code, state);
        User user = loginService.login(profile);
        sessionAuthenticationService.authenticate(
                user, profile.provider(), profile.profileImageUrl(), request, response);
    }

    public void validateState(
            OauthProvider provider, String state, HttpServletRequest request) {
        stateService.validateAndConsume(request.getSession(false), provider, state);
    }
}
