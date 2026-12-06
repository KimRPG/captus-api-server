package com.captus.api.domain.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.captus.api.domain.user.entity.OauthAccount;
import com.captus.api.domain.user.entity.User;
import com.captus.api.domain.user.repository.OauthAccountRepository;
import com.captus.api.domain.user.service.oauth.OauthProfile;
import com.captus.api.domain.user.type.OauthProvider;
import com.captus.api.domain.user.type.UserRole;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class OauthLoginServiceTest {

    @Mock
    private OauthUserProvisioningService provisioningService;

    @Mock
    private OauthAccountRepository oauthAccountRepository;

    @InjectMocks
    private OauthLoginService service;

    @Test
    void returnsProvisionedUser() {
        OauthProfile profile = new OauthProfile(OauthProvider.CHZZK, "channel-1", "치지직 사용자");
        User user =
                User.builder()
                        .email("chzzk_channel-1@oauth.captus.local")
                        .nickname("치지직 사용자")
                        .role(UserRole.USER)
                        .build();
        given(provisioningService.findOrCreate(profile)).willReturn(user);

        assertThat(service.login(profile)).isSameAs(user);
    }

    @Test
    void returnsCommittedAccountAfterConcurrentInsertConflict() {
        OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "10", "카카오 사용자");
        User committedUser =
                User.builder()
                        .email("kakao_10@oauth.captus.local")
                        .nickname("카카오 사용자")
                        .role(UserRole.USER)
                        .build();
        OauthAccount committedAccount =
                OauthAccount.builder()
                        .user(committedUser)
                        .provider(OauthProvider.KAKAO)
                        .providerId("10")
                        .build();
        ConcurrentOauthSignupException exception =
                new ConcurrentOauthSignupException(
                        new DataIntegrityViolationException("oauth account unique conflict"));
        given(provisioningService.findOrCreate(profile)).willThrow(exception);
        given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "10"))
                .willReturn(Optional.of(committedAccount));

        assertThat(service.login(profile)).isSameAs(committedUser);
    }

    @Test
    void propagatesUnclassifiedIntegrityViolation() {
        OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "10", "카카오 사용자");
        DataIntegrityViolationException exception =
                new DataIntegrityViolationException("nickname constraint");
        given(provisioningService.findOrCreate(profile)).willThrow(exception);

        assertThatThrownBy(() -> service.login(profile)).isSameAs(exception);
        then(oauthAccountRepository)
                .should(never())
                .findByProviderAndProviderId(OauthProvider.KAKAO, "10");
    }

    @Test
    void rethrowsConcurrentSignupExceptionWhenWinnerIsMissing() {
        OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "10", "카카오 사용자");
        ConcurrentOauthSignupException exception =
                new ConcurrentOauthSignupException(
                        new DataIntegrityViolationException("oauth account unique conflict"));
        given(provisioningService.findOrCreate(profile)).willThrow(exception);
        given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "10"))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(profile)).isSameAs(exception);
    }
}
