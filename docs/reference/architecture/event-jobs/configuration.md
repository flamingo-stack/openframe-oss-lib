# Configuration

The Configuration module is the Spring Boot auto-configuration entry point for the Event Jobs subsystem. It assembles event-job persistence, distributed locking, progress tracking, shutdown handling, backfill, reconciliation, and projection-task processing into an application context when event jobs are enabled.

This module is a child of the Event Jobs module and is published with the `com.openframe.oss:openframe-event-jobs` library at version `7.3.41`. The implementation is provided by [`EventJobsAutoConfiguration`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/EventJobsAutoConfiguration.java).

## Purpose

The Configuration module coordinates the infrastructure required by event-processing jobs without owning the individual job algorithms. Its responsibilities are to:

- Register the Event Jobs auto-configuration only when `openframe.events.enabled` is true.
- Enable MongoDB repositories for event-job and projection-task state.
- Bind backfill, reconciliation, and projection-task settings from application configuration.
- Import the configuration for backfill, reconciliation, and projection tasks.
- Register MongoDB index initializers for job and projection-task collections.
- Provide shared UTC-clock-based services for job progress and distributed locking.
- Expose a shutdown signal so long-running work can stop cleanly during application shutdown.

The module does not create a `LockProvider` or enable scheduling itself. The hosting service must provide those prerequisites, as well as any scheduling configuration used to invoke the jobs.

## Architecture Overview

`EventJobsAutoConfiguration` is the composition root for the Event Jobs runtime. It creates shared infrastructure first, then makes that infrastructure available to the imported job families.

```mermaid
flowchart TD
    Application["Spring Boot Application"] --> AutoConfig["EventJobsAutoConfiguration"]
    AutoConfig --> Condition{{"openframe.events.enabled?"}}
    Condition -->|"false"| Disabled["Event Jobs beans are not registered"]
    Condition -->|"true"| Infrastructure["Shared Event Job Infrastructure"]
    Infrastructure --> Lock["EventJobLock"]
    Infrastructure --> Service["EventJobService"]
    Infrastructure --> Shutdown["EventJobShutdown"]
    Infrastructure --> Ticker["EventJobTicker<EventJob>"]
    Infrastructure --> Mongo["Mongo Repositories and Index Initializers"]
    AutoConfig --> Backfill["BackfillConfiguration"]
    AutoConfig --> Reconciliation["ReconciliationConfiguration"]
    AutoConfig --> Projection["ProjectionTaskConfiguration"]
    Backfill --> Ticker
    Backfill --> Lock
    Reconciliation --> Ticker
    Reconciliation --> Lock
    Projection --> Ticker
    Projection --> Lock
```

## Activation and Ordering

### Activation Condition

The auto-configuration is guarded by `@ConditionalOnBooleanProperty(name = "openframe.events.enabled")`. The application must explicitly resolve that property to true for this module to contribute its beans.

When the property is false or absent, the Event Jobs configuration does not register its repositories, services, or imported job configurations. This allows applications that include the library but do not run event jobs to avoid creating the associated runtime components.

### Auto-Configuration Ordering

The configuration is declared with `@AutoConfiguration(after = {AggregateSpecAutoConfiguration.class, OutboxAutoConfiguration.class})`. This ordering ensures that aggregate specifications and outbox publishing infrastructure are initialized before Event Jobs configuration is applied.

The imported configurations rely on those upstream capabilities to discover published aggregate types, resolve projections, and perform backfill or reconciliation work.

### Required Host Prerequisites

The hosting application is expected to provide:

- A `LockProvider` implementation for ShedLock-backed distributed execution.
- MongoDB infrastructure suitable for Spring Data Mongo repositories.
- The aggregate specification and publishing infrastructure referenced by the imported configurations.
- Scheduling or another invocation mechanism for the concrete event jobs.

The source comment specifically notes that the host service supplies `@EnableScheduling` and a `LockProvider`. `EventJobsAutoConfiguration` intentionally creates an `EventJobLock` rather than a global `LockingTaskExecutor`, so a service's existing ShedLock setup remains unchanged.

## Registered Beans and Infrastructure

### Event Job Lock

The `eventJobLock` bean creates an `EventJobLock` from the injected `LockProvider` and a UTC `Clock`.

`EventJobLock` wraps ShedLock's `DefaultLockingTaskExecutor`. Its `runExclusively` method creates a lock configuration using the current UTC instant, a job identifier, a maximum lock duration, and zero minimum lock duration. Backfill and reconciliation jobs use this abstraction to ensure that only one pod performs a job at a time.

```java
@Bean
public EventJobLock eventJobLock(LockProvider lockProvider) {
    Clock clock = Clock.systemUTC();
    return new EventJobLock(lockProvider, clock);
}
```

### Event Job Service

The `eventJobService` bean creates the shared progress store for `EventJob` runs. It uses `EventJobRepository` and a UTC `Clock` to:

- Find the newest run for a job, returning a never-run representation when no record exists.
- Detect whether a particular job and run identifier already exists.
- Start a run and replace an older running run when necessary.
- Resume a run.
- Persist batch progress, including the last processed identifier, row counts, and mismatch counts.
- Record failures and finish runs with a terminal status.

The service delegates persistence to MongoDB and centralizes timestamp creation so state transitions use UTC consistently.

### Event Job Shutdown

The `eventJobShutdown` bean registers an `EventJobShutdown` application listener. When Spring publishes `ContextClosedEvent`, the listener sets a volatile stopping flag. Its `isStopping` method also treats an interrupted worker thread as stopping.

The shutdown signal is consumed by tickers and runners to prevent additional work from continuing while the application is closing.

### Event Job Ticker

The `eventJobTicker` bean creates the shared `EventJobTicker<EventJob>` used by ordinary event jobs. It receives the progress store and shutdown signal from the configuration and uses a UTC `Clock`.

A ticker runs batches for at most half of the configured lock duration. It pauses between batches, exits when the job is no longer running, and stops when shutdown begins. Its failure policy is:

1. MongoDB unavailability is logged and retried on a later tick without incrementing the consecutive-failure count.
2. Other runtime failures are recorded through the progress store.
3. The run remains retryable until `maxFailures` consecutive failures are reached.
4. Once the threshold is reached, the run is marked failed and the supplied failure callback is invoked.
5. Optimistic locking failures stop the current ticker because another pod has saved a newer run copy.

Projection tasks create a separate ticker instance inside `ProjectionTaskConfiguration`; they do not replace or duplicate the shared `EventJobTicker<EventJob>` bean.

## Persistence Configuration

### MongoDB Repositories

`@EnableMongoRepositories` scans repository interfaces using `EventJobRepository` and `ProjectionTaskRepository` as package markers. Both repositories use `@ReadPreference("primary")`, making job-state reads consistent with the primary MongoDB node.

`EventJobRepository` supports:

- Finding the newest run for a job by descending start time.
- Testing whether a job and run identifier already exist.
- Standard `MongoRepository` persistence operations for `EventJob` records.

`ProjectionTaskRepository` supports:

- Finding projection tasks by status in start-time order.
- Counting tasks for a projection and status.
- Finding the oldest pending task for a projection.
- Finding and checking the current task for a task key.
- Standard `MongoRepository` persistence operations for `ProjectionTask` records.

### Index Initialization

The auto-configuration imports `EventJobRunIndexInitializer` and `ProjectionTaskIndexInitializer`. These initializers prepare the indexes required by the job and projection-task access patterns. Index setup is part of configuration assembly, so consumers do not need to manually register these indexes when the auto-configuration is active.

## Imported Job Configurations

The auto-configuration imports three specialized configurations. They build on the shared lock, service, ticker, shutdown, MongoDB, and aggregate-publishing infrastructure described above.

### Backfill Configuration

`BackfillConfiguration` is conditional on `spring.data.mongodb.enabled`. When active, it registers the backfill runner, service, startup check, and job.

The backfill flow uses:

- `EventBackfillProperties` for runtime settings.
- `PublishedAggregates` to access published event data.
- `EventJobService` to persist run progress.
- `EventJobTicker<EventJob>` to execute bounded batches.
- `EventJobLock` to prevent duplicate execution across pods.
- `EventBackfillMetrics` for operational measurements.
- Aggregate specifications and published topics for startup validation.

The MongoDB condition is narrower than the top-level event-jobs condition. Event Jobs must be enabled first, and backfill additionally requires the MongoDB feature to be enabled.

### Reconciliation Configuration

`ReconciliationConfiguration` registers metrics, a runner, a service, and a job for checking projected data against published aggregates.

Before constructing reconciliation metrics and jobs, it derives the enabled projection set from aggregate specifications and published topics. A type that is not currently being published is excluded from active reconciliation because its copies are treated as aspect-owned data rather than active projections.

The reconciliation flow uses:

- `ReconciliationProperties` for settings.
- `ProjectedItemRepository` for projected-item access.
- `EventJobService` and `EventJobTicker<EventJob>` for progress and bounded execution.
- `EventJobLock` for cross-pod exclusivity.
- `ReconciliationMetrics` for measurements.
- `AggregateSpecRegistry`, `PublishedAggregateTopics`, and `PublishedAggregates` to discover and compare projections.

### Projection Task Configuration

`ProjectionTaskConfiguration` registers the projection-task envelopes, service, metrics, runner, and job.

The projection-task flow uses:

- `ProjectionTaskProperties` for task execution settings.
- `ProjectionTaskRepository` for task state.
- `AggregateSpecRegistry` to discover projections.
- `ProjectionTaskEnvelopes` to build or interpret projection work envelopes.
- `ProjectionTaskService` to persist task progress.
- `ProjectionTaskMetrics` for observability.
- `EventJobShutdown` to stop work during context shutdown.
- `EventJobLock` to coordinate execution across pods.

The configuration creates an `EventJobTicker<ProjectionTask>` directly inside `projectionTaskRunner`. This is deliberate: the event-job ticker bean remains the only shared bean of type `EventJobTicker<EventJob>`, while projection tasks use a ticker with a different progress-store type.

## Runtime Data Flow

The following flow shows how a scheduled job uses the infrastructure assembled by this module.

```mermaid
sequenceDiagram
    participant Scheduler as Scheduler
    participant Job as Event Job
    participant Lock as EventJobLock
    participant Ticker as EventJobTicker
    participant Service as EventJobService
    participant Mongo as MongoDB
    participant Shutdown as EventJobShutdown

    Scheduler->>Job: Trigger a job run
    Job->>Lock: Acquire a distributed lock
    Lock-->>Job: Lock acquired
    Job->>Service: Find the current run
    Service->>Mongo: Read newest run by job identifier
    Mongo-->>Service: Current run or never-run state
    Job->>Service: Start or resume the run
    Service->>Mongo: Insert or save run state
    Job->>Ticker: Process bounded batches
    loop Until tick limit, completion, or shutdown
        Ticker->>Shutdown: Check stopping state
        Shutdown-->>Ticker: Continue or stop
        Ticker->>Job: Request next batch
        Job->>Service: Save progress
        Service->>Mongo: Persist batch state
        Mongo-->>Service: Updated run
    end
    Ticker-->>Job: Return for next tick or terminal state
    Job->>Lock: Release distributed lock
```

## Lifecycle and Failure Semantics

### Starting a Run

When a job starts, `EventJobService.startRun` checks the newest persisted run. If that run is still running, it is finished with `REPLACED` before the new run is inserted. Concurrent insertion of the same run is expected to be protected by MongoDB uniqueness behavior and can result in a duplicate-key failure for the competing pod.

### Progress Persistence

Each successful batch updates the run through `saveBatch`. The persisted state includes the last processed identifier and batch counters, allowing the next tick to continue from the saved position.

### Failure Handling

The ticker distinguishes temporary MongoDB outages from other runtime errors. A MongoDB outage does not count against the consecutive-failure threshold. Other errors are recorded in the run and eventually transition the run to `FAILED` when the configured maximum is reached.

### Shutdown

A context-close event sets the shared stopping flag. Tickers check this flag before starting another batch. Interrupted sleeps restore the thread's interrupted status, allowing the surrounding runtime to complete shutdown cleanly.

## Configuration Inputs

The auto-configuration binds these property groups:

- `EventBackfillProperties`
- `ReconciliationProperties`
- `ProjectionTaskProperties`

The exact fields and defaults belong to their respective property classes. At the top level, the following boolean properties control activation:

| Property | Effect |
|---|---|
| `openframe.events.enabled` | Enables the complete Event Jobs auto-configuration when true. |
| `spring.data.mongodb.enabled` | Enables the backfill configuration when true and Event Jobs is active. |

Execution settings such as lock duration, pause duration, and maximum consecutive failures are consumed by the job settings supplied to the ticker. They should be configured through the applicable backfill, reconciliation, or projection-task property group rather than by constructing infrastructure beans manually.

## Design Considerations

- **UTC timestamps:** Every shared service and ticker uses `Clock.systemUTC()`, which keeps persisted run times independent of host time zones.
- **Primary reads:** Job-state repositories use the MongoDB primary read preference to avoid acting on stale progress records.
- **Distributed coordination:** Locking is job-specific and delegated to the host-provided ShedLock `LockProvider`.
- **Bounded work:** Ticks run for half of the maximum lock duration, leaving time for lock release and preventing a worker from holding an expired lock while continuing to process.
- **Separation of concerns:** This module composes infrastructure; backfill, reconciliation, and projection-task configurations own their specialized job behavior.
- **Shutdown awareness:** A shared shutdown listener prevents new work from being started while the application context is closing.
- **Conditional MongoDB support:** Backfill is guarded separately so applications can activate event-job infrastructure without registering Mongo-specific backfill beans when MongoDB is disabled.

## Operational Troubleshooting

### No Event Job Beans Are Present

Verify that `openframe.events.enabled` resolves to true in the active Spring environment. If it is false or missing, the top-level condition prevents the auto-configuration from loading.

### Locking Cannot Start

Verify that the hosting service provides a `LockProvider`. This module consumes the provider but does not create one. Also verify that the host has configured the scheduling and ShedLock infrastructure expected by its deployment.

### Backfill Beans Are Missing

Check both activation conditions: `openframe.events.enabled` must be true and `spring.data.mongodb.enabled` must be true. A MongoDB connection alone does not override the feature property condition.

### A Run Stops After Repeated Failures

Inspect the persisted run failure count and the configured maximum consecutive failures. MongoDB availability errors are intentionally retried without incrementing that count, while other runtime exceptions count toward the terminal `FAILED` transition.

### Work Stops During Deployment

This is expected when the Spring context closes or the worker thread is interrupted. `EventJobShutdown` causes active tickers to stop starting additional batches so the application can terminate without extending work beyond its shutdown lifecycle.

## Source Reference

- [`EventJobsAutoConfiguration.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-event-jobs/src/main/java/com/openframe/event/jobs/EventJobsAutoConfiguration.java)
