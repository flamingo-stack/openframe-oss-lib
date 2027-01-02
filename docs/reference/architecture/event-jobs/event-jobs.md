# Event Jobs

The Event Jobs module provides scheduled, resumable maintenance jobs for OpenFrame's event-publishing and projection infrastructure. It coordinates MongoDB-backed job state, distributed locking, bounded job ticks, progress tracking, metrics, and graceful shutdown.

The module is published as `com.openframe.oss:openframe-event-jobs` at version `7.3.41`. It is intended for services that enable event processing and event publishing, particularly the service that owns scheduled event maintenance.

## Purpose and Scope

Event Jobs addresses three operational problems in an event-driven service:

- **Backfill**: replay or publish historical aggregate data through the configured publishing pipeline.
- **Reconciliation**: compare enabled projections with their source data and repair missing or inconsistent projected items.
- **Projection tasks**: execute large projection updates in resumable batches rather than processing the entire workload in one request or transaction.

The module does not define aggregate types or projections itself. It discovers them from the publishing registry and uses the publishing topic configuration to determine which aggregate types are active.

## Architecture Overview

`EventJobsAutoConfiguration` is the entry point. When `openframe.events.enabled` is true, it enables Mongo repositories, registers job properties, imports the three job configurations, and creates the shared lock, service, ticker, and shutdown beans.

```mermaid
flowchart TD
    Properties["Job Properties"] --> AutoConfig["Event Jobs Auto Configuration"]
    AutoConfig --> Lock["Event Job Lock"]
    AutoConfig --> Service["Event Job Service"]
    AutoConfig --> Ticker["Event Job Ticker"]
    AutoConfig --> Shutdown["Event Job Shutdown"]
    AutoConfig --> Backfill["Backfill Configuration"]
    AutoConfig --> Reconciliation["Reconciliation Configuration"]
    AutoConfig --> ProjectionTasks["Projection Task Configuration"]
    Lock --> BackfillJob["Backfill Job"]
    Lock --> ReconciliationJob["Reconciliation Job"]
    Lock --> ProjectionTaskJob["Projection Task Job"]
    Service --> Ticker
    Shutdown --> Ticker
    Backfill --> BackfillJob
    Reconciliation --> ReconciliationJob
    ProjectionTasks --> ProjectionTaskJob
    Registry["Aggregate Specification Registry"] --> Backfill
    Registry --> Reconciliation
    Registry --> ProjectionTasks
    Topics["Published Aggregate Topics"] --> Backfill
    Topics --> Reconciliation
    Mongo["MongoDB Job State"] --> Service
    Mongo --> Indexes["Startup Index Initializers"]
```

## Activation and Lifecycle

The module is conditionally active:

1. Spring evaluates `openframe.events.enabled`.
2. If the property is enabled, `EventJobsAutoConfiguration` registers the module's repositories and configuration properties.
3. Mongo-backed index initializers run during the Spring lifecycle at phase `0`, before the first job tick.
4. Job configurations create runners, services, metrics, and scheduler-facing job objects.
5. The shared ticker performs bounded work and persists progress between ticks.
6. `EventJobShutdown` coordinates termination so a running process can stop without treating an interrupted job as successfully completed.

Backfill additionally requires `spring.data.mongodb.enabled` because it writes through the event-publishing outbox and depends on Mongo-backed state.

```mermaid
stateDiagram-v2
    [*] --> Disabled
    Disabled --> Starting: events enabled
    Starting --> IndexesReady: Mongo indexes created
    IndexesReady --> Idle: job beans initialized
    Idle --> Running: scheduler acquires lock
    Running --> Paused: configured pause
    Paused --> Running: next tick
    Running --> Completed: progress reaches terminal state
    Running --> Failed: failure limit reached
    Running --> Stopping: shutdown requested
    Stopping --> Stopped: ticker exits
    Completed --> Idle
    Failed --> Idle
    Stopped --> [*]
```

## Sub-Modules

The implementation is organized around shared job mechanics and three job families:

- [Configuration](configuration.md) — activation conditions, shared beans, repository enabling, property registration, and module imports.
- [Event Jobs Core](event_jobs_core.md) — progress contracts and MongoDB indexing for durable run history.
- [Backfill](backfill.md) — Mongo-backed historical event backfill and its startup checks.
- [Reconciliation](reconciliation.md) — projection consistency checks for enabled published aggregate types.
- [Projection Tasks](projection_tasks.md) — resumable large-update work across registered projections.

## Shared Job Model

Every job family uses the same conceptual execution model:

- A persisted run or task document implements `EventJobProgress`.
- `EventJobBatch` represents one bounded unit of work and returns the updated progress document.
- `EventJobSettings` supplies the lock duration, pause between ticks, and maximum failure count.
- `EventJobTicker` repeatedly loads work, applies a batch, saves progress, and stops when the progress status is terminal or the shutdown component requests termination.
- `EventJobLock` prevents overlapping executions across service instances through the configured ShedLock `LockProvider`.

This design makes jobs restartable. A process can stop after a completed batch, and the next execution can continue from the persisted last identifier rather than restarting the entire operation.

## Backfill Flow

Backfill is assembled only when MongoDB support is enabled. `BackfillConfiguration` creates the runner, service, metrics, startup check, and scheduled backfill job. The runner receives `PublishedAggregates`, so historical records are sent through the same aggregate-publishing abstractions used for normal event publication.

```mermaid
sequenceDiagram
    participant Scheduler as "Backfill Scheduler"
    participant Lock as "Event Job Lock"
    participant Service as "Backfill Service"
    participant Runner as "Backfill Runner"
    participant Published as "Published Aggregates"
    participant Ticker as "Event Job Ticker"
    participant Mongo as "MongoDB"

    Scheduler->>Lock: Acquire distributed lock
    Lock-->>Scheduler: Lock granted
    Scheduler->>Service: Start or resume backfill
    Service->>Runner: Run bounded work
    Runner->>Mongo: Load persisted progress
    Runner->>Published: Publish aggregate batch
    Published-->>Runner: Batch result
    Runner->>Mongo: Save progress and status
    Runner->>Ticker: Continue when work remains
    Ticker-->>Service: Pause or finish
```

The startup check receives the aggregate registry and published-topic configuration. This allows startup validation to detect incompatible backfill settings before a run proceeds.

## Reconciliation Flow

Reconciliation is scoped to projections belonging to aggregate types that are currently publishing. `ReconciliationConfiguration` filters the aggregate registry using `PublishedAggregateTopics.isPublishing(type)`. Disabled types are deliberately excluded because their projection copies are not considered active reconciliation targets.

For the enabled types, the configuration creates:

- `ProjectedItemRepository` for projected-item access.
- `ReconciliationMetrics` for projection-specific measurements.
- `ReconciliationRunner` for resumable comparison and repair work.
- `ReconciliationService` for lifecycle-level orchestration.
- `ReconciliationJob` for scheduled execution under `EventJobLock`.

```mermaid
flowchart LR
    Registry["Aggregate Specification Registry"] --> Types["Aggregate Types"]
    Topics["Published Aggregate Topics"] --> Filter["Enabled Type Filter"]
    Types --> Filter
    Filter --> Projections["Enabled Projections"]
    Projections --> Runner["Reconciliation Runner"]
    Runner --> Repository["Projected Item Repository"]
    Runner --> Published["Published Aggregates"]
    Runner --> Metrics["Reconciliation Metrics"]
    Job["Reconciliation Job"] --> Runner
    Lock["Event Job Lock"] --> Job
```

## Projection Task Flow

Projection tasks handle large updates for every projection exposed by the aggregate specification registry. The task configuration builds envelopes from the registry, persists task state through `ProjectionTaskRepository`, and creates a dedicated ticker inside `ProjectionTaskRunner`.

The dedicated ticker is intentional: the module keeps the `EventJobTicker<EventJob>` bean as the ticker for event-job runs, while projection tasks use a ticker parameterized for `ProjectionTask` progress documents.

```mermaid
flowchart TD
    Registry["Aggregate Specification Registry"] --> Envelopes["Projection Task Envelopes"]
    Registry --> ProjectionList["All Registered Projections"]
    Envelopes --> TaskService["Projection Task Service"]
    TaskRepository["Projection Task Repository"] --> TaskService
    TaskService --> TaskTicker["Projection Task Ticker"]
    TaskTicker --> TaskRunner["Projection Task Runner"]
    ProjectionList --> TaskRunner
    TaskRunner --> TaskMetrics["Projection Task Metrics"]
    TaskJob["Projection Task Job"] --> TaskRunner
    TaskJob --> TaskService
    Lock["Event Job Lock"] --> TaskJob
```

## Persistence and Indexes

The module explicitly creates MongoDB indexes because automatic index creation is disabled by default in the surrounding persistence setup.

### Event Job Run Index

`EventJobRunIndexInitializer` creates `event_job_runs_jobId_startedAt`, sorted by job identifier ascending and start time descending. The index supports locating the newest run for a job while retaining the complete run history.

### Projection Task Indexes

`ProjectionTaskIndexInitializer` creates two indexes:

- `event_projection_tasks_key_open_unique`: a unique, partial index over the task key for documents whose `current` flag is true. It enforces one current run per source and makes duplicate submissions fail deterministically.
- `event_projection_tasks_status_projection_startedAt`: an index over status, projection, and start time. It supports discovery of running tasks and projection-level metrics.

Both initializers implement `SmartLifecycle`, report phase `0`, and mark themselves running only after the index creation calls complete.

## Concurrency and Failure Handling

The module combines distributed locking with persisted progress:

- `EventJobLock` uses the application-provided ShedLock `LockProvider` and a UTC clock.
- Each scheduler-facing job receives the same lock abstraction, avoiding overlapping work across instances.
- The ticker uses job settings for the maximum lock duration and pause interval.
- Progress exposes a run identifier, last processed identifier, status, and failure count.
- A job can stop after reaching its configured failure limit rather than retrying indefinitely.
- The shutdown component is shared by event-job runs and is also passed to the projection-task runner.

The lock is deliberately represented by `EventJobLock`, not by a generic `LockingTaskExecutor` bean. This preserves the service's existing ShedLock configuration and keeps Event Jobs' locking behavior local to its scheduled operations.

## Observability

Backfill and reconciliation each expose a metrics component. Projection tasks expose `ProjectionTaskMetrics` for all projections returned by the aggregate registry. The metric components are created with Micrometer's `MeterRegistry` and receive the relevant projection or topic selections, allowing measurements to be partitioned by the work the service has enabled.

The index initializers log the names of indexes they ensure at debug level. This is useful when diagnosing startup ordering or MongoDB permission problems.

## Dependencies and Integration Boundaries

Event Jobs integrates with the following repository abstractions:

- **Event publishing**: `AggregateSpecRegistry`, `PublishedAggregates`, `PublishedAggregateTopics`, and `Projection` provide aggregate and projection metadata and publication operations.
- **MongoDB persistence**: Spring Data MongoDB repositories and `MongoOperations` persist job runs, projection tasks, and indexes.
- **Distributed coordination**: ShedLock supplies the `LockProvider` used by `EventJobLock`.
- **Scheduling and lifecycle**: Spring Boot auto-configuration, configuration properties, `SmartLifecycle`, and scheduler-facing job classes assemble the runtime.
- **Metrics**: Micrometer supplies the registry used by backfill, reconciliation, and projection-task metrics.

The module is consumed as part of the broader OpenFrame OSS Library release and is one of the published Maven artifacts at version `7.3.41`.

## Operational Considerations

- Set `openframe.events.enabled` explicitly in services that should run event maintenance. If it is false or absent, the auto-configuration does not activate.
- Ensure MongoDB is available before enabling backfill, because backfill configuration is conditional on `spring.data.mongodb.enabled`.
- Use a shared ShedLock provider when multiple service instances may schedule the same job. Otherwise, distributed execution guarantees cannot be provided.
- Review the lock duration, pause, and maximum failure settings for each job family before production use.
- Monitor the backfill, reconciliation, and projection-task metrics together with MongoDB index-creation logs.
- Treat persisted run and task documents as operational history. The event-job run index is designed to retain history rather than delete completed runs.
