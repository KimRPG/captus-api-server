package com.captus.api.domain.user.service.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.captus.api.domain.user.config.SoopOauthProperties;
import com.captus.api.domain.user.type.OauthProvider;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class SoopOauthClientTest {

    private static final String TOKEN = "test-access-sensitive";
    private static final String SECRET = "test-client-sensitive";
    private static final String CODE = "test-code-sensitive";
    private MockRestServiceServer server;
    private SoopOauthClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new SoopOauthClient(
                new SoopOauthProperties("soop-client", SECRET,
                        URI.create("http://localhost:8080/api/auth/oauth/soop/callback")),
                builder.build());
    }

    @Test
    void requestsOnlyStationInfoScope() {
        assertThat(client.provider()).isEqualTo(OauthProvider.SOOP);
        assertThat(client.authorizationUri("sample-state").toString()).isEqualTo(
                "https://openapi.sooplive.com/auth/code?client_id=soop-client&scope=user_stationinfo&state=sample-state");
    }

    @Test
    void mapsStationProfileWithoutLoggingResponse(CapturedOutput output) {
        server.expect(requestTo("https://openapi.sooplive.com/auth/token"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formDataContains(Map.of(
                        "grant_type", "authorization_code", "client_id", "soop-client",
                        "client_secret", SECRET, "code", CODE,
                        "redirect_uri", "http://localhost:8080/api/auth/oauth/soop/callback")))
                .andRespond(withSuccess("""
                        {"access_token":"test-access-sensitive",
                         "refresh_token":"test-refresh-sensitive",
                         "token_type":"Bearer","expires_in":28800,"scope":"user_stationinfo"}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://openapi.sooplive.com/user/stationinfo"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formDataContains(Map.of("access_token", TOKEN)))
                .andRespond(withSuccess("""
                        {"result":1,"data":{"user_nick":"숲닉네임","station_name":"방송국",
                        "profile_image":"https://stimg.sooplive.com/LOGO/kh/khm11903/khm11903.jpg",
                        "lately_broad_date":"2026-09-08 12:00","favorite_cnt":100,
                        "extra":[{"new_field":"preserved","client_secret":"unexpected-secret"}],
                        "message":"test-access-sensitive test-client-sensitive test-code-sensitive"}}
                        """, MediaType.APPLICATION_JSON));

        OauthProfile profile = client.fetchProfile(CODE, "sample-state");

        assertThat(profile.provider()).isEqualTo(OauthProvider.SOOP);
        assertThat(profile.providerId()).isEqualTo("khm11903");
        assertThat(profile.nickname()).isEqualTo("숲닉네임");
        assertThat(profile.email()).isEqualTo("soop_khm11903@oauth.captus.local");
        assertThat(profile.profileImageUrl())
                .isEqualTo("https://stimg.sooplive.com/LOGO/kh/khm11903/khm11903.jpg");

        server.verify();
        assertThat(output.getAll()).doesNotContain("token response=", "stationinfo response=",
                "숲닉네임", "방송국", TOKEN, SECRET, CODE,
                "test-refresh-sensitive", "unexpected-secret");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://stimg.sooplive.com/LOGO/kh/khm11903/khm11903.jpg",
            "https://stimg.sooplive.com/LOGO/kh/khm11903/m/khm11903.webp",
            "https://stimg.sooplive.com/LOGO/kh/khm11903/updated_image.png?v=123",
            "https://STIMG.SOOPLIVE.COM/LOGO/kh/khm11903/khm11903.jpg",
            "https://sooplive.com/LOGO/kh/khm11903/khm11903.jpg",
            "https://profile.img.sooplive.com/LOGO/kh/khm11903/khm11903.jpg",
            "https://PROFILE.IMG.SOOPLIVE.COM/LOGO/kh/khm11903/khm11903.jpg"
    })
    void usesAccountDirectoryAcrossImageVariantsAndNicknameChanges(String imageUrl) {
        expectProfile("변경된 닉네임", imageUrl);

        OauthProfile profile = client.fetchProfile(CODE, "sample-state");

        assertThat(profile.providerId()).isEqualTo("khm11903");
        assertThat(profile.nickname()).isEqualTo("변경된 닉네임");
        assertThat(profile.email()).isEqualTo("soop_khm11903@oauth.captus.local");
        assertThat(profile.profileImageUrl()).isEqualTo(imageUrl);
        server.verify();
    }

    @Test
    void acceptsProfileImageHostReturnedForExistingSoopAccount() {
        String imageUrl = "https://profile.img.sooplive.com/LOGO/kh/khk4912/khk4912.jpg";
        expectProfile("숲닉네임", imageUrl);

        OauthProfile profile = client.fetchProfile(CODE, "sample-state");

        assertThat(profile.providerId()).isEqualTo("khk4912");
        assertThat(profile.email()).isEqualTo("soop_khk4912@oauth.captus.local");
        assertThat(profile.profileImageUrl()).isEqualTo(imageUrl);
        server.verify();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ",
            "not a URI",
            "https://stimg.sooplive.com",
            "https://res.sooplive.com/images/svg/thumb_profile.svg",
            "https://stimg.sooplive.com/LOGO/kh/khm11903/",
            "https://stimg.sooplive.com/LOGO/xx/khm11903/khm11903.jpg",
            "https://stimg.sooplive.com/LOGO/kh/khm11903/../other.jpg",
            "https://stimg.sooplive.com/LOGO/kh/%6bhm11903/khm11903.jpg",
            "https://stimg.sooplive.com/profile.jpg?path=/LOGO/kh/khm11903/khm11903.jpg",
            "https://example.com/LOGO/kh/khm11903/khm11903.jpg",
            "https://stimg.sooplive.com.evil.test/LOGO/kh/khm11903/khm11903.jpg",
            "https://evilsooplive.com/LOGO/kh/khm11903/khm11903.jpg",
            "https://sooplive.com.evil.test/LOGO/kh/khm11903/khm11903.jpg",
            "https://sooplive.com@evil.test/LOGO/kh/khm11903/khm11903.jpg",
            "https://example.com@stimg.sooplive.com/LOGO/kh/khm11903/khm11903.jpg",
            "http://stimg.sooplive.com/LOGO/kh/khm11903/khm11903.jpg"
    })
    void rejectsUnidentifiableImagesInsteadOfUsingNickname(String imageUrl) {
        expectProfile("숲닉네임", imageUrl);

        assertThatThrownBy(() -> client.fetchProfile(CODE, "sample-state"))
                .isInstanceOf(OauthProviderException.class)
                .hasMessage("SOOP 프로필 이미지에서 사용자 ID를 확인할 수 없습니다.")
                .hasNoCause();
        server.verify();
    }

    @Test
    void acceptsIdAtSyntheticEmailLengthLimit() {
        String id = "a".repeat(231);
        expectProfile("숲닉네임", "https://stimg.sooplive.com/LOGO/aa/" + id + "/profile.jpg");

        OauthProfile profile = client.fetchProfile(CODE, "sample-state");

        assertThat(profile.providerId()).isEqualTo(id);
        assertThat(profile.email()).hasSize(255);
        server.verify();
    }

    @Test
    void rejectsIdThatWouldOverflowSyntheticEmailColumn() {
        String id = "a".repeat(232);
        expectProfile("숲닉네임", "https://stimg.sooplive.com/LOGO/aa/" + id + "/profile.jpg");

        assertThatThrownBy(() -> client.fetchProfile(CODE, "sample-state"))
                .isInstanceOf(OauthProviderException.class);
        server.verify();
    }

    private void expectProfile(String nickname, String imageUrl) {
        server.expect(requestTo("https://openapi.sooplive.com/auth/token"))
                .andRespond(withSuccess("{\"access_token\":\"test-access-sensitive\"}",
                        MediaType.APPLICATION_JSON));
        Map<String, Object> data = new HashMap<>();
        data.put("user_nick", nickname);
        data.put("profile_image", imageUrl);
        server.expect(requestTo("https://openapi.sooplive.com/user/stationinfo"))
                .andRespond(withSuccess(new JsonMapper().writeValueAsString(Map.of("result", 1, "data", data)),
                        MediaType.APPLICATION_JSON));
    }

    @Test
    void stopsBeforeStationRequestWhenTokenIsMissing() {
        server.expect(requestTo("https://openapi.sooplive.com/auth/token"))
                .andRespond(withSuccess("{\"error\":\"invalid_grant\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.fetchProfile(CODE, "sample-state"))
                .isInstanceOf(OauthProviderException.class);
        server.verify();
    }

    @Test
    void reportsProviderHttpFailureWithoutLoggingErrorBody(CapturedOutput output) {
        server.expect(requestTo("https://openapi.sooplive.com/auth/token"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body(SECRET + CODE));
        assertThatThrownBy(() -> client.fetchProfile(CODE, "sample-state"))
                .isInstanceOf(OauthProviderException.class).hasNoCause();
        assertThat(output.getAll()).doesNotContain("SOOP OAuth diagnostic", SECRET, CODE);
    }

    @Test
    void activatesRegardlessOfProfile() {
        for (String[] profiles : new String[][] {{}, {"local"}, {"prod"}, {"local", "prod"}}) {
            context(profiles).run(context -> assertThat(context)
                    .hasSingleBean(SoopOauthClient.class));
        }
    }

    private ApplicationContextRunner context(String... profiles) {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().setActiveProfiles(profiles))
                .withUserConfiguration(SoopOauthClient.class);
    }
}
