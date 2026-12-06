package com.captus.api.domain.user.service;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.notification.WebexUserRegistrationNotifier;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.type.UserRole;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OauthUserProvisioningService {

    private static final Pattern SIGNUP_UNIQUE_CONSTRAINT =
            Pattern.compile(
                    "(?:^|[^a-z0-9_])"
                            + "uk_oauth_accounts_provider_provider_id"
                            + "(?:$|[^a-z0-9_])",
                    Pattern.CASE_INSENSITIVE);

    private final UserRepository userRepository;
    private final OauthAccountRepository oauthAccountRepository;
    private final WebexUserRegistrationNotifier registrationNotifier;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public User findOrCreate(OauthProfile profile) {
        return oauthAccountRepository
                .findByProviderAndProviderId(profile.provider(), profile.providerId())
                .map(account -> updateProfile(account.getUser(), profile))
                .orElseGet(() -> createUser(profile));
    }

    private User createUser(OauthProfile profile) {
        try {
            User user =
                    userRepository.save(
                            User.builder()
                                    .email(resolveEmail(profile))
                                    .nickname(profile.nickname())
                                    .role(UserRole.USER)
                                    .build());
            oauthAccountRepository.saveAndFlush(
                    OauthAccount.builder()
                            .user(user)
                            .provider(profile.provider())
                            .providerId(profile.providerId())
                            .build());
            registrationNotifier.registered(user, profile.provider());
            return user;
        } catch (DataIntegrityViolationException exception) {
            if (isSignupUniqueConstraint(exception)) {
                throw new ConcurrentOauthSignupException(exception);
            }
            throw exception;
        }
    }

    private String resolveEmail(OauthProfile profile) {
        if (profile.email() != null && !profile.email().isBlank()) {
            return profile.email();
        }
        return fallbackEmail(profile);
    }

    private String fallbackEmail(OauthProfile profile) {
        return profile.provider().name().toLowerCase(Locale.ROOT)
                + "_"
                + profile.providerId()
                + "@oauth.captus.local";
    }

    private boolean isSignupUniqueConstraint(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException constraintViolation
                    && matchesSignupUniqueConstraint(constraintViolation.getConstraintName())) {
                return true;
            }
            if (matchesSignupUniqueConstraint(cause.getMessage())) {
                return true;
            }
            if (cause == cause.getCause()) {
                break;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private boolean matchesSignupUniqueConstraint(String value) {
        return value != null && SIGNUP_UNIQUE_CONSTRAINT.matcher(value).find();
    }

    private User updateProfile(User user, OauthProfile profile) {
        user.updateNickname(profile.nickname());
        if (profile.email() != null
                && !profile.email().isBlank()
                && user.getEmail().equals(fallbackEmail(profile))) {
            user.updateEmail(profile.email());
        }
        return user;
    }
}
