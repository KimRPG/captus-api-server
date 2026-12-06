package com.captus.api.domain.user.service.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import com.captus.api.domain.user.type.OauthProvider;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OauthProviderClientRegistryTest {

    @Mock private OauthProviderClient chzzkClient;
    @Mock private OauthProviderClient kakaoClient;

    @Test
    void returnsClientMatchingProvider() {
        given(chzzkClient.provider()).willReturn(OauthProvider.CHZZK);
        given(kakaoClient.provider()).willReturn(OauthProvider.KAKAO);
        OauthProviderClientRegistry registry =
                new OauthProviderClientRegistry(List.of(chzzkClient, kakaoClient));

        assertThat(registry.get(OauthProvider.KAKAO)).isSameAs(kakaoClient);
    }

    @Test
    void rejectsUnregisteredProvider() {
        given(chzzkClient.provider()).willReturn(OauthProvider.CHZZK);
        OauthProviderClientRegistry registry =
                new OauthProviderClientRegistry(List.of(chzzkClient));

        assertThatThrownBy(() -> registry.get(OauthProvider.KAKAO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("지원하지 않는 OAuth provider입니다.");
    }

    @Test
    void rejectsDuplicateProviderClients() {
        given(chzzkClient.provider()).willReturn(OauthProvider.CHZZK);
        given(kakaoClient.provider()).willReturn(OauthProvider.CHZZK);

        assertThatThrownBy(
                        () ->
                                new OauthProviderClientRegistry(
                                        List.of(chzzkClient, kakaoClient)))
                .isInstanceOf(IllegalStateException.class);
    }
}
