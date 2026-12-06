package com.captus.api.domain.social.controller;

import com.captus.api.domain.social.config.SocialProperties;
import com.captus.api.domain.social.security.SocialTokenConverter;
import com.captus.api.domain.social.service.SocialConnectionService;
import com.captus.api.domain.social.service.SocialConnectionWriter;
import com.captus.api.domain.social.service.oauth.SocialOauthClient;
import com.captus.api.domain.social.service.oauth.SocialOauthException;
import com.captus.api.domain.social.service.oauth.SocialOauthStateService;
import com.captus.api.domain.social.type.SocialProvider;
import com.captus.api.global.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

@RestController
@RequestMapping("/api/social")
@RequiredArgsConstructor
public class SocialOauthController {
    private final SocialOauthClient client;
    private final SocialOauthStateService states;
    private final SocialConnectionWriter writer;
    private final SocialConnectionService connections;
    private final SocialProperties properties;
    private final SocialTokenConverter tokens;

    @GetMapping("/providers")
    public List<ProviderResponse> providers() {
        return Arrays.stream(SocialProvider.values()).map(p -> new ProviderResponse(
                p, tokens.isConfigured() && client.configured(p), client.scopes(p))).toList();
    }

    @PostMapping("/oauth/{provider}")
    public ResponseEntity<AuthorizationResponse> start(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable String provider,
            @RequestParam(required = false) Long connectionId, HttpServletRequest request) {
        SocialProvider resolved = resolve(provider);
        if (!tokens.isConfigured() || !client.configured(resolved)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "social_provider_not_configured");
        }
        if (connectionId != null && connections.get(user.id(), connectionId).provider() != resolved) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "social_connection_not_found");
        }
        var pending = states.issue(request.getSession(true), user.id(), resolved, connectionId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AuthorizationResponse(client.authorizationUri(resolved, pending)));
    }

    @GetMapping("/oauth/{provider}/callback")
    public ResponseEntity<Void> callback(
            @AuthenticationPrincipal AuthenticatedUser user, @PathVariable String provider,
            @RequestParam(required = false) String code, @RequestParam(required = false) String state,
            @RequestParam(required = false) String error, HttpServletRequest request) {
        SocialProvider resolved = resolve(provider);
        try {
            var pending = states.consume(request.getSession(false), user.id(), resolved, state);
            if (error != null) return redirect(properties.failureRedirectUri(), resolved, "oauth_denied", null);
            var authorization = client.exchange(resolved, code, pending.verifier());
            Long id = writer.save(user.id(), resolved, authorization, pending.connectionId());
            return redirect(properties.successRedirectUri(), resolved, null, id, pending.connectionId() != null);
        } catch (SocialOauthException exception) {
            return redirect(properties.failureRedirectUri(), resolved, exception.getMessage(), null);
        } catch (RuntimeException exception) {
            return redirect(properties.failureRedirectUri(), resolved, "social_connection_failed", null);
        }
    }

    private ResponseEntity<Void> redirect(URI target, SocialProvider provider, String error, Long id) {
        return redirect(target, provider, error, id, false);
    }

    private ResponseEntity<Void> redirect(URI target, SocialProvider provider, String error, Long id, boolean reconnected) {
        var uri = UriComponentsBuilder.fromUri(target).queryParam("provider", provider.name().toLowerCase(Locale.ROOT));
        if (error != null) uri.queryParam("code", error);
        if (id != null) uri.queryParam("connectionId", id);
        if (reconnected) uri.queryParam("reconnected", "true");
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer").location(uri.build().toUri()).build();
    }

    private SocialProvider resolve(String provider) {
        try { return SocialProvider.valueOf(provider.toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unsupported_social_provider");
        }
    }

    public record AuthorizationResponse(URI authorizationUrl) {}
    public record ProviderResponse(SocialProvider provider, boolean configured, List<String> requestedScopes) {}
}
