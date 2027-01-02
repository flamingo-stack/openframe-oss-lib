# Backfill

The Backfill module re-publishes existing aggregate documents so that their current state is available on the configured event topics. It is part of the Event Jobs library and is enabled only when MongoDB support is enabled. A scheduled job processes each configured aggregate type in bounded batches, records durable progress in MongoDB, and uses distributed locking so that only one pod advances a type at a time.

The module is configured by `BackfillConfiguration` and is implemented by the Backfill job, service, runner, metrics, and startup validation components. Its shared run-state and failure behavior come from the Event Jobs core services.

## Purpose and Responsibilities

Backfill addresses the case where aggregate data already exists in MongoDB but corresponding publication events must be rebuilt. Its responsibilities are to:

- Validate configured aggregate types during application startup.
- Start, resume, replace, and complete a named run for each configured type.
- Read aggregate identifiers after the last durable checkpoint.
- Publish the current representation of each aggregate in batches.
- Re-publish documents changed while a batch was being read.
- Persist progress only after a batch has been published.
- Bound work per scheduler tick so that the distributed lock remains valid.
- Record document and failure metrics by aggregate type.
- Isolate failures for one type from processing of other configured types.

Backfill does not enable scheduling globally. The host application must provide the scheduling facility; the module only contributes the scheduled job when its configuration is active.

## Architecture Overview

```mermaid
flowchart TD
    Config["BackfillConfiguration"] --> Properties["EventBackfillProperties"]
    Config --> Job["EventBackfillJob"]
    Config --> Service["EventBackfillService"]
    Config --> Runner["EventBackfillRunner"]
    Config --> Metrics["EventBackfillMetrics"]
    Job --> Lock["EventJobLock"]
    Job --> Service
    Service --> JobService["EventJobService"]
    Service --> Runner
    Runner --> Published["PublishedAggregates"]
    Runner --> Ticker["EventJobTicker"]
    Runner --> Metrics
    JobService --> Mongo["MongoDB event job runs"]
    Published --> Topics["Published aggregate topics"]
    Startup["BackfillRunsStartupCheck"] --> Specs["AggregateSpecRegistry"]
    Startup --> TopicConfig["PublishedAggregateTopics"]
```

`BackfillConfiguration` creates the runtime graph when `spring.data.mongodb.enabled` is true. `EventBackfillJob` is the scheduler boundary, `EventBackfillService` controls run state, and `EventBackfillRunner` performs the batch loop. `EventJobService` persists checkpoints in the `event_job_runs` collection, while `PublishedAggregates` supplies identifiers and publishes aggregate state.

## Spring Configuration

The configuration class is a non-proxy Spring configuration and is conditional on the boolean property `spring.data.mongodb.enabled`. It imports `EventBackfillMetrics`, which allows the metrics component to be created with the application meter registry and aggregate specification registry.

The configuration provides four beans:

| Bean | Role |
| --- | --- |
| `EventBackfillRunner` | Executes bounded batches and handles changed documents. |
| `EventBackfillService` | Validates run state and chooses whether to start, continue, resume, or skip work. |
| `BackfillRunsStartupCheck` | Rejects unknown aggregate types and warns about disabled publication types. |
| `EventBackfillJob` | Runs configured types on a fixed-delay schedule under a distributed lock. |

The service uses `Clock.systemUTC()` for run timestamps. This keeps run lifecycle timestamps consistent with the rest of the Event Jobs persistence model.

## Configuration Properties

Properties use the prefix `openframe.events.jobs.backfill`.

| Property | Default | Description |
| --- | --- | --- |
| `runs` | Empty map | Maps an aggregate type to its run identifier. A new run identifier starts that type from the beginning. |
| `batch-size` | `500` | Maximum number of aggregate identifiers read in one batch. |
| `pause` | `200ms` | Delay between successful batches during one scheduler tick. |
| `lock-at-most-for` | `2m` | Maximum lifetime of the distributed lock for a type. |
| `max-failures` | `3` | Consecutive non-Mongo failures allowed before the run becomes `FAILED`. |
| `poll-interval` | `30s` | Fixed delay between invocations of the scheduled job. |

`runs`, `pause`, and `lock-at-most-for` must be non-null. `batch-size` and `max-failures` must be positive. The run map is intentionally keyed by aggregate type because each type has an independent checkpoint and lock.

A representative configuration is:

```yaml
openframe:
  events:
    jobs:
      backfill:
        runs:
          organizations: initial-rebuild
        batch-size: 500
        pause: 200ms
        lock-at-most-for: 2m
        max-failures: 3
        poll-interval: 30s
```

The aggregate type names in `runs` must exist in the `AggregateSpecRegistry`. A configured type that is not currently enabled for publication is allowed, but the startup check emits a warning and the scheduled execution skips it until its publication topic is enabled.

## Scheduling and Locking

`EventBackfillJob.runAll()` iterates over the configured `runs` map. Each entry is handled independently:

1. The type is converted into a lock and job identifier with the `backfill:` prefix. For example, the `organizations` type uses `backfill:organizations`.
2. `EventJobLock` attempts to acquire the distributed lock for `lock-at-most-for`.
3. If the lock is acquired, the job delegates to `EventBackfillService.backfill`.
4. If the type fails, the exception is logged and the next configured type is still attempted.
5. The next scheduled invocation retries work that was not completed.

The lock has no minimum hold time and expires after the configured maximum duration. The runner deliberately works for approximately half of that duration during a tick, leaving time for lock expiry protection. If a pod dies, another pod can acquire the expired lock and continue from the last saved checkpoint.

```mermaid
sequenceDiagram
    participant Scheduler
    participant Job as EventBackfillJob
    participant Lock as EventJobLock
    participant Service as EventBackfillService
    participant Runner as EventBackfillRunner
    Scheduler->>Job: runAll()
    loop Each configured type
        Job->>Lock: runExclusively(backfill:type)
        Lock->>Service: backfill(type, runId, jobId)
        Service->>Runner: writeBatches(type, job)
        Runner-->>Service: Continue until tick limit or completion
        Lock-->>Job: Release or expire lock
    end
```

## Run Lifecycle

A run is identified by the combination of a job identifier and a configured run identifier. The persisted document identifier is effectively `<jobId>:<runId>`, which prevents two pods from inserting the same run successfully.

The service follows these rules:

- **First observation of a run identifier:** creates a `RUNNING` run with no `lastId` checkpoint.
- **Existing `RUNNING` run:** continues from its saved `lastId`.
- **Existing `FAILED` run:** resumes only when the failure predates the current pod start time. This ensures a failed run is not immediately retried forever by the same pod and gives operators time to deploy a fix or change the run identifier.
- **Existing `DONE` run:** does no work.
- **Existing `REPLACED` run:** does no work.
- **Older configuration:** skips a run when a newer run with the same job identifier already exists. This prevents a pod with stale configuration from overwriting the current run.

Changing a type's run identifier starts that type from the first document. If a newer run starts while an older run is still running, the older run is marked `REPLACED` before the new run is inserted.

```mermaid
stateDiagram-v2
    [*] --> NeverRun
    NeverRun --> Running: New run identifier
    Running --> Running: Batch succeeds
    Running --> Done: No identifiers remain
    Running --> Failed: Failure limit reached
    Failed --> Running: Later pod resumes
    Failed --> Failed: Same pod tries again
    Running --> Replaced: Newer run starts
    Done --> Done: Same run identifier
    Replaced --> Replaced: Stale configuration
```

## Batch Processing

`EventBackfillRunner.writeBatches` delegates iteration to `EventJobTicker`. The ticker runs until one of the following occurs:

- The configured half-lock-duration window is reached.
- The application is stopping.
- The run becomes non-running.
- A batch fails according to the failure policy.
- The runner reaches the end of the aggregate identifiers.

Each batch follows this sequence:

1. Read the current checkpoint from `EventJob.lastId`.
2. Ask `PublishedAggregates.idsAfter` for up to `batch-size` identifiers after that checkpoint.
3. If no identifiers remain, mark the run `DONE`.
4. Call `PublishedAggregates.publishCurrent` for the identifiers.
5. Check for documents changed during the read and publish those documents again when necessary.
6. Save the last identifier and processed count to the `EventJob` document.
7. Record the document metric.
8. Pause before requesting the next batch.

The checkpoint is saved only after publication succeeds. A crash can therefore repeat at most the current batch, rather than skipping data that was read but never published.

```mermaid
flowchart TD
    Start["Load EventJob checkpoint"] --> Read["Read identifiers after lastId"]
    Read --> Empty{{"Identifiers remain?"}}
    Empty -->|"No"| Done["Mark run DONE"]
    Empty -->|"Yes"| Publish["Publish current aggregate state"]
    Publish --> Changed["Find documents changed during the batch"]
    Changed --> Republish["Re-publish changed documents, up to five passes"]
    Republish --> Save["Save lastId and processed count"]
    Save --> Metric["Record document metric"]
    Metric --> Pause["Pause before next batch"]
    Pause --> Read
```

## Concurrent Changes and Republish Protection

A document can be updated after its identifier is read but before the batch is published. The runner handles this race by comparing publication versions through `PublishedAggregates.changedSince` and publishing changed documents again.

The runner makes up to five republish passes. If documents continue changing after those passes, it logs a warning and stops retrying those documents because their normal application writes are expected to publish the newest state. This prevents a constantly changing document from blocking the entire backfill indefinitely.

The publication sequence relies on topic compaction behavior: a write committed while a batch is being read can arrive before the batch's older row, and the later republish ensures the current state remains represented.

## Failure Handling and Recovery

Failure handling is delegated to `EventJobTicker`:

- MongoDB unavailability is logged and does not increment the consecutive failure count. The next tick retries from the last checkpoint.
- Other runtime failures increment `EventJob.failures` and save the error text in `lastError`.
- A successful batch resets the consecutive failure count to zero.
- Once `max-failures` consecutive non-Mongo failures are reached, the run is marked `FAILED` and the failure metric is incremented.
- The scheduler catches a type-level runtime failure so other configured types can still run.
- Optimistic locking indicates that another pod saved a newer copy of the run. The current ticker stops instead of overwriting newer progress.

Because progress is persisted after each successful batch, recovery resumes after `lastId`. A failed run is resumed only by a pod that started after the failure, or by configuring a new run identifier.

## Persistence Model

Backfill uses the shared `EventJob` document stored in the `event_job_runs` MongoDB collection. The fields most relevant to Backfill are:

| Field | Meaning for Backfill |
| --- | --- |
| `id` | Unique run document identifier composed from the job and run identifiers. |
| `jobId` | Stable type-level job key such as `backfill:organizations`. |
| `version` | Optimistic locking version used to reject stale pod updates. |
| `runId` | Operator-controlled identifier for the backfill generation. |
| `status` | `RUNNING`, `DONE`, `FAILED`, or `REPLACED`. |
| `lastId` | Last aggregate identifier whose batch was successfully published. |
| `processed` | Number of aggregate rows processed by the run. |
| `failures` | Consecutive failure count for the current run. |
| `lastError` | Most recent non-Mongo failure description. |
| `startedAt`, `updatedAt`, `finishedAt` | Run lifecycle timestamps. |

The job service finds the newest run for a job identifier, inserts new runs, saves progress, records failures, and finalizes statuses. This shared persistence behavior is also used by other Event Jobs modules, so Backfill follows the same checkpoint and optimistic-locking conventions.

## Metrics

`EventBackfillMetrics` creates counters for every aggregate type known to the `AggregateSpecRegistry`:

| Metric | Tags | Incremented when |
| --- | --- | --- |
| `openframe.events.backfill.documents` | `type` | A batch is successfully persisted after publication. |
| `openframe.events.backfill.failed` | `type` | The ticker marks a run `FAILED` after reaching the consecutive failure limit. |

Counters are created at bean initialization. Consequently, a type must be represented by an aggregate specification for its counters to exist, which is consistent with the startup validation of configured run types.

## Startup Validation

`BackfillRunsStartupCheck` runs after Spring singletons are initialized. It performs two checks:

1. Every key in `openframe.events.jobs.backfill.runs` must be present in `AggregateSpecRegistry.types()`. Unknown types fail application startup with an exception that lists both the invalid names and known types.
2. Every configured type is checked against `PublishedAggregateTopics`. Disabled types generate a warning explaining that the type will run only after `openframe.events.topics.<type>.enabled` is enabled.

This separates configuration errors, which stop startup, from intentional topic disablement, which is safe but causes the corresponding run to be skipped.

## Operational Considerations

- Enable MongoDB support before expecting Backfill beans to exist.
- Use a new run identifier when a complete rebuild is required.
- Keep the lock duration long enough for MongoDB and publication latency, while retaining the runner's half-lock safety window.
- Monitor both counters by `type` and inspect the persisted `EventJob` document when a run is `FAILED`.
- Treat repeated republish warnings as evidence of an aggregate that is changing continuously during the backfill window.
- Do not configure a type that has no aggregate specification; the application will refuse to start.
- A disabled publication topic is not a failed backfill. The service skips it until publication is enabled.

## Source Reference

The Spring wiring for this module is implemented in [`BackfillConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/backfill/config/BackfillConfiguration.java).
