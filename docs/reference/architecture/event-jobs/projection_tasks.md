# Projection Tasks

The Projection Tasks module provides the Spring configuration and MongoDB index initialization for large projection updates across the service's registered aggregate specifications. It assembles the task envelope, persistence service, metrics, runner, and job components, then makes the task collection safe for concurrent submissions and efficient worker and metrics queries.

The module is part of Event Jobs and complements the neighboring job areas documented in [Event Jobs Core](event_jobs_core.md), [Backfill](backfill.md), and [Reconciliation](reconciliation.md).

## Purpose and Scope

Projection Tasks coordinates long-running or large updates for every projection exposed by the `AggregateSpecRegistry`. Its responsibilities are deliberately split across configuration and persistence infrastructure:

- Register the Spring beans required to create, run, observe, and schedule projection tasks.
- Obtain the authoritative projection list from `AggregateSpecRegistry` rather than maintaining a second projection catalog.
- Provide a UTC clock to task services and the task runner.
- Give the runner its own `EventJobTicker` without registering that ticker as a Spring bean.
- Initialize MongoDB indexes after the application context has refreshed and before the first event or ticker activity.
- Enforce one current run per source and projection task key.
- Support ordered lookup of running tasks by status, projection, and start time.

The supplied components do not include the implementations of `ProjectionTaskJob`, `ProjectionTaskRunner`, `ProjectionTaskService`, `ProjectionTaskEnvelopes`, or `ProjectionTaskMetrics`. This document therefore describes their wiring contracts and the guarantees visible from the configuration and index initializer, without assuming details that are not present in the supplied source.

## Module Architecture

`ProjectionTaskConfiguration` is the composition root. It receives infrastructure dependencies from Spring and creates the projection-task collaborators. `ProjectionTaskIndexInitializer` is an independent lifecycle component that prepares the MongoDB collection used by `ProjectionTask`.

```mermaid
flowchart LR
    Registry["Aggregate Spec Registry"] --> Envelopes["Projection Task Envelopes"]
    Registry --> Metrics["Projection Task Metrics"]
    Registry --> Runner["Projection Task Runner"]
    Registry --> Job["Projection Task Job"]
    Properties["Projection Task Properties"] --> Runner
    Properties --> Job
    Repository["Projection Task Repository"] --> Service["Projection Task Service"]
    Envelopes --> Service
    Service --> Runner
    Envelopes --> Runner
    Ticker["Event Job Ticker"] --> Runner
    Shutdown["Event Job Shutdown"] --> Ticker
    Lock["Event Job Lock"] --> Job
    Service --> Job
    Runner --> Job
    MeterRegistry["Meter Registry"] --> Metrics
    Mongo["Mongo Operations"] --> IndexInitializer["Projection Task Index Initializer"]
    IndexInitializer --> TaskCollection["Projection Task Collection"]
```

## Spring Bean Composition

The configuration class is annotated with `@Configuration(proxyBeanMethods = false)`. Each method below defines one application bean and exposes the dependency boundaries of the module.

### Projection Task Envelopes

`projectionTaskEnvelopes(AggregateSpecRegistry)` creates `ProjectionTaskEnvelopes` from the aggregate specification registry. The registry is the source of the projections that the task system must process, while the envelope service adapts those projections into task-level work units.

### Projection Task Service

`projectionTaskService(ProjectionTaskRepository, ProjectionTaskEnvelopes)` creates `ProjectionTaskService` with a repository and envelope service. The configuration supplies `Clock.systemUTC()` to the service, establishing UTC as the time basis for task timestamps and time-sensitive service operations.

### Projection Task Metrics

`projectionTaskMetrics(MeterRegistry, AggregateSpecRegistry)` reads the registered projections once during bean creation and passes them to `ProjectionTaskMetrics` together with Micrometer's `MeterRegistry`. This gives metrics the same projection set used by the rest of the module.

### Projection Task Runner

`projectionTaskRunner(...)` creates the worker-side runner. Its inputs are:

- `ProjectionTaskProperties` for runtime task settings.
- The registered projections.
- `ProjectionTaskService` for task operations.
- `ProjectionTaskEnvelopes` for projection work construction.
- A module-owned `EventJobTicker<ProjectionTask>`.
- `EventJobShutdown` to stop ticker-driven processing during shutdown.
- `ProjectionTaskMetrics` for operational measurements.

The ticker is intentionally constructed inside this method rather than declared as a bean. The source comment states that the regular `EventJobTicker<EventJob>` bean must remain the only ticker bean of its type. This avoids an ambiguous or unintended ticker injection while still giving projection tasks an independent clock-driven execution loop.

### Projection Task Job

`projectionTaskJob(...)` creates the job coordinator from the task properties, registered projections, `EventJobLock`, task service, and runner. The lock is the configuration boundary for job-level coordination. The job receives both the service and runner, allowing it to coordinate task submission or execution without bypassing the module's persistence and envelope abstractions.

## Component Interaction

The following sequence shows the dependency-level interaction established by the configuration. It intentionally avoids asserting the internal algorithm of the job or runner because those implementations were not part of the supplied components.

```mermaid
sequenceDiagram
    participant Context as Spring Context
    participant Registry as Aggregate Spec Registry
    participant Config as Projection Task Configuration
    participant Repo as Projection Task Repository
    participant Service as Projection Task Service
    participant Runner as Projection Task Runner
    participant Job as Projection Task Job
    participant Lock as Event Job Lock

    Context->>Config: Create projection task beans
    Config->>Registry: Read registered projections
    Config->>Repo: Inject repository
    Config->>Service: Construct service with UTC clock
    Config->>Runner: Construct runner with ticker and metrics
    Config->>Lock: Inject job lock
    Config->>Job: Construct job with service and runner
```

## Projection Registry as the Source of Truth

Several beans receive the list returned by `AggregateSpecRegistry.projections()`:

- `ProjectionTaskMetrics` uses it to prepare projection-oriented metrics.
- `ProjectionTaskRunner` uses it to know which projections it is responsible for.
- `ProjectionTaskJob` uses it when coordinating job execution.

This repeated injection is significant: the configuration does not define projection names or projection instances locally. Projection registration remains centralized in the aggregate specification registry, reducing the risk that scheduling, execution, and metrics operate on different projection sets.

```mermaid
flowchart TD
    Registry["Aggregate Spec Registry"] --> ProjectionList["Registered Projection List"]
    ProjectionList --> Metrics["Metrics"]
    ProjectionList --> Runner["Runner"]
    ProjectionList --> Job["Job Coordinator"]
    Metrics --> Observability["Projection Observability"]
    Runner --> Processing["Projection Processing"]
    Job --> Scheduling["Job Coordination"]
```

## MongoDB Index Initialization

`ProjectionTaskIndexInitializer` implements Spring's `SmartLifecycle`. It uses `MongoOperations` to create indexes for the MongoDB collection mapped by `ProjectionTask`.

MongoDB auto-index creation is not relied upon. The source explicitly explains that automatic index creation is disabled by default, so annotations such as `@Indexed` would not be sufficient. The initializer creates the indexes programmatically during application startup.

### Lifecycle Ordering

The initializer returns phase `0` from `getPhase()`. Its source comment defines the intended ordering: index creation occurs after context refresh and before the first event or tick. Once both index creation calls complete, `start()` sets the internal `running` flag to `true`.

`stop()` sets the flag to `false`, and `isRunning()` exposes the current lifecycle state. The flag is `volatile`, so lifecycle state changes are visible across threads.

```mermaid
stateDiagram-v2
    [*] --> NotStarted
    NotStarted --> Initializing: Context refresh
    Initializing --> Running: Both indexes created
    Running --> Stopped: Application shutdown
    Stopped --> [*]
```

### Current Run Uniqueness

The index named `event_projection_tasks_key_open_unique` is built with these characteristics:

- Field: `ProjectionTask.Fields.key`
- Direction: ascending
- Constraint: unique
- Filter: `ProjectionTask.Fields.current` equals `true`

The partial filter means uniqueness is enforced only for current task records. Historical or no-longer-current records can remain in the collection without conflicting with a new current run. The source comment describes the operational behavior: there is one current run per source, and a second submission of the same source fails its insert and tries again.

This index provides a database-level concurrency guard. It does not depend on all callers coordinating perfectly in application memory.

### Running Task Query Index

The index named `event_projection_tasks_status_projection_startedAt` contains the following ascending fields, in order:

1. `ProjectionTask.Fields.status`
2. `ProjectionTask.Fields.projection`
3. `ProjectionTask.Fields.startedAt`

The source identifies two consumers for this access pattern:

- The worker's lookup of running tasks, with the small result set sorted in memory.
- Metrics' lookup of running tasks grouped or filtered by projection.

The index is non-unique because many tasks can be running at once, including multiple tasks for different sources or projections.

```mermaid
flowchart TD
    Submit["Task Submission"] --> CurrentKey["Current Task Key"]
    CurrentKey --> UniqueIndex["Partial Unique Index"]
    UniqueIndex -->|"current is true"| OneRun["At Most One Current Run"]
    RunningQuery["Running Task Query"] --> RunningIndex["Status, Projection, Started At Index"]
    RunningIndex --> Worker["Worker Lookup"]
    RunningIndex --> Metrics["Metrics Lookup"]
```

## Startup and Execution Flow

The complete module flow has two related paths: startup infrastructure and runtime coordination.

### Startup Path

1. Spring creates `ProjectionTaskIndexInitializer` with `MongoOperations`.
2. During lifecycle startup at phase `0`, the initializer builds the partial unique index.
3. It builds the running-task query index.
4. It logs both index names at debug level.
5. It marks itself as running.
6. The projection task configuration creates the task beans using the aggregate registry, repository, lock, shutdown signal, meter registry, and properties.

The intended result is that MongoDB query and uniqueness guarantees are established before event-driven or ticker-driven work begins.

### Runtime Coordination Path

1. The job coordinator receives the registered projections and task configuration.
2. The job uses the event-job lock boundary and task service to coordinate work.
3. The runner uses its dedicated ticker, shutdown signal, envelope service, task service, and metrics.
4. Task persistence is handled through `ProjectionTaskRepository` behind `ProjectionTaskService`.
5. Running-task queries can use the compound status, projection, and start-time index.
6. A duplicate current submission is rejected by the partial unique key index and can be retried according to the surrounding task logic.

```mermaid
flowchart TD
    Startup["Application Startup"] --> Indexes["Ensure MongoDB Indexes"]
    Indexes --> Beans["Create Projection Task Beans"]
    Beans --> Ready["Ready Before Event Or Tick"]
    Ready --> JobTrigger["Job Or Ticker Trigger"]
    JobTrigger --> LockStep["Acquire Job Coordination"]
    LockStep --> ServiceStep["Use Task Service"]
    ServiceStep --> EnvelopeStep["Build Projection Envelopes"]
    EnvelopeStep --> RunStep["Runner Processes Work"]
    RunStep --> MetricsStep["Record Projection Metrics"]
    RunStep --> PersistStep["Persist Task State"]
    PersistStep --> DuplicateCheck["Current Key Conflict Check"]
    DuplicateCheck --> Retry["Retry Through Task Logic"]
```

## Concurrency and Consistency Guarantees

The module establishes two important database-backed guarantees:

### Current-Run Deduplication

The partial unique index prevents multiple records with the same task key from being current simultaneously. This protects against races between independent submissions, processes, or retry paths. The protection is scoped to current records so task history remains queryable.

### Stable Running-Task Access

The compound running-task index gives workers and metrics a consistent database access path for records selected by status and projection, ordered or examined by `startedAt`. The source notes that the worker sorts the small set it finds in memory, so the index primarily narrows the candidate records rather than claiming to provide the final worker sort itself.

The module still depends on the task service and job lock for higher-level state transitions and coordination. The indexes enforce database constraints; they do not replace application-level lifecycle handling.

## Observability

`ProjectionTaskMetrics` is built with Micrometer's `MeterRegistry` and the registry's projection list. This makes the configured projection population available to the module's metrics implementation. The running-task index also explicitly supports metrics queries for running tasks per projection.

`ProjectionTaskIndexInitializer` emits a debug log after creating both indexes. The message includes the index names, which can help confirm startup initialization without exposing task payloads.

## Configuration and Extension Points

The visible configuration extension points are constructor dependencies rather than hard-coded implementations:

| Dependency | Role in Projection Tasks |
| --- | --- |
| `AggregateSpecRegistry` | Supplies the registered projections used by envelopes, metrics, runner, and job coordination. |
| `ProjectionTaskProperties` | Supplies runtime settings to the runner and job. |
| `ProjectionTaskRepository` | Provides persistence access through `ProjectionTaskService`. |
| `EventJobLock` | Provides job-level coordination to `ProjectionTaskJob`. |
| `EventJobShutdown` | Allows the dedicated ticker to observe application shutdown. |
| `MeterRegistry` | Provides Micrometer instrumentation infrastructure. |
| `MongoOperations` | Creates the required MongoDB indexes during lifecycle startup. |

To add or change projections, the relevant aggregate specification registration should be updated rather than changing this configuration to maintain a parallel list. To change task storage behavior, the repository or task service boundary is the appropriate integration point. To change index behavior, update the initializer and preserve the startup ordering requirement.

## Operational Considerations

- **Startup readiness:** The index initializer is designed to finish before the first event or ticker activity. Startup failures from MongoDB index creation should be treated as a readiness concern because the module's uniqueness and query guarantees would otherwise be incomplete.
- **Current versus historical records:** The uniqueness rule applies only when `current` is `true`; clearing that state is therefore part of completing or superseding a run.
- **Duplicate submissions:** A duplicate current key is expected to fail at insertion and be retried by the surrounding task flow, as described in the initializer comment.
- **Clock consistency:** Both the task service and runner receive `Clock.systemUTC()`, avoiding dependence on the host's local time zone for their configured clocks.
- **Ticker isolation:** The runner's ticker is not a bean. Code that expects to inject every ticker from the application context should not assume this projection ticker is discoverable that way.
- **Projection consistency:** Metrics, runner, and job receive projections from the same registry lookup during configuration.

## Source Components

The module is implemented by the following supplied components:

- `com.openframe.event.jobs.task.config.ProjectionTaskConfiguration` — Spring bean composition for envelopes, service, metrics, runner, and job coordination.
- `com.openframe.event.jobs.task.persistence.ProjectionTaskIndexInitializer` — lifecycle-managed MongoDB index creation and running-state tracking.

The surrounding task model, repository, scheduler, runner, and property implementations are referenced by the configuration but were not included in the supplied core component source. Their behavior should be documented from their own components when available rather than inferred solely from this module's wiring.
