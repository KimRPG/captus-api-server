package com.captus.api.domain.user.controller;

import com.captus.api.domain.user.config.OauthProperties;
import com.captus.api.domain.user.dto.CsrfTokenResponse;
import com.captus.api.domain.user.exception.InvalidOauthStateException;
import com.captus.api.domain.user.service.OauthAuthenticationService;
import com.captus.api.domain.user.service.oauth.OauthProviderException;
import com.captus.api.domain.user.type.OauthProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class OauthController {

    private final OauthAuthenticationService authenticationService;
    private final OauthProperties properties;
    private final SecurityContextLogoutHandler logoutHandler;

    @GetMapping("/oauth/{provider}")
    public ResponseEntity<Void> start(
            @PathVariable String provider, HttpServletRequest request) {
        URI location =
                authenticationService.authorizationUri(
                        resolveProvider(provider), request.getSession(true));
        return redirect(location);
    }

    @GetMapping("/oauth/{provider}/callback")
    public ResponseEntity<Void> callback(
            @PathVariable String provider,
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            HttpServletRequest request,
            HttpServletResponse response) {
        OauthProvider oauthProvider = resolveProvider(provider);
        try {
            if (error != null) {
                authenticationService.validateState(oauthProvider, state, request);
                return failure("oauth_denied");
            }
            authenticationService.authenticate(
                    oauthProvider, code, state, request, response);
            return redirect(properties.successRedirectUri());
        } catch (InvalidOauthStateException exception) {
            return failure("invalid_oauth_state");
        } catch (OauthProviderException exception) {
            return failure("oauth_provider_error");
        } catch (RuntimeException exception) {
            return failure("oauth_login_failed");
        }
    }

    @GetMapping("/csrf")
    public CsrfTokenResponse csrf(CsrfToken csrfToken) {
        return CsrfTokenResponse.from(csrfToken);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            Authentication authentication,
            HttpServletRequest request,
            HttpServletResponse response) {
        logoutHandler.logout(request, response, authentication);
        return ResponseEntity.noContent().build();
    }

    private OauthProvider resolveProvider(String provider) {
        try {
            return OauthProvider.fromPath(provider);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "지원하지 않는 OAuth provider입니다.");
        }
    }

    private ResponseEntity<Void> failure(String code) {
        URI location =
                UriComponentsBuilder.fromUri(properties.failureRedirectUri())
                        .queryParam("code", code)
                        .build()
                        .toUri();
        return redirect(location);
    }

    private ResponseEntity<Void> redirect(URI location) {
        return ResponseEntity.status(HttpStatus.FOUND).location(location).build();
    }
}
