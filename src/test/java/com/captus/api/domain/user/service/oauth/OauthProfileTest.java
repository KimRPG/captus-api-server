package com.captus.api.domain.user.service.oauth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.user.type.OauthProvider;
import org.junit.jupiter.api.Test;

class OauthProfileTest {

    @Test
    void rejectsNullProviderId() {
        assertThatThrownBy(() -> new OauthProfile(OauthProvider.CHZZK, null, "nickname"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("OAuth 사용자 식별자가 없습니다.");
    }

    @Test
    void rejectsBlankProviderId() {
        assertThatThrownBy(() -> new OauthProfile(OauthProvider.CHZZK, " ", "nickname"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("OAuth 사용자 식별자가 없습니다.");
    }

    @Test
    void rejectsNullNickname() {
        assertThatThrownBy(() -> new OauthProfile(OauthProvider.CHZZK, "provider-id", null))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("OAuth 사용자 닉네임이 없습니다.");
    }

    @Test
    void rejectsBlankNickname() {
        assertThatThrownBy(() -> new OauthProfile(OauthProvider.CHZZK, "provider-id", " "))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("OAuth 사용자 닉네임이 없습니다.");
    }
}
