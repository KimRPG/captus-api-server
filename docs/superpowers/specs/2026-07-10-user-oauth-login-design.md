# CHZZK·카카오 OAuth 로그인 설계

## 목적

웹 클라이언트가 CHZZK 또는 카카오 계정으로 가입하고 로그인할 수 있게 한다. 비밀번호 로그인, OAuth 계정 병합, 회원 탈퇴, 프로필 수정은 이번 범위에서 제외한다.

## 전제와 범위

- 웹 프론트엔드와 API 서버는 같은 최상위 도메인의 서로 다른 하위 도메인에 배포한다.
- 초기 API 서버는 단일 인스턴스로 운영한다.
- OAuth 공급자는 `CHZZK`, `KAKAO`만 지원한다.
- 같은 사람이 두 공급자로 로그인하더라도 각각 별도 `User`를 생성한다.
- 기존 테이블, 컬럼, 엔티티 관계는 변경하지 않는다.
- `OauthProvider` enum과 DB 체크 제약의 허용값은 `CHZZK`, `KAKAO`로 교체한다.
- 공급자 access token과 refresh token은 로그인 중 프로필 조회에만 사용하고 저장하지 않는다.

## API

| 메서드 | 경로 | 설명 |
|---|---|---|
| `GET` | `/api/auth/oauth/{provider}` | OAuth 로그인을 시작하고 공급자 인증 화면으로 리다이렉트한다. |
| `GET` | `/api/auth/oauth/{provider}/callback` | code와 state를 검증한 후 가입 또는 로그인한다. |
| `GET` | `/api/auth/csrf` | 상태 변경 요청에 사용할 CSRF 토큰을 반환한다. |
| `GET` | `/api/users/me` | 현재 로그인한 사용자 정보를 반환한다. |
| `POST` | `/api/auth/logout` | 현재 HTTP 세션을 종료한다. |

로그인 성공과 실패 후에는 설정으로 주입한 프론트엔드 주소로 리다이렉트한다. URL에 서비스 인증 정보나 공급자 token을 포함하지 않는다.

경로의 `{provider}`는 소문자 `chzzk` 또는 `kakao`만 허용한다. DB와 Java enum에는 대문자 `CHZZK`, `KAKAO`를 저장한다.

## 컴포넌트

### 컨트롤러

- `OauthController`는 로그인 시작, callback, CSRF 토큰 조회, 로그아웃 요청을 처리한다.
- `UserController`는 인증 주체를 사용해 현재 사용자 정보를 조회한다.

### OAuth 공급자 클라이언트

`OauthProviderClient`는 다음 동작에 대한 공통 계약을 제공한다.

- 공급자 인증 URL 생성
- authorization code를 access token으로 교환
- access token으로 공급자 프로필 조회

`ChzzkOauthProviderClient`와 `KakaoOauthProviderClient`가 각 공급자의 요청·응답 형식 차이를 처리한다. 공통 서비스에는 공급자별 JSON 필드명이나 endpoint를 노출하지 않는다.

공급자 프로필은 내부 값 객체로 정규화한다.

- `provider`
- `providerId`
- `nickname`

### 로그인 서비스

`OauthLoginService`는 정규화된 프로필을 받아 `(provider, providerId)`로 `OauthAccount`를 조회한다.

- 기존 계정이면 연결된 `User`를 반환하고 최신 공급자 닉네임을 반영한다.
- 신규 계정이면 하나의 트랜잭션에서 `User`와 `OauthAccount`를 생성한다.
- 동시 최초 로그인으로 고유 제약 충돌이 발생하면 해당 생성 트랜잭션 전체를 롤백한다. 트랜잭션 밖의 조정 계층이 기존 계정을 다시 조회해 로그인 결과를 반환하므로 중복 사용자나 고아 사용자를 남기지 않는다.

이를 위해 `OauthAccountRepository`에 provider와 provider ID로 조회하는 메서드를 추가한다.

### Spring Security

Spring Security는 다음 책임만 맡는다.

- HTTP 세션 기반 서비스 인증
- 인증·비인증 접근 제어
- CORS와 CSRF 보호
- 로그인 성공 시 세션 ID 교체
- 로그아웃 시 세션과 SecurityContext 제거

공급자별 OAuth HTTP 통신은 Spring Security의 기본 `oauth2Login`에 맡기지 않는다. CHZZK과 카카오의 token 요청·응답 차이를 공급자 클라이언트에 명시적으로 격리한다.

## 데이터 매핑

| 필드 | CHZZK | KAKAO |
|---|---|---|
| `OauthAccount.provider` | `CHZZK` | `KAKAO` |
| `OauthAccount.providerId` | `channelId` | 회원번호 `id` |
| `User.email` | `chzzk_{channelId}@oauth.captus.local` | `kakao_{id}@oauth.captus.local` |
| `User.nickname` | `channelName` | 카카오 프로필 닉네임 |
| `User.passwordHash` | `null` | `null` |
| `User.role` | `USER` | `USER` |

CHZZK은 로그인 사용자 조회 API의 `channelId`를 사용자 고유 식별자로 명시한다. 카카오는 사용자 정보 조회 API의 필수 `id` 회원번호를 공급자 식별자로 사용한다. 실제 이메일은 요청하지 않고 내부 식별 이메일만 저장한다.

기존 Flyway 마이그레이션은 수정하지 않는다. 새 마이그레이션에서 `oauth_accounts.provider` 체크 제약을 `CHZZK`, `KAKAO`만 허용하도록 교체한다. 적용 전 `GOOGLE` 또는 `NAVER` 데이터가 없다는 현재 프로젝트 전제를 따른다.

## 로그인 흐름

1. 프론트엔드가 로그인 시작 API로 브라우저를 이동시킨다.
2. 백엔드는 암호학적으로 안전한 일회용 `state`를 생성해 HTTP 세션에 공급자와 함께 저장한다.
3. 백엔드는 사용자를 공급자 인증 화면으로 리다이렉트한다.
4. 공급자는 등록된 백엔드 callback으로 code와 state를 전달한다.
5. 백엔드는 세션에 저장된 공급자와 state가 callback 값과 일치하는지 검증하고 즉시 제거한다.
6. 공급자 클라이언트가 code를 token으로 교환하고 사용자 프로필을 조회한다.
7. 로그인 서비스가 기존 계정을 조회하거나 신규 사용자와 OAuth 계정을 생성한다.
8. Spring Security 인증 주체를 세션에 저장하고 세션 ID를 교체한다.
9. 백엔드는 설정된 프론트엔드 성공 주소로 리다이렉트한다.

동일 브라우저 세션에서는 한 번에 하나의 진행 중인 OAuth 요청만 지원한다. 새 로그인 시작 요청은 이전 state를 교체한다.

## 세션, CORS, CSRF

- 세션 쿠키는 API 호스트 전용 host-only cookie로 발급한다.
- 운영 환경에서는 `HttpOnly`, `Secure`, `SameSite=Lax`, `Path=/`를 적용한다.
- 개발 환경의 HTTP localhost에서는 `Secure`를 비활성화한다.
- 세션은 마지막 요청 후 1시간이 지나면 만료한다.
- 세션 쿠키에 영속 `Max-Age`를 지정하지 않아 브라우저 세션이 끝나면 삭제되게 한다.
- CORS는 설정된 프론트엔드 origin만 허용하고 credentials를 허용한다. wildcard origin은 사용하지 않는다.
- 프론트엔드는 API 요청에 credentials를 포함한다.
- CSRF 보호를 활성화한다. 프론트는 `/api/auth/csrf` 응답의 token을 상태 변경 요청의 `X-CSRF-TOKEN` 헤더에 보낸다.
- OAuth callback 자체는 세션에 저장된 일회용 state로 보호한다.

## 설정과 비밀 정보

다음 값은 환경별 설정으로 주입한다.

- 프론트엔드 origin
- 로그인 성공·실패 리다이렉트 URI
- 각 공급자의 client ID, client secret, callback URI
- 운영 세션 쿠키의 Secure 여부

client secret과 공급자 token은 응답, 예외 메시지, 애플리케이션 로그에 기록하지 않는다.

## 오류 처리

OAuth 브라우저 흐름의 오류는 프론트엔드 실패 주소로 아래 코드만 전달한다.

| 코드 | 조건 |
|---|---|
| `oauth_denied` | 사용자가 공급자 동의를 거부했거나 공급자가 명시적 인증 오류를 반환함 |
| `invalid_oauth_state` | state가 누락됐거나 세션 값과 일치하지 않거나 만료됨 |
| `oauth_provider_error` | token 교환, 프로필 조회, 공급자 응답 검증에 실패함 |
| `oauth_login_failed` | 사용자 생성 또는 세션 인증 중 처리할 수 없는 오류가 발생함 |

API 접근 오류는 JSON으로 반환한다.

- 인증되지 않은 요청: `401 Unauthorized`
- CSRF 검증 실패 또는 권한 부족: `403 Forbidden`
- 지원하지 않는 provider: `400 Bad Request`

외부 공급자의 상세 응답과 token은 클라이언트에 전달하지 않는다.

## 테스트 전략과 완료 조건

### 공급자 클라이언트 테스트

- CHZZK과 카카오 인증 URL에 각 공급자가 요구하는 callback, state, scope 관련 값이 정확히 포함된다. 공급자 명세에 없는 파라미터는 임의로 추가하지 않는다.
- token 성공·실패 응답을 각 내부 모델 또는 예외로 변환한다.
- 사용자 응답에서 안정적인 provider ID와 닉네임을 추출한다.
- 누락되거나 잘못된 필수 응답은 로그인 실패로 처리한다.

### 로그인 서비스 테스트

- 기존 `(provider, providerId)`는 새 사용자를 만들지 않는다.
- 신규 프로필은 내부 이메일, `USER` 역할, null password hash로 저장된다.
- 기존 사용자 닉네임은 로그인할 때 갱신된다.
- 동일 provider ID의 동시 가입에도 중복 OAuth 계정이나 고아 사용자가 남지 않는다.
- 동일 인물의 CHZZK과 카카오 계정은 서로 다른 사용자로 저장된다.

### 보안·컨트롤러 테스트

- 로그인 시작 시 state가 세션에 저장되고 공급자로 리다이렉트된다.
- callback의 state 누락, 불일치, 재사용을 거부한다.
- 성공한 로그인은 세션 ID를 교체하고 인증 주체를 저장한다.
- 비인증 `/api/users/me` 요청은 401을 반환한다.
- 인증된 `/api/users/me` 요청은 비밀번호나 내부 보안 정보를 노출하지 않는다.
- CSRF token 없는 로그아웃은 거부되고 정상 로그아웃은 세션을 무효화한다.
- 허용한 프론트엔드 origin의 credential 요청만 CORS를 통과한다.

전체 테스트는 실제 CHZZK 또는 카카오 서버에 연결하지 않고 대체 HTTP 응답으로 실행한다. 기존 JPA 테스트와 전체 Gradle 테스트도 통과해야 한다.

## 범위 밖 후속 과제

- OAuth 계정 병합·연결
- 회원 탈퇴와 공급자 연결 해제
- 프로필 직접 수정
- 멀티 인스턴스를 위한 공유 세션 저장소
- CHZZK 또는 카카오 API를 장기 호출하기 위한 token 암호화 저장·갱신
- 모바일 앱 또는 완전히 다른 최상위 도메인의 클라이언트 지원

## 참고 문서

- [CHZZK Authorization](https://chzzk.gitbook.io/chzzk/chzzk-api/authorization)
- [CHZZK User API](https://chzzk.gitbook.io/chzzk/chzzk-api/user)
- [카카오 로그인 REST API](https://developers.kakao.com/docs/ko/kakaologin/rest-api)
- [MDN HTTP cookies](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Cookies)
- [MDN CORS](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/CORS)
