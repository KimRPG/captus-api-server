# 채팅 분석·대시보드 설계

## 1. 목적

Captus API 서버가 실시간 방송 채팅과 VOD 채팅을 Kafka로 받아 동일한 분석 파이프라인에서 집계하고, 대시보드 API가 PostgreSQL에 저장된 조회 모델을 반환하도록 한다. 원본 채팅은 장기 재분석을 위해 Parquet 파일로 객체 저장소에 보관한다.

이 설계의 MVP 분석 범위는 다음 정량 지표로 제한한다.

- 1분 구간별 메시지 수
- 1분 구간별 고유 채팅 사용자 수
- 1분 구간별 후원 건수와 후원 금액
- 방송 전체 요약 지표
- 실시간 방송의 1분 시청자 수 추이
- 분석 작업의 진행 상태

감정 분석, 키워드 추출, LLM 분석, 하이라이트 후보 생성과 프론트엔드 화면 구현은 이번 범위에 포함하지 않는다.

## 2. 확정된 전제

- 채팅 분석은 별도 기술 스택이 아니라 현재 Java/Spring Boot 서버에서 구현한다.
- Kafka Streams를 Java 라이브러리로 사용한다.
- Kafka 입력 토픽은 3개 파티션으로 시작한다.
- 실시간 채팅과 VOD 채팅은 서로 다른 토픽으로 격리한다.
- VOD 생산자는 전체 채팅을 실제 재생 속도와 무관하게 가능한 빠르게 Kafka에 발행한다.
- 집계 기준 시간은 Kafka 수신 시각이 아니라 방송 시작 후 경과 시간이다.
- MVP의 집계 window는 60초로 고정한다.
- Kafka 원본 이벤트 보관 기간은 7일이다.
- 원본 채팅 객체 보관 기간은 1년이다.
- 로컬 객체 저장소는 MinIO, 운영 객체 저장소는 AWS S3를 사용한다.
- 이미 성공한 동일 VOD·동일 분석 버전의 결과는 재분석하지 않고 재사용한다.
- 기존 클립 관련 엔티티와 테이블은 주석 처리하거나 제거하지 않는다.

## 3. 전체 구조

```text
chat.live ---------┐
chat.vod ----------+--> Kafka Streams --> chat.metrics.1m --> Metric Projector
viewer-count.live -┘                                              |
                                                                  v
                                                            PostgreSQL
                                                                  |
                                                                  v
                                                            Dashboard API

chat.live ---------┐
chat.vod ----------+--> Raw Archiver --> Parquet --> MinIO / AWS S3
                                                   |
                                                   v
                                             ChatRawFile metadata
```

분석과 원본 보관은 서로 다른 consumer group으로 입력 이벤트를 각각 모두 받는다.

- `captus-chat-analysis`: Kafka Streams 집계
- `captus-chat-raw-archiver`: 원본 Parquet 저장
- `captus-chat-metric-projector`: 집계 결과 PostgreSQL 반영

Dashboard API는 Kafka나 Kafka Streams state store를 직접 조회하지 않고 PostgreSQL 조회 모델만 조회한다.

## 4. Kafka 토픽

### 4.1 입력 토픽

| 토픽 | 역할 | Key | 보관 정책 |
|---|---|---|---|
| `chat.live` | 실시간 채팅 | `analysisRunId` | delete, 7일 |
| `chat.vod` | VOD 일괄 채팅 | `analysisRunId` | delete, 7일 |
| `viewer-count.live` | 실시간 1분 시청자 수 | `analysisRunId` | delete, 7일 |

입력 토픽은 각각 3개 파티션으로 시작한다. 동일한 `analysisRunId`의 이벤트는 같은 파티션에 들어가 순서를 유지한다. 서로 다른 작업은 같은 파티션에 섞일 수 있으며, Kafka Streams state는 `analysisRunId`로 분리한다. 최대 활성 stream task 수는 파티션 수인 3개다.

### 4.2 출력과 실패 토픽

| 토픽 | 역할 | 정책 |
|---|---|---|
| `chat.metrics.1m` | 1분 집계 변경 이벤트 | compact |
| `chat.analysis.dlt` | 역직렬화 또는 처리 불가능 이벤트 | 운영 확인 후 별도 삭제 |

Kafka Streams는 PostgreSQL에 직접 쓰지 않고 `chat.metrics.1m`에 집계 결과를 발행한다. 별도의 projector가 결과를 idempotent upsert해 Kafka 처리와 DB 트랜잭션을 분리한다.

## 5. 이벤트 계약

### 5.1 공통 채팅 이벤트

Python의 내부 `Chat` dataclass는 유지할 수 있지만 Kafka 계약에는 작업과 방송을 식별하는 envelope가 필요하다.

```json
{
  "eventId": "provider-message-id-or-generated-id",
  "eventType": "START | CHAT | END",
  "analysisRunId": "uuid",
  "streamId": 10,
  "source": "LIVE | VOD",
  "platform": "CHZZK | SOOP",
  "user": {
    "platformUserId": "stable-platform-user-id",
    "nickname": "nickname"
  },
  "message": "chat message",
  "messageTime": 1752200000000,
  "elapsedMillis": 125300,
  "messageType": "NORMAL | DONATION | SYSTEM",
  "donationAmount": null,
  "extras": {}
}
```

규칙은 다음과 같다.

- `eventId`는 재전송 중복을 판별할 수 있도록 작업 안에서 유일해야 한다.
- `platformUserId`는 닉네임이 아닌 안정적인 플랫폼 사용자 식별자여야 한다.
- Kafka 계약에서는 부동소수점 `elapsed_sec` 대신 정수 `elapsedMillis`를 사용한다.
- 분석에 반드시 필요한 값은 `extras`에 넣지 않고 정식 필드로 승격한다.
- `extras`에는 access token, refresh token, client secret을 절대 포함하지 않는다.
- `START`와 `END`는 VOD 작업의 시작, 마지막 window flush와 완료를 명시한다. 실시간도 방송 시작과 종료를 같은 이벤트로 표현한다.

### 5.2 시청자 수 이벤트

```json
{
  "eventId": "uuid",
  "analysisRunId": "uuid",
  "streamId": 10,
  "measuredAt": 1752200000000,
  "elapsedSeconds": 120,
  "viewerCount": 1350
}
```

VOD에는 시청자 수 이벤트를 발행하지 않는다. VOD의 시청자 수는 `0`이 아니라 데이터 없음으로 처리한다.

## 6. 집계 방식

### 6.1 Window 계산

MVP window는 60초다.

```text
bucketOffsetSeconds = floor(elapsedMillis / 1000 / 60) * 60
```

예를 들어 `bucketOffsetSeconds=120`, `windowSeconds=60`인 행은 방송 시작 후 120초 이상 180초 미만 구간을 의미한다. VOD 이벤트가 수 시간 분량을 수 초 안에 도착해도 집계 결과는 `elapsedMillis` 기준으로 동일하다.

### 6.2 고유 사용자 수

구간별 `uniqueUserCount`는 같은 `analysisRunId`와 bucket에서 채팅을 보낸 고유 `platformUserId` 개수다. 닉네임은 식별자로 사용하지 않는다.

방송 전체 고유 사용자 수는 구간별 값을 더하지 않고 분석 작업 전체의 별도 distinct state로 계산한다. 같은 사용자가 여러 구간에 등장할 수 있기 때문이다.

state store와 원본 파일에는 가능한 경우 `platform + platformUserId`를 서비스 전용 salt로 해시한 값을 사용한다. DB의 집계 테이블에는 식별자 목록이 아니라 최종 개수만 저장한다.

### 6.3 여러 작업 처리

파티션 하나에 여러 `analysisRunId`가 섞이는 것은 정상이다. state store는 작업별 집계 상태를 분리한다. 한 파티션은 한 stream thread가 순차 처리하므로 서로 다른 작업이 처리 용량을 공유할 수 있지만 데이터가 합쳐지지는 않는다.

처리량이 부족해질 때만 파티션 수와 서버 인스턴스를 함께 늘린다. 파티션을 요청 전용 공간처럼 사용하거나 요청마다 토픽을 만들지 않는다.

## 7. 원본 채팅 보관

### 7.1 저장 방식

원본 채팅을 PostgreSQL에 한 행씩 저장하지 않는다. Raw Archiver가 입력 토픽을 읽고 다음 조건 중 하나를 만족하면 Parquet chunk를 닫는다.

- 방송 시간 5분 분량 도달
- 메시지 100,000개 도달
- 압축 전 예상 크기 128MB 도달
- `END` 이벤트 수신

초기 압축 방식은 `ZSTD`로 통일한다. 실제 CPU와 파일 크기 측정 후 필요할 때 변경한다.

객체 key는 재시도 시 같은 파일을 식별할 수 있도록 결정적으로 만든다.

```text
chat/{platform}/{streamId}/{analysisRunId}/partition-{partition}/offset-{start}-{end}.parquet
```

Parquet에는 Kafka envelope의 분석 가능한 원본 필드와 Kafka topic, partition, offset을 함께 기록한다.

Kafka 위치 정보는 producer가 만드는 `ChatEvent`에 넣지 않는다. Raw Archiver가 소비 시점에 `ChatEvent`와 `ConsumerRecord`의 topic, partition, offset을 `ChatArchiveRecord`로 결합하고 Parquet writer는 이 저장 전용 record를 입력으로 받는다.

### 7.2 업로드 idempotency

Archiver는 S3 조건부 업로드와 `ChatRawFile` 메타데이터 저장이 끝난 뒤 Kafka offset을 commit한다. 객체 저장은 `If-None-Match: *` 의미의 `putIfAbsent`를 사용해 같은 key를 동시에 생성하거나 덮어쓰지 않는다. 객체 업로드 후 DB 저장 전에 죽으면 retry가 기존 객체 metadata를 조회해 DB 저장만 재시도한다.

Archiver는 poll batch 사이에 아직 commit된 원본을 메모리 buffer로 넘기지 않는다. 한 poll batch에서 threshold에 따라 chunk를 나눈 뒤 마지막 잔여 chunk까지 모두 업로드하고 metadata를 저장한 경우에만 그 batch를 acknowledge한다. 실패하면 batch offset을 commit하지 않아 전체 batch를 재처리한다.

Retry batch는 같은 topic, partition, analysis run의 기존 `ChatRawFile` 범위에 포함된 Kafka offset을 먼저 제거한다. 남은 offset이 연속되지 않으면 별도 chunk로 분리하여 poll 크기가 달라져도 겹치는 파일을 만들지 않는다. S3와 DB와 Kafka를 하나의 분산 트랜잭션으로 묶지 않고 at-least-once 재처리를 전제로 결과를 idempotent하게 만든다.

### 7.3 보관 정책

- Kafka `chat.live`, `chat.vod`, `viewer-count.live`: `retention.ms=604800000`, `cleanup.policy=delete`
- AWS S3 raw chat: 생성 후 365일에 만료
- 미완료 multipart upload: 7일 후 삭제
- 로컬 MinIO: 자동 만료를 강제하지 않고 개발자가 Docker volume을 삭제해 초기화

운영 S3 storage class 전환은 실제 재분석 빈도와 비용을 측정한 뒤 추가한다. MVP에서는 365일 만료만 고정한다.

## 8. 로컬 MinIO와 운영 S3

애플리케이션은 AWS SDK의 S3 client를 사용하고 환경별 설정만 바꾼다.

로컬 개발:

- endpoint: `http://localhost:9000`
- path-style access: 활성화
- 로컬 전용 access key와 secret key
- Docker volume에 객체 저장
- 관리 콘솔: `http://localhost:9001`

운영:

- AWS S3 기본 endpoint 사용
- `ap-northeast-2` region
- static key 대신 workload IAM role 사용
- bucket lifecycle로 365일 만료 적용

MinIO credential은 로컬 secret 설정으로 관리하고 Git에 commit하지 않는다.

## 9. 영속 모델

### 9.1 `ChatAnalysisJob`

새 엔티티로 분석 요청과 결과 버전을 관리한다.

| 필드 | 설명 |
|---|---|
| `id` | `analysisRunId` UUID |
| `stream` | 대상 `Stream` |
| `source` | `LIVE`, `VOD` |
| `analysisVersion` | 결과 재사용 기준 버전 |
| `status` | `QUEUED`, `RUNNING`, `SUCCESS`, `FAILED` |
| `processedMessageCount` | 처리 진행량 |
| `lastProcessedOffsetSeconds` | 마지막 처리 방송 위치 |
| `startedAt`, `finishedAt` | 실행 시각 |
| `errorMessage` | 민감정보를 제거한 실패 요약 |

### 9.2 `ChatMetricBucket`

기존 엔티티에 `analysisJob` 관계를 추가하고 `stream` 관계는 기존 조회 경로와 데이터 호환을 위해 유지한다. 저장 서비스는 `analysisJob.stream.id`와 `stream.id`가 같은지 검증한다. unique key는 다음으로 변경한다.

```text
analysis_job_id + window_seconds + bucket_offset_seconds
```

MVP 지표는 기존 필드인 메시지 수, 고유 사용자 수, 후원 건수와 후원 합계를 사용한다.

### 9.3 `ViewerCountMetric`

새 엔티티로 실시간 시청자 시계열을 저장한다.

```text
analysis_job_id
offset_seconds
viewer_count
measured_at
```

unique key는 `analysis_job_id + offset_seconds`다. VOD 작업에는 행이 없다.

### 9.4 `ChatAnalysisSummary`

대시보드 상단 값을 매 요청마다 재집계하지 않도록 작업별 요약을 저장한다.

```text
analysis_job_id
total_message_count
total_unique_user_count
peak_message_count
peak_offset_seconds
total_donation_count
total_donation_amount
average_message_count
```

### 9.5 `ChatRawFile`

기존 파일 메타데이터에 다음 식별 정보를 추가한다.

```text
analysis_job_id
kafka_topic
kafka_partition
start_kafka_offset
end_kafka_offset
```

unique key는 `kafka_topic + kafka_partition + start_kafka_offset + end_kafka_offset`다.

기존 Flyway migration은 수정하지 않고 새 migration만 추가한다.

## 10. 분석 요청과 결과 재사용

동일 VOD 요청은 `streamId + analysisVersion`을 기준으로 처리한다.

| 기존 상태 | API 동작 |
|---|---|
| 없음 | 새 작업 생성, `202 Accepted` |
| `QUEUED`, `RUNNING` | 기존 작업 ID와 상태 반환, `202 Accepted` |
| `SUCCESS` | 저장된 대시보드 결과 반환, `200 OK` |
| `FAILED` | 새 재시도 작업 생성, `202 Accepted` |

분석 알고리즘이나 결과 의미가 바뀌면 애플리케이션의 `analysisVersion`을 올린다. MVP에서는 입력 채팅 자체의 별도 버전은 관리하지 않는다. 같은 VOD의 원본 채팅이 변경되는 요구가 생기면 입력 fingerprint를 재사용 key에 추가한다.

## 11. Dashboard API

MVP endpoint는 다음과 같다.

| Method | Path | 역할 |
|---|---|---|
| `POST` | `/api/streams/{streamId}/chat-analysis` | 기존 결과 재사용 또는 분석 요청 |
| `GET` | `/api/chat-analysis/{analysisRunId}` | 작업 상태와 진행량 조회 |
| `GET` | `/api/streams/{streamId}/dashboard` | 현재 버전의 성공 결과 또는 실시간 진행 결과 요약 |
| `GET` | `/api/streams/{streamId}/chat-metrics` | 구간별 채팅 지표 조회 |
| `GET` | `/api/streams/{streamId}/viewer-counts` | 실시간 시청자 추이 조회 |

그래프 API는 `from`, `to` offset을 받아 필요한 범위만 반환한다. 대시보드 요약과 긴 시계열 응답을 분리해 첫 화면 응답 크기를 제한한다.

인증된 사용자는 자신의 `Channel`에 속한 `Stream`만 조회하거나 분석 요청할 수 있다. 관리자 권한 정책은 기존 `UserRole`을 따른다.

## 12. 장애 처리와 일관성

- 잘못된 schema, 필수 필드 누락, 처리 불가능 이벤트는 DLT로 보내고 작업 실패 원인에 민감정보를 남기지 않는다.
- 집계 출력은 동일 key의 최신 값을 compact topic에 발행한다.
- Projector는 `analysis_job_id + window_seconds + bucket_offset_seconds`로 upsert한다.
- 같은 집계 이벤트가 재전송되어도 카운트를 더하지 않고 집계 스냅샷 값으로 교체한다.
- Kafka Streams state store는 changelog로 복구한다.
- `END` 이벤트 전 장애가 발생하면 Kafka offset과 state store에서 이어서 처리한다.
- metric topic과 summary topic 사이의 도착 순서는 보장되지 않는다. Metric projector와 summary projector는 각각 자신의 저장 transaction에서 성공 조건을 재검사한다.
- `SUCCESS`는 completed summary가 저장되어 있고, 해당 작업의 최종 저장 bucket `message_count` 합계가 summary의 `totalMessageCount`와 같을 때만 전환한다. Summary가 먼저 도착하면 non-`SUCCESS`를 유지하고 늦은 metric transaction이 다시 검사한다.

## 13. 테스트 전략

### 단위 테스트

- 60초 bucket 경계: 59.999초, 60초, 119.999초
- 같은 사용자의 반복 채팅과 구간별 distinct 계산
- 전체 고유 사용자를 구간 합계로 계산하지 않음
- LIVE와 VOD의 동일 입력이 동일 채팅 지표를 생성함
- VOD에서 시청자 수가 `0`이 아니라 없음으로 처리됨
- `START`, `CHAT`, `END` 순서와 마지막 bucket flush
- 동일 `eventId` 중복 처리

### Kafka Streams 테스트

- `TopologyTestDriver`로 여러 `analysisRunId`가 같은 파티션에 섞여도 결과가 분리됨
- 3개 파티션보다 많은 작업 입력
- compact 출력 key와 집계 스냅샷 검증
- 잘못된 이벤트 DLT 라우팅
- 역직렬화 이후 처리 예외와 Kafka key/payload `analysisRunId` 불일치의 DLT 라우팅

### 통합 테스트

- Kafka 입력부터 PostgreSQL metric 조회까지
- MinIO Parquet 업로드, 다운로드와 `ChatRawFile` metadata
- 업로드 후 offset commit 전 장애를 모사한 중복 재처리
- 동일 성공 VOD 결과 재사용
- 실행 중 중복 요청이 같은 `analysisRunId`를 반환함
- 분석 버전 증가 시 새 작업 생성
- 사용자 소유권이 없는 stream 접근 거부
- completed summary 선도착과 final metric 선도착 모두에서 persisted bucket 합계 검증 후에만 `SUCCESS` 전환

## 14. 구현 순서

1. Kafka 이벤트 계약, topic 설정과 `ChatAnalysisJob`
2. MinIO Docker 환경, S3 client와 Raw Archiver
3. Parquet schema, chunk와 `ChatRawFile` idempotency
4. Kafka Streams 60초 집계와 metric 출력 토픽
5. PostgreSQL projector와 조회 모델
6. 분석 요청·상태·대시보드 API
7. Kafka 7일 및 S3 365일 보관 설정
8. 전체 통합 테스트와 운영 관측 지표

각 단계는 독립 테스트와 단일 목적 커밋으로 완료한다.
