# CHZZK·카카오 OAuth 로그인 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹 사용자가 CHZZK 또는 카카오 OAuth로 별도 계정을 만들고 HTTP 세션으로 로그인·내 정보 조회·로그아웃할 수 있게 한다.

**Architecture:** 공통 OAuth 흐름은 사용자 도메인의 서비스가 조정하고, 공급자별 HTTP 형식은 `OauthProviderClient` 구현체로 격리한다. 로그인 결과는 Spring Security의 `SecurityContextRepository`에 명시적으로 저장하며 API 호스트 전용 세션 쿠키, OAuth state, CORS, CSRF로 브라우저 흐름을 보호한다.

**Tech Stack:** Java 26, Spring Boot 4.1.0, Spring MVC `RestClient`, Spring Security 7.x, Spring Data JPA, Flyway, H2, PostgreSQL, JUnit 5, AssertJ, Mockito, MockMvc, MockRestServiceServer

## Global Constraints

- 기존 `users`, `oauth_accounts` 테이블의 컬럼과 관계를 변경하지 않는다.
- `oauth_accounts.provider` 허용값만 `CHZZK`, `KAKAO`로 교체한다.
- 같은 사람이 CHZZK과 카카오로 로그인하면 서로 다른 `User`를 생성한다.
- 실제 이메일을 요청하지 않고 `{provider}_{providerId}@oauth.captus.local` 형식의 내부 이메일을 저장한다.
- 공급자 access token과 refresh token은 DB, 세션, 로그에 저장하지 않는다.
- OAuth 계정 연결, 탈퇴, 프로필 직접 수정, 멀티 인스턴스 세션은 구현하지 않는다.
- 모든 기능은 실제 외부 공급자 호출 없이 자동 테스트할 수 있어야 한다.
- Google Java Style과 기존 Lombok 사용 방식을 따른다.
- 각 작업은 실패 테스트 확인, 최소 구현, 통과 확인, 한글 gitmoji 커밋 순서로 완료한다.

---

## File Map

### 수정

- `build.gradle`: Spring Security 및 Security 테스트 의존성 추가
- `src/main/resources/application.yaml`: OAuth, CORS, 세션 쿠키 기본 설정 추가
- `src/main/resources/application-prod.yaml`: 운영 세션 쿠키 보안 설정 추가
- `src/main/java/com/captus/api/CaptusApiServerApplication.java`: OAuth 설정 properties 등록
- `src/main/java/com/captus/api/domain/user/entity/User.java`: 공급자 닉네임 동기화 메서드 추가
- `src/main/java/com/captus/api/domain/user/repository/OauthAccountRepository.java`: provider 계정 조회 메서드 추가
- `src/main/java/com/captus/api/domain/user/type/OauthProvider.java`: `CHZZK`, `KAKAO`와 경로 파싱 정의
- `src/test/java/com/captus/api/domain/user/UserJpaTest.java`: 새 provider와 조회·닉네임 동기화 검증

### 생성

- `src/main/resources/db/migration/V3__replace_oauth_providers.sql`: OAuth provider 체크 제약 교체
- `src/main/java/com/captus/api/domain/user/config/OauthProperties.java`: 프론트·공급자 OAuth 설정 바인딩
- `src/main/java/com/captus/api/domain/user/service/oauth/OauthProfile.java`: 정규화된 공급자 프로필
- `src/main/java/com/captus/api/domain/user/service/oauth/OauthProviderClient.java`: 공급자 클라이언트 계약
- `src/main/java/com/captus/api/domain/user/service/oauth/OauthProviderClientRegistry.java`: provider별 클라이언트 선택
- `src/main/java/com/captus/api/domain/user/service/oauth/OauthProviderException.java`: 외부 OAuth 실패
- `src/main/java/com/captus/api/domain/user/service/oauth/ChzzkOauthProviderClient.java`: CHZZK OAuth HTTP 연동
- `src/main/java/com/captus/api/domain/user/service/oauth/KakaoOauthProviderClient.java`: 카카오 OAuth HTTP 연동
- `src/main/java/com/captus/api/domain/user/service/OauthUserProvisioningService.java`: 신규·기존 사용자 트랜잭션 처리
- `src/main/java/com/captus/api/domain/user/service/OauthLoginService.java`: 동시 가입 충돌 조정
- `src/main/java/com/captus/api/domain/user/service/OauthStateService.java`: 일회용 state 발급·검증
- `src/main/java/com/captus/api/domain/user/service/OauthAuthenticationService.java`: callback 전체 흐름 조정
- `src/main/java/com/captus/api/domain/user/controller/OauthController.java`: 로그인 시작·callback·CSRF·로그아웃 API
- `src/main/java/com/captus/api/domain/user/controller/UserController.java`: 내 정보 API
- `src/main/java/com/captus/api/domain/user/dto/CurrentUserResponse.java`: 내 정보 응답
- `src/main/java/com/captus/api/domain/user/dto/CsrfTokenResponse.java`: CSRF 응답
- `src/main/java/com/captus/api/domain/user/exception/InvalidOauthStateException.java`: state 검증 실패
- `src/main/java/com/captus/api/global/security/AuthenticatedUser.java`: 세션 principal
- `src/main/java/com/captus/api/global/security/SessionAuthenticationService.java`: SecurityContext 세션 저장
- `src/main/java/com/captus/api/global/security/SecurityConfig.java`: 접근 제어, CORS, CSRF, 세션 설정
- 공급자·서비스·보안·컨트롤러별 대응 테스트 파일

---

### Task 1: OAuth provider 영속 모델 교체

**Files:**
- Modify: `src/main/java/com/captus/api/domain/user/type/OauthProvider.java`
- Modify: `src/main/java/com/captus/api/domain/user/entity/User.java:40-45`
- Modify: `src/main/java/com/captus/api/domain/user/repository/OauthAccountRepository.java`
- Modify: `src/test/java/com/captus/api/domain/user/UserJpaTest.java`
- Create: `src/main/resources/db/migration/V3__replace_oauth_providers.sql`

**Interfaces:**
- Produces: `OauthProvider.fromPath(String)`, `User.updateNickname(String)`, `OauthAccountRepository.findByProviderAndProviderId(OauthProvider, String)`

- [ ] **Step 1: 새 provider와 repository 조회가 필요한 실패 테스트 작성**

`UserJpaTest`의 `GOOGLE` 사용을 `CHZZK`으로 바꾸고 아래 테스트를 추가한다.

```java
@Test
void findsOauthAccountByProviderAndProviderId() {
    User user = userRepository.save(user("chzzk@example.com"));
    oauthAccountRepository.saveAndFlush(
            OauthAccount.builder()
                    .user(user)
                    .provider(OauthProvider.CHZZK)
                    .providerId("channel-1")
                    .build());

    OauthAccount found =
            oauthAccountRepository
                    .findByProviderAndProviderId(OauthProvider.CHZZK, "channel-1")
                    .orElseThrow();

    assertThat(found.getUser().getId()).isEqualTo(user.getId());
}

@Test
void updatesOauthUserNickname() {
    User user = userRepository.save(user("nickname@example.com"));

    user.updateNickname("변경된 닉네임");
    userRepository.flush();
    entityManager.clear();

    assertThat(userRepository.findById(user.getId()).orElseThrow().getNickname())
            .isEqualTo("변경된 닉네임");
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests com.captus.api.domain.user.UserJpaTest`

Expected: `CHZZK`, `findByProviderAndProviderId`, `updateNickname` 미정의로 컴파일 실패

- [ ] **Step 3: enum, 엔티티 메서드, repository query, Flyway migration 구현**

```java
public enum OauthProvider {
    CHZZK,
    KAKAO;

    public static OauthProvider fromPath(String path) {
        return switch (path) {
            case "chzzk" -> CHZZK;
            case "kakao" -> KAKAO;
            default -> throw new IllegalArgumentException("지원하지 않는 OAuth provider입니다.");
        };
    }
}
```

`User`에 다음 메서드를 추가한다.

```java
public void updateNickname(String nickname) {
    this.nickname = nickname;
}
```

`OauthAccountRepository`에 다음 시그니처를 추가한다.

```java
@EntityGraph(attributePaths = "user")
Optional<OauthAccount> findByProviderAndProviderId(
        OauthProvider provider, String providerId);
```

마이그레이션 내용은 H2 PostgreSQL mode와 PostgreSQL이 함께 실행할 수 있는 두 문장으로 고정한다.

```sql
alter table oauth_accounts drop constraint ck_oauth_accounts_provider;

alter table oauth_accounts
    add constraint ck_oauth_accounts_provider
        check (provider in ('CHZZK', 'KAKAO'));
```

- [ ] **Step 4: 영속 모델 테스트 통과 확인**

Run: `./gradlew test --tests com.captus.api.domain.user.UserJpaTest`

Expected: 모든 `UserJpaTest` 통과, Flyway V3 적용 성공

- [ ] **Step 5: 커밋**

```bash
git add src/main/java/com/captus/api/domain/user src/main/resources/db/migration/V3__replace_oauth_providers.sql src/test/java/com/captus/api/domain/user/UserJpaTest.java
git commit -m "♻️ refactor: OAuth 공급자를 CHZZK과 카카오로 교체"
```

---

### Task 2: OAuth 공통 계약과 환경 설정

**Files:**
- Create: `src/main/java/com/captus/api/domain/user/config/OauthProperties.java`
- Create: `src/main/java/com/captus/api/domain/user/service/oauth/OauthProfile.java`
- Create: `src/main/java/com/captus/api/domain/user/service/oauth/OauthProviderClient.java`
- Create: `src/main/java/com/captus/api/domain/user/service/oauth/OauthProviderClientRegistry.java`
- Create: `src/main/java/com/captus/api/domain/user/service/oauth/OauthProviderException.java`
- Create: `src/test/java/com/captus/api/domain/user/service/oauth/OauthProviderClientRegistryTest.java`
- Modify: `src/main/java/com/captus/api/CaptusApiServerApplication.java`
- Modify: `src/main/resources/application.yaml`
- Modify: `src/main/resources/application-prod.yaml`

**Interfaces:**
- Produces: `OauthProviderClient.provider()`, `authorizationUri(String)`, `fetchProfile(String, String)`
- Produces: `OauthProperties.Provider client settings`, `OauthProviderClientRegistry.get(OauthProvider)`

- [ ] **Step 1: registry 실패 테스트 작성**

```java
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
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests '*OauthProviderClientRegistryTest'`

Expected: OAuth 공통 타입 미정의로 컴파일 실패

- [ ] **Step 3: 공통 타입과 registry 최소 구현**

```java
public record OauthProfile(OauthProvider provider, String providerId, String nickname) {

    public OauthProfile {
        Objects.requireNonNull(provider);
        if (providerId == null || providerId.isBlank()) {
            throw new OauthProviderException("OAuth 사용자 식별자가 없습니다.");
        }
        if (nickname == null || nickname.isBlank()) {
            throw new OauthProviderException("OAuth 사용자 닉네임이 없습니다.");
        }
    }
}
```

```java
public interface OauthProviderClient {
    OauthProvider provider();

    URI authorizationUri(String state);

    OauthProfile fetchProfile(String code, String state);
}
```

```java
public class OauthProviderException extends RuntimeException {
    public OauthProviderException(String message) {
        super(message);
    }

    public OauthProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

```java
@Component
public class OauthProviderClientRegistry {
    private final Map<OauthProvider, OauthProviderClient> clients;

    public OauthProviderClientRegistry(List<OauthProviderClient> clients) {
        this.clients =
                clients.stream()
                        .collect(Collectors.toUnmodifiableMap(
                                OauthProviderClient::provider, Function.identity()));
    }

    public OauthProviderClient get(OauthProvider provider) {
        OauthProviderClient client = clients.get(provider);
        if (client == null) {
            throw new IllegalArgumentException("지원하지 않는 OAuth provider입니다.");
        }
        return client;
    }
}
```

설정 record는 아래 구조를 그대로 사용한다.

```java
@ConfigurationProperties("app.oauth")
public record OauthProperties(
        String frontendOrigin,
        URI successRedirectUri,
        URI failureRedirectUri,
        Provider chzzk,
        Provider kakao) {
    public record Provider(String clientId, String clientSecret, URI callbackUri) {
    }
}
```

메인 애플리케이션에 properties 등록을 추가한다.

```java
@EnableConfigurationProperties(OauthProperties.class)
@SpringBootApplication
public class CaptusApiServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(CaptusApiServerApplication.class, args);
    }
}
```

`application.yaml`에 secret 기본값을 저장하지 않고 다음 환경 변수 바인딩을 추가한다.

```yaml
server:
  servlet:
    session:
      timeout: 1h
      cookie:
        http-only: true
        secure: false
        same-site: lax
        path: /

app:
  oauth:
    frontend-origin: ${FRONTEND_ORIGIN:http://localhost:3000}
    success-redirect-uri: ${OAUTH_SUCCESS_REDIRECT_URI:http://localhost:3000/oauth/success}
    failure-redirect-uri: ${OAUTH_FAILURE_REDIRECT_URI:http://localhost:3000/oauth/failure}
    chzzk:
      client-id: ${CHZZK_CLIENT_ID:}
      client-secret: ${CHZZK_CLIENT_SECRET:}
      callback-uri: ${CHZZK_CALLBACK_URI:http://localhost:8080/api/auth/oauth/chzzk/callback}
    kakao:
      client-id: ${KAKAO_CLIENT_ID:}
      client-secret: ${KAKAO_CLIENT_SECRET:}
      callback-uri: ${KAKAO_CALLBACK_URI:http://localhost:8080/api/auth/oauth/kakao/callback}
```

`application-prod.yaml`에는 다음 override만 추가한다.

```yaml
server:
  servlet:
    session:
      cookie:
        secure: true
```

- [ ] **Step 4: registry 테스트와 애플리케이션 context 테스트 통과 확인**

Run: `./gradlew test --tests '*OauthProviderClientRegistryTest' --tests com.captus.api.CaptusApiServerApplicationTests`

Expected: 두 테스트 클래스 통과

- [ ] **Step 5: 커밋**

```bash
git add src/main/java/com/captus/api/CaptusApiServerApplication.java src/main/java/com/captus/api/domain/user/config src/main/java/com/captus/api/domain/user/service/oauth src/main/resources/application.yaml src/main/resources/application-prod.yaml src/test/java/com/captus/api/domain/user/service/oauth
git commit -m "✨ feat: OAuth 공급자 공통 계약과 설정 추가"
```

---

### Task 3: CHZZK·카카오 HTTP 클라이언트

**Files:**
- Create: `src/main/java/com/captus/api/domain/user/service/oauth/ChzzkOauthProviderClient.java`
- Create: `src/main/java/com/captus/api/domain/user/service/oauth/KakaoOauthProviderClient.java`
- Create: `src/test/java/com/captus/api/domain/user/service/oauth/ChzzkOauthProviderClientTest.java`
- Create: `src/test/java/com/captus/api/domain/user/service/oauth/KakaoOauthProviderClientTest.java`

**Interfaces:**
- Consumes: `OauthProperties`, `OauthProviderClient`, `OauthProfile`
- Produces: CHZZK `channelId/channelName`, 카카오 `id/profile.nickname` 정규화

- [ ] **Step 1: CHZZK URL·token·프로필 실패 테스트 작성**

Mock server에 다음 두 응답을 등록한다.

```json
{"code":200,"message":null,"content":{"accessToken":"chzzk-token","refreshToken":"discard","tokenType":"Bearer","expiresIn":"86400"}}
```

```json
{"code":200,"message":null,"content":{"channelId":"channel-123","channelName":"치지직 사용자"}}
```

테스트 assertion은 다음 값으로 고정한다.

```java
assertThat(client.authorizationUri("state-1").toString())
        .contains("https://chzzk.naver.com/account-interlock")
        .contains("clientId=chzzk-client")
        .contains("state=state-1");

assertThat(client.fetchProfile("code-1", "state-1"))
        .isEqualTo(new OauthProfile(OauthProvider.CHZZK, "channel-123", "치지직 사용자"));
```

- [ ] **Step 2: 카카오 URL·token·프로필 실패 테스트 작성**

Mock server 응답은 다음 값으로 고정한다.

```json
{"token_type":"bearer","access_token":"kakao-token","expires_in":43199,"refresh_token":"discard","refresh_token_expires_in":5184000,"scope":"profile_nickname"}
```

```json
{"id":123456789,"kakao_account":{"profile":{"nickname":"카카오 사용자"}}}
```

```java
assertThat(client.authorizationUri("state-2").toString())
        .contains("https://kauth.kakao.com/oauth/authorize")
        .contains("response_type=code")
        .contains("scope=profile_nickname")
        .contains("state=state-2");

assertThat(client.fetchProfile("code-2", "state-2"))
        .isEqualTo(new OauthProfile(OauthProvider.KAKAO, "123456789", "카카오 사용자"));
```

- [ ] **Step 3: 실패 확인**

Run: `./gradlew test --tests '*OauthProviderClientTest'`

Expected: 두 provider client 클래스 미정의로 컴파일 실패

- [ ] **Step 4: CHZZK client 최소 구현**

`authorizationUri`는 `UriComponentsBuilder`로 `clientId`, `redirectUri`, `state`를 인코딩한다. `fetchProfile`은 아래 순서와 body/header를 사용한다.

```java
ChzzkEnvelope<ChzzkTokenResponse> tokenEnvelope =
        restClient.post()
                .uri("https://openapi.chzzk.naver.com/auth/v1/token")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ChzzkTokenRequest(
                        "authorization_code",
                        properties.chzzk().clientId(),
                        properties.chzzk().clientSecret(),
                        code,
                        state))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});

ChzzkEnvelope<ChzzkUserResponse> userEnvelope =
        restClient.get()
                .uri("https://openapi.chzzk.naver.com/open/v1/users/me")
                .headers(headers -> headers.setBearerAuth(tokenEnvelope.content().accessToken()))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});

return new OauthProfile(
        OauthProvider.CHZZK,
        userEnvelope.content().channelId(),
        userEnvelope.content().channelName());
```

HTTP 상태 오류, null envelope, non-200 code, null content를 `OauthProviderException`으로 변환한다. 예외 메시지에는 code, access token, client secret을 넣지 않는다.

```java
private <T> T requireContent(ChzzkEnvelope<T> envelope) {
    if (envelope == null || envelope.code() != 200 || envelope.content() == null) {
        throw new OauthProviderException("CHZZK OAuth 응답이 올바르지 않습니다.");
    }
    return envelope.content();
}

private OauthProviderException providerFailure(RestClientException exception) {
    return new OauthProviderException("CHZZK OAuth 요청에 실패했습니다.", exception);
}
```

`fetchProfile`의 두 HTTP 호출은 `try` 안에서 실행하고 `RestClientException`만 `providerFailure`로 변환한다. `OauthProviderException`은 그대로 전파한다.

- [ ] **Step 5: 카카오 client 최소 구현**

카카오 token 요청은 JSON이 아니라 form-urlencoded로 보낸다.

```java
MultiValueMap<String, String> tokenForm = new LinkedMultiValueMap<>();
tokenForm.add("grant_type", "authorization_code");
tokenForm.add("client_id", properties.kakao().clientId());
tokenForm.add("client_secret", properties.kakao().clientSecret());
tokenForm.add("redirect_uri", properties.kakao().callbackUri().toString());
tokenForm.add("code", code);

KakaoTokenResponse token =
        restClient.post()
                .uri("https://kauth.kakao.com/oauth/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(tokenForm)
                .retrieve()
                .body(KakaoTokenResponse.class);

KakaoUserResponse user =
        restClient.get()
                .uri(uriBuilder ->
                        uriBuilder
                                .scheme("https")
                                .host("kapi.kakao.com")
                                .path("/v2/user/me")
                                .queryParam("property_keys", "[\"kakao_account.profile\"]")
                                .build())
                .headers(headers -> headers.setBearerAuth(token.accessToken()))
                .retrieve()
                .body(KakaoUserResponse.class);

return new OauthProfile(
        OauthProvider.KAKAO,
        Long.toString(user.id()),
        user.kakaoAccount().profile().nickname());
```

응답 record의 snake_case 필드는 `@JsonProperty`로 명시하고 CHZZK과 같은 안전한 실패 변환을 적용한다.

```java
private String requireAccessToken(KakaoTokenResponse response) {
    if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
        throw new OauthProviderException("카카오 OAuth token 응답이 올바르지 않습니다.");
    }
    return response.accessToken();
}

private OauthProfile requireProfile(KakaoUserResponse response) {
    if (response == null
            || response.id() == null
            || response.kakaoAccount() == null
            || response.kakaoAccount().profile() == null) {
        throw new OauthProviderException("카카오 사용자 응답이 올바르지 않습니다.");
    }
    return new OauthProfile(
            OauthProvider.KAKAO,
            response.id().toString(),
            response.kakaoAccount().profile().nickname());
}
```

- [ ] **Step 6: provider client 테스트 통과 확인**

Run: `./gradlew test --tests '*OauthProviderClientTest'`

Expected: URL, 요청 body/header, 정상 매핑, 잘못된 응답 테스트 모두 통과

- [ ] **Step 7: 커밋**

```bash
git add src/main/java/com/captus/api/domain/user/service/oauth src/test/java/com/captus/api/domain/user/service/oauth
git commit -m "✨ feat: CHZZK과 카카오 OAuth 클라이언트 추가"
```

---

### Task 4: OAuth 사용자 생성과 동시 가입 조정

**Files:**
- Create: `src/main/java/com/captus/api/domain/user/service/OauthUserProvisioningService.java`
- Create: `src/main/java/com/captus/api/domain/user/service/OauthLoginService.java`
- Create: `src/test/java/com/captus/api/domain/user/service/OauthUserProvisioningServiceTest.java`
- Create: `src/test/java/com/captus/api/domain/user/service/OauthLoginServiceTest.java`

**Interfaces:**
- Consumes: `OauthProfile`
- Produces: `User OauthLoginService.login(OauthProfile)`

- [ ] **Step 1: 신규·기존 사용자 실패 테스트 작성**

```java
@Test
void createsUserAndOauthAccountForNewProfile() {
    OauthProfile profile =
            new OauthProfile(OauthProvider.CHZZK, "channel-1", "치지직 사용자");
    given(oauthAccountRepository.findByProviderAndProviderId(
                    OauthProvider.CHZZK, "channel-1"))
            .willReturn(Optional.empty());
    given(userRepository.save(any(User.class)))
            .willAnswer(invocation -> invocation.getArgument(0));

    User user = service.findOrCreate(profile);

    assertThat(user.getEmail()).isEqualTo("chzzk_channel-1@oauth.captus.local");
    assertThat(user.getNickname()).isEqualTo("치지직 사용자");
    assertThat(user.getPasswordHash()).isNull();
    assertThat(user.getRole()).isEqualTo(UserRole.USER);
    then(oauthAccountRepository).should().save(any(OauthAccount.class));
}

@Test
void updatesNicknameForExistingProfile() {
    User user = User.builder()
            .email("kakao_1@oauth.captus.local")
            .nickname("이전 닉네임")
            .role(UserRole.USER)
            .build();
    OauthAccount account = OauthAccount.builder()
            .user(user)
            .provider(OauthProvider.KAKAO)
            .providerId("1")
            .build();
    given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "1"))
            .willReturn(Optional.of(account));

    User found = service.findOrCreate(
            new OauthProfile(OauthProvider.KAKAO, "1", "최신 닉네임"));

    assertThat(found.getNickname()).isEqualTo("최신 닉네임");
    then(userRepository).should(never()).save(any());
}
```

- [ ] **Step 2: 동시 가입 충돌 복구 실패 테스트 작성**

```java
@Test
void returnsCommittedAccountAfterConcurrentInsertConflict() {
    OauthProfile profile = new OauthProfile(OauthProvider.KAKAO, "10", "카카오 사용자");
    User committedUser = User.builder()
            .email("kakao_10@oauth.captus.local")
            .nickname("카카오 사용자")
            .role(UserRole.USER)
            .build();
    OauthAccount committedAccount = OauthAccount.builder()
            .user(committedUser)
            .provider(OauthProvider.KAKAO)
            .providerId("10")
            .build();
    given(provisioningService.findOrCreate(profile))
            .willThrow(DataIntegrityViolationException.class);
    given(oauthAccountRepository.findByProviderAndProviderId(OauthProvider.KAKAO, "10"))
            .willReturn(Optional.of(committedAccount));

    assertThat(service.login(profile)).isSameAs(committedUser);
}
```

- [ ] **Step 3: 실패 확인**

Run: `./gradlew test --tests '*OauthUserProvisioningServiceTest' --tests '*OauthLoginServiceTest'`

Expected: 두 서비스 클래스 미정의로 컴파일 실패

- [ ] **Step 4: REQUIRES_NEW provisioning 구현**

```java
@Transactional(propagation = Propagation.REQUIRES_NEW)
public User findOrCreate(OauthProfile profile) {
    return oauthAccountRepository
            .findByProviderAndProviderId(profile.provider(), profile.providerId())
            .map(account -> updateNickname(account.getUser(), profile.nickname()))
            .orElseGet(() -> createUser(profile));
}

private User createUser(OauthProfile profile) {
    String email =
            profile.provider().name().toLowerCase(Locale.ROOT)
                    + "_"
                    + profile.providerId()
                    + "@oauth.captus.local";
    User user = userRepository.save(
            User.builder()
                    .email(email)
                    .nickname(profile.nickname())
                    .role(UserRole.USER)
                    .build());
    oauthAccountRepository.saveAndFlush(
            OauthAccount.builder()
                    .user(user)
                    .provider(profile.provider())
                    .providerId(profile.providerId())
                    .build());
    return user;
}

private User updateNickname(User user, String nickname) {
    user.updateNickname(nickname);
    return user;
}
```

- [ ] **Step 5: 트랜잭션 밖 충돌 복구 구현**

```java
public User login(OauthProfile profile) {
    try {
        return provisioningService.findOrCreate(profile);
    } catch (DataIntegrityViolationException exception) {
        return oauthAccountRepository
                .findByProviderAndProviderId(profile.provider(), profile.providerId())
                .map(OauthAccount::getUser)
                .orElseThrow(() -> exception);
    }
}
```

- [ ] **Step 6: 서비스 테스트 통과 확인**

Run: `./gradlew test --tests '*OauthUserProvisioningServiceTest' --tests '*OauthLoginServiceTest'`

Expected: 신규, 기존, 닉네임 동기화, 충돌 복구 테스트 통과

- [ ] **Step 7: 커밋**

```bash
git add src/main/java/com/captus/api/domain/user/service src/test/java/com/captus/api/domain/user/service
git commit -m "✨ feat: OAuth 사용자 가입과 로그인 처리 추가"
```

---

### Task 5: Spring Security 세션·CORS·CSRF 기반 구성

**Files:**
- Modify: `build.gradle:21-40`
- Create: `src/main/java/com/captus/api/global/security/AuthenticatedUser.java`
- Create: `src/main/java/com/captus/api/global/security/SessionAuthenticationService.java`
- Create: `src/main/java/com/captus/api/global/security/SecurityConfig.java`
- Create: `src/test/java/com/captus/api/global/security/SessionAuthenticationServiceTest.java`
- Create: `src/test/java/com/captus/api/global/security/SecurityConfigTest.java`

**Interfaces:**
- Produces: `SessionAuthenticationService.authenticate(User, HttpServletRequest, HttpServletResponse)`
- Produces: session principal `AuthenticatedUser(Long id, String email, String nickname, UserRole role)`

- [ ] **Step 1: 의존성과 세션 인증 실패 테스트 작성**

`build.gradle`에 다음 두 의존성을 추가한다.

```groovy
implementation 'org.springframework.boot:spring-boot-starter-security'
testImplementation 'org.springframework.security:spring-security-test'
```

```java
@Test
void changesSessionIdAndSavesSecurityContext() {
    User user = User.builder()
            .email("chzzk_channel-1@oauth.captus.local")
            .nickname("사용자")
            .role(UserRole.USER)
            .build();
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.getSession(true);
    MockHttpServletResponse response = new MockHttpServletResponse();
    SecurityContextRepository repository = mock(SecurityContextRepository.class);
    SessionAuthenticationStrategy strategy = mock(SessionAuthenticationStrategy.class);
    SessionAuthenticationService service =
            new SessionAuthenticationService(repository, strategy);

    service.authenticate(user, request, response);

    then(strategy).should().onAuthentication(any(Authentication.class), same(request), same(response));
    then(repository).should().saveContext(any(SecurityContext.class), same(request), same(response));
    assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
            .isInstanceOf(AuthenticatedUser.class);
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests '*SessionAuthenticationServiceTest'`

Expected: 보안 클래스 미정의로 컴파일 실패

- [ ] **Step 3: principal과 명시적 SecurityContext 저장 구현**

```java
public record AuthenticatedUser(Long id, String email, String nickname, UserRole role)
        implements Serializable {

    public static AuthenticatedUser from(User user) {
        return new AuthenticatedUser(
                user.getId(), user.getEmail(), user.getNickname(), user.getRole());
    }
}
```

```java
public void authenticate(
        User user, HttpServletRequest request, HttpServletResponse response) {
    AuthenticatedUser principal = AuthenticatedUser.from(user);
    Authentication authentication =
            UsernamePasswordAuthenticationToken.authenticated(
                    principal,
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
    sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
    SecurityContext context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication);
    SecurityContextHolder.setContext(context);
    securityContextRepository.saveContext(context, request, response);
}
```

- [ ] **Step 4: SecurityConfig와 접근 제어 테스트 작성**

MockMvc 보안 테스트에서 아래 결과를 검증한다.

```java
mockMvc.perform(get("/api/users/me"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));

mockMvc.perform(options("/api/users/me")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
        .andExpect(status().isOk())
        .andExpect(header().string(
                HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000"))
        .andExpect(header().string(
                HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
```

- [ ] **Step 5: SecurityConfig 최소 구현**

다음 bean을 구성한다.

```java
@Bean
SecurityContextRepository securityContextRepository() {
    return new HttpSessionSecurityContextRepository();
}

@Bean
CsrfTokenRepository csrfTokenRepository() {
    return new HttpSessionCsrfTokenRepository();
}

@Bean
SessionAuthenticationStrategy sessionAuthenticationStrategy(
        CsrfTokenRepository csrfTokenRepository) {
    return new CompositeSessionAuthenticationStrategy(
            List.of(
                    new ChangeSessionIdAuthenticationStrategy(),
                    new CsrfAuthenticationStrategy(csrfTokenRepository)));
}
```

컨트롤러 로그아웃에 사용할 handler도 같은 설정에서 bean으로 제공한다.

```java
@Bean
SecurityContextLogoutHandler securityContextLogoutHandler() {
    SecurityContextLogoutHandler handler = new SecurityContextLogoutHandler();
    handler.setInvalidateHttpSession(true);
    handler.setClearAuthentication(true);
    return handler;
}
```

Filter chain 규칙은 아래와 같이 고정한다.

```java
http.cors(Customizer.withDefaults())
        .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository))
        .securityContext(context -> context
                .requireExplicitSave(true)
                .securityContextRepository(securityContextRepository))
        .authorizeHttpRequests(authorize -> authorize
                .requestMatchers(
                        "/api/auth/oauth/**",
                        "/api/auth/csrf",
                        "/error",
                        "/h2-console/**")
                .permitAll()
                .anyRequest()
                .authenticated())
        .exceptionHandling(exceptions -> exceptions
                .authenticationEntryPoint(jsonAuthenticationEntryPoint())
                .accessDeniedHandler(jsonAccessDeniedHandler()))
        .headers(headers -> headers.frameOptions(frame -> frame.sameOrigin()))
        .logout(AbstractHttpConfigurer::disable);
```

`CorsConfigurationSource`는 `OauthProperties.frontendOrigin()` 하나, `GET/POST/OPTIONS`, `Content-Type/X-CSRF-TOKEN`, credentials true만 허용한다.

```java
@Bean
CorsConfigurationSource corsConfigurationSource(OauthProperties properties) {
    CorsConfiguration configuration = new CorsConfiguration();
    configuration.setAllowedOrigins(List.of(properties.frontendOrigin()));
    configuration.setAllowedMethods(List.of("GET", "POST", "OPTIONS"));
    configuration.setAllowedHeaders(List.of("Content-Type", "X-CSRF-TOKEN"));
    configuration.setAllowCredentials(true);
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);
    return source;
}
```

401/403 handler는 각각 `{"code":"unauthorized"}`와 `{"code":"forbidden"}` JSON을 기록한다.

```java
private void writeSecurityError(
        HttpServletResponse response, int status, String code) throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getWriter().write("{\"code\":\"" + code + "\"}");
}

private AuthenticationEntryPoint jsonAuthenticationEntryPoint() {
    return (request, response, exception) ->
            writeSecurityError(response, HttpServletResponse.SC_UNAUTHORIZED, "unauthorized");
}

private AccessDeniedHandler jsonAccessDeniedHandler() {
    return (request, response, exception) ->
            writeSecurityError(response, HttpServletResponse.SC_FORBIDDEN, "forbidden");
}
```

- [ ] **Step 6: 보안 테스트 통과 확인**

Run: `./gradlew test --tests 'com.captus.api.global.security.*'`

Expected: SecurityContext 저장, 401 JSON, 허용 origin CORS, 거부 origin 테스트 통과

- [ ] **Step 7: 커밋**

```bash
git add build.gradle src/main/java/com/captus/api/global/security src/test/java/com/captus/api/global/security
git commit -m "✨ feat: 세션 기반 웹 보안 구성 추가"
```

---

### Task 6: OAuth state와 callback 조정

**Files:**
- Create: `src/main/java/com/captus/api/domain/user/exception/InvalidOauthStateException.java`
- Create: `src/main/java/com/captus/api/domain/user/service/OauthStateService.java`
- Create: `src/main/java/com/captus/api/domain/user/service/OauthAuthenticationService.java`
- Create: `src/test/java/com/captus/api/domain/user/service/OauthStateServiceTest.java`
- Create: `src/test/java/com/captus/api/domain/user/service/OauthAuthenticationServiceTest.java`

**Interfaces:**
- Consumes: provider registry, `OauthLoginService`, `SessionAuthenticationService`
- Produces: `String issue(HttpSession, OauthProvider)`, `void validateAndConsume(HttpSession, OauthProvider, String)`, callback 인증

- [ ] **Step 1: state 일회성 실패 테스트 작성**

```java
@Test
void consumesMatchingStateOnlyOnce() {
    MockHttpSession session = new MockHttpSession();
    String state = service.issue(session, OauthProvider.CHZZK);

    service.validateAndConsume(session, OauthProvider.CHZZK, state);

    assertThatThrownBy(
                    () -> service.validateAndConsume(session, OauthProvider.CHZZK, state))
            .isInstanceOf(InvalidOauthStateException.class);
}

@Test
void rejectsStateForDifferentProvider() {
    MockHttpSession session = new MockHttpSession();
    String state = service.issue(session, OauthProvider.CHZZK);

    assertThatThrownBy(
                    () -> service.validateAndConsume(session, OauthProvider.KAKAO, state))
            .isInstanceOf(InvalidOauthStateException.class);
}
```

- [ ] **Step 2: callback 조정 실패 테스트 작성**

```java
@Test
void validatesStateFetchesProfileAndCreatesSessionAuthentication() {
    OauthProfile profile =
            new OauthProfile(OauthProvider.CHZZK, "channel-1", "사용자");
    User user = User.builder()
            .email("chzzk_channel-1@oauth.captus.local")
            .nickname("사용자")
            .role(UserRole.USER)
            .build();
    given(registry.get(OauthProvider.CHZZK)).willReturn(providerClient);
    given(providerClient.fetchProfile("code-1", "state-1")).willReturn(profile);
    given(loginService.login(profile)).willReturn(user);

    service.authenticate(
            OauthProvider.CHZZK,
            "code-1",
            "state-1",
            request,
            response);

    then(stateService).should().validateAndConsume(
            request.getSession(false), OauthProvider.CHZZK, "state-1");
    then(sessionAuthenticationService).should().authenticate(user, request, response);
}
```

- [ ] **Step 3: 실패 확인**

Run: `./gradlew test --tests '*OauthStateServiceTest' --tests '*OauthAuthenticationServiceTest'`

Expected: state와 callback 서비스 미정의로 컴파일 실패

- [ ] **Step 4: 안전한 state 발급·소비 구현**

`SecureRandom` 32바이트를 URL-safe Base64로 인코딩하고 session에는 serializable record 하나만 저장한다.

```java
private static final String SESSION_ATTRIBUTE =
        OauthStateService.class.getName() + ".STATE";

public String issue(HttpSession session, OauthProvider provider) {
    byte[] bytes = new byte[32];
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
            || pending.provider() != provider
            || receivedState == null
            || !MessageDigest.isEqual(
                    pending.state().getBytes(StandardCharsets.UTF_8),
                    receivedState.getBytes(StandardCharsets.UTF_8))) {
        throw new InvalidOauthStateException();
    }
}
```

- [ ] **Step 5: callback 서비스 구현**

```java
public URI authorizationUri(OauthProvider provider, HttpSession session) {
    String state = stateService.issue(session, provider);
    return registry.get(provider).authorizationUri(state);
}

public void authenticate(
        OauthProvider provider,
        String code,
        String state,
        HttpServletRequest request,
        HttpServletResponse response) {
    stateService.validateAndConsume(request.getSession(false), provider, state);
    if (code == null || code.isBlank()) {
        throw new OauthProviderException("OAuth authorization code가 없습니다.");
    }
    OauthProfile profile = registry.get(provider).fetchProfile(code, state);
    User user = loginService.login(profile);
    sessionAuthenticationService.authenticate(user, request, response);
}
```

공급자가 인증 거부를 반환한 callback에서도 state를 소비할 수 있도록 같은 서비스에 다음 메서드를 추가한다.

```java
public void validateState(
        OauthProvider provider, String state, HttpServletRequest request) {
    stateService.validateAndConsume(request.getSession(false), provider, state);
}
```

- [ ] **Step 6: 서비스 테스트 통과 확인**

Run: `./gradlew test --tests '*OauthStateServiceTest' --tests '*OauthAuthenticationServiceTest'`

Expected: state 일회성·provider 일치와 callback 호출 순서 테스트 통과

- [ ] **Step 7: 커밋**

```bash
git add src/main/java/com/captus/api/domain/user/exception src/main/java/com/captus/api/domain/user/service src/test/java/com/captus/api/domain/user/service
git commit -m "✨ feat: OAuth state 검증과 콜백 인증 추가"
```

---

### Task 7: 로그인·내 정보·로그아웃 HTTP API

**Files:**
- Create: `src/main/java/com/captus/api/domain/user/controller/OauthController.java`
- Create: `src/main/java/com/captus/api/domain/user/controller/UserController.java`
- Create: `src/main/java/com/captus/api/domain/user/dto/CurrentUserResponse.java`
- Create: `src/main/java/com/captus/api/domain/user/dto/CsrfTokenResponse.java`
- Create: `src/test/java/com/captus/api/domain/user/controller/OauthControllerTest.java`
- Create: `src/test/java/com/captus/api/domain/user/controller/UserControllerTest.java`

**Interfaces:**
- Consumes: `OauthAuthenticationService`, `OauthProperties`, `AuthenticatedUser`
- Produces: 설계의 다섯 HTTP endpoint와 redirect/error contract

- [ ] **Step 1: 로그인 시작·callback 실패 테스트 작성**

```java
mockMvc.perform(get("/api/auth/oauth/chzzk"))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl("https://chzzk.naver.com/account-interlock?state=state-1"));

mockMvc.perform(get("/api/auth/oauth/chzzk/callback")
                .param("code", "code-1")
                .param("state", "state-1")
                .session(session))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl("http://localhost:3000/oauth/success"));

mockMvc.perform(get("/api/auth/oauth/chzzk/callback")
                .param("error", "access_denied")
                .param("state", "state-1")
                .session(session))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl(
                "http://localhost:3000/oauth/failure?code=oauth_denied"));
```

오류별 테스트는 아래 요청과 결과로 고정한다.

```java
willThrow(new InvalidOauthStateException())
        .given(authenticationService)
        .authenticate(
                eq(OauthProvider.CHZZK),
                eq("code-1"),
                eq("wrong-state"),
                any(HttpServletRequest.class),
                any(HttpServletResponse.class));
mockMvc.perform(get("/api/auth/oauth/chzzk/callback")
                .param("code", "code-1")
                .param("state", "wrong-state"))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl(
                "http://localhost:3000/oauth/failure?code=invalid_oauth_state"));

willThrow(new OauthProviderException("provider failed"))
        .given(authenticationService)
        .authenticate(
                eq(OauthProvider.KAKAO),
                eq("code-2"),
                eq("state-2"),
                any(HttpServletRequest.class),
                any(HttpServletResponse.class));
mockMvc.perform(get("/api/auth/oauth/kakao/callback")
                .param("code", "code-2")
                .param("state", "state-2"))
        .andExpect(status().is3xxRedirection())
        .andExpect(redirectedUrl(
                "http://localhost:3000/oauth/failure?code=oauth_provider_error"));

mockMvc.perform(get("/api/auth/oauth/soop"))
        .andExpect(status().isBadRequest());
```

- [ ] **Step 2: 내 정보·CSRF·로그아웃 실패 테스트 작성**

```java
mockMvc.perform(get("/api/users/me")
                .with(user(new AuthenticatedUser(
                        1L,
                        "chzzk_channel-1@oauth.captus.local",
                        "사용자",
                        UserRole.USER))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(1))
        .andExpect(jsonPath("$.nickname").value("사용자"))
        .andExpect(jsonPath("$.role").value("USER"))
        .andExpect(jsonPath("$.passwordHash").doesNotExist());

mockMvc.perform(get("/api/auth/csrf"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.headerName").value("X-CSRF-TOKEN"))
        .andExpect(jsonPath("$.token").isNotEmpty());

mockMvc.perform(post("/api/auth/logout").with(user("user")))
        .andExpect(status().isForbidden());

mockMvc.perform(post("/api/auth/logout").with(user("user")).with(csrf()))
        .andExpect(status().isNoContent());
```

- [ ] **Step 3: 실패 확인**

Run: `./gradlew test --tests 'com.captus.api.domain.user.controller.*'`

Expected: controller와 DTO 미정의로 컴파일 실패

- [ ] **Step 4: DTO와 조회 API 구현**

```java
public record CurrentUserResponse(Long id, String email, String nickname, UserRole role) {
    public static CurrentUserResponse from(AuthenticatedUser user) {
        return new CurrentUserResponse(user.id(), user.email(), user.nickname(), user.role());
    }
}
```

```java
public record CsrfTokenResponse(String headerName, String parameterName, String token) {
    public static CsrfTokenResponse from(CsrfToken csrfToken) {
        return new CsrfTokenResponse(
                csrfToken.getHeaderName(),
                csrfToken.getParameterName(),
                csrfToken.getToken());
    }
}
```

```java
@GetMapping("/me")
public CurrentUserResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
    return CurrentUserResponse.from(user);
}
```

- [ ] **Step 5: OAuth controller와 실패 redirect 구현**

성공·실패 redirect는 `ResponseEntity.status(HttpStatus.FOUND).location(uri).build()`로 반환한다. callback은 state를 먼저 소비하고 공급자 `error`가 있으면 `oauth_denied`, `InvalidOauthStateException`은 `invalid_oauth_state`, `OauthProviderException`은 `oauth_provider_error`, 나머지는 `oauth_login_failed`만 전달한다.

```java
@GetMapping("/oauth/{provider}")
public ResponseEntity<Void> start(
        @PathVariable String provider, HttpServletRequest request) {
    URI location = authenticationService.authorizationUri(
            OauthProvider.fromPath(provider), request.getSession(true));
    return ResponseEntity.status(HttpStatus.FOUND).location(location).build();
}

@GetMapping("/csrf")
public CsrfTokenResponse csrf(CsrfToken csrfToken) {
    return CsrfTokenResponse.from(csrfToken);
}

@PostMapping("/logout")
public ResponseEntity<Void> logout(
        Authentication authentication,
        HttpServletRequest request,
        HttpServletResponse response) {
    logoutHandler.logout(request, response, authentication);
    return ResponseEntity.noContent().build();
}
```

`SecurityContextLogoutHandler`는 bean으로 주입하고 session invalidation과 SecurityContext 삭제를 활성화한다.

callback과 redirect helper는 다음 분기 순서를 그대로 사용한다.

```java
@GetMapping("/oauth/{provider}/callback")
public ResponseEntity<Void> callback(
        @PathVariable String provider,
        @RequestParam(required = false) String code,
        @RequestParam(required = false) String state,
        @RequestParam(required = false) String error,
        HttpServletRequest request,
        HttpServletResponse response) {
    OauthProvider oauthProvider = resolveProvider(provider);
    try {
        if (error != null) {
            authenticationService.validateState(oauthProvider, state, request);
            return failure("oauth_denied");
        }
        authenticationService.authenticate(
                oauthProvider, code, state, request, response);
        return redirect(properties.successRedirectUri());
    } catch (InvalidOauthStateException exception) {
        return failure("invalid_oauth_state");
    } catch (OauthProviderException exception) {
        return failure("oauth_provider_error");
    } catch (RuntimeException exception) {
        return failure("oauth_login_failed");
    }
}

private OauthProvider resolveProvider(String provider) {
    try {
        return OauthProvider.fromPath(provider);
    } catch (IllegalArgumentException exception) {
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "지원하지 않는 OAuth provider입니다.");
    }
}

private ResponseEntity<Void> failure(String code) {
    URI location = UriComponentsBuilder
            .fromUri(properties.failureRedirectUri())
            .queryParam("code", code)
            .build()
            .toUri();
    return redirect(location);
}

private ResponseEntity<Void> redirect(URI location) {
    return ResponseEntity.status(HttpStatus.FOUND).location(location).build();
}
```

- [ ] **Step 6: controller 테스트 통과 확인**

Run: `./gradlew test --tests 'com.captus.api.domain.user.controller.*'`

Expected: 로그인 시작, 성공·실패 callback, CSRF, 내 정보, 로그아웃 테스트 통과

- [ ] **Step 7: 커밋**

```bash
git add src/main/java/com/captus/api/domain/user/controller src/main/java/com/captus/api/domain/user/dto src/test/java/com/captus/api/domain/user/controller
git commit -m "✨ feat: OAuth 로그인과 사용자 세션 API 추가"
```

---

### Task 8: 전체 통합 검증과 문서 일치 확인

**Files:**
- Modify only if verification exposes a defect in files introduced by Tasks 1-7

**Interfaces:**
- Consumes: all previous task outputs
- Produces: clean build and verified Git diff

- [ ] **Step 1: Google Java Format 또는 프로젝트 formatter 확인**

Run: `./gradlew tasks --all | rg 'spotless|googleJavaFormat|format'`

Expected: formatter task가 있으면 해당 task 이름 확인. 없으면 Google Java Style에 맞춰 IDE 재포맷 없이 변경 파일만 수동 확인

- [ ] **Step 2: 전체 테스트 실행**

Run: `./gradlew test`

Expected: `BUILD SUCCESSFUL`, 실패 테스트 0개

- [ ] **Step 3: 요구사항별 표적 테스트 재실행**

Run: `./gradlew test --tests '*UserJpaTest' --tests '*OauthProviderClientTest' --tests '*OauthLoginServiceTest' --tests '*OauthStateServiceTest' --tests '*SecurityConfigTest' --tests '*OauthControllerTest' --tests '*UserControllerTest'`

Expected: provider 제약, 두 외부 응답 매핑, 신규·기존·충돌 로그인, state 재사용 방지, CORS·CSRF·세션, HTTP 계약이 모두 통과

- [ ] **Step 4: 비밀 정보와 범위 이탈 검사**

Run: `rg -n "client-secret: [^$]|setAccessToken|setRefreshToken|log\..*(access|refresh)|GOOGLE|NAVER|SOOP" src/main/java src/test src/main/resources/application.yaml src/main/resources/application-prod.yaml src/main/resources/db/migration/V3__replace_oauth_providers.sql`

Expected: 출력 없음. 기존 이력을 보존하는 V1 migration은 검사 대상에서 의도적으로 제외

- [ ] **Step 5: diff 품질과 상태 확인**

Run: `git diff --check && git status --short && git diff --stat main...HEAD`

Expected: whitespace 오류 없음, 계획 밖 파일 없음, 변경 파일이 설계와 일치

- [ ] **Step 6: 검증 수정이 있었다면 단일 커밋**

검증에서 발견한 결함을 수정한 경우에만 관련 테스트와 파일을 stage하고 다음 메시지로 커밋한다.

```bash
git commit -m "🐛 fix: OAuth 로그인 통합 검증 오류 수정"
```

검증 수정이 없으면 새 커밋을 만들지 않는다.

---

## 공식 명세 확인 지점

- CHZZK authorization code와 token: <https://chzzk.gitbook.io/chzzk/chzzk-api/authorization>
- CHZZK `channelId` 사용자 식별자: <https://chzzk.gitbook.io/chzzk/chzzk-api/user>
- 카카오 authorization code, form token, `id`, profile: <https://developers.kakao.com/docs/ko/kakaologin/rest-api>
- Spring Security 명시적 context 저장: <https://docs.spring.io/spring-security/reference/servlet/authentication/persistence.html>
- Spring Security session fixation: <https://docs.spring.io/spring-security/reference/servlet/authentication/session-management.html>
- Spring Security CSRF endpoint 패턴: <https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html>
- Spring Security credential CORS: <https://docs.spring.io/spring-security/reference/servlet/integrations/cors.html>
