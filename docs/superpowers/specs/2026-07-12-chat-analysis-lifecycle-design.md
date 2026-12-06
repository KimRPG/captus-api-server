# Chat Analysis Lifecycle Design

## Goal

Complete the production lifecycle around the existing chat-analysis dashboard pipeline. The
server must provision both LIVE and VOD analysis jobs before Kafka events are published, reject
viewer measurements that cannot belong to a LIVE job, transition correlated DLT failures to
`FAILED`, and fail inactive jobs after 30 minutes without analysis activity.

This design extends the completed Tasks 1–9 without changing their aggregation, archive, or
Dashboard HTTP contracts.

## Decisions

- `POST /api/streams/{streamId}/chat-analysis` remains the single job-provisioning boundary.
- A `LIVE` stream provisions a `ChatAnalysisSource.LIVE` job. An `ENDED` stream provisions a
  `ChatAnalysisSource.VOD` job.
- A `SUCCESS` result for the same stream and analysis version is reusable regardless of source.
- Active `QUEUED` or `RUNNING` jobs are reusable only when their source matches the source derived
  from the current stream status.
- Dashboard partial-result visibility is based on the immutable job source, not the mutable stream
  status.
- The timeout is inactivity-based: 30 minutes without a successful analysis activity update.
- The watchdog scans once per minute. The timeout duration is fixed at 30 minutes for this scope.
- DLT and timeout failure reasons are sanitized stable codes. Exception messages, payloads,
  credentials, and stack traces are never stored in `error_message`.

## Job Provisioning

### Source selection

`ChatAnalysisRequestService` derives the requested source while holding the existing pessimistic
stream lock:

| Stream status | Requested source |
|---|---|
| `LIVE` | `LIVE` |
| `ENDED` | `VOD` |

No additional public or internal endpoint is introduced. A live chat collector must call the
existing request endpoint and obtain its `analysisRunId` before publishing `START`, `CHAT`, `END`,
or viewer events.

### Reuse order

The service resolves reusable jobs in this order:

1. Newest `SUCCESS` for the stream and configured analysis version, regardless of source.
2. Newest `RUNNING` for the requested source.
3. Newest `QUEUED` for the requested source.
4. Otherwise create a new job with the requested source.

`FAILED` jobs are never reused. This preserves the existing successful-result reuse rule while
preventing an active LIVE job from being returned as an active VOD analysis, or vice versa.

New jobs initialize `lastActivityAt` with the injected UTC `Clock`. The response status remains
`202 Accepted` for active/new jobs and `200 OK` for a reused successful result.

## Activity and Timeout Model

### Persisted activity time

Add `last_activity_at` to `chat_analysis_jobs` in a new Flyway migration. Existing rows are
backfilled from `updated_at`, then the column becomes non-null. `ChatAnalysisJob` exposes a single
domain method:

```java
public void markActivity(Instant activityAt)
```

Activity time is monotonic: an older replay must not move it backwards.

The following successfully validated deliveries mark activity inside the same job-locking
transaction:

- chat metric snapshot projection;
- chat summary snapshot projection;
- LIVE viewer-count projection.

Creation initializes activity. DLT failure and watchdog failure terminate the job instead of
marking activity. Raw archive writes do not independently extend the analysis timeout because the
topology/projector path is the authoritative analysis-progress path.

### Watchdog

`ChatAnalysisWatchdog` runs every minute with scheduling enabled. In one transaction it obtains
pessimistic write locks for jobs that satisfy both conditions:

- status is `QUEUED` or `RUNNING`;
- `lastActivityAt <= now - 30 minutes`.

After acquiring each lock, it rechecks status and activity against the same cutoff. A still-stale
job transitions to `FAILED` with:

```text
error_message = "analysis_timeout"
finished_at = now
```

The inclusive boundary means exactly 30 minutes without activity is timed out. Projectors and the
watchdog serialize on the same job row, so either fresh activity commits first and prevents the
timeout, or the timeout commits first and the existing terminal-job guard ignores the late
snapshot.

Multiple application instances may run the watchdog. Row locks and terminal-state rechecks make
the operation idempotent; no separate leader election is introduced.

## Viewer Event Contract

`ViewerCountEvent` validates at construction/deserialization time:

- `eventId` is non-null and nonblank;
- `analysisRunId` and `streamId` are non-null;
- `measuredAt`, `elapsedSeconds`, and `viewerCount` are nonnegative.

`ViewerCountProjector` retains its pessimistic job lookup and stream-ID match, then additionally
requires `job.source == LIVE`. A VOD viewer event throws before any read-model row or activity
update is written. Successful replacement remains idempotent by `(analysis_job_id,
offset_seconds)` and marks job activity in the same transaction.

The Dashboard viewer endpoint continues to return an empty array for VOD jobs as defense in depth,
but invalid VOD viewer rows must no longer be creatable through the projector.

## DLT Failure Lifecycle

The existing Kafka Streams exception handler continues to publish the raw key and value to the
configured chat-analysis DLT without logging payloads.

A new Spring Kafka DLT listener consumes both the DLT key and value as raw bytes. It uses a
dedicated `byte[]`/`byte[]` listener container factory so neither malformed JSON nor a malformed
key is deserialized before the listener can apply the failure policy. The listener accepts only an
exact 16-byte UUID key and decodes it locally. In a transaction it:

1. looks up and locks the `ChatAnalysisJob` by the UUID key;
2. returns without mutation when the job is already `SUCCESS` or `FAILED`;
3. otherwise transitions it to `FAILED` with `error_message = "chat_event_dlt"` and
   `finished_at = clock.instant()`.

If the raw key is missing, cannot be decoded as a UUID, or references no job, the listener emits a
metadata-only warning and does not create a job. It never logs the DLT value, exception body,
credentials, or user identifiers.

Once DLT failure commits, existing projector terminal guards prevent later metric or summary
snapshots from reviving the job or marking incomplete results successful.

## Dashboard Semantics

Job selection continues to prefer the configured version's newest `SUCCESS`, then the newest
current-version job. Partial metrics are readable only when:

```text
job.source == LIVE && job.status == RUNNING
```

The current `Stream.status` does not decide partial visibility. This allows a LIVE job to finish
processing after the stream row changes to `ENDED`, while a VOD job can never expose partial
metrics merely because the stream status was stale or changed concurrently.

`FAILED` jobs remain visible through the existing status/progress response without exposing the
stored failure reason or stack details.

## Components and Files

Expected production changes are limited to the stream domain and scheduling configuration:

- new Flyway migration for `last_activity_at`;
- `ChatAnalysisJob` activity state and methods;
- source-aware request/repository lookup;
- source-based Dashboard partial visibility;
- `ViewerCountEvent` validation and LIVE-only projector rule;
- typed raw DLT consumer configuration and failure listener/service;
- watchdog service, repository lock query, and scheduling enablement.

Existing topology aggregation, Parquet schema, object keys, archive acknowledgment behavior,
security response formats, and public endpoint paths are unchanged.

## Testing Strategy

Implementation follows test-first development.

### Job provisioning tests

- LIVE stream creates a LIVE job.
- ENDED stream creates a VOD job.
- SUCCESS is reused across source changes.
- active jobs are reused only for a matching source.
- FAILED jobs remain non-reusable.
- concurrent requests retain one active job per stream/version/source.

### Dashboard tests

- LIVE job partial metrics remain readable after the stream becomes ENDED.
- VOD job partial metrics remain hidden even if the stream is LIVE.
- SUCCESS selection and ownership behavior remain unchanged.

### Viewer tests

- each invalid field is rejected independently;
- negative measurement values are rejected;
- VOD job events create no viewer row and do not update activity;
- LIVE replacement remains idempotent and updates activity monotonically.

### DLT tests

- correlated active jobs transition to `FAILED` with the sanitized code;
- terminal jobs are unchanged;
- missing jobs and unusable keys do not create state or expose payloads;
- later metric/summary projection cannot revive a DLT-failed job;
- listener factory consumes UUID keys and raw byte values.

### Watchdog tests

- `QUEUED` and `RUNNING` jobs below 30 minutes remain active;
- exactly 30 minutes of inactivity transitions to `FAILED`;
- `SUCCESS` and `FAILED` jobs are unchanged;
- recent metric, summary, or LIVE viewer activity resets the deadline;
- out-of-order replay cannot move activity backwards;
- a watchdog/projector race is serialized by the job lock.

### Regression verification

- focused lifecycle, projector, request, Dashboard, Kafka configuration, and watchdog tests;
- full `./gradlew test --rerun-tasks` with zero failures and errors;
- whitespace and secret scans;
- independent task review and full-branch review.

## Operational Follow-ups

Before production deployment, run Flyway migrations and pessimistic-lock concurrency tests against
real PostgreSQL. Verify the scheduler in a multi-instance staging deployment and monitor counts of
`chat_event_dlt` and `analysis_timeout` failures. These checks do not change the 30-minute policy.

## Non-goals

- No configurable timeout duration or per-source timeout in this iteration.
- No retry UI, manual retry endpoint, or automatic retry of `FAILED` jobs.
- No leader election for the watchdog.
- No new Kafka event envelope or Parquet field.
- No changes to OAuth, clips, user schema, or unrelated domain code.
