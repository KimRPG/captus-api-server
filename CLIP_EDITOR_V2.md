# 클립 편집 문서 v2

## 저장소와 라우팅

| 요청 | 편집 문서 저장소 |
|---|---|
| `/api/collection-jobs/{jobId}/clips/{clipId}/edit-project` | 기존 v1 |
| `/api/v1/collection-jobs/{jobId}/clips/{clipId}/edit-project` | 기존 v1 |
| `/api/v2/collection-jobs/{jobId}/clips/{clipId}/edit-project` | v2 전용 |

각 경로에 `GET`, `PUT`, `DELETE`가 있다. v1 문서는 기존 검증기와
`collection_job_clip_edits`를 사용한다. v2 초기 문서는
`collection_job_clip_projects_v2`, 사용자별 편집본은 `collection_job_clip_edits_v2`에 저장한다.
v2 초기 문서는 클립당 하나, 편집본은 클립·사용자당 하나다.

Job과 클립 식별자, 요청자 권한, 분석 결과 영상은 공유한다. 수집 요청·작업 조회·목록도
`/api/v1/collections`, `/api/v2/collections`, `/api/v1/collection-jobs`,
`/api/v2/collection-jobs` 별칭을 지원한다. 응답의 `statusUrl`과 `clipsUrl`은 요청 버전을 유지한다.
버전이 다른 경로로 같은 영상을 요청해도 기존 작업 재사용 규칙을 적용한다.
인증·채팅·렌더 API 전체에 버전 별칭을 추가하는 변경은 아니다.

## Python 결과 적재

```text
Python → edit_s3_uri를 포함한 기존 RabbitMQ 이벤트 → 기존 클립 결과 저장
  → 클립을 처음 열 때 S3 JSON의 실제 version 확인
  → v1: 버전·준비 상태 기록
  → v2: v2 검증 후 초기 문서 테이블 저장 + 준비 완료
```

RabbitMQ 이벤트의 `schema_version`과 편집 문서의 `version`은 별개다.
Python은 `{version: 2, document: {version: 2, ...}, mediaSources: {...}}` 전체를
기존 `edit_s3_uri`의 객체로 제공한다. 과거 S3 파일을 재사용했다면 실제 JSON이 v1일 수 있으므로
브랜치명이나 이벤트 버전만으로 문서 버전을 추정하지 않는다. v1→v2 자동 변환은 하지 않는다.

v2 문서 조회·저장·초기화는 요청 안에서 초기 문서를 준비하므로 첫 조회도 기다리지 않고 200을 반환한다.
S3 읽기는 권한을 확인한 뒤, RabbitMQ 완료 처리와 DB 트랜잭션·클립 잠금 밖에서 실행한다. v2 클립 목록은 S3를 읽지 않으므로
한 번도 열지 않은 클립은 `PENDING`으로 남고 `editProjectUrl`도 없다. 이 상태의 클립은 v2 GET으로 연다.
기존 v1 목록은 아직 준비되지 않은 문서를 요청 시 확인한다.

적재 실패는 편집 문서의 `FAILED`로 기록하고, 다음 요청 때 바로 다시 시도한다. 백그라운드 재시도는 없다.
이미 성공한 영상 분석 작업을 실패로 바꾸지 않는다. 저장 직전 원본 URI를 재확인하므로
조회 도중 원본이 바뀌거나 다른 요청이 준비를 완료한 경우 오래된 결과를 덮어쓰지 않는다.
클립이 `READY`인데 현재 원본의 초기 문서가 없으면 요청 시 다시 적재한다.
초기화는 원본을 확인한 뒤에만 편집본을 지우므로 적재에 실패해도 편집본은 남는다.

## v2 조회와 저장

`GET /api/v2/collection-jobs/{jobId}/clips/{clipId}/edit-project`는 현재 사용자의 편집본이 있으면
그 문서, 없으면 v2 초기 문서를 반환한다.

```json
{
  "updatedAt": null,
  "revision": 0,
  "project": {
    "version": 2,
    "document": {"version": 2, "...": "실제 v2 문서"},
    "mediaSources": {"clip": "spike_60.mp4"}
  },
  "mediaUrls": {"clip": "https://storage.example/signed-video-url"},
  "urlExpiresAt": "2026-11-03T12:00:00Z"
}
```

예시의 `document`는 축약했다. 저장할 때는 편집기의 전체 v2 문서를 보낸다.
`project.mediaSources`에는 안정적인 상대 경로를 유지하고 재생에는 `mediaUrls`를 사용한다.
플랫폼 아이콘은 `/platform/chzzk.svg`, `/platform/soop.svg`, `/platform/youtube.svg` 중 하나로
반환하므로 프런트에서 해당 정적 파일을 제공해야 한다. 영상 URL 만료 시 같은 GET을 다시 호출해
URL만 갱신하며, 로컬의 미저장 편집 내용을 새 GET 문서로 덮어쓰지 않는다.

PUT 요청은 다음 형태다. 조회한 `revision`을 `expectedRevision`으로 보낸다.

```json
{"expectedRevision": 0, "project": {"version": 2, "document": {}, "mediaSources": {}}}
```

이 예시의 빈 `document` 역시 구조 설명용이며 실제 저장에는 유효한 전체 문서가 필요하다.
성공 시 변경된 문서와 증가한 `revision`을 반환한다. 저장은 순차로 보내고 성공 응답의 revision을
다음 요청에 사용한다. 오래된 저장 요청은 `409 edit_project_conflict`로 거부한다.
충돌 시 최신 GET을 확인한 후 사용자가 변경을 반영해야 하며 revision만 바꿔 무조건 재전송하지 않는다.

원본 영상의 asset ID·경로·종류·길이·크기는 바꿀 수 없다. 타임라인·자막·배치·스타일 편집은
v2 스키마로 검증한다. 원본에 없는 미디어는 24×24 플랫폼 아이콘만 추가할 수 있다.
`startMs = 0`, `sourceInMs = 0`, 화면 바깥 배치를 위한 음수 좌표, 양수 소수 FPS는 허용한다.
문서·영상·클립 길이 0 이하, 잘못된 참조, 원본 범위를 넘는 컷, 임의 URL·경로는 거부한다.

제목과 스트리머 이름은 텍스트 트랙의 `role`(`title`, `streamer-name`)로 표시한다.
`role`은 `kind: "text"` 트랙에만 둘 수 있고 같은 역할의 트랙은 문서당 하나다. 역할 트랙의 클립에는
`role`을 두지 않으며, 텍스트 클립 자체의 `role`은 `caption`만 사용한다. 플랫폼 `icons`는
`streamer-name` 트랙의 텍스트 클립에 둔다. 배포 전환 기간에는 트랙 `role` 없이 텍스트 클립에
`role: "title" | "streamer-name" | "caption"`을 두는 기존 형식도 받는다. 이때 `icons`는 클립 역할이
`streamer-name`일 때만 허용한다. 저장된 문서는 변환하지 않으며 기존 형식 허용은 이후 제거한다.

시청자 채팅 말풍선은 텍스트 클립의 `variant: "chat"`으로 표시하며 다른 값은 받지 않는다.
말풍선은 `role`이 없는 텍스트 트랙에만 두고 클립 자체의 `role`도 두지 않으며, 플랫폼 `icons`를
하나 이상 가져야 한다. 따라서 `icons`는 `streamer-name` 텍스트 클립(위의 기존 형식 포함)과 채팅 말풍선에만
둘 수 있다. 아이콘 중복 금지와 이미지 자산 참조 규칙은 같고, 아이콘 자산은 스트리머 이름과 같은
24×24 플랫폼 아이콘(`/platform/*.svg`)이다. 텍스트 스타일과 스타일 덮어쓰기(클립·트랙 `appearance`,
자막 큐 덮어쓰기, `document.template`, 사용자 스타일 템플릿)는 배경 박스 장식 선택 필드
`boxBorderColor`·`boxDepthColor`·`boxGlowColor`(`#RRGGBB`), `boxBorderWidthCqh`·`boxDepthCqh`·`boxGlowBlurCqh`(0 이상),
`boxGlowOpacity`(0~1)를 받는다. 이미지로 만드는 템플릿 초안은 이 필드를 생성하지 않는다.

`document.template`은 선택 필드로, 문서에 마지막으로 적용한 스타일 템플릿과 새 텍스트·자막
트랙에 쓸 역할별 모양을 `{id?, version?, label?, presets?, text, layout?, background?, hiddenRoles?, streamerIcons?, streamerIconsKept?, streamerIconsOverride?}` 형식으로
담는다. `text`는 필수이고 키는 `title`, `streamer-name`, `caption`, `chat`만 허용하며 빈 객체도 받는다. 각 값은
트랙·클립의 `appearance`와 같은 `{preset, overrides}` 형식으로 같은 규칙으로 검증한다. `chat`은 역할이 아니라
새 채팅 말풍선(`variant: "chat"`)에 쓸 모양이며, 템플릿 ID 없이 `text.chat`만 둔 기록도 받는다.
템플릿을 적용한 문서는 `id`, `version`, `presets`를 모두 두고, 적용하지 않은 문서는 `text`와 선택 필드 `streamerIconsOverride`를 둔다.
`label`, `layout`, `background`, `hiddenRoles`, `streamerIconsKept`도 `id`가 있을 때만 둘 수 있다. `id`와 `version`은 텍스트 프리셋의
`id`·`version`과 같은 규칙(빈 문자열이 아닌 ID, 1 이상의 정수)으로 검증한다. `presets`는 템플릿의
원래 프리셋으로, `title`, `streamer-name`, `caption` 키를 모두 가져야 하고 그 밖에는 채팅 말풍선 모양인
선택 키 `chat`만 둘 수 있다. 각 값은 `appearance.preset`과 같은 `{id, version, style, place}` 규칙으로 검증하며
`null`은 받지 않는다. `presets.chat`과 `text.chat`은 서로 독립적이라 한쪽만 있어도 된다.
`label`은 빈 문자열이 아닌 문자열이다.
`layout`은 `{background, main, face, mainWithoutFace?}`이고, `background`는 `canvas.background`와 같은
`#RRGGBB` 색이다. 각 영상 슬롯은 `{place, fit}`이며 `place`는 클립 `place`와 같은 사각형 규칙을,
`fit`은 `contain` 또는 `cover`를 따른다. `hiddenRoles`는 `title`, `streamer-name` 중에서 중복 없이
고른 배열이며 빈 배열도 받는다. `caption`과 `chat`은 넣을 수 없다. 트랙·클립 `role`에도 `chat`은 없다.
`background`는 영상 배치(`layout`) 없이 배경만 정한 템플릿의 `#RRGGBB` 색이며 `layout`과 함께 둘 수 없다.
`streamerIcons`는 적용 당시 아이콘 목록이므로 `id`가 있을 때만 둘 수 있고,
`streamerIconsOverride`는 역할 전체 편집으로 바뀐 현재 목록이라 `id` 없이도 둘 수 있다.
`streamerIconsKept`는 아이콘 목록이 없는 템플릿을 적용할 때 유지한 기존 목록(기준값)이라 `id`가 있을 때만 두며
`streamerIcons`와 함께 둘 수 없다. 세 필드는 순서가 있는 이미지 메타데이터 배열이며 `{id, kind: "image", label, width: 24, height: 24}`만
허용한다. ID는 `platform-chzzk`, `platform-soop`, `platform-youtube` 중 중복 없이 고르며 URL은 저장하지 않는다.
사용자 스타일 템플릿 API도 같은 `streamerIcons` 필드와, `layout`이 없을 때의 `background` 필드를 저장·반환한다.
템플릿의 `presets`도 위와 같아서 세 역할 프리셋은 필수이고 선택 `chat` 프리셋을 같은 규칙으로 저장·반환한다. `streamerIcons` 필드가 없으면 기존 아이콘을
유지하는 이전 템플릿이고, 빈 배열 `[]`은 아이콘을 모두 없애는 명시적 설정이다.
직렬화한 `project`는 4 MiB(4,194,304바이트)를 넘을 수 없다.

## 이미지로 스타일 템플릿 생성

`POST /api/style-templates/generate`에 `multipart/form-data`의 `image` 파일을 보낸다.
로그인 세션과 CSRF 토큰이 필요하며 PNG/JPEG, 최대 30 MiB, 2천만 픽셀을 허용한다.
업로드 및 이미지 검증 후 작업을 DB에 등록하고, 모델 생성을 기다리지 않고 `202 Accepted`를 반환한다.
`Location` 헤더는 `/api/style-templates/generations/{jobId}`다.

```json
{
  "jobId": "cf583506-e97e-4673-8ac0-e13de5289a87",
  "status": "QUEUED",
  "template": null,
  "errorCode": null,
  "createdAt": "2026-11-10T04:00:00Z",
  "updatedAt": "2026-11-10T04:00:00Z"
}
```

클라이언트는 `GET /api/style-templates/generations/{jobId}`를 약 2초 간격으로 조회한다.
응답 형태는 접수 응답과 같으며 `QUEUED → RUNNING → COMPLETED/FAILED`로 진행한다.
`COMPLETED`에서는 `template`에 기존 사용자 템플릿 API로 저장할 수 있는 JSON이 들어간다.
`FAILED`에서는 `errorCode`를 표시하고 조회를 중단한다. 초안은 자동 저장되지 않는다.
작업 소유자만 조회할 수 있으며 다른 사용자의 작업과 존재하지 않거나 만료된 작업은 모두 `404`다.

사용자당 진행 중인 작업은 하나로 제한하고 추가 요청은 `429 style_template_generation_in_progress`로 응답한다.
API 키가 없으면 접수 시 `503 style_template_generation_unavailable`을 반환한다.
대기 10분 또는 실행 5분을 초과한 작업은 `style_template_generation_timeout`으로 실패 처리한다.
모델 오류·거절은 각각 `style_template_generation_failed`, `style_template_generation_refused`로 기록한다.
실패한 모델 호출은 자동 재시도하지 않는다. 서버 재시작 시 DB의 대기 작업은 다시 처리하고,
실행 중이던 작업은 제한 시간 후 실패 처리한다.

이미지는 작업 종료 시 DB에서 제거하며 작업과 결과는 접수 후 24시간까지만 조회할 수 있다.
모델 호출에는 `OPENAI_API_KEY`와 `gpt-6-luna`를 사용한다.

생성 초안은 `captus-editor-v2`의 `StyleTemplate` 타입을 따르며, 원본 이미지 비율과 관계없이
`aspect: {width: 9, height: 16}`의 1080×1920 구성을 만든다. 최상위 키는 `id`, `label`,
`aspect`, `presets`, `layout`, `hiddenRoles`이고 문구·원본 크롭·폰트 추정 설명은 포함하지 않는다.
마지막 줄 강조는 `presets.*.style.accent*`로 표현하며 미지정 스타일의 `null`은 응답 전에 제거한다.
`presets`는 세 역할만 만들고 채팅 말풍선 모양(`presets.chat`)은 생성하지 않는다.
프롬프트의 폰트 카탈로그는 편집기의 `fixtures/public/fonts/manifest.json`에서 가져온
`style-templates/generation-fonts.json`이다. 생성된 폰트·굵기와 캔버스 내 사각형 범위를 검증한다.
기존 저장 API는 별도로 최상위 `version`을 관리하므로, 저장 API의 응답을 이 편집기의 엄격한
`parseStyleTemplate`에 전달할 때는 서버 버전 메타데이터를 분리해야 한다.

## v2 초기화

```http
DELETE /api/v2/collection-jobs/{jobId}/clips/{clipId}/edit-project?expectedRevision=1
```

성공 응답은 `204`다. 해당 사용자의 v2 편집 내용만 비우고 revision을 증가시킨다.
초기화 전에 현재 원본 URI에 대응하는 v2 초기 문서가 있는지 확인한다. 없으면 기존 조회의
상태 코드로 응답하며 사용자 편집 내용과 revision을 보존한다. 편집 행이 없으면 새로 만들지 않는다.
행에는 revision을 남겨 초기화 전의 늦은 저장 요청을 거부한다. 이후 GET은 초기 문서,
`updatedAt: null`, 증가한 revision을 반환한다. 다른 사용자, v1 편집본, v2 초기 문서는 유지한다.

원본 S3 URI가 나중에 바뀌어도 저장된 편집본은 저장 당시의 URI로 미디어를 제공한다.
이 상태에서 PUT은 `409 edit_project_source_changed`다. 최신 초기 문서로 전환하려면
편집 내용을 확인한 뒤 초기화하고 다시 조회한다.

## 프런트 상태 처리와 배포

클립 목록은 `editDocumentVersion`, `editProjectStatus`, `editProjectUrl`을 추가로 반환한다.
`editProjectUrl`은 요청 버전의 문서가 준비됐을 때만 설정된다.
v2 목록은 v1용 `editMetadataUrl`을 제공하지 않는다. 기존 v1 목록도 v2 원본 JSON URL을 노출하지 않는다.
v2 화면은 기존 `editMetadataUrl`을 조회 시작 조건으로 사용하지 않는다. 클립 ID로 v2 GET을 호출하고
응답 상태에 따라 문서를 열거나 준비 중 화면을 표시한다. 기존 저장 편집본은 초기 문서의 준비 상태와
별개로 조회할 수 있으므로 목록의 `editProjectUrl`이 없다는 이유만으로 GET을 막지 않는다.

| HTTP | 코드/의미 |
|---|---|
| 200 | 문서 조회·저장 성공 |
| 202 | `edit_project_pending`: 요청 중 준비를 끝내지 못한 예외 상황, 잠시 후 재조회 |
| 400 | `invalid_edit_project`: 문서 또는 저장 revision 오류 |
| 401 / 403 | 로그인 또는 CSRF 필요 |
| 404 | 권한 없는 작업·없는 클립·초기 문서 URI 누락 |
| 409 | `edit_project_version_unavailable`: 요청 버전의 초기 문서 없음 |
| 409 | `edit_project_conflict`: 오래된 저장·초기화 요청 |
| 409 | `edit_project_source_changed`: 편집 중 원본 교체 |
| 503 | `edit_project_unavailable`: 준비 실패, 다음 요청에서 재시도 |

쿠키 인증과 `GET /api/auth/csrf`가 제공하는 CSRF 헤더를 기존과 동일하게 사용한다.
문서 응답과 상태 응답은 `Cache-Control: no-store`다. v2 자막은 `document.transcripts`와
caption track을 사용하며 v1 전용 `edit-source`를 호출하지 않는다.

배포 시 Flyway V39로 새 테이블과 준비 상태 컬럼을 만든다. 기존 문서를 일괄 v2로 변환하지 않는다.
백엔드 배포 후 실제 Python v2 결과의 준비 상태·조회·저장·초기화를 확인하고 v2 프런트를 연결한다.
이 변경은 Spring 저장·조회 경로를 제공한다. v2 프런트의 로더·자동 저장 연결과 v2 렌더 출력 경로는
각 저장소에서 별도로 연결·검증해야 한다. v2 문서를 기존 v1 렌더 API로 보내면 안 된다.

## 기존 v1 문서의 별도 v2 적재

`captus-editor-v2`의 `pnpm migrate:v1` 도구로 초기 문서와 사용자 편집본을 별도 v2 테이블에
넣을 수 있다. 기본은 dry-run이고 `--apply`에서만 삽입한다. 기존 v2 행(초기화된 편집 행 포함)은
덮어쓰지 않는다. v1 테이블, S3 객체, 클립의 공용 버전·준비 상태는 변경하지 않는다.

공용 `edit_document_version`은 S3 원본의 버전이다. v2 GET/PUT/초기화 후 조회는
현재 `edit_s3_uri`와 같은 `source_s3_uri`의 v2 초기 문서가 있으면 공용 버전·준비 상태보다
그 문서를 우선한다. v2 목록도 이 경우에만 버전 2·READY·v2 URL을 반환한다.
v1 조회와 목록은 기존 규칙을 유지한다. 원본 URI가 바뀐 과거 v2 초기 문서는 사용하지 않는다.
