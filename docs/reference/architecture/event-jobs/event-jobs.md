# Event Jobs

The Event Jobs module provides scheduled, resumable maintenance workflows for event-driven projections. It coordinates event backfills, projection reconciliation, and large projection updates while preserving progress in MongoDB and preventing concurrent execution with distributed locks.

The module is published as `com.openframe.oss:openframe-event-jobs:7.3.41`. It is enabled by the `openframe.events.enabled` Boolean property and is intended for the service that owns event publishing and projection processing.

## Purpose and Scope

Event Jobs addresses three operational needs:

- **Backfill:** republish historical aggregate events through the publishing pipeline.
- **Reconciliation:** compare enabled projections with their source aggregates and repair projection state when required.
- **Projection Tasks:** process large updates for every projection registered by the service.

The module supplies configuration, job orchestration, scheduling integration, MongoDB repositories, progress tracking, metrics, and startup index initialization. The actual aggregate and projection definitions come from the publishing registry supplied by the host application.

## Architecture Overview

```mermaid
flowchart TD
    Properties["Job Properties"] --> AutoConfig["Event Jobs Auto-Configuration"]
    AutoConfig --> Lock["Distributed Event Job Lock"]
    AutoConfig --> Ticker["Event Job Ticker"]
    AutoConfig --> Backfill["Backfill Configuration"]
    AutoConfig --> Reconcile["Reconciliation Configuration"]
    AutoConfig --> Projection["Projection Task Configuration"]
    Backfill --> BackfillJob["Event Backfill Job"]
    Reconcile --> ReconcileJob["Reconciliation Job"]
    Projection --> ProjectionJob["Projection Task Job"]
    BackfillJob --> EventService["Event Job Service"]
    ReconcileJob --> EventService
    ProjectionJob --> TaskService["Projection Task Service"]
    EventService --> EventRuns[("Event Job Runs")]
    TaskService --> ProjectionRuns[("Projection Task Runs")]
    BackfillJob --> Publisher["Published Aggregate Publisher"]
    ReconcileJob --> Registry["Aggregate Spec Registry"]
    ProjectionJob --> Registry
    Publisher --> Outbox[("Publishing Outbox")]
```

`EventJobsAutoConfiguration` is the integration point. When enabled, it imports the three job configurations, enables MongoDB repositories, registers configuration properties, creates the shared lock and event-job ticker, and initializes indexes before the first scheduled work begins.

## Activation and Bean Lifecycle

The module is guarded by `openframe.events.enabled`. If the property is false or absent, the auto-configuration does not create the event-job infrastructure.

The backfill configuration has an additional `spring.data.mongodb.enabled` condition because it persists job state and writes historical events through the publishing outbox. Reconciliation and projection-task configuration are imported by the main auto-configuration and use the host service's aggregate and projection registry.

The auto-configuration runs after the publishing aggregate and outbox auto-configurations. This ordering ensures that published aggregate metadata and outbox infrastructure are available before job components are constructed.

The source configuration is [`EventJobsAutoConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/EventJobsAutoConfiguration.java).

## Core Scheduling Model

Every job tick uses a common progress and settings contract:

- `EventJobProgress` exposes the persisted status, run identifier, last processed identifier, and failure count.
- `EventJobSettings` exposes the lock duration, pause interval, and maximum failure count used by a job's scheduling policy.
- `EventJobBatch` represents one unit of work. Its `next` operation receives the current progress document, performs a batch, saves progress, and returns the saved document.
- `EventJobTicker` coordinates repeated batches and stops or pauses according to the persisted state and configured limits.
- `EventJobShutdown` allows in-flight workers to stop cleanly during application shutdown.

The shared ticker is registered for `EventJob` runs. Projection tasks create their own ticker inside `ProjectionTaskConfiguration`; this avoids registering a second Spring bean of the same generic type while still reusing the same shutdown lifecycle.

```mermaid
sequenceDiagram
    participant Scheduler as "Scheduled Job"
    participant Lock as "Event Job Lock"
    participant Ticker as "Event Job Ticker"
    participant Service as "Job Service"
    participant Mongo as "MongoDB"

    Scheduler->>Lock: Acquire distributed lock
    Lock-->>Scheduler: Lock granted
    Scheduler->>Ticker: Start or resume run
    Ticker->>Service: Read current progress
    Service->>Mongo: Load run document
    Mongo-->>Service: Progress document
    loop Until complete or paused
        Ticker->>Service: Execute next batch
        Service->>Mongo: Save status and cursor
        Mongo-->>Service: Saved progress
    end
    Ticker-->>Scheduler: Return final status
    Scheduler->>Lock: Release lock
```

## Event Backfill

Backfill republishes historical events for registered published aggregates. `BackfillConfiguration` creates the following collaborators:

- `EventBackfillRunner` executes batches through the shared event-job service and ticker.
- `EventBackfillService` coordinates the operation and provides a clock-based service boundary.
- `EventBackfillMetrics` records operational measurements for backfill runs.
- `BackfillRunsStartupCheck` validates configured backfill runs against the aggregate specification registry and published topic catalog.
- `EventBackfillJob` is the scheduled entry point and uses `EventJobLock` to prevent overlapping runs.

Backfill receives `PublishedAggregates`, so it works from the host application's registered aggregate definitions rather than from a hard-coded list of event types. Its publishing path uses the event-publishing module's outbox integration, preserving the same delivery mechanism as normal aggregate changes.

The source configuration is [`BackfillConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/backfill/config/BackfillConfiguration.java).

## Projection Reconciliation

Reconciliation checks projection copies for aggregate types that are currently publishing. `ReconciliationConfiguration` builds the enabled projection list by iterating over the `AggregateSpecRegistry` and retaining only types for which `PublishedAggregateTopics.isPublishing(type)` returns true.

This filtering is important: a disabled type has no active published projections, so its aspect-owned copies are not treated as reconciliation targets.

The reconciliation pipeline contains:

- `ProjectedItemRepository` for locating projected state.
- `ReconciliationRunner` for resumable batches and progress handling.
- `ReconciliationService` for the service-level operation boundary.
- `ReconciliationMetrics` for measurements scoped to enabled projections.
- `ReconciliationJob` as the scheduled, lock-protected entry point.

The configuration also receives `PublishedAggregates`, allowing repairs to use the same published aggregate model as backfill. The source configuration is [`ReconciliationConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/reconciliation/config/ReconciliationConfiguration.java).

## Projection Tasks

Projection tasks handle large updates across every projection in the aggregate specification registry. `ProjectionTaskConfiguration` creates:

- `ProjectionTaskEnvelopes`, which derives task envelopes from registered aggregate specifications.
- `ProjectionTaskService`, which persists task progress and uses a UTC clock.
- `ProjectionTaskMetrics`, which tracks task activity for all registered projections.
- `ProjectionTaskRunner`, which runs projection batches with a private `EventJobTicker<ProjectionTask>`.
- `ProjectionTaskJob`, which schedules and lock-protects projection task execution.

Unlike reconciliation, projection-task metrics and execution use `specRegistry.projections()` directly. They therefore cover every projection known to the host service, while reconciliation narrows its work to types with publishing enabled.

The source configuration is [`ProjectionTaskConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/task/config/ProjectionTaskConfiguration.java).

## MongoDB Persistence and Indexes

The module explicitly creates its indexes because MongoDB auto-index creation is disabled by default in the surrounding persistence configuration. Both initializers implement `SmartLifecycle`, use phase `0`, and run during context startup before the first event or scheduled tick.

### Event Job Run Index

`EventJobRunIndexInitializer` creates `event_job_runs_jobId_startedAt` on `EventJob` documents:

- `jobId` ascending
- `startedAt` descending

The ordering makes the newest run for a job efficient to locate while retaining historical runs indefinitely for job history.

The source initializer is [`EventJobRunIndexInitializer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/persistence/EventJobRunIndexInitializer.java).

### Projection Task Indexes

`ProjectionTaskIndexInitializer` creates two indexes on `ProjectionTask` documents:

- `event_projection_tasks_key_open_unique`: a unique partial index on `key` for documents where `current` is true. This permits only one current run for a source and projection and causes duplicate submissions to fail safely at insertion time.
- `event_projection_tasks_status_projection_startedAt`: a compound index on `status`, `projection`, and `startedAt`. It supports finding running work and collecting running-task metrics by projection.

The source initializer is [`ProjectionTaskIndexInitializer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/task/persistence/ProjectionTaskIndexInitializer.java).

```mermaid
flowchart LR
    Startup["Application Context Refresh"] --> RunIndex["Create Event Job Run Index"]
    Startup --> TaskIndexes["Create Projection Task Indexes"]
    RunIndex --> Ready["Scheduling Ready"]
    TaskIndexes --> Ready
    Ready --> Historical["Retain Historical Runs"]
    Ready --> Current["Enforce One Current Task"]
```

## Concurrency and Failure Handling

`EventJobLock` is constructed from the host application's ShedLock `LockProvider`, but it is intentionally not registered as a `LockingTaskExecutor`. This keeps the service's existing ShedLock setup independent while giving Event Jobs a dedicated lock abstraction.

Each job's settings provide:

- `lockAtMostFor`, which bounds ownership of a distributed lock.
- `pause`, which controls spacing between work cycles.
- `maxFailures`, which limits repeated failures before the run is stopped or marked according to the job service's policy.

The persisted `lastId` cursor and failure count allow a run to resume from its last saved batch rather than restarting the entire workload. The shutdown component is shared by event runs and projection-task runners so application termination can interrupt scheduled processing consistently.

## Configuration Responsibilities

The module enables these property groups:

- `EventBackfillProperties` for backfill scheduling, limits, and run selection.
- `ReconciliationProperties` for reconciliation scheduling, limits, and run selection.
- `ProjectionTaskProperties` for large projection-task scheduling and limits.

The exact property names and defaults are defined by the corresponding configuration-properties classes in the module. Operators should enable the module only in the service that has MongoDB, the publishing registry, and the required scheduling and lock infrastructure.

## Metrics and Observability

Backfill, reconciliation, and projection tasks each have a dedicated metrics component. Metrics are initialized from the active aggregate or projection registry, which keeps measurements aligned with the work the host service can actually perform.

Useful operational signals include:

- Current and historical job status.
- Progress cursor and run identifier.
- Failure count and configured failure ceiling.
- Running projection tasks grouped by projection.
- Backfill and reconciliation activity by published aggregate or projection.
- Startup index creation messages at debug level.

## Dependency Boundaries

Event Jobs assembles capabilities from neighboring library modules:

- **Event Publishing:** `AggregateSpecAutoConfiguration`, `OutboxAutoConfiguration`, `PublishedAggregates`, `PublishedAggregateTopics`, and `AggregateSpecRegistry` provide aggregate metadata and the outbox-backed publishing path.
- **Mongo Persistence:** Spring Data MongoDB supplies repositories, `MongoOperations`, and index creation.
- **Scheduling and Locking:** Spring scheduling is expected in the host service, while ShedLock supplies the `LockProvider` used by `EventJobLock`.
- **Metrics:** Micrometer's `MeterRegistry` is used by backfill, reconciliation, and projection-task metrics.

The module is published in the OpenFrame OSS Library at version `7.3.41`. The repository currently records OpenFrame OSS Tenant as a downstream Maven consumer of related OpenFrame libraries, but deployment-specific scheduling and property choices remain the responsibility of the consuming service.

## Operational Flow Summary

```mermaid
flowchart TD
    Enable["openframe.events.enabled"] --> Configure["Load Job Configurations"]
    Configure --> CheckMongo{{"MongoDB Enabled?"}}
    CheckMongo -->|"Yes"| BackfillReady["Enable Backfill"]
    CheckMongo -->|"No"| OtherJobs["Keep Reconciliation and Projection Configuration"]
    BackfillReady --> Registry["Inspect Aggregate and Projection Registry"]
    OtherJobs --> Registry
    Registry --> LockWork["Acquire ShedLock-backed Job Lock"]
    LockWork --> Batch["Process One Resumable Batch"]
    Batch --> Persist["Persist Cursor, Status, and Failure Count"]
    Persist --> More{{"More Work?"}}
    More -->|"Yes"| Batch
    More -->|"No"| Complete["Complete Run"]
```

## Source Components

The documented core components are defined in the following files:

- [`EventJobsAutoConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/EventJobsAutoConfiguration.java)
- [`BackfillConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/backfill/config/BackfillConfiguration.java)
- [`EventJobBatch`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/service/EventJobBatch.java)
- [`EventJobProgress`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/service/EventJobProgress.java)
- [`EventJobSettings`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/service/EventJobSettings.java)
- [`EventJobRunIndexInitializer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/core/persistence/EventJobRunIndexInitializer.java)
- [`ReconciliationConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/reconciliation/config/ReconciliationConfiguration.java)
- [`ProjectionTaskConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/task/config/ProjectionTaskConfiguration.java)
- [`ProjectionTaskIndexInitializer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/task/persistence/ProjectionTaskIndexInitializer.java)
