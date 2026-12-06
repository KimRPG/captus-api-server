package com.captus.api.domain.social.service.oauth;

import com.captus.api.domain.social.type.SocialProvider;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SocialOauthStateService {
    private static final Duration TTL = Duration.ofMinutes(10);
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public Pending issue(HttpSession session, Long userId, SocialProvider provider) {
        return issue(session, userId, provider, null);
    }

    public Pending issue(HttpSession session, Long userId, SocialProvider provider, Long connectionId) {
        Pending pending = new Pending(userId, provider, randomValue(), randomValue(), clock.instant(), connectionId);
        synchronized (session) { session.setAttribute(attribute(provider), pending); }
        return pending;
    }

    public Pending consume(HttpSession session, Long userId, SocialProvider provider, String state) {
        if (session == null) throw new SocialOauthException("invalid_oauth_state");
        synchronized (session) {
            Object stored = session.getAttribute(attribute(provider));
            session.removeAttribute(attribute(provider));
            if (!(stored instanceof Pending pending)
                    || !pending.userId().equals(userId) || pending.provider() != provider
                    || state == null || state.length() > 256
                    || !MessageDigest.isEqual(pending.state().getBytes(StandardCharsets.UTF_8),
                            state.getBytes(StandardCharsets.UTF_8))
                    || !clock.instant().isBefore(pending.issuedAt().plus(TTL))) {
                throw new SocialOauthException("invalid_oauth_state");
            }
            return pending;
        }
    }

    public static String challenge(String verifier) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }

    private String attribute(SocialProvider provider) { return getClass().getName() + "." + provider; }
    private String randomValue() {
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public record Pending(Long userId, SocialProvider provider, String state, String verifier,
            Instant issuedAt, Long connectionId) implements Serializable {
        public Pending(Long userId, SocialProvider provider, String state, String verifier, Instant issuedAt) {
            this(userId, provider, state, verifier, issuedAt, null);
        }
        @Override public String toString() { return "PendingSocialOauth[redacted]"; }
    }
}
