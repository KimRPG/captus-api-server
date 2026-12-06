# CLIP 워커 claim·heartbeat·복구 계약

Spring은 작업 소유권, 실행 시도 검증, 클립 실행 완료 확인, lease 기반 재발행을 담당한다.
Python은 기존처럼 RabbitMQ 요청 큐를 소비한다. HTTP API는 내부 토큰으로 인증한다.
**Python 연동은 아직 구현되지 않았다.** 자동 복구는 기본 비활성이고,
구형 워커를 drain한 뒤 새 계약으로 전환해야 한다. 구형 워커와 혼용하지 않는다.

## 설정

| 설정 | 기본값 | 의미 |
|---|---|---|
| `CLIP_WORKER_INTERNAL_TOKEN` | 빈 문자열 | 미설정 시 내부 API를 503으로 차단 |
| `CLIP_WORKER_LEASE_DURATION` | `90s` | claim/heartbeat 이후 권한 유효 시간 |
| `CLIP_WORKER_RECOVERY_ENABLED` | `false` | 만료 실행 및 발행됐지만 미인수된 CLIP 요청 자동 복구 |
| `CLIP_WORKER_MAX_EXECUTION_ATTEMPTS` | `3` | 최초 실행을 포함한 최대 실행 횟수 |
| `COLLECTION_JOB_RECONCILE_INTERVAL` | `30s` | 복구 후보 조회 간격 |
| `COLLECTION_JOB_PUBLISH_RETRY_AFTER` | `1m` | 발행 실패·응답 유실·발행 프로세스 장애 후 재예약 간격 |
| `COLLECTION_JOB_STALE_AFTER` | `15m` | 발행 성공 후 미인수 요청 재발행 간격 |
| `COLLECTION_JOB_MAX_DISPATCH_ATTEMPTS` | `10` | 새 CLIP 복구 모드의 연속 미확정 발행 시도 한도 |

토큰은 32~256자의 영문·숫자·`_`·`-`로 설정하고 `X-Captus-Worker-Token` 헤더로 전달한다.
누락·불일치는 401이다. workerId는 인증 자격 증명이 아니며 신뢰된 워커가 프로세스
기동마다 고유하게 생성한다. 모든 API 인스턴스에 같은 설정을 적용하고 시계를 동기화한다.
lease 판단은 워커의 occurred_at이 아닌 API 서버의 Clock을 사용한다.

## Claim

`POST /internal/clip-jobs/{jobId}/claim`

```json
{"workerId":"task-arn/process-uuid","claimRequestId":"a08d4d57-07d0-438f-bdec-4dbf6aaea477"}
```

200 응답:

```json
{"attemptId":"ba2bc317-0f89-42f5-b34d-fbe918847c91","leaseExpiresAt":"2026-09-18T00:01:30Z"}
```

- 작업 행 잠금 안에서 소유권 검사와 실행 생성을 수행한다. 승인 시 사용자 상태도 ACCEPTED로 전환한다.
- 응답 유실 시 같은 workerId와 claimRequestId로 재요청한다. 현재 유효한 실행이면
  같은 attemptId와 현재 만료 시각을 반환하며 lease를 연장하거나 실행 횟수를 늘리지 않는다.
- 만료된 실행을 재인수할 때에는 새로운 claimRequestId가 필요하다.
  실행 시도가 바뀌면 진행 상태와 해당 작업의 채팅 분석 연결·완료 표시는 초기화한다.
- 이미 담당자가 있거나, 요청의 실행이 만료·교체됐거나, 실행/작업이 종료됐거나,
  실행 횟수 한도를 소진했으면 409 (`lease_conflict`)다.
- 최초 claim은 QUEUED만 허용한다. 소유권 기록 없이 진행 중인 구형 워커의 작업은 인수하지 않는다.
- CLIP/VOD 외 작업·잘못된 입력은 400, 없는 작업은 404다.

## Heartbeat

`POST /internal/clip-jobs/{jobId}/heartbeat`

```json
{"workerId":"task-arn/process-uuid","attemptId":"ba2bc317-0f89-42f5-b34d-fbe918847c91"}
```

200 응답 형식은 claim과 같다. 현재 실행과 담당자가 일치하고 권한이 아직 유효할 때만
서버 시각을 기준으로 lease를 연장한다. 만료 시각과 현재 시각이 같아도 만료다.
예시 전송 간격은 20초다. 진행 이벤트는 heartbeat를 대신하지 않는다.
409 또는 갱신 실패가 지속되어 lease가 만료되면 실행을 중단한다.

## RabbitMQ 이벤트와 완료 확인

기존 schema_version=1 이벤트 최상위에 `attempt_id`를 추가한다.
`clip.job.accepted`, `clip.job.stage`, `clip.job.chat-ready`, `clip.job.completed`,
`clip.job.failed` 모두 claim에서 받은 값을 보낸다.

```json
{
  "event_id": "9b9e58ce-5193-46ad-8cbf-692a724a02ee",
  "event_type": "clip.job.completed",
  "schema_version": 1,
  "occurred_at": "2026-09-18T00:00:30Z",
  "job_id": "de53747a-af8d-4cb1-9bc7-5db7b7f3f772",
  "attempt_id": "ba2bc317-0f89-42f5-b34d-fbe918847c91",
  "platform": "chzzk",
  "collected_at": "2026-09-18T00:00:30Z",
  "clip_count": 0,
  "clips": []
}
```

lease를 사용한 작업은 attempt_id가 없거나 이전 실행이면 상태와 결과를 변경하지 않는다.
만료 후 도착한 이벤트도 거절한다. DLQ 실패 처리, 채팅 분석 준비·결과 저장·완료에도
같은 검증을 적용한다. 새 실행이 시작되기 전이라도 만료된 권한을 되살리지 않는다.
lease를 사용하지 않은 기존 작업은 기존 이벤트 형식을 계속 처리한다.

`GET /internal/clip-jobs/{jobId}/attempts/{attemptId}`

```json
{
  "attemptId": "ba2bc317-0f89-42f5-b34d-fbe918847c91",
  "status": "SUCCEEDED",
  "leaseExpiresAt": "2026-09-18T00:01:30Z",
  "finishedAt": "2026-09-18T00:00:30Z"
}
```

- RUNNING: 실행 권한 유효. 결과를 보냈더라도 heartbeat를 유지하며 완료 반영을 확인한다.
- SUCCEEDED: clip.job.completed 결과가 DB에 반영됨. 워커 점유를 해제할 수 있다.
- FAILED: 현재 실행 실패가 반영됨.
- EXPIRED: 권한 만료. 이전 결과를 반복 전송하거나 처리를 계속하지 않는다.

조회는 jobId와 attemptId의 소속도 확인한다. 클립 생성이 완료되면 채팅 분석이 남아도
실행은 SUCCEEDED다. 사용자 상태는 ANALYZING일 수 있으며, 이 경우 클립을 재발행하지 않는다.
완료된 실행의 heartbeat는 409이므로 결과 전송 후에는 조회 결과로 완료 여부를 구분한다.
현재 실행의 chat-ready와 채팅 분석 결과는 클립 완료 이후에도 처리할 수 있다.

## 복구·발행 규칙

1. 실행 중 lease가 유효하면 재발행하지 않는다.
2. lease 만료를 잠금 안에서 재확인하고 EXPIRED·QUEUED로 전환해 재발행을 예약한다.
3. 최대 실행 횟수를 소진한 작업은 `execution_attempts_exhausted`로 실패 처리한다.
   워커가 명시적으로 보낸 실패 이벤트는 FAILED로 끝내며 자동 재시도하지 않는다.
4. 발행 성공 후 인수되지 않은 CLIP/QUEUED는 기본 15분 간격으로 재발행한다.
   정상 대기와 요청 유실을 완전히 구분할 수 없어 중복 전달을 허용하고 claim으로 실행을 제한한다.
   성공한 재발행은 실행 횟수를 소모하지 않으며 새 복구 모드에서는 발행 실패 횟수도 초기화한다.
5. 예약 ID와 만료 시각으로 API 인스턴스 간 재발행 경합을 제어한다. 발행 성공 콜백은
   현재 예약 ID가 일치할 때만 반영한다. 프로세스가 예약 후 죽거나 broker confirm이 유실되면
   예약 간격이 지난 뒤 다시 시도한다. DB/RabbitMQ 간 중복 전달 가능성은 남는다.
6. 기존 CHAT 및 복구 모드 미활성 CLIP은 기존 재시도 횟수 제한을 유지한다.

## Python 전환 작업

1. 시작 시 고유한 workerId 생성, RabbitMQ 수신 후 claim 승인된 작업만 실행.
2. 요청 인수가 확정된 메시지만 ack. 미확정 요청은 ack하지 않아 브로커에 남긴다.
3. 처리 중 heartbeat, 모든 CLIP 이벤트에 attempt_id 포함.
4. lease 상실 시 실행 중단. 기존 S3 경로와 결과 재사용 방식을 유지한다.
   재사용 가능한 완성된 결과가 있으면 다시 생성하지 않고 해당 URI를 사용한다.
   재사용한 결과도 현재 실행의 attempt_id로 이벤트를 발행한다.
   새 파일은 조건부 쓰기(If-None-Match: *)로 이미 저장된 객체의 덮어쓰기를 막는다.
   다른 워커가 먼저 저장했다면 저장된 결과를 읽어 재사용 조건을 확인한다.
   exists 확인 후 일반 업로드하는 방식만으로는 동시 쓰기를 막을 수 없다.
   영상·편집 문서 및 LLM 요청·응답처럼 연결된 산출물은 동일 입력·설정에 대응하는지
   함께 확인한다. 조건부 쓰기는 객체 하나의 덮어쓰기만 막으며 여러 파일의 일관성이나
   실행 권한을 검증하지 않는다. jobId/attemptId별 S3 경로 분리는 필수로 요구하지 않는다.
5. 결과 이벤트 발행 후 완료 조회로 반영 확인. RUNNING 동안 heartbeat 유지.
6. 기존 워커를 drain하고 새 계약으로 전환한 뒤 자동 복구 설정 활성화.

Python/ECS 연동과 실제 프로세스 강제 종료 검증은 별도 작업이다. Task 보호·drain,
CloudWatch 지표·ECS/ASG 스케일링 정책은 이 변경에 포함되지 않는다.
