package com.captus.api.domain.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.notification.WebexUserRegistrationNotifier;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.repository.UserRepository;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import java.sql.SQLException;
import java.util.Optional;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class OauthUserProvisioningServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private OauthAccountRepository oauthAccountRepository;

    @Mock
    private WebexUserRegistrationNotifier registrationNotifier;

    @InjectMocks
    private OauthUserProvisioningService service;

    @Test
    void createsUserAndOauthAccountForNewProfile() {
        OauthProfile profile =
                new OauthProfile(OauthProvider.CHZZK, "channel-1", "치지직 사용자");
        given(
                        oauthAccountRepository.findByProviderAndProviderId(
                                OauthProvider.CHZZK, "channel-1"))
                .willReturn(Optional.empty());
        given(userRepository.save(any(User.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        User user = service.findOrCreate(profile);

        assertThat(user.getEmail()).isEqualTo("chzzk_channel-1@oauth.captus.local");
        assertThat(user.getNickname()).isEqualTo("치지직 사용자");
        assertThat(user.getPasswordHash()).isNull();
        assertThat(user.getRole()).isEqualTo(UserRole.USER);
        then(oauthAccountRepository).should().saveAndFlush(any(OauthAccount.class));
        then(registrationNotifier).should().registered(user, OauthProvider.CHZZK);
    }

    @Test
    void createsUserWithOauthProfileEmail() {
        OauthProfile profile =
                new OauthProfile(
                        OauthProvider.KAKAO,
                        "1",
                        "카카오 사용자",
                        "https://k.kakaocdn.net/profile.jpg",
                        "kakao-user@example.com");
        given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "1"))
                .willReturn(Optional.empty());
        given(userRepository.save(any(User.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        User user = service.findOrCreate(profile);

        assertThat(user.getEmail()).isEqualTo("kakao-user@example.com");
    }

    @Test
    void updatesNicknameForExistingProfile() {
        User user =
                User.builder()
                        .email("kakao_1@oauth.captus.local")
                        .nickname("이전 닉네임")
                        .role(UserRole.USER)
                        .build();
        OauthAccount account =
                OauthAccount.builder()
                        .user(user)
                        .provider(OauthProvider.KAKAO)
                        .providerId("1")
                        .build();
        given(
                        oauthAccountRepository.findByProviderAndProviderId(
                                OauthProvider.KAKAO, "1"))
                .willReturn(Optional.of(account));

        User found =
                service.findOrCreate(
                        new OauthProfile(
                                OauthProvider.KAKAO,
                                "1",
                                "최신 닉네임",
                                null,
                                "kakao-user@example.com"));

        assertThat(found.getNickname()).isEqualTo("최신 닉네임");
        assertThat(found.getEmail()).isEqualTo("kakao-user@example.com");
        then(userRepository).should(never()).save(any());
        then(registrationNotifier).shouldHaveNoInteractions();
    }

    @Test
    void mapsPostgresOauthAccountUniqueConstraintToConcurrentSignup() {
        OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "1", "카카오 사용자");
        DataIntegrityViolationException exception =
                constraintViolation("uk_oauth_accounts_provider_provider_id", "duplicate key value");
        given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "1"))
                .willReturn(Optional.empty());
        given(userRepository.save(any(User.class)))
                .willAnswer(invocation -> invocation.getArgument(0));
        given(oauthAccountRepository.saveAndFlush(any(OauthAccount.class))).willThrow(exception);

        assertThatThrownBy(() -> service.findOrCreate(profile))
                .isInstanceOf(ConcurrentOauthSignupException.class)
                .hasCause(exception);
    }

    @Test
    void propagatesOtherConstraintViolation() {
        OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "1", "카카오 사용자");
        DataIntegrityViolationException exception =
                constraintViolation("ck_users_role", "check constraint violation");
        given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "1"))
                .willReturn(Optional.empty());
        given(userRepository.save(any(User.class))).willThrow(exception);

        assertThatThrownBy(() -> service.findOrCreate(profile)).isSameAs(exception);
    }

    @Test
    void propagatesIntegrityViolationWithoutConstraint() {
        OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "1", "카카오 사용자");
        DataIntegrityViolationException exception = new DataIntegrityViolationException("unknown");
        given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "1"))
                .willReturn(Optional.empty());
        given(userRepository.save(any(User.class))).willThrow(exception);

        assertThatThrownBy(() -> service.findOrCreate(profile)).isSameAs(exception);
    }

    private DataIntegrityViolationException constraintViolation(
            String constraintName, String sqlMessage) {
        SQLException sqlException = new SQLException(sqlMessage);
        ConstraintViolationException hibernateException =
                new ConstraintViolationException(
                        "constraint violation", sqlException, constraintName);
        return new DataIntegrityViolationException("integrity violation", hibernateException);
    }
}
