# Debezium Initializer

## Purpose

The Debezium Initializer module manages the lifecycle and operational health of Kafka Connect Debezium connectors used by OpenFrame. It bridges connector definitions stored on integrated tools with the Kafka Connect REST API, initializes connectors when an application starts, periodically reconciles missing connectors, and coordinates recovery when a connector or task becomes unhealthy.

The module also provides the naming, recreation-limiting, connector-specification, and source-dialect primitives needed for safe recovery. It is published as `com.openframe.oss:openframe-debezium-initializer` at version `7.3.41`.

The module is activated primarily through `openframe.debezium.health-check.enabled`. When that property is enabled, both the startup initializer and the scheduled health check are registered.

## Architectural Overview

Debezium connector specifications originate in `IntegratedTool` documents. The module reads those specifications through `IntegratedToolService`, uses `TenantIdProvider` to avoid provisioning an empty cluster, and delegates Kafka Connect operations to `DebeziumService`. The scheduled path adds connector recovery, optional checkpoint-based gap recovery, and distributed scheduling locks.

```mermaid
flowchart TD
    Application["Spring Application"] --> Ready["ApplicationReadyEvent"]
    Application --> Scheduler["DebeziumHealthCheckScheduler"]
    Ready --> Initializer["DebeziumConnectorInitializer"]
    Initializer --> Tenant["TenantIdProvider"]
    Initializer --> Tools["IntegratedToolService"]
    Scheduler --> Tenant
    Scheduler --> Tools
    Initializer --> Service["DebeziumService"]
    Scheduler --> Service
    Service --> Connect["Kafka Connect Debezium API"]
    Tools --> Specs["ConnectorSpecs"]
    Scheduler --> Recovery["ConnectorRecoveryManager"]
    Scheduler --> Recreator["ConnectorRecreator"]
    Recreator --> Checkpoints["CheckpointRecorder"]
    Recreator --> Backfills["BackfillDispatcher"]
    Recovery --> Naming["ConnectorNameStrategy"]
    Scheduler --> Limiter["RecreationTracker"]
    Limiter --> Mongo["MongoRecreationTracker"]
    Limiter --> Memory["InMemoryRecreationTracker"]
```

## Module Responsibilities

### Startup Initialization

`DebeziumConnectorInitializer` listens for `ApplicationReadyEvent`. Its startup sequence is deliberately ordered:

1. Reconcile orphaned or stale connector names when opt-in pruning is enabled.
2. Initialize connectors from MongoDB only when Kafka Connect currently reports no connectors.

The initializer does not create connectors until a tenant is registered. This protects a newly deployed, empty cluster from being populated before tenant-owned integrated-tool configuration exists.

### Periodic Health Checks

`DebeziumHealthCheckScheduler` runs at a configurable fixed delay and uses ShedLock so that only one application replica performs the health check at a time. Each run can:

1. Reconcile connectors missing from Kafka Connect.
2. Ask `ConnectorRecoveryManager` to inspect and recover unhealthy connectors.
3. Record connector checkpoints and dispatch pending backfills when gap recovery is available.

A transient Kafka Connect listing failure is treated defensively. Because an empty result can mean that the API is unavailable, the scheduler skips missing-connector reconciliation when expected connectors exist but the actual list is empty.

### Connector Naming

`IdentityConnectorNameStrategy` preserves the configured connector name exactly. It is the default strategy and is used when versioned recreation is not enabled.

`VersionedConnectorNameStrategy` is selected when `openframe.debezium.recovery.recreation.enabled=true`. It recognizes both legacy names and names ending in `_vN`, chooses the highest existing version, and creates the next version. Versioned names provide a fresh Kafka Connect offset namespace during recreation. Older versions are expected to be removed after the replacement is successfully created.

### Recreation Protection

`MongoRecreationTracker` stores recreation events in MongoDB and enforces a rolling one-hour limit shared by management replicas. If MongoDB cannot be queried, it fails closed and denies recreation.

`InMemoryRecreationTracker` provides a JVM-local alternative when `openframe.debezium.recovery.recreation.in-memory=true`. It is appropriate for a tenant-scoped management pod and avoids a shared MongoDB collection, but its counters reset on restart and are not shared across replicas.

### Gap Recovery Support

`MongoSourceDialect` and `MySqlSourceDialect` translate a detected history gap into source-specific snapshot conditions. They identify history-loss markers, connector classes, offset timestamp fields, and partition keys, then build filters from the gap start time.

- MongoDB uses `io.debezium.connector.mongodb.MongoDbConnector`, the `collection.include.list` setting, `server_id` partitions, and `sec` offset time. It creates an ObjectId lower-bound filter from the gap timestamp.
- MySQL uses `io.debezium.connector.mysql.MySqlConnector`, the `table.include.list` setting, `server` partitions, and `ts_sec` offset time. It renders the gap bound with `FROM_UNIXTIME(...)` and applies configured `{from}` backfill templates.

`RecreationRequest` carries the base name, replacement name, connector specification, last known offsets, and whether offsets should be discarded during recreation.

### Connector Data Shaping

`ConnectorSpecs` centralizes access to the raw `Object[]` connector definitions stored in `IntegratedTool`. It performs null-safe conversion, extracts names and nested configuration, parses backfill maps and comma-separated lists, creates Kafka Connect payloads, and changes snapshot behavior when a full initial snapshot must be avoided.

`DebeziumLog` defines the stable `[DEBEZIUM]` log prefix used by operational alert rules. The literal is intentionally centralized because dashboards and alerts depend on it.

## Startup Flow

```mermaid
sequenceDiagram
    participant Spring as "Spring Application"
    participant Init as "DebeziumConnectorInitializer"
    participant Tenant as "TenantIdProvider"
    participant Tools as "IntegratedToolService"
    participant Service as "DebeziumService"
    participant Connect as "Kafka Connect"

    Spring->>Init: ApplicationReadyEvent
    Init->>Tenant: isTenantRegistered()
    Tenant-->>Init: Registration state
    Init->>Tools: getAllTools()
    Tools-->>Init: Integrated tools and connector specs
    Init->>Service: listConnectors()
    Service->>Connect: List connectors
    Connect-->>Service: Existing connector names
    alt Orphan pruning enabled
        Init->>Service: deleteOrphanedConnectors(known bases, existing names)
    end
    alt Tenant registered and no connectors exist
        loop Each tool with Debezium configuration
            Init->>Service: createOrUpdateDebeziumConnector(specifications)
            Service->>Connect: Create or update connector
        end
    else Tenant not registered or connectors already exist
        Init-->>Spring: Skip initialization
    end
```

## Health Check And Recovery Flow

```mermaid
flowchart TD
    Tick["Scheduled Health Check"] --> Lock["Acquire ShedLock"]
    Lock --> TenantCheck{{"Tenant registered?"}}
    TenantCheck -->|"Yes"| Reconcile["Reconcile Missing Connectors"]
    TenantCheck -->|"No"| Recover["Check And Recover Unhealthy Connectors"]
    Reconcile --> List["List Kafka Connectors"]
    List --> ApiCheck{{"Empty result with expected connectors?"}}
    ApiCheck -->|"Yes, likely outage"| Recover
    ApiCheck -->|"No"| Missing["Find Missing Connector Bases"]
    Missing --> Checkpoint{{"Fresh checkpoint available?"}}
    Checkpoint -->|"Yes"| Limit["Check Recreation Limit"]
    Limit --> Allowed{{"Recreation allowed?"}}
    Allowed -->|"Yes"| NextName["Resolve Next Connector Name"]
    NextName --> Restore["Restore From Checkpoint"]
    Allowed -->|"No"| Deferred["Defer Restore"]
    Checkpoint -->|"No"| Fresh["Create Fresh Missing Connector"]
    Restore --> Recover
    Fresh --> Recover
    Recover --> Gap{{"Gap Recovery Available?"}}
    Gap -->|"Yes"| Record["Record Checkpoints"]
    Record --> Dispatch["Dispatch Pending Backfills"]
    Gap -->|"No"| Release["Release ShedLock"]
    Dispatch --> Release
    Deferred --> Release
```

## Component Reference

### DebeziumConnectorInitializer

This Spring component is conditional on `openframe.debezium.health-check.enabled=true` and executes at application readiness.

- `reconcileOrphanedConnectors()` is opt-in through `openframe.debezium.reconcile.delete-orphans=true`.
- It derives known base names from all tools, including disabled tools, so temporarily disabled tools are not misclassified as orphans.
- It skips pruning when no known specifications exist or when connector listing returns an empty result, avoiding destructive behavior during incomplete configuration or a transient API outage.
- `initializeConnectorsIfEmpty()` creates configured connectors only when a tenant is registered and the connector cluster is empty.

### DebeziumHealthCheckScheduler

This component is conditional on the same health-check property. Its scheduled method defaults to a five-minute fixed delay and uses the `debeziumHealthCheck` distributed lock.

- Missing connectors are determined by comparing expected base names with the active naming strategy.
- A connector with any recognized version counts as present.
- Missing connectors with fresh checkpoints are restored through `ConnectorRecreator`.
- Missing connectors without checkpoints are passed to `DebeziumService` for fresh reconciliation.
- Recreation is rate-limited before a new version is allocated and restored.
- Checkpoint recording and backfill dispatch are isolated in separate exception handlers so one failure does not prevent the other operation.

### ConnectorStatus.TaskStatus

`ConnectorStatus` is a Jackson-compatible status DTO for Kafka Connect responses. It tolerates unknown JSON fields and exposes operational predicates:

- `isConnectorFailed()` checks the connector-level `FAILED` state.
- `hasFailedTasks()` checks whether any task is failed.
- `isRunning()` requires a running connector and at least one task with every task running.
- `isStopped()` checks the connector-level `STOPPED` state.
- `hasFailures()` combines connector and task failures.
- `getFailureTraces()` returns nonblank task traces.
- `getFirstFailureTrace()` returns the first trace line or `Unknown error`.

The nested `Connector` and `TaskStatus` values capture state, worker identity, task ID, and failure trace data.

### IdentityConnectorNameStrategy

The identity strategy treats the configured name as the complete connector identity. It matches only an exact name, returns that name as its base, and never advances a version.

### VersionedConnectorNameStrategy

The versioned strategy uses the `<base>_vN` convention. It also recognizes the unversioned legacy base as version zero so a cluster can transition without losing visibility of an existing connector. The next version is one greater than the highest matching version, with `_v1` as the initial version.

### RecreationTrackers

Both trackers implement the same rolling-window contract:

- `canRecreate(baseName)` decides whether another recreation is permitted.
- `record(baseName)` records a recreation event.
- `hasRecentRecreation(baseName)` reports whether the base has a recent event.

The Mongo-backed implementation is the default when recreation is enabled and no other tracker is present. The in-memory implementation is primary when its explicit property is enabled.

### Source Dialects And RecreationRequest

Source dialects encapsulate database-specific details so generic gap-recovery code does not need to know MongoDB or MySQL syntax. `RecreationRequest` is the transport object that keeps the recovery operation explicit and immutable through Lombok-generated accessors and a builder.

## Connector Specification Contract

Connector specifications are persisted as untyped maps inside an integrated tool's `debeziumConnectors` array. The important fields handled by `ConnectorSpecs` are:

| Field | Meaning |
| --- | --- |
| `name` | Connector base name. |
| `config` | Kafka Connect and Debezium configuration. |
| `backfill` | Source-object-specific filters used during gap recovery. |
| `snapshot.mode` | Controls initial and recovery snapshot behavior. |
| `connector.class` | Identifies the Debezium source connector. |
| `topic.prefix` | Prefix for emitted Kafka topics. |
| `signal.kafka.topic` | Kafka topic used for Debezium signals. |
| `signal.kafka.bootstrap.servers` | Bootstrap servers used by the signal channel. |
| `signal.enabled.channels` | Enabled Debezium signal channels. |

The generated connector payload has an outer `name` and `config` object. The inner configuration also receives the same name because Kafka Connect and Debezium require the name to be present consistently.

When a connector is recreated and its configured snapshot mode is empty, `initial`, or `always`, `withoutInitialSnapshot()` changes it to `no_data`. This prevents a replacement connector from unnecessarily rereading the complete source when recovery is intended to continue from known offsets or a targeted backfill.

## Configuration Surface

The following properties are consumed directly by the components shown in this module:

| Property | Default | Effect |
| --- | --- | --- |
| `openframe.debezium.health-check.enabled` | Disabled unless set to `true` | Registers startup initialization and scheduled health checks. |
| `openframe.debezium.health-check.interval` | `300000` milliseconds | Fixed delay between health checks. |
| `openframe.debezium.health-check.lock-at-most-for` | `5m` | Maximum ShedLock duration. |
| `openframe.debezium.health-check.lock-at-least-for` | `1m` | Minimum ShedLock duration. |
| `openframe.debezium.reconcile.delete-orphans` | `false` | Enables startup pruning of orphaned and stale connector versions. |
| `openframe.debezium.recovery.recreation.enabled` | Disabled unless set to `true` | Enables versioned naming and the Mongo recreation tracker. |
| `openframe.debezium.recovery.recreation.in-memory` | Disabled unless set to `true` | Selects the in-memory recreation tracker. |
| `openframe.debezium.recovery.max-recreations-per-hour` | `1` | Maximum recreations per connector base in a rolling hour. |
| `openframe.debezium.recovery.gap.enabled` | Disabled unless set to `true` | Registers MongoDB and MySQL source dialects for gap recovery. |

The exact behavior of additional recovery services, such as `DebeziumService`, `ConnectorRecoveryManager`, `ConnectorRecreator`, `CheckpointRecorder`, and `BackfillDispatcher`, is supplied by their implementations and configuration in the consuming application.

## Safety And Failure Behavior

- No connector initialization occurs before a tenant is registered.
- Orphan pruning is disabled by default and skips ambiguous empty discovery results.
- Missing-connector reconciliation skips an empty Kafka Connect response when connectors are expected, treating it as a possible outage.
- Mongo recreation limits fail closed when MongoDB cannot be queried.
- In-memory recreation limits are intentionally soft across multiple replicas and reset on process restart.
- Connector task traces are filtered for blank values, and missing traces produce `Unknown error` rather than a null diagnostic.
- The scheduler isolates checkpoint and backfill failures so one recovery stage does not suppress the other.

## Operational Sequence

A typical deployment lifecycle is:

1. The application starts with the health check enabled.
2. The startup listener verifies tenant registration and discovers integrated-tool connector specifications.
3. If configured, orphaned connector names are pruned using the known base-name set.
4. If Kafka Connect is empty, connector specifications are created or updated.
5. The scheduler periodically lists connectors and compares them with expected base names.
6. The recovery manager inspects connector and task status and attempts safe recovery.
7. If a fresh checkpoint exists, the scheduler applies the recreation limit, selects a new name when versioned naming is active, and restores from the checkpoint.
8. Optional gap recovery records checkpoints and dispatches pending source-specific backfills.

## Integration Boundaries

The module does not own integrated-tool persistence, tenant registration, Kafka Connect itself, or the source databases. Those responsibilities remain behind injected services and repositories:

- `IntegratedToolService` supplies connector definitions.
- `TenantIdProvider` gates provisioning on tenant readiness.
- `DebeziumService` performs connector listing, creation, update, and deletion operations.
- `ConnectorRecoveryManager` performs connector health inspection and recovery coordination.
- `ConnectorRecreator`, `CheckpointRecorder`, and `BackfillDispatcher` provide optional checkpoint and gap-recovery capabilities.
- `ConnectorRecreationEventRepository` persists distributed recreation events for the Mongo-backed limiter.

This separation lets the Debezium Initializer operate as a reusable Spring library while allowing tenant-specific applications to provide or omit optional recovery collaborators.