# Reconciliation

The Reconciliation module configures the scheduled consistency check for published aggregate projections. It is part of the Event Jobs subsystem and assembles the repository, runner, service, metrics, and scheduler required to compare projection state for publishing types that are enabled in the current service.

The module is configuration-only in the supplied source: `ReconciliationConfiguration` declares the Spring beans and selects the projections that participate in reconciliation. The operational behavior is implemented by the injected reconciliation components and the shared Event Jobs infrastructure.

## Module Scope

Reconciliation addresses a specific boundary between published aggregates and their projections:

- It discovers aggregate types from the `AggregateSpecRegistry`.
- It includes projections only when `PublishedAggregateTopics` reports that the type is publishing in this service.
- It provides a repository for projected items.
- It connects reconciliation execution to `EventJobService` and `EventJobTicker<EventJob>`.
- It exposes metrics through Micrometer.
- It schedules execution through an `EventJobLock` and a `ReconciliationJob`.

A type that is not publishing in the service is deliberately excluded. The configuration comment explains that such a type has no running projections in this service, so its copies remain the responsibility of the aspects and are not checked here.

For the shared Event Jobs abstractions, see [Event Jobs Core](event_jobs_core.md). The neighboring backfill configuration is documented in [Backfill](backfill.md).

## Architecture Overview

`ReconciliationConfiguration` is the composition root for this module. Spring creates the configuration class, imports `ProjectedItemRepository`, and resolves the collaborators required by each bean method.

```mermaid
flowchart LR
    Spring["Spring Application Context"] --> Config["Reconciliation Configuration"]
    Config --> Repository["Projected Item Repository"]
    Config --> Metrics["Reconciliation Metrics"]
    Config --> Runner["Reconciliation Runner"]
    Config --> Service["Reconciliation Service"]
    Config --> Job["Reconciliation Job"]
    Registry["Aggregate Spec Registry"] --> Config
    Topics["Published Aggregate Topics"] --> Config
    Lock["Event Job Lock"] --> Job
    JobService["Event Job Service"] --> Runner
    Ticker["Event Job Ticker"] --> Runner
    Repository --> Runner
    Metrics --> Runner
    Properties["Reconciliation Properties"] --> Runner
    Properties --> Service
    Properties --> Job
    Service --> Runner
```

### Composition Responsibilities

| Bean | Main collaborators | Responsibility in the module |
| --- | --- | --- |
| `ProjectedItemRepository` | Imported by `@Import` | Provides access to projected items used during reconciliation. |
| `ReconciliationMetrics` | `MeterRegistry`, `AggregateSpecRegistry`, `PublishedAggregateTopics` | Creates reconciliation metrics for projections of enabled publishing types. |
| `ReconciliationRunner` | `ReconciliationProperties`, repository, Event Jobs services, metrics, registry, published aggregates | Performs the reconciliation work using the selected infrastructure and publishing metadata. |
| `ReconciliationService` | Properties, `EventJobService`, runner, metrics, UTC `Clock` | Provides the service-level execution boundary for reconciliation. |
| `ReconciliationJob` | Properties, selected projections, `EventJobLock`, service | Represents the scheduled job and guards execution with the Event Jobs lock. |

The table describes wiring visible in `ReconciliationConfiguration`; detailed algorithms belong to the injected component implementations.

## Projection Selection

Projection selection is centralized in the private `projectionsOfEnabledTypes` method. It receives an `AggregateSpecRegistry` and `PublishedAggregateTopics`, then performs the following steps:

1. Iterate over every aggregate type returned by `specRegistry.types()`.
2. Ask `publishedTopics.isPublishing(type)` whether the type is active for this service.
3. For active types, obtain all projections with `specRegistry.getProjections(type)`.
4. Append those projections to one list.
5. Supply the resulting list to both `ReconciliationMetrics` and `ReconciliationJob`.

This creates one consistent projection scope for observability and scheduling. The runner receives the registry and published aggregate definitions directly, while the job receives the already-filtered projection list.

```mermaid
flowchart TD
    Start["Start Projection Selection"] --> Types["Read Aggregate Types"]
    Types --> Publishing{{"Type Is Publishing?"}}
    Publishing -->|"No"| Skip["Exclude Type"]
    Publishing -->|"Yes"| Read["Read Type Projections"]
    Read --> Append["Append Projections"]
    Skip --> More{{"More Types?"}}
    Append --> More
    More -->|"Yes"| Types
    More -->|"No"| Result["Return Enabled Projection List"]
```

## Bean Lifecycle And Dependencies

The configuration uses `@Configuration(proxyBeanMethods = false)`, which signals that bean methods are intended for direct container registration rather than inter-bean method interception. `@Import(ProjectedItemRepository.class)` adds the repository to the application context as part of the module setup.

The dependency chain is:

1. Spring resolves the registry, topic metadata, metrics registry, Event Jobs services, lock, properties, and published aggregate metadata.
2. The configuration computes the enabled projection list for metrics and the scheduled job.
3. `ReconciliationMetrics` is created with the Micrometer registry and selected projections.
4. `ReconciliationRunner` is created with reconciliation settings, projected-item access, Event Jobs coordination, metrics, and publishing metadata.
5. `ReconciliationService` is created with a UTC system clock and the runner.
6. `ReconciliationJob` is created with the filtered projections, lock, settings, and service.
7. The surrounding scheduler or Event Jobs runtime can invoke the job through the registered application context.

The source does not expose scheduling intervals, retry values, persistence field names, or metric names. Those details should be obtained from `ReconciliationProperties` and the injected implementations in the deployed version.

## Execution Flow

The following flow represents the boundaries established by the configuration. It intentionally does not prescribe internal comparison logic that is not present in the supplied source.

```mermaid
sequenceDiagram
    participant Context as Spring Context
    participant Config as Reconciliation Configuration
    participant Job as Reconciliation Job
    participant Lock as Event Job Lock
    participant Service as Reconciliation Service
    participant Runner as Reconciliation Runner
    participant Repo as Projected Item Repository
    participant Metrics as Reconciliation Metrics

    Context->>Config: Register reconciliation beans
    Config->>Config: Select projections for publishing types
    Config->>Job: Provide selected projections and service
    Job->>Lock: Acquire event job lock
    Lock-->>Job: Permit or deny execution
    Job->>Service: Start reconciliation run
    Service->>Runner: Execute reconciliation
    Runner->>Repo: Read projected items
    Repo-->>Runner: Return projection state
    Runner->>Metrics: Record reconciliation measurements
    Runner-->>Service: Return run outcome
    Service-->>Job: Complete job execution
    Job-->>Context: Release or finish locked job
```

## Coordination With Event Jobs

Reconciliation uses the shared Event Jobs model rather than defining an isolated scheduler:

- `EventJobLock` is supplied to `ReconciliationJob`, making lock coordination explicit at the job boundary.
- `EventJobService` is supplied to both `ReconciliationRunner` and `ReconciliationService`, allowing reconciliation to participate in common event-job lifecycle handling.
- `EventJobTicker<EventJob>` is supplied to the runner, connecting runner activity to the Event Jobs ticking mechanism.
- `ReconciliationProperties` is supplied to the runner, service, and job, keeping execution settings consistent across the stack.

This arrangement separates concerns: the job controls invocation and locking, the service provides the execution boundary, and the runner performs the reconciliation work.

## Observability

`ReconciliationMetrics` is constructed with a Micrometer `MeterRegistry` and the same enabled projection list used by `ReconciliationJob`. This means metrics are scoped to projections that the service actually publishes rather than to every projection registered globally.

The configuration does not declare metric names or tags. Consumers should treat the metrics implementation as the source of truth for those details. Operational dashboards should therefore align with the enabled publishing types in the running service.

## Configuration Inputs

The module depends on the following configuration and metadata inputs:

- `ReconciliationProperties`: operational settings consumed by the runner, service, and job.
- `AggregateSpecRegistry`: the source of known aggregate types and their projections.
- `PublishedAggregateTopics`: the enablement decision for each aggregate type.
- `PublishedAggregates`: publishing metadata consumed by the runner.
- `MeterRegistry`: the Micrometer destination for reconciliation measurements.
- `EventJobLock`: the lock used by the scheduled job.

No property keys or default values are visible in the supplied configuration class. Avoid assuming a schedule or threshold until the properties implementation is inspected.

## Failure And Concurrency Boundaries

The visible source establishes two important boundaries:

1. **Concurrency boundary:** `ReconciliationJob` receives an `EventJobLock`, so job execution is expected to be coordinated through the shared Event Jobs locking mechanism.
2. **Execution boundary:** `ReconciliationService` receives a UTC `Clock`, which gives service-level time operations a consistent UTC reference and makes the clock explicit for testing or controlled construction.

Exception handling, lock timeout behavior, retry behavior, and partial reconciliation semantics are not defined in this configuration class. They belong to the implementations of `ReconciliationJob`, `ReconciliationService`, `ReconciliationRunner`, and the shared Event Jobs components.

## Extension Points

When extending Reconciliation, preserve the following design constraints:

- Keep projection filtering centralized so metrics and scheduled execution use the same enabled-type scope.
- Reuse `EventJobLock`, `EventJobService`, and `EventJobTicker` rather than introducing an independent coordination path.
- Pass `ReconciliationProperties` consistently to every component that needs execution settings.
- Keep observability attached to the same projection set used for reconciliation.
- Register new collaborators as Spring beans and add them to the configuration method signature so dependency wiring remains explicit.

## Operational Checklist

Before enabling or troubleshooting Reconciliation, verify:

- The relevant aggregate type is registered in `AggregateSpecRegistry`.
- `PublishedAggregateTopics.isPublishing(type)` returns true for the intended type.
- The associated projections can be resolved from the registry.
- `ProjectedItemRepository` is available in the application context.
- `EventJobLock`, `EventJobService`, and `EventJobTicker<EventJob>` are configured by the Event Jobs runtime.
- Micrometer has a `MeterRegistry` if reconciliation metrics are required.
- Reconciliation properties are present and valid for the deployed environment.

## Source Reference

The documented composition root is `ReconciliationConfiguration` in the Event Jobs module:

`openframe-event-jobs/src/main/java/com/openframe/event/jobs/reconciliation/config/ReconciliationConfiguration.java`
