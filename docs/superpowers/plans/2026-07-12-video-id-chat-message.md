# Video ID Chat Message Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Consume chat Kafka records keyed by `video_id` whose JSON value matches the collector payload, without requiring `analysisRunId` or an internal database stream ID in the input message.

**Architecture:** Model the collector JSON as nested immutable records and keep `video_id` as the Kafka input key. Kafka Streams aggregates by platform and video ID, while database-facing projectors and the raw archiver resolve the current analysis job through `Stream.platformStreamId` and `Channel.platform`; the analysis job UUID remains an internal persistence concern.

**Tech Stack:** Java 26, Spring Boot 4.1, Spring Kafka/Kafka Streams, Jackson, Spring Data JPA, JUnit 5, AssertJ

## Global Constraints

- Accept the provided snake_case JSON contract without adding `analysisRunId` or internal `streamId` fields.
- Accept both `"emojis": {}` and `"emojis": null`; normalize null to an empty immutable map.
- Keep the Kafka input key as the UTF-8 `video_id` string.
- Do not invent a completion signal for `chat.message` records.
- Do not create a Git commit.

---

### Task 1: Collector message contract

**Files:**
- Modify: `src/main/java/com/captus/api/domain/stream/messaging/ChatEvent.java`
- Modify: `src/main/java/com/captus/api/domain/stream/messaging/ChatUserPayload.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatBroadcastPayload.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatMessagePayload.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/ChatMessageExtras.java`
- Modify: `src/main/java/com/captus/api/domain/channel/type/StreamingPlatform.java`
- Test: `src/test/java/com/captus/api/domain/stream/messaging/ChatEventTest.java`

**Interfaces:**
- Consumes: collector JSON with `event_id`, `event_type`, `platform`, timestamps, `video_id`, `broadcast`, and `message`.
- Produces: `ChatEvent` accessors matching those fields plus `elapsedMillis()` and `bucketOffsetSeconds(int)` for aggregation.

- [ ] Write a Jackson test that deserializes the supplied JSON and asserts every analysis-relevant nested field.
- [ ] Add a second test replacing `emojis` with null and assert an empty immutable map.
- [ ] Run `./gradlew test --tests '*ChatEventTest'` and verify the new tests fail because the nested collector contract is absent.
- [ ] Implement the nested records, snake_case mapping, lowercase platform JSON mapping, validation, and null emoji normalization.
- [ ] Re-run `./gradlew test --tests '*ChatEventTest'` and verify it passes.

### Task 2: Video-keyed Kafka aggregation

**Files:**
- Modify: `src/main/java/com/captus/api/domain/stream/analysis/ChatAnalysisTopology.java`
- Modify: `src/main/java/com/captus/api/domain/stream/analysis/ChatAggregate.java`
- Modify: `src/main/java/com/captus/api/domain/stream/analysis/EventDeduplicator.java`
- Modify: `src/main/java/com/captus/api/domain/stream/messaging/MetricBucketKey.java`
- Create: `src/main/java/com/captus/api/domain/stream/messaging/StreamKey.java`
- Modify: `src/main/java/com/captus/api/domain/stream/messaging/ChatMetricSnapshot.java`
- Modify: `src/main/java/com/captus/api/domain/stream/messaging/ChatAnalysisSummarySnapshot.java`
- Test: `src/test/java/com/captus/api/domain/stream/analysis/ChatAnalysisTopologyTest.java`

**Interfaces:**
- Consumes: `KStream<String, ChatEvent>` where the key equals `ChatEvent.videoId()`.
- Produces: metric and summary snapshots identified by `StreamingPlatform platform` and `String videoId`.

- [ ] Write topology tests for collector JSON events keyed by video ID, including a mismatched key/value case.
- [ ] Run `./gradlew test --tests '*ChatAnalysisTopologyTest'` and verify the tests fail against the UUID-keyed topology.
- [ ] Change input consumption to `Serdes.String()`, re-key internal state with platform/video ID, deduplicate with video ID/event ID, and aggregate `chat.message` fields.
- [ ] Re-run `./gradlew test --tests '*ChatAnalysisTopologyTest'` and verify it passes.

### Task 3: Persistence resolution and raw archive

**Files:**
- Modify: `src/main/java/com/captus/api/domain/stream/repository/ChatAnalysisJobRepository.java`
- Modify: `src/main/java/com/captus/api/domain/stream/service/ChatMetricProjector.java`
- Modify: `src/main/java/com/captus/api/domain/stream/service/ChatRawArchiveService.java`
- Modify: `src/main/java/com/captus/api/domain/stream/storage/ChatArchiveChunk.java`
- Modify: `src/main/java/com/captus/api/domain/stream/storage/ChatParquetWriter.java`
- Test: `src/test/java/com/captus/api/domain/stream/service/ChatMetricProjectorTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/service/ChatRawArchiveServiceTest.java`
- Test: `src/test/java/com/captus/api/domain/stream/storage/ChatParquetWriterTest.java`

**Interfaces:**
- Consumes: snapshots and archive records identified by platform/video ID.
- Produces: persisted rows attached to the newest non-terminal current-version analysis job for the matching stream.

- [ ] Add repository/projector tests proving platform plus video ID resolves the matching analysis job without an input UUID or DB stream ID.
- [ ] Add archive and Parquet tests for the collector fields and video-ID object path.
- [ ] Run the focused projector/archive/storage tests and verify they fail against UUID-based resolution.
- [ ] Implement the repository lookup, remove redundant stream-ID snapshot validation, group archives by video ID, and write the collector fields to Parquet.
- [ ] Run all focused tests until they pass.
- [ ] Run `./gradlew test` and verify the complete suite passes.
- [ ] Run `git diff --check` and inspect `git diff` to confirm only request-related changes exist and no commit was created.
