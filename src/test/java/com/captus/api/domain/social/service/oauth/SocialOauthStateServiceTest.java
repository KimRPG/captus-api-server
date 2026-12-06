package com.captus.api.domain.social.service.oauth;

import static org.assertj.core.api.Assertions.*;
import com.captus.api.domain.social.type.SocialProvider;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

class SocialOauthStateServiceTest {
    private final Instant now = Instant.parse("2026-10-25T00:00:00Z");
    private final SocialOauthStateService service = new SocialOauthStateService(Clock.fixed(now, ZoneOffset.UTC));

    @Test
    void bindsStateToSessionUserAndProviderAndConsumesOnlyOnce() {
        var session = new MockHttpSession();
        var youtube = service.issue(session, 1L, SocialProvider.YOUTUBE);
        var x = service.issue(session, 1L, SocialProvider.X);
        assertThat(youtube.state()).hasSize(43).isNotEqualTo(x.state());
        assertThat(youtube.verifier()).hasSize(43).isNotEqualTo(youtube.state());
        assertThatThrownBy(() -> service.consume(new MockHttpSession(), 1L, SocialProvider.YOUTUBE, youtube.state())).isInstanceOf(SocialOauthException.class);
        assertThat(service.consume(session, 1L, SocialProvider.YOUTUBE, youtube.state())).isEqualTo(youtube);
        assertThatThrownBy(() -> service.consume(session, 1L, SocialProvider.YOUTUBE, youtube.state())).isInstanceOf(SocialOauthException.class);
        assertThatThrownBy(() -> service.consume(session, 2L, SocialProvider.X, x.state())).isInstanceOf(SocialOauthException.class);
        assertThatThrownBy(() -> service.consume(session, 1L, SocialProvider.X, x.state())).isInstanceOf(SocialOauthException.class);
    }

    @Test
    void expiresAfterTenMinutesAndRejectsWrongProvider() {
        var session = new MockHttpSession();
        var pending = service.issue(session, 1L, SocialProvider.TIKTOK);
        assertThatThrownBy(() -> service.consume(session, 1L, SocialProvider.INSTAGRAM, pending.state())).isInstanceOf(SocialOauthException.class);
        var later = new SocialOauthStateService(Clock.fixed(now.plusSeconds(600), ZoneOffset.UTC));
        assertThatThrownBy(() -> later.consume(session, 1L, SocialProvider.TIKTOK, pending.state())).isInstanceOf(SocialOauthException.class);
        assertThatThrownBy(() -> service.consume(null, 1L, SocialProvider.X, "bad")).isInstanceOf(SocialOauthException.class);
    }

    @Test
    void computesRfc7636Challenge() {
        assertThat(SocialOauthStateService.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
                .isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
    }
}
