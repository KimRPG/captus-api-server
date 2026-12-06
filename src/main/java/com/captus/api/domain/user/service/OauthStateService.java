package com.captus.api.domain.user.service;

import com.captus.api.domain.user.exception.InvalidOauthStateException;
import com.captus.api.domain.user.type.OauthProvider;
import jakarta.servlet.http.HttpSession;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.stereotype.Service;

@Service
public class OauthStateService {

    private static final String SESSION_ATTRIBUTE = OauthStateService.class.getName() + ".STATE";
    private static final int STATE_BYTE_LENGTH = 32;

    private final SecureRandom secureRandom = new SecureRandom();

    public String issue(HttpSession session, OauthProvider provider) {
        byte[] bytes = new byte[STATE_BYTE_LENGTH];
        secureRandom.nextBytes(bytes);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        session.setAttribute(SESSION_ATTRIBUTE, new PendingOauth(provider, state));
        return state;
    }

    public void validateAndConsume(
            HttpSession session, OauthProvider provider, String receivedState) {
        if (session == null) {
            throw new InvalidOauthStateException();
        }
        Object stored = session.getAttribute(SESSION_ATTRIBUTE);
        session.removeAttribute(SESSION_ATTRIBUTE);
        if (!(stored instanceof PendingOauth pending)
                || provider == null
                || pending.provider() == null
                || pending.state() == null
                || receivedState == null
                || pending.provider() != provider
                || !MessageDigest.isEqual(
                        pending.state().getBytes(StandardCharsets.UTF_8),
                        receivedState.getBytes(StandardCharsets.UTF_8))) {
            throw new InvalidOauthStateException();
        }
    }

    record PendingOauth(OauthProvider provider, String state) implements Serializable {}
}
