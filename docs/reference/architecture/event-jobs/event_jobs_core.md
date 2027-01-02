# Event Jobs Core

Event Jobs Core provides the small set of contracts and persistence lifecycle support shared by OpenFrame event jobs. It describes how a job reports progress, how one batch advances that progress, how runtime settings are supplied, and how MongoDB is prepared to locate the newest run for a job.

This module is the core child of the Event Jobs module. The surrounding Event Jobs package supplies job-specific configuration and runners, while Event Jobs Core supplies the reusable primitives those runners depend on.

## Scope

The documented core components are:

- `EventJobProgress`, the read model consumed by job scheduling logic.
- `EventJobBatch`, the functional contract for advancing one batch.
- `EventJobSettings`, the common timing and failure policy.
- `EventJobRunIndexInitializer`, the Spring lifecycle component that creates the newest-run MongoDB index.

The implementation is intentionally compact. Job-specific behavior, including backfill, reconciliation, and projection-task configuration, belongs to neighboring Event Jobs components rather than to these contracts.

## Architecture Overview

Event Jobs Core separates job execution policy from job-specific work. A runner can read a progress document through `EventJobProgress`, invoke an `EventJobBatch`, and apply the settings from `EventJobSettings`. MongoDB stores the durable run state, and `EventJobRunIndexInitializer` creates the index needed to find the newest run efficiently.

```mermaid
flowchart LR
    Runner["Event Job Runner"] --> Progress["EventJobProgress"]
    Runner --> Batch["EventJobBatch"]
    Runner --> Settings["EventJobSettings"]
    Batch --> RunState["Event Job Run State"]
    RunState --> Mongo["MongoDB event job runs"]
    IndexInitializer["EventJobRunIndexInitializer"] --> Mongo
    Progress -.-> RunState
    Settings -.-> Runner
```

### Component Responsibilities

| Component | Responsibility | Key Boundary |
| --- | --- | --- |
| `EventJobProgress` | Exposes the state needed by a ticker or runner to continue a job | Read-only interface |
| `EventJobBatch` | Performs one unit of work and returns the saved job state | Generic functional interface |
| `EventJobSettings` | Defines lock, pause, and failure limits used during a tick | Read-only configuration interface |
| `EventJobRunIndexInitializer` | Creates the compound MongoDB index for newest-run lookup | Spring `SmartLifecycle` |

## Progress Model

`EventJobProgress` is the common view of a persisted job progress document. It exposes four values:

- `getStatus()` returns the job status as an `EventJobStatus`.
- `getRunId()` identifies the run being processed.
- `getLastId()` identifies the last event or task position recorded by the job.
- `getFailures()` reports the accumulated failure count.

The interface does not mutate state and does not prescribe how the values are persisted. Its purpose is to give scheduling code a stable view that works for different job types. The source comment identifies `event_job_runs` as the run-progress collection and `event_projection_tasks` as the task-progress collection.

```mermaid
flowchart TD
    StoredState["Persisted Progress Document"] --> ProgressView["EventJobProgress"]
    ProgressView --> Status["Status"]
    ProgressView --> RunId["Run ID"]
    ProgressView --> LastId["Last Processed ID"]
    ProgressView --> Failures["Failure Count"]
    Status --> Decision["Runner Scheduling Decision"]
    LastId --> Resume["Resume Position"]
    Failures --> Retry["Failure Policy"]
```

Because `EventJobProgress` returns an `EventJobStatus` rather than defining statuses itself, status semantics remain centralized in the persistence model. Consumers should use the status values exposed by that model instead of duplicating an independent status vocabulary.

## Batch Execution Contract

`EventJobBatch<J>` is a generic, functional interface with one operation:

```java
J next(J job);
```

The type parameter must extend `EventJobProgress`. A batch receives the current job state, performs one unit of work, saves progress as part of that work, and returns the resulting job state. The source contract describes the returned value as no longer `RUNNING` when the batch is done.

This design supports lambda-based or method-reference implementations and keeps the runner independent from the concrete job document type.

```mermaid
sequenceDiagram
    participant Ticker as Event Job Ticker
    participant Batch as EventJobBatch
    participant Store as Job Persistence
    Ticker->>Batch: next(current progress)
    Batch->>Store: Perform work and save progress
    Store-->>Batch: Saved job state
    Batch-->>Ticker: Return updated progress
    Ticker->>Ticker: Apply returned status and failure state
```

### Batch Contract Invariants

A batch implementation should:

1. Accept the current progress object supplied by the runner.
2. Advance work from the recorded position rather than restarting implicitly.
3. Persist progress before returning the updated state.
4. Return a state that accurately reflects whether the batch is still running, complete, paused, or failed according to the job status model.
5. Preserve the run identifier and failure count unless the job's policy intentionally changes them.

The interface itself does not enforce these invariants; they are the behavioral expectations needed for reliable resumption and scheduling.

## Runtime Settings

`EventJobSettings` defines the policy values consumed by each job tick:

| Method | Meaning | Typical Use |
| --- | --- | --- |
| `getLockAtMostFor()` | Maximum duration for a job lock | Prevents a stale worker from holding ownership indefinitely |
| `getPause()` | Pause duration between processing attempts or ticks | Controls scheduling cadence |
| `getMaxFailures()` | Maximum permitted failures | Bounds retry behavior or transitions a job to a terminal failure state |

Both backfill and reconciliation properties are expected to provide these settings. The interface uses `Duration` for time-based values, keeping the policy independent of a particular scheduler implementation.

```mermaid
flowchart TD
    Settings["EventJobSettings"] --> Lock["Lock Duration"]
    Settings --> Pause["Pause Duration"]
    Settings --> MaxFailures["Maximum Failures"]
    Lock --> Tick["Job Tick"]
    Pause --> Tick
    MaxFailures --> Tick
    Tick --> Batch["EventJobBatch"]
```

The interface does not provide defaults or validation. Configuration modules are responsible for binding values and deciding how invalid or missing values are handled.

## MongoDB Index Initialization

`EventJobRunIndexInitializer` implements Spring `SmartLifecycle` and receives a `MongoOperations` instance through constructor injection. Its `start()` method creates this compound index on `EventJob`:

1. `jobId` ascending.
2. `startedAt` descending.
3. The explicit name `event_job_runs_jobId_startedAt`.

The ordering makes the newest run appear first within each job ID group. The initializer therefore supports the lookup of the current or newest run without scanning the complete run history.

```mermaid
flowchart TD
    Context["Spring Context Refresh"] --> Start["EventJobRunIndexInitializer.start()"]
    Start --> Definition["jobId ASC, startedAt DESC"]
    Definition --> Create["MongoOperations.createIndex()"]
    Create --> Ready["Newest Run Lookup Ready"]
    Start --> Running["Set running to true"]
    Stop["stop()"] --> NotRunning["Set running to false"]
```

### Lifecycle Behavior

- `getPhase()` returns `0`, placing initialization in the early lifecycle phase used before the first job tick.
- `start()` creates the index, logs a debug message, and marks the component as running.
- `stop()` marks the component as not running.
- `isRunning()` reports the volatile lifecycle flag.

The explicit index creation is important because MongoDB auto-index creation is disabled by default in the application context. An `@Indexed` annotation alone would not guarantee that this index exists, so the lifecycle initializer creates it directly after context refresh.

### Persistence Characteristics

Run history is retained rather than overwritten. The index is consequently optimized for selecting the newest run per job while preserving historical runs. The index name is a stable operational identifier and should be treated as part of the persistence contract when inspecting or managing MongoDB indexes.

## End-to-End Processing Flow

The following flow shows how the core contracts fit together. It describes the coordination boundary rather than a specific backfill, reconciliation, or projection implementation.

```mermaid
flowchart TD
    Tick["Job Tick Begins"] --> Read["Read EventJobProgress"]
    Read --> Lock["Acquire Job Lock"]
    Lock --> Allowed{{"Can Process?"}}
    Allowed -->|"No"| Pause["Apply Pause Policy"]
    Allowed -->|"Yes"| Batch["Invoke EventJobBatch.next()"]
    Batch --> Save["Save Updated Progress"]
    Save --> Status["Inspect Status and Failures"]
    Status --> Limit{{"Failure Limit Reached?"}}
    Limit -->|"Yes"| Stop["Stop or Mark Failed"]
    Limit -->|"No"| Continue["Schedule Next Tick"]
    Pause --> Continue
```

## Integration Boundaries

Event Jobs Core interacts with the following concerns:

- **Spring lifecycle:** `EventJobRunIndexInitializer` uses `SmartLifecycle` so index creation occurs as part of application startup and can report its running state.
- **MongoDB persistence:** `MongoOperations` creates the index on the `EventJob` document model. The progress interfaces do not couple callers to MongoDB APIs.
- **Job scheduling:** A ticker or equivalent runner reads `EventJobProgress`, applies `EventJobSettings`, and invokes `EventJobBatch`.
- **Job-specific modules:** Backfill, reconciliation, and projection tasks supply concrete settings and batch behavior around these shared contracts.

No HTTP endpoint, message consumer, or public controller is defined by the four core components documented here. Those concerns belong to the consuming Event Jobs configuration and execution layers.

## Extension Guidance

When adding a new event job:

1. Define a progress document or projection that implements `EventJobProgress`.
2. Keep the run identifier and resume position stable across retries.
3. Provide an `EventJobSettings` implementation through the job's configuration layer.
4. Implement the unit of work as an `EventJobBatch` for the concrete progress type.
5. Persist progress before returning from the batch.
6. Ensure the job's run document is covered by the newest-run index strategy, or add a separate index only when its query pattern differs.
7. Verify failure counting and pause behavior against the job's operational requirements.

## Operational Considerations

- **Startup readiness:** Job ticks should not depend on the run index before `EventJobRunIndexInitializer.start()` completes. Its phase is deliberately `0` to initialize the index before the first tick.
- **Index verification:** Confirm that `event_job_runs_jobId_startedAt` exists on the `EventJob` collection when diagnosing slow newest-run lookups.
- **Historical retention:** Because run history is retained, storage growth and retention policy should be handled at the persistence or operations layer.
- **Lock duration:** Set `getLockAtMostFor()` longer than the expected batch duration, while keeping it bounded to allow recovery from abandoned workers.
- **Failure limits:** `getMaxFailures()` should reflect whether a job can safely retry indefinitely or requires operator intervention.
- **Resumption:** `getLastId()` is the resume boundary exposed to the runner. Batch implementations should update it consistently with the work they commit.

## Source References

The implementation sources are available in the repository:

- [`EventJobRunIndexInitializer.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/persistence/EventJobRunIndexInitializer.java)
- [`EventJobBatch.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/service/EventJobBatch.java)
- [`EventJobProgress.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/service/EventJobProgress.java)
- [`EventJobSettings.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/service/EventJobSettings.java)

## Summary

Event Jobs Core establishes the reusable execution vocabulary for event-driven background jobs: progress is observable through `EventJobProgress`, work advances through `EventJobBatch`, timing and failure behavior comes from `EventJobSettings`, and MongoDB is prepared for efficient newest-run lookup by `EventJobRunIndexInitializer`. Job-specific modules can build on these contracts without coupling their processing logic to the scheduler or to direct database query details.
