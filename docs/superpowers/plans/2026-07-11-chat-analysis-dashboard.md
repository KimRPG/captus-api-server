# Chat Analysis Dashboard Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 실시간·VOD 채팅을 Kafka Streams로 1분 집계하고, 원본은 MinIO/S3 Parquet로 보관하며, PostgreSQL 조회 모델을 Dashboard API로 제공한다.

**Architecture:** `chat.live`, `chat.vod`, `viewer-count.live`를 작업 ID로 partition하고 Kafka Streams가 60초 집계 스냅샷을 출력한다. 별도 projector가 스냅샷을 PostgreSQL에 idempotent upsert하고 API는 DB만 조회한다. 별도 raw archiver consumer가 같은 입력을 Parquet chunk로 만들어 로컬 MinIO 또는 운영 S3에 저장한다.

**Tech Stack:** Java 26, Spring Boot 4.1.0, Spring for Apache Kafka, Kafka Streams, Spring Data JPA, Flyway, PostgreSQL/H2, AWS SDK for Java 2.47.1, Apache Parquet 1.17.1, MinIO, JUnit 6, Testcontainers

## Global Constraints

- 집계 window는 MVP에서 정확히 60초다.
- VOD는 Kafka 도착 시각이 아니라 `elapsedMillis`로 집계한다.
- 입력 토픽은 3개 partition, raw event retention은 7일이다.
- 원본 Parquet는 AWS S3에서 365일 보관하고 로컬에서는 MinIO를 사용한다.
- VOD 시청자 수 부재는 `0`이 아니라 데이터 없음이다.
- 동일 `streamId + analysisVersion`의 `SUCCESS` 결과는 재사용한다.
- 동일 작업의 `QUEUED` 또는 `RUNNING` 요청은 기존 `analysisRunId`를 반환한다.
- 고유 사용자는 nickname이 아니라 안정적인 `platformUserId`로 계산한다.
- 구간별 고유 사용자 수를 합산해 전체 고유 사용자 수를 만들지 않는다.
- Dashboard API는 Kafka Streams state store를 직접 조회하지 않는다.
- 기존 Flyway migration과 클립 엔티티는 수정하거나 제거하지 않는다.
- secret, access token, refresh token은 event, log, Git에 포함하지 않는다.
- 모든 구현은 Google Java Style과 기존 Lombok/JPA 스타일을 따른다.

---

## File Map

### Configuration and infrastructure

- `build.gradle`: Kafka Streams, AWS SDK, Parquet, Testcontainers 의존성
- `compose.yaml`: Kafka 외부 연결을 전제로 한 로컬 MinIO와 bucket 초기화
- `infra/s3/chat-raw-lifecycle.json`: 운영 S3 365일 만료와 multipart 정리 정책
- `src/main/resources/application.yaml`: Kafka, chat analysis, object storage 기본값
- `src/main/resources/application-prod.yaml`: AWS S3 운영 override
- `src/main/java/com/captus/api/domain/stream/config/ChatAnalysisProperties.java`: 분석 버전·window·topic
- `src/main/java/com/captus/api/domain/stream/config/ObjectStorageProperties.java`: S3/MinIO 연결 정보
- `src/main/java/com/captus/api/domain/stream/config/KafkaStreamsConfig.java`: Streams topology 기반 설정
- `src/main/java/com/captus/api/domain/stream/config/ObjectStorageConfig.java`: `S3Client` bean

### Messaging and analysis

- `src/main/java/com/captus/api/domain/stream/messaging/ChatEvent.java`: 공통 채팅 envelope
- `src/main/java/com/captus/api/domain/stream/messaging/ChatUserPayload.java`: 플랫폼 사용자
- `src/main/java/com/captus/api/domain/stream/messaging/ViewerCountEvent.java`: 실시간 시청자 수
- `src/main/java/com/captus/api/domain/stream/messaging/MetricBucketKey.java`: 작업·window key
- `src/main/java/com/captus/api/domain/stream/messaging/ChatMetricSnapshot.java`: compact output value
- `src/main/java/com/captus/api/domain/stream/messaging/ChatAnalysisSummarySnapshot.java`: 작업 전체 distinct와 완료 snapshot
- `src/main/java/com/captus/api/domain/stream/analysis/ChatAggregate.java`: 정확한 distinct state
- `src/main/java/com/captus/api/domain/stream/analysis/UserIdentityHasher.java`: salt 기반 사용자 pseudonym
- `src/main/java/com/captus/api/domain/stream/analysis/EventDeduplicator.java`: 7일 window store 기반 event 중복 제거
- `src/main/java/com/captus/api/domain/stream/analysis/ChatAnalysisTopology.java`: Kafka Streams topology
- `src/main/java/com/captus/api/domain/stream/service/ChatMetricProjector.java`: DB upsert
- `src/main/java/com/captus/api/domain/stream/service/ViewerCountProjector.java`: 시청자 수 upsert

### Raw archive

- `src/main/java/com/captus/api/domain/stream/storage/ChatParquetWriter.java`: Parquet encoder
- `src/main/java/com/captus/api/domain/stream/storage/ChatArchiveRecord.java`: 채팅과 Kafka 위치 정보 결합
- `src/main/java/com/captus/api/domain/stream/storage/ObjectStorageClient.java`: 조건부 object 저장 경계
- `src/main/java/com/captus/api/domain/stream/storage/S3ObjectStorageClient.java`: AWS SDK 구현
- `src/main/java/com/captus/api/domain/stream/service/ChatRawArchiveService.java`: chunk upload와 metadata
- `src/main/java/com/captus/api/domain/stream/controller/ChatRawArchiveListener.java`: manual Kafka acknowledgement

### Persistence and HTTP

- `src/main/resources/db/migration/V4__add_chat_analysis_dashboard.sql`: 신규 schema
- `src/main/java/com/captus/api/domain/stream/entity/ChatAnalysisJob.java`
- `src/main/java/com/captus/api/domain/stream/entity/ViewerCountMetric.java`
- `src/main/java/com/captus/api/domain/stream/entity/ChatAnalysisSummary.java`
- 기존 `ChatMetricBucket`, `ChatRawFile`: analysis job과 idempotency 정보 추가
- 신규 repository 3개와 기존 stream repository query 확장
- `src/main/java/com/captus/api/domain/stream/service/ChatAnalysisRequestService.java`: 결과 재사용
- `src/main/java/com/captus/api/domain/stream/service/ChatDashboardService.java`: read model 조회
- `src/main/java/com/captus/api/domain/stream/controller/ChatAnalysisController.java`
- `src/main/java/com/captus/api/domain/stream/controller/ChatDashboardController.java`
- `src/main/java/com/captus/api/domain/stream/dto/*`: 요청 상태와 dashboard 응답

---

### Task 1: 분석 작업과 조회 모델 영속 구조

**Files:**
- Create: `src/main/resources/db/migration/V4__add_chat_analysis_dashboard.sql`
- Create: `src/main/java/com/captus/api/domain/stream/entity/ChatAnalysisJob.java`
- Create: `src/main/java/com/captus/api/domain/stream/entity/ViewerCountMetric.java`
- Create: `src/main/java/com/captus/api/domain/stream/entity/ChatAnalysisSummary.java`
- Create: `src/main/java/com/captus/api/domain/stream/type/ChatAnalysisSource.java`
- Create: `src/main/java/com/captus/api/domain/stream/type/ChatAnalysisStatus.java`
- Create: `src/main/java/com/captus/api/domain/stream/repository/ChatAnalysisJobRepository.java`
- Create: `src/main/java/com/captus/api/domain/stream/repository/ViewerCountMetricRepository.java`
- Create: `src/main/java/com/captus/api/domain/stream/repository/ChatAnalysisSummaryRepository.java`
- Modify: `src/main/java/com/captus/api/domain/stream/entity/ChatMetricBucket.java`
- Modify: `src/main/java/com/captus/api/domain/stream/entity/ChatRawFile.java`
- Modify: `src/main/java/com/captus/api/domain/stream/repository/ChatMetricBucketRepository.java`
- Modify: `src/test/java/com/captus/api/domain/stream/StreamJpaTest.java`

**Interfaces:**
- Consumes: existing `Stream`, `ChatMetricBucket`, `ChatRawFile`
- Produces: `ChatAnalysisJob.start()`, `succeed()`, `fail(String)`, `progress(long, int)`; repository lookup by stream/version/status

- [ ] **Step 1: Write failing JPA tests**

Add tests that persist a VOD job, a 60-second metric, a viewer metric, summary and raw-file Kafka range. Add these assertions:

```java
assertThat(job.getStatus()).isEqualTo(ChatAnalysisStatus.QUEUED);
assertThat(metric.getAnalysisJob().getId()).isEqualTo(job.getId());
assertThat(viewerCount.getViewerCount()).isEqualTo(1350L);
assertThat(summary.getTotalUniqueUserCount()).isEqualTo(80L);
assertThat(rawFile.getStartKafkaOffset()).isZero();
```

Add duplicate tests for these exact unique keys:

```text
chat_metric_buckets: analysis_job_id, window_seconds, bucket_offset_seconds
viewer_count_metrics: analysis_job_id, offset_seconds
chat_raw_files: kafka_topic, kafka_partition, start_kafka_offset, end_kafka_offset
chat_analysis_summaries: analysis_job_id
```

- [ ] **Step 2: Run the failing persistence test**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.StreamJpaTest'`

Expected: compilation fails because the new entities and fields do not exist.

- [ ] **Step 3: Add enums and entity lifecycle methods**

Use these exact enums:

```java
public enum ChatAnalysisSource {
    LIVE,
    VOD
}
```

```java
public enum ChatAnalysisStatus {
    QUEUED,
    RUNNING,
    SUCCESS,
    FAILED
}
```

`ChatAnalysisJob` uses UUID generated in application code and implements:

```java
public void start(Instant startedAt) {
    status = ChatAnalysisStatus.RUNNING;
    this.startedAt = startedAt;
}

public void progress(long processedMessageCount, int lastProcessedOffsetSeconds) {
    this.processedMessageCount = processedMessageCount;
    this.lastProcessedOffsetSeconds = lastProcessedOffsetSeconds;
}

public void succeed(Instant finishedAt) {
    status = ChatAnalysisStatus.SUCCESS;
    this.finishedAt = finishedAt;
    errorMessage = null;
}

public void fail(String errorMessage, Instant finishedAt) {
    status = ChatAnalysisStatus.FAILED;
    this.errorMessage = errorMessage;
    this.finishedAt = finishedAt;
}
```

- [ ] **Step 4: Add V4 migration and repository methods**

The migration creates `chat_analysis_jobs`, `viewer_count_metrics`, `chat_analysis_summaries`; adds `analysis_job_id` to both existing chat tables; adds Kafka range columns to `chat_raw_files`; and replaces the old chat bucket unique constraint. Preserve `stream_id` in both existing tables.

Repository signatures:

```java
Optional<ChatAnalysisJob> findFirstByStreamIdAndAnalysisVersionAndStatusInOrderByCreatedAtDesc(
        Long streamId,
        String analysisVersion,
        Collection<ChatAnalysisStatus> statuses);

List<ChatMetricBucket> findByAnalysisJobIdAndBucketOffsetSecondsBetweenOrderByBucketOffsetSeconds(
        UUID analysisJobId, int from, int to);

List<ViewerCountMetric> findByAnalysisJobIdOrderByOffsetSeconds(UUID analysisJobId);
```

- [ ] **Step 5: Run persistence tests**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.StreamJpaTest'`

Expected: all stream JPA tests pass and Flyway validates V4 against H2 PostgreSQL mode.

- [ ] **Step 6: Commit**

```bash
git add src/main/resources/db/migration/V4__add_chat_analysis_dashboard.sql src/main/java/com/captus/api/domain/stream src/test/java/com/captus/api/domain/stream/StreamJpaTest.java
git commit -m "✨ feat: 채팅 분석 조회 모델 추가"
```

---

### Task 2: Kafka 이벤트 계약과 설정

**Files:**
- Modify: `build.gradle`
- Modify: `src/main/java/com/captus/api/CaptusApiServerApplication.java`
- Create: `src/main/java/com/captus/api/domain/stream/config/ChatAnalysisProperties.java`
- Create: `src/main/java/com/captus/api/domain/stream/config/ChatTopicConfig.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatEvent.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatUserPayload.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ViewerCountEvent.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/MetricBucketKey.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatMetricSnapshot.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatAnalysisSummarySnapshot.java`
- Create: `src/main/java/com/captus/api/domain/stream/type/ChatEventType.java`
- Create: `src/main/java/com/captus/api/domain/stream/type/ChatMessageType.java`
- Modify: `src/main/resources/application.yaml`
- Test: `src/test/java/com/captus/api/domain/stream/config/ChatAnalysisConfigurationTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/messaging/ChatEventTest.java`

**Interfaces:**
- Consumes: `ChatAnalysisSource`, `StreamingPlatform`
- Produces: immutable event records and exact topic/property names for all later tasks

- [ ] **Step 1: Add failing event validation and configuration tests**

Test these invalid values independently: blank `eventId`, null `analysisRunId`, null `streamId`, blank `platformUserId` for `CHAT`, negative `elapsedMillis`, negative donation amount, `END` before any identity fields. Test that `bucketOffsetSeconds(60)` returns `0` at 59,999ms and `60` at 60,000ms.

```java
assertThat(event.bucketOffsetSeconds(60)).isEqualTo(60);
assertThatThrownBy(() -> eventWithElapsedMillis(-1))
        .isInstanceOf(IllegalArgumentException.class);
```

- [ ] **Step 2: Verify RED**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.messaging.*' --tests 'com.captus.api.domain.stream.config.ChatAnalysisConfigurationTest'`

Expected: compilation fails because contracts and properties are absent.

- [ ] **Step 3: Add dependencies and records**

Add:

```groovy
implementation 'org.apache.kafka:kafka-streams'
testImplementation 'org.apache.kafka:kafka-streams-test-utils'
```

Define the central record with constructor validation and no secret-bearing fields:

```java
public record ChatEvent(
        String eventId,
        ChatEventType eventType,
        UUID analysisRunId,
        Long streamId,
        ChatAnalysisSource source,
        StreamingPlatform platform,
        ChatUserPayload user,
        String message,
        Long messageTime,
        long elapsedMillis,
        ChatMessageType messageType,
        Long donationAmount,
        Map<String, Object> extras) {

    public int bucketOffsetSeconds(int windowSeconds) {
        return Math.toIntExact((elapsedMillis / 1000 / windowSeconds) * windowSeconds);
    }
}
```

Use `NORMAL`, `DONATION`, `SYSTEM` for `ChatMessageType` and `START`, `CHAT`, `END` for `ChatEventType`.

- [ ] **Step 4: Configure topics and retention**

Bind `app.chat-analysis` with `analysis-version=v1`, `window-seconds=60`, topic names, and `user-hash-secret=${CHAT_USER_HASH_SECRET:local-chat-user-hash-secret}`. Create `NewTopic` beans for three-partition input topics with `retention.ms=604800000` and `cleanup.policy=delete`, compact metric and summary topics, and a DLT topic. Production requires `CHAT_USER_HASH_SECRET`; never print it.

- [ ] **Step 5: Run tests and inspect resolved dependencies**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.messaging.*' --tests 'com.captus.api.domain.stream.config.ChatAnalysisConfigurationTest'`

Run: `./gradlew dependencies --configuration runtimeClasspath | rg 'kafka-streams'`

Expected: event/config tests pass and one Boot-managed Kafka Streams version resolves.

- [ ] **Step 6: Commit**

```bash
git add build.gradle src/main/java/com/captus/api/CaptusApiServerApplication.java src/main/java/com/captus/api/domain/stream/config src/main/java/com/captus/api/domain/stream/messaging src/main/java/com/captus/api/domain/stream/type src/main/resources/application.yaml src/test/java/com/captus/api/domain/stream
git commit -m "✨ feat: 채팅 Kafka 이벤트 계약 추가"
```

---

### Task 3: 분석 요청과 성공 결과 재사용

**Files:**
- Modify: `src/main/java/com/captus/api/domain/stream/repository/StreamRepository.java`
- Create: `src/main/java/com/captus/api/domain/stream/service/ChatAnalysisRequestService.java`
- Create: `src/main/java/com/captus/api/domain/stream/service/ChatAnalysisRequestResult.java`
- Create: `src/main/java/com/captus/api/domain/stream/exception/StreamNotFoundException.java`
- Create: `src/main/java/com/captus/api/domain/stream/exception/ForbiddenStreamAccessException.java`
- Test: `src/test/java/com/captus/api/domain/stream/service/ChatAnalysisRequestServiceTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/service/ChatAnalysisRequestConcurrencyIntegrationTest.java`

**Interfaces:**
- Consumes: authenticated user ID, stream ID, configured analysis version
- Produces: `ChatAnalysisRequestResult request(Long streamId, Long userId)`

- [ ] **Step 1: Write state-matrix tests**

Write one test per row:

```text
none -> create QUEUED, completed=false
QUEUED -> same ID, completed=false
RUNNING -> same ID, completed=false
SUCCESS -> same ID, completed=true
FAILED -> create new ID, completed=false
v1 SUCCESS with configured v2 -> create v2 job
wrong owner -> ForbiddenStreamAccessException
missing stream -> StreamNotFoundException
two concurrent requests for the same stream/version -> one job and the same analysisRunId
```

- [ ] **Step 2: Verify RED**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.service.ChatAnalysisRequestServiceTest'`

Expected: compilation fails for the missing service and result.

- [ ] **Step 3: Implement minimal transactional service**

The result contract is:

```java
public record ChatAnalysisRequestResult(ChatAnalysisJob job, boolean completed) {}
```

Resolve stream ownership with a pessimistic write lock so concurrent requests serialize on the stream row:

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
Optional<Stream> findByIdAndChannelUserId(Long streamId, Long userId);
```

Query states in the order `SUCCESS`, `RUNNING`, `QUEUED`; do not reuse `FAILED`. Create UUID with injected `Supplier<UUID>` in tests and `UUID::randomUUID` in production.

- [ ] **Step 4: Run tests**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.service.ChatAnalysisRequestServiceTest'`

Expected: all state reuse and ownership tests pass.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/captus/api/domain/stream src/test/java/com/captus/api/domain/stream/service
git commit -m "✨ feat: VOD 채팅 분석 결과 재사용 추가"
```

---

### Task 4: MinIO/S3 object storage와 Parquet encoder

**Files:**
- Modify: `build.gradle`
- Create: `compose.yaml`
- Create: `src/main/java/com/captus/api/domain/stream/config/ObjectStorageProperties.java`
- Create: `src/main/java/com/captus/api/domain/stream/config/ObjectStorageConfig.java`
- Create: `src/main/java/com/captus/api/domain/stream/storage/ObjectStorageClient.java`
- Create: `src/main/java/com/captus/api/domain/stream/storage/S3ObjectStorageClient.java`
- Create: `src/main/java/com/captus/api/domain/stream/storage/StoredObject.java`
- Create: `src/main/java/com/captus/api/domain/stream/storage/ChatParquetWriter.java`
- Create: `src/main/java/com/captus/api/domain/stream/storage/ChatArchiveRecord.java`
- Create: `src/main/java/com/captus/api/domain/stream/analysis/UserIdentityHasher.java`
- Modify: `src/main/resources/application.yaml`
- Modify: `src/main/resources/application-prod.yaml`
- Test: `src/test/java/com/captus/api/domain/stream/storage/ChatParquetWriterTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/storage/S3ObjectStorageClientTest.java`

**Interfaces:**
- Produces: `Path write(List<ChatArchiveRecord> records)`, `StoredObject putIfAbsent(String key, Path file)`

- [ ] **Step 1: Write failing Parquet round-trip and MinIO tests**

The Parquet test writes two `ChatArchiveRecord` values, reads them with `AvroParquetReader`, and asserts `eventId`, `analysisRunId`, hashed user field, message, elapsed millis, topic, partition and offset metadata. The MinIO test uses a fixed Testcontainers image `minio/minio:RELEASE.2025-04-22T22-12-26Z`, creates `captus-chat-local`, uploads a temporary file, then downloads exact bytes.

- [ ] **Step 2: Verify RED**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.storage.*'`

Expected: compilation fails for missing storage types.

- [ ] **Step 3: Add exact dependencies**

```groovy
implementation platform('software.amazon.awssdk:bom:2.47.1')
implementation 'software.amazon.awssdk:s3'
implementation 'org.apache.parquet:parquet-avro:1.17.1'
testImplementation 'org.testcontainers:junit-jupiter:1.21.4'
```

- [ ] **Step 4: Implement environment-specific S3 client**

For local endpoint, configure endpoint override, static local credentials, region and `forcePathStyle(true)`. For production with blank endpoint and credentials, use the AWS default credential provider chain. Never log credentials.

```java
public interface ObjectStorageClient {
    StoredObject putIfAbsent(String key, Path file);
}
```

`putIfAbsent` sends the S3 `If-None-Match: *` precondition. If the object already exists, it performs `HeadObject` and returns the existing immutable object's metadata without uploading bytes again. Other S3 failures propagate.

```java
public record StoredObject(String bucket, String key, long sizeBytes) {}
```

- [ ] **Step 5: Implement ZSTD Parquet writer**

Use an explicit Avro schema containing the approved event fields plus `kafkaTopic`, `kafkaPartition`, `kafkaOffset`. Replace raw platform user ID with `UserIdentityHasher.hash(platform, platformUserId)`, implemented as HMAC-SHA-256 using `user-hash-secret`; do not write the raw ID. Write to a unique temp file, close the writer before returning, and provide `deleteIfExists` cleanup in the archive service `finally` block.

- [ ] **Step 6: Add MinIO compose services**

Expose API 9000 and console 9001, persist `/data` in a named volume, and add a one-shot `minio/mc` container that creates `captus-chat-local`. Credentials come from `.env` variables with local-only defaults.

- [ ] **Step 7: Run storage tests**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.storage.*'`

Expected: Parquet round trip and MinIO put/get pass. If Docker is unavailable, Parquet must pass and MinIO test must report an explicit Testcontainers environment failure rather than an application assertion failure.

- [ ] **Step 8: Commit**

```bash
git add build.gradle compose.yaml src/main/java/com/captus/api/domain/stream/config src/main/java/com/captus/api/domain/stream/storage src/main/resources/application.yaml src/main/resources/application-prod.yaml src/test/java/com/captus/api/domain/stream/storage
git commit -m "✨ feat: MinIO 채팅 원본 저장 기반 추가"
```

---

### Task 5: Raw Archiver chunk와 idempotent metadata

**Files:**
- Create: `src/main/java/com/captus/api/domain/stream/service/ChatRawArchiveService.java`
- Create: `src/main/java/com/captus/api/domain/stream/controller/ChatRawArchiveListener.java`
- Create: `src/main/java/com/captus/api/domain/stream/storage/ChatArchiveChunk.java`
- Create: `src/main/java/com/captus/api/domain/stream/config/ChatRawArchiveKafkaConfig.java`
- Modify: `src/main/java/com/captus/api/domain/stream/repository/ChatRawFileRepository.java`
- Test: `src/test/java/com/captus/api/domain/stream/service/ChatRawArchiveServiceTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/controller/ChatRawArchiveListenerTest.java`

**Interfaces:**
- Consumes: batch `ConsumerRecord<String, ChatEvent>` from live and VOD topics
- Produces: deterministic Parquet object and one `ChatRawFile` per topic/partition/offset range

- [ ] **Step 1: Write failing chunk tests**

Test flush at each independent boundary: `END`, 100,000 rows, 128MB estimate, and five minutes of elapsed time. Test that records from different topic/partition/run IDs never share a chunk. Test duplicate Kafka range returns the existing metadata without a second upload.

Also test that a gap in Kafka offsets splits chunks, an existing persisted range is removed from a larger retry batch before chunking, and two concurrent exact deliveries cause one conditional object upload plus one metadata row.

- [ ] **Step 2: Verify RED**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.service.ChatRawArchiveServiceTest' --tests 'com.captus.api.domain.stream.controller.ChatRawArchiveListenerTest'`

Expected: compilation fails for archive service/listener.

- [ ] **Step 3: Implement deterministic object key and idempotency**

```java
String objectKey = "chat/%s/%d/%s/partition-%d/offset-%d-%d.parquet"
        .formatted(
                platform.name().toLowerCase(Locale.ROOT),
                streamId,
                analysisRunId,
                partition,
                startOffset,
                endOffset);
```

Repository lookup:

```java
Optional<ChatRawFile> findByKafkaTopicAndKafkaPartitionAndStartKafkaOffsetAndEndKafkaOffset(
        String topic, int partition, long startOffset, long endOffset);
```

Add an overlap query scoped by topic, partition and analysis job. Before chunking a retry group, remove records whose offsets are already covered by persisted ranges. Split every remaining group when the next offset is not exactly `previous + 1`.

- [ ] **Step 4: Implement manual acknowledgement boundary**

Create a dedicated batch listener container factory for `ChatEvent` with manual immediate acknowledgement; do not change the global Kafka listener mode used by later projector listeners. The listener consumes both chat topics using group `captus-chat-raw-archiver`, delegates a complete poll batch, and acknowledges only after every threshold chunk and the final residual chunk have uploaded and committed DB metadata. The service retains no acknowledged in-memory remainder across poll batches. Exceptions leave the batch offset uncommitted; no catch-and-ignore.

- [ ] **Step 5: Run focused tests**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.service.ChatRawArchiveServiceTest' --tests 'com.captus.api.domain.stream.controller.ChatRawArchiveListenerTest'`

Expected: all four flush rules, partition isolation, retry idempotency and acknowledgement order pass.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/captus/api/domain/stream src/test/java/com/captus/api/domain/stream
git commit -m "✨ feat: 채팅 원본 Parquet 아카이빙 추가"
```

---

### Task 6: Kafka Streams 60초 채팅 집계

**Files:**
- Create: `src/main/java/com/captus/api/domain/stream/config/KafkaStreamsConfig.java`
- Create: `src/main/java/com/captus/api/domain/stream/analysis/ChatAggregate.java`
- Create: `src/main/java/com/captus/api/domain/stream/analysis/ChatAnalysisTopology.java`
- Create: `src/main/java/com/captus/api/domain/stream/analysis/ChatEventExceptionHandler.java`
- Create: `src/main/java/com/captus/api/domain/stream/analysis/EventDeduplicator.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatAnalysisSummarySnapshot.java`
- Test: `src/test/java/com/captus/api/domain/stream/analysis/ChatAnalysisTopologyTest.java`

**Interfaces:**
- Consumes: `chat.live`, `chat.vod` with key `analysisRunId`
- Produces: compacted `chat.metrics.1m` keyed by `MetricBucketKey` and `chat.analysis.summary` keyed by `analysisRunId`

- [ ] **Step 1: Write TopologyTestDriver RED tests**

Cover exact boundaries 59,999/60,000/119,999ms; repeated user within a bucket; same user across two buckets; three interleaved run IDs; donation counts; SYSTEM exclusion; duplicate `eventId`; VOD burst input; END flush. Assert a snapshot replaces totals rather than carrying deltas.

```java
assertThat(first.messageCount()).isEqualTo(4);
assertThat(first.uniqueUserCount()).isEqualTo(3);
assertThat(second.bucketOffsetSeconds()).isEqualTo(60);
```

- [ ] **Step 2: Verify RED**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.analysis.ChatAnalysisTopologyTest'`

Expected: compilation fails for the missing topology.

- [ ] **Step 3: Implement key-separated aggregate**

`ChatAggregate` contains message count, a `Set<String>` of `UserIdentityHasher` results and donation counters. `accept(ChatEvent)` returns a new serializable aggregate; it never mutates a value already emitted as a snapshot.

Before re-keying, `EventDeduplicator` checks `analysisRunId + eventId` in a persistent window store with seven-day retention. A first event is stored and forwarded; a replay is dropped. Do not keep every processed event ID inside each metric aggregate.

Re-key every `CHAT` event to:

```java
new MetricBucketKey(
        event.analysisRunId(),
        event.bucketOffsetSeconds(properties.windowSeconds()))
```

Group and aggregate with JSON Serdes, then map bucket aggregate values to `ChatMetricSnapshot`. A parallel job-level aggregate keyed only by `analysisRunId` maintains total counts and a whole-job distinct set, and emits `ChatAnalysisSummarySnapshot`; it never derives total unique users by summing bucket values. START and END update lifecycle fields in the summary snapshot without counting as chat.

- [ ] **Step 4: Configure recovery and processing semantics**

Set `application-id=captus-chat-analysis-v1`, `processing.guarantee=exactly_once_v2`, three stream threads maximum, and state directory under `${java.io.tmpdir}/captus-kafka-streams` locally. Production overrides state directory to a persistent writable path.

- [ ] **Step 5: Run topology tests**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.analysis.ChatAnalysisTopologyTest'`

Expected: all boundary, distinct, interleaving, duplicate and VOD burst tests pass.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/captus/api/domain/stream/config src/main/java/com/captus/api/domain/stream/analysis src/test/java/com/captus/api/domain/stream/analysis src/main/resources/application.yaml src/main/resources/application-prod.yaml
git commit -m "✨ feat: Kafka Streams 채팅 집계 추가"
```

---

### Task 7: Metric·viewer projector와 summary

**Files:**
- Modify: `src/main/java/com/captus/api/domain/stream/entity/ChatMetricBucket.java`
- Modify: `src/main/java/com/captus/api/domain/stream/entity/ChatAnalysisSummary.java`
- Modify: `src/main/java/com/captus/api/domain/stream/repository/ChatMetricBucketRepository.java`
- Create: `src/main/java/com/captus/api/domain/stream/service/ChatMetricProjector.java`
- Create: `src/main/java/com/captus/api/domain/stream/service/ViewerCountProjector.java`
- Test: `src/test/java/com/captus/api/domain/stream/service/ChatMetricProjectorTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/service/ViewerCountProjectorTest.java`

**Interfaces:**
- Consumes: `ChatMetricSnapshot`, `ChatAnalysisSummarySnapshot`, `ViewerCountEvent`
- Produces: idempotent JPA read models and summary

- [ ] **Step 1: Write failing snapshot replacement tests**

Project the same key with counts 10 then 12 and assert the DB value is exactly 12, not 22. Replay the second snapshot and assert it remains 12. Test viewer event replacement by offset. Test VOD summary has no viewer row. Feed bucket unique counts 3 and 2 with a summary snapshot total of 4, then assert persisted total unique is 4 rather than 5.

Test both cross-topic arrival orders. When a completed summary arrives before the final metric, the job must remain non-`SUCCESS`; projecting the late final metric must recheck and transition to `SUCCESS`. When final metrics arrive first, projecting the completed summary must perform the same check and transition to `SUCCESS`.

- [ ] **Step 2: Verify RED**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.service.ChatMetricProjectorTest' --tests 'com.captus.api.domain.stream.service.ViewerCountProjectorTest'`

Expected: compilation fails for projectors and entity update methods.

- [ ] **Step 3: Add explicit replacement methods**

```java
public void replaceMetrics(
        int messageCount,
        int uniqueUserCount,
        int donationCount,
        long donationAmountSum) {
    this.messageCount = messageCount;
    this.uniqueUserCount = uniqueUserCount;
    this.donationCount = donationCount;
    this.donationAmountSum = donationAmountSum;
}
```

Projectors find by unique key, create when absent, replace when present, and commit in one transaction. They never increment existing snapshot values. Summary projection also updates `ChatAnalysisJob.processedMessageCount`, `lastProcessedOffsetSeconds`, lifecycle status and finish time from the summary snapshot.

Kafka topic 간 도착 순서는 보장되지 않는다. Metric projector와 summary projector는 각각 자신의 동일 transaction 안에서 성공 조건을 재검사한다. `SUCCESS`는 completed summary가 이미 저장되어 있고, 해당 작업의 최종 저장 bucket `message_count` 합계가 `summary.total_message_count`와 같을 때만 적용한다. Summary가 먼저 오면 non-`SUCCESS` 상태를 유지하고, 늦은 metric 저장 transaction이 같은 조건을 다시 검사한다.

- [ ] **Step 4: Run focused and JPA tests**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.service.*ProjectorTest' --tests 'com.captus.api.domain.stream.StreamJpaTest'`

Expected: replay remains idempotent and JPA constraints pass.

- [ ] **Step 5: Commit**

```bash
git add src/main/java/com/captus/api/domain/stream src/test/java/com/captus/api/domain/stream
git commit -m "✨ feat: 채팅 대시보드 지표 저장 추가"
```

---

### Task 8: 분석 요청·상태·Dashboard API

**Files:**
- Create: `src/main/java/com/captus/api/domain/stream/controller/ChatAnalysisController.java`
- Create: `src/main/java/com/captus/api/domain/stream/controller/ChatDashboardController.java`
- Create: `src/main/java/com/captus/api/domain/stream/service/ChatDashboardService.java`
- Create: `src/main/java/com/captus/api/domain/stream/dto/ChatAnalysisJobResponse.java`
- Create: `src/main/java/com/captus/api/domain/stream/dto/ChatDashboardResponse.java`
- Create: `src/main/java/com/captus/api/domain/stream/dto/ChatMetricBucketResponse.java`
- Create: `src/main/java/com/captus/api/domain/stream/dto/ViewerCountResponse.java`
- Modify: `src/main/java/com/captus/api/domain/stream/repository/ChatAnalysisJobRepository.java`
- Test: `src/test/java/com/captus/api/domain/stream/controller/ChatAnalysisControllerTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/controller/ChatDashboardControllerTest.java`

**Interfaces:**
- Produces: the five HTTP contracts from design with authenticated ownership enforcement

- [ ] **Step 1: Write failing MVC tests**

Test:

```text
POST new -> 202 + analysisRunId + QUEUED
POST existing RUNNING -> 202 + same analysisRunId
POST existing SUCCESS -> 200 + completed result marker
GET job -> status/progress, no error stack or secret
GET dashboard -> summary only
GET chat-metrics?from=0&to=3600 -> ordered buckets
GET viewer-counts on VOD -> empty array, not zero samples
unauthenticated -> 401 JSON
different owner -> 403 JSON
from < 0, to < from, range > 24h -> 400
```

- [ ] **Step 2: Verify RED**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.controller.*'`

Expected: compilation fails for missing controllers/DTOs.

- [ ] **Step 3: Implement request status behavior**

```java
@PostMapping("/api/streams/{streamId}/chat-analysis")
public ResponseEntity<ChatAnalysisJobResponse> request(
        @PathVariable Long streamId,
        @AuthenticationPrincipal AuthenticatedUser user) {
    ChatAnalysisRequestResult result = requestService.request(streamId, user.id());
    HttpStatus status = result.completed() ? HttpStatus.OK : HttpStatus.ACCEPTED;
    return ResponseEntity.status(status).body(ChatAnalysisJobResponse.from(result.job()));
}
```

- [ ] **Step 4: Implement bounded read queries**

Dashboard service selects the configured analysis version's newest `SUCCESS`. For a LIVE stream with no `SUCCESS`, it returns the newest active `RUNNING` job; for a VOD stream with no `SUCCESS`, it returns analysis status without presenting partial metrics as completed results. Metrics queries require `0 <= from <= to` and `to - from <= 86400`. DTOs expose only aggregate numbers, offsets and status.

- [ ] **Step 5: Run MVC and security tests**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.controller.*' --tests 'com.captus.api.global.security.SecurityConfigTest'`

Expected: all HTTP contract and existing security tests pass.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/captus/api/domain/stream src/test/java/com/captus/api/domain/stream
git commit -m "✨ feat: 채팅 분석 대시보드 API 추가"
```

---

### Task 9: 보관 정책, 통합 검증과 운영 안전성

**Files:**
- Create: `infra/s3/chat-raw-lifecycle.json`
- Create: `src/test/java/com/captus/api/domain/stream/ChatAnalysisPipelineIntegrationTest.java`
- Modify only if verification exposes a defect in Tasks 1-8

**Interfaces:**
- Consumes: all completed pipeline components
- Produces: verified end-to-end pipeline and deployable retention policy

- [ ] **Step 1: Add exact S3 lifecycle document test fixture**

The lifecycle JSON must contain one enabled rule for prefix `chat/`, expiration `Days: 365`, and `AbortIncompleteMultipartUpload.DaysAfterInitiation: 7`. Validate it by deserializing in a test; do not call AWS from automated tests.

- [ ] **Step 2: Add full pipeline integration test**

Use Kafka test infrastructure, H2/PostgreSQL-mode DB and MinIO Testcontainer. Create a user/channel/stream/job, publish START plus chats spanning two windows plus END, and verify:

```text
two ChatMetricBucket rows
correct exact distinct counts
one SUCCESS job and summary
at least one Parquet object downloadable from MinIO
matching ChatRawFile metadata
dashboard service returns the same values
replaying the same Kafka records creates no duplicate metric/raw rows
```

Force and verify both projector arrival orders: completed summary before the final metric, and final metrics before the completed summary. In the first order the job remains non-`SUCCESS` until the late metric transaction rechecks persisted bucket totals; in both orders `SUCCESS` appears only when persisted bucket `message_count` sum equals summary `total_message_count`.

- [ ] **Step 3: Run focused integration test**

Run: `./gradlew test --tests 'com.captus.api.domain.stream.ChatAnalysisPipelineIntegrationTest'`

Expected: the full path passes without external AWS access.

- [ ] **Step 4: Run the full suite fresh**

Run: `./gradlew test --rerun-tasks`

Expected: `BUILD SUCCESSFUL`, zero failures and zero errors.

- [ ] **Step 5: Run quality and secret checks**

```bash
git diff --check
rg -n "accessToken|refreshToken|clientSecret|AKIA[0-9A-Z]{16}" \
  src/main/java/com/captus/api/domain/stream \
  src/test/java/com/captus/api/domain/stream \
  compose.yaml infra
git status --short
git diff --stat main...HEAD
```

Expected: no secret values, no whitespace errors, no plan-external files. Field names in validation tests are allowed only when asserting their absence from event schemas.

- [ ] **Step 6: Commit retention and integration verification**

```bash
git add infra/s3/chat-raw-lifecycle.json src/test/java/com/captus/api/domain/stream/ChatAnalysisPipelineIntegrationTest.java
git commit -m "✅ test: 채팅 분석 파이프라인 통합 검증 추가"
```

---

## Official References

- Spring Boot Kafka Streams: <https://docs.spring.io/spring-boot/reference/messaging/kafka.html>
- Apache Kafka Streams: <https://kafka.apache.org/documentation/streams/>
- AWS SDK for Java 2.x Gradle setup: <https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/setup-project-gradle.html>
- MinIO S3-compatible Java development: <https://docs.min.io/community/minio-object-store/developers/java/quickstart.html>
- Apache Parquet Java: <https://central.sonatype.com/artifact/org.apache.parquet/parquet-avro/1.17.1>
