# Debezium Initializer

## Purpose

The Debezium Initializer module manages the lifecycle and health of Kafka Connect Debezium connectors used by OpenFrame. It bridges persisted `IntegratedTool` connector specifications with the Kafka Connect API and provides startup initialization, periodic reconciliation, failure recovery, connector naming, recreation rate limiting, and source-specific gap recovery.

The module is published as `com.openframe.oss:openframe-debezium-initializer` version `7.3.41`. It is part of the OpenFrame OSS Library and is consumed by the OpenFrame OSS Tenant application. The module also works with the data and stream modules in the same library, especially the Mongo connector documents and repositories, the Kafka event model, and the stream handlers that consume Debezium messages.

## Responsibilities

The module has five primary responsibilities:

1. **Initialize connectors** from the Debezium definitions stored on enabled OpenFrame tools.
2. **Reconcile connector state** when Kafka Connect is missing expected connectors or contains orphaned and stale versions.
3. **Detect and recover failures** through scheduled health checks, connector recovery, and optional recreation.
4. **Preserve or rebuild event continuity** using checkpoints and source-specific backfill conditions after a history gap.
5. **Provide stable operational semantics** through connector naming strategies, recreation limits, defensive API handling, and a stable `[DEBEZIUM]` log prefix.

## Architecture Overview

```mermaid
flowchart LR
    Ready["Application Ready"] --> Init["Debezium Connector Initializer"]
    Schedule["Scheduled Health Check"] --> Health["Debezium Health Check Scheduler"]
    Init --> Specs["Connector Specs"]
    Health --> Specs
    Specs --> Tools["Integrated Tools in MongoDB"]
    Init --> Service["Debezium Service"]
    Health --> Service
    Service --> Connect["Kafka Connect"]
    Health --> Recovery["Connector Recovery Manager"]
    Recovery --> Naming["Connector Name Strategy"]
    Recovery --> Limit["Recreation Tracker"]
    Recovery --> Recreate["Connector Recreator"]
    Recreate --> Gap["Source Gap Recovery"]
    Gap --> Mongo["Mongo Source Dialect"]
    Gap --> MySql["MySQL Source Dialect"]
    Gap --> Backfill["Checkpoint and Backfill Dispatch"]
    Connect --> Events["Debezium Events"]
    Events --> Stream["Stream Service Debezium Handlers"]
```

The module is intentionally defensive around startup and scheduled operations. A missing tenant prevents connector creation, an empty connector listing is treated cautiously because it may indicate a transient Kafka Connect outage, and optional recovery components are used only when their configuration enables them.

## Lifecycle and Control Flow

### Startup Initialization

`DebeziumConnectorInitializer` is a Spring component activated only when `openframe.debezium.health-check.enabled` is `true`. At `ApplicationReadyEvent`, it performs two operations in order:

1. `reconcileOrphanedConnectors()` optionally removes connector names that no longer correspond to known tool specifications.
2. `initializeConnectorsIfEmpty()` creates connectors from MongoDB when Kafka Connect reports no existing connectors.

Initialization requires both an available `IntegratedToolService` and a registered tenant. This prevents an empty shared or tenant cluster from being populated before tenant configuration exists.

When deletion is enabled, known connector bases are collected from all tools, including disabled tools. This prevents a temporarily disabled tool from being incorrectly classified as an orphan. If no known specifications exist, or the connector API returns an empty list, deletion is skipped rather than treating the entire cluster as disposable.

```mermaid
flowchart TD
    Start["Application Ready"] --> DeleteCheck{{"Orphan deletion enabled?"}}
    DeleteCheck -->|"No"| TenantCheck["Check tenant registration"]
    DeleteCheck -->|"Yes"| ServiceCheck["Integrated Tool Service available?"]
    ServiceCheck -->|"No"| TenantCheck
    ServiceCheck -->|"Yes"| RegisteredCheck{{"Tenant registered?"}}
    RegisteredCheck -->|"No"| TenantCheck
    RegisteredCheck -->|"Yes"| Known["Collect known connector bases"]
    Known --> Existing["List Kafka Connect connectors"]
    Existing -->|"Empty or unavailable"| TenantCheck
    Existing -->|"Present"| Prune["Delete orphaned and stale versions"]
    Prune --> TenantCheck
    TenantCheck -->|"No"| Stop["Skip initialization"]
    TenantCheck -->|"Yes"| List["List existing connectors"]
    List -->|"Present"| Stop
    List -->|"Empty"| Create["Create connectors from tool specs"]
```

### Periodic Health Checks

`DebeziumHealthCheckScheduler` runs at a configurable fixed delay and uses ShedLock so that only one management replica performs the health check at a time. The default interval is five minutes. The scheduler lock defaults to a five-minute maximum duration and a one-minute minimum duration.

Each run performs the following sequence:

1. Reconcile missing connectors when a tenant is registered.
2. Ask `ConnectorRecoveryManager` to inspect and recover failed connectors and tasks.
3. If gap recovery is enabled, record checkpoints and dispatch pending backfills.

The missing-connector reconciliation process compares expected base names derived from `IntegratedTool` specifications with actual Kafka Connect names. The active `ConnectorNameStrategy` determines whether a versioned name counts as present. An empty response from Kafka Connect is treated as a likely transient outage and does not trigger mass recreation.

### Failure Recovery and Gap Recovery

For a missing connector with a fresh checkpoint, the scheduler attempts checkpoint restoration. The restoration is rate limited, receives the next connector name from the naming strategy, and uses the persisted connector specification. Missing connectors without a restorable checkpoint are handed to the normal Debezium reconciliation path for fresh creation.

Gap recovery is deliberately separated from ordinary health checks:

- `CheckpointRecorder` records the latest known source positions.
- `BackfillDispatcher` submits pending source-specific backfill work.
- `ConnectorRecreator` creates a replacement connector when history is no longer available.
- `RecreationTracker` prevents repeated recreations from becoming a runaway loop.

```mermaid
sequenceDiagram
    participant Scheduler
    participant KafkaConnect
    participant Recovery
    participant Tracker
    participant Recreator
    participant Source

    Scheduler->>KafkaConnect: List connector names and statuses
    Scheduler->>Recovery: Check and recover failed connectors
    Recovery->>Tracker: Check recreation limit
    Tracker-->>Recovery: Allow or deny recreation
    Recovery->>Recreator: Recreate with next connector name
    Recreator->>Source: Create source-specific snapshot or backfill conditions
    Source-->>Recreator: Return recovery configuration
    Recreator->>KafkaConnect: Create replacement connector
    KafkaConnect-->>Scheduler: Connector status
    Scheduler->>Recreator: Record checkpoints and dispatch pending backfills
```

## Core Components

### Connector Status Model

`ConnectorStatus.TaskStatus` models the status response returned by Kafka Connect. It recognizes `FAILED`, `RUNNING`, and `STOPPED` states and exposes operational predicates:

- `isConnectorFailed()` detects a failed connector process.
- `hasFailedTasks()` detects one or more failed tasks.
- `isRunning()` requires a running connector and at least one task with every task running.
- `isStopped()` detects a stopped connector.
- `hasFailures()` combines connector and task failures.
- `getFailedTasks()` returns an empty list for a missing task collection.
- `getFailureTraces()` collects nonblank task traces.
- `getFirstFailureTrace()` returns the first useful trace line, or `Unknown error` when none exists.

The model ignores unknown JSON properties, allowing Kafka Connect response extensions without breaking deserialization.

### Connector Specification Utilities

`ConnectorSpecs` is the normalization boundary for raw `Object[]` connector definitions persisted by `IntegratedTool`. It centralizes unchecked map conversion and null handling so callers do not each need to interpret the persisted shape.

Important operations include:

- Extracting a connector `name`, nested `config`, and optional `backfill` filters.
- Converting comma-separated configuration values into trimmed lists.
- Streaming only valid connector maps from a tool.
- Creating Kafka Connect payloads with matching outer and inner names.
- Creating stopped connector payloads by setting the initial state to `STOPPED`.
- Replacing full snapshot modes with `no_data` when recreating without an initial snapshot.

The recognized specification keys include `name`, `config`, `backfill`, `snapshot.mode`, `connector.class`, `topic.prefix`, signal topic settings, and signal channel settings.

A connector creation payload has this conceptual shape:

```json
{
  "name": "connector-name",
  "config": {
    "name": "connector-name"
  }
}
```

The inner `name` is required to match the outer name for Kafka Connect registration.

### Connector Naming Strategies

`IdentityConnectorNameStrategy` is the default strategy. It preserves the configured connector name exactly, does not support recreation-specific versioning, and matches only an exact name. This maintains existing tenant-cluster behavior.

`VersionedConnectorNameStrategy` is selected when `openframe.debezium.recovery.recreation.enabled=true`. It treats names as a base plus an optional `_vN` suffix, accepts legacy unsuffixed names as matches, and chooses the next numeric version when a replacement is needed. The first versioned name is `_v1`. After successful replacement, the recovery flow can remove older versions so one active version remains for each base name.

Versioning gives recreated connectors a clean Kafka Connect identity and offset namespace. It is therefore coupled to recreate-based recovery rather than being a general naming preference.

```mermaid
flowchart LR
    Base["orders"] --> Legacy["orders"]
    Base --> V1["orders_v1"]
    V1 --> V2["orders_v2"]
    V2 --> Active["Next active version"]
    Legacy -.->|"Legacy match accepted"| Base
```

### Recreation Tracking

`MongoRecreationTracker` is the shared-cluster implementation. It stores `ConnectorRecreationEvent` documents through `ConnectorRecreationEventRepository`, counts events for the base name during the last hour, and deletes stale events after writes. If MongoDB cannot be queried, it fails closed and denies recreation.

`InMemoryRecreationTracker` is the tenant-cluster alternative. It maintains a synchronized, per-base rolling queue in the JVM and is activated by `openframe.debezium.recovery.recreation.in-memory=true`. It avoids MongoDB and cross-tenant state but resets on process restart and is not shared between replicas. ShedLock limits concurrent scheduled work, making this a soft runaway-protection cap rather than a globally exact quota.

Both implementations use `openframe.debezium.recovery.max-recreations-per-hour`, which defaults to one recreation per base name per hour.

### Source Gap Dialects

`MongoSourceDialect` and `MySqlSourceDialect` provide source-specific rules for detecting history loss and constructing bounded snapshot conditions. Both are enabled by `openframe.debezium.recovery.gap.enabled=true`.

#### Mongo Source Dialect

The Mongo dialect identifies `io.debezium.connector.mongodb.MongoDbConnector`, reads `collection.include.list`, and recognizes change-stream history loss markers such as `ChangeStreamHistoryLost` and `InvalidResumeToken`. It uses the creation timestamp encoded in MongoDB `ObjectId` values to produce an `_id` lower-bound filter for each included collection. Its partition key is `server_id`, and its offset time key is `sec`.

#### MySQL Source Dialect

The MySQL dialect identifies `io.debezium.connector.mysql.MySqlConnector`, reads `table.include.list`, and recognizes unavailable binary-log and replication-history messages. It builds a `FROM_UNIXTIME` lower bound for each included table and substitutes that expression into the configured backfill template using `{from}`. Its partition key is `server`, and its offset time key is `ts_sec`.

A table without a backfill filter is effectively reread without a lower-bound predicate, so filters should be supplied for large tables.

### Recreation Request

`RecreationRequest` is the immutable command object passed through gap recovery. It carries:

- The logical connector base name.
- The replacement connector name.
- The connector specification.
- The last known connector offsets.
- Whether offsets must be discarded.

The `discardOffsets` flag distinguishes a safe restoration from a recovery that must intentionally start a new offset history.

### Debezium Logging Contract

`DebeziumLog.PREFIX` defines the stable `[DEBEZIUM]` prefix used by operational log lines and Grafana or Loki alert rules. The literal must remain unchanged because external LogQL rules match it.

## Configuration And Activation

The following properties control the module's major behaviors:

| Property | Default | Effect |
|---|---:|---|
| `openframe.debezium.health-check.enabled` | Disabled | Activates startup initialization and scheduled health checks. |
| `openframe.debezium.health-check.interval` | `300000` | Fixed delay between health checks in milliseconds. |
| `openframe.debezium.health-check.lock-at-most-for` | `5m` | Maximum ShedLock duration. |
| `openframe.debezium.health-check.lock-at-least-for` | `1m` | Minimum ShedLock duration. |
| `openframe.debezium.reconcile.delete-orphans` | `false` | Enables startup pruning of orphaned and stale connector names. |
| `openframe.debezium.recovery.recreation.enabled` | Disabled | Enables recreate-based recovery, Mongo tracking, and versioned names. |
| `openframe.debezium.recovery.recreation.in-memory` | Disabled | Selects the JVM-local recreation tracker. |
| `openframe.debezium.recovery.max-recreations-per-hour` | `1` | Maximum recreations per connector base in a rolling hour. |
| `openframe.debezium.recovery.gap.enabled` | Disabled | Enables source gap dialects, checkpointing, and backfill dispatch. |

The health-check property is the primary activation gate for the initializer and scheduler. Recovery-specific beans are further guarded by their own properties and may be injected as optional dependencies.

## Dependencies and System Boundaries

The module depends on the following OpenFrame capabilities:

- **Integrated tool data services:** `IntegratedToolService` supplies persisted connector specifications, while `TenantIdProvider` prevents initialization before tenant registration.
- **Mongo data documents and repositories:** connector recreation events and tool data are persisted through the data Mongo modules.
- **Debezium service layer:** Kafka Connect listing, creation, deletion, status inspection, reconciliation, and recovery orchestration are delegated to `DebeziumService` and related service components.
- **Kafka and stream processing:** created connectors publish change events that are represented by the data Kafka Debezium model and consumed by stream-service Debezium handlers.
- **ShedLock:** scheduled health checks are coordinated across management replicas.
- **Kafka Connect:** the external runtime boundary where connector names, configurations, tasks, offsets, and status are managed.

The module does not itself define HTTP endpoints. Its externally visible behavior is the state it creates in Kafka Connect, the persisted recreation records and checkpoints it uses, and the Debezium events emitted for downstream processing.

## Operational Scenarios

### Empty Cluster with a Registered Tenant

At application startup, the initializer lists Kafka Connect connectors. If none exist, it reads every tool's connector specifications and submits each configured connector. The scheduler later verifies that the expected base names remain present.

### Empty Cluster without a Registered Tenant

Initialization is skipped. This is intentional: an empty cluster can represent a system that has not completed tenant onboarding rather than a failed connector deployment.

### Temporary Kafka Connect Outage

A failed connector-list request is represented as an empty list by the service boundary. The initializer and scheduler avoid destructive interpretation of that result: orphan deletion is skipped and missing-connector reconciliation is deferred when expected connectors exist.

### Failed Task

The status model exposes the failed task and its first trace line. The recovery manager can use this information to restart or recreate the connector according to the active naming strategy and recreation policy.

### Lost Source History

The recovery flow records checkpoints, identifies source-specific history-loss markers, applies Mongo or MySQL gap conditions, and dispatches bounded backfill work. If a fresh checkpoint exists, restoration can preserve the last known position; otherwise the connector is recreated using the configured offset policy.

### Interrupted Versioned Recreation

Startup orphan reconciliation can identify older versions and connector names that no longer map to known specifications. With deletion enabled, it retains the canonical version per known base and removes stale versions while preserving names associated with disabled tools.

## Design Invariants

- Never create connectors before a tenant is registered.
- Never delete connectors when no known connector specifications are available.
- Never interpret an empty connector list as proof that every connector disappeared when the API may be unavailable.
- Keep connector names consistent in both the outer Kafka Connect payload and nested configuration.
- Keep recreation rate limits scoped by logical base name.
- Fail closed when shared recreation state cannot be read.
- Keep `[DEBEZIUM]` stable for monitoring rules.
- Use source-specific timestamp and partition keys rather than applying one gap-recovery query to every database.

## Troubleshooting Guide

### No Connectors Are Created

Check that `openframe.debezium.health-check.enabled` is enabled, `IntegratedToolService` is available, a tenant is registered, and tools contain nonempty Debezium connector arrays. Also verify that Kafka Connect is reachable; an existing connector list prevents initialization by design.

### A Missing Connector Is Not Recreated

Inspect whether Kafka Connect returned an empty list during an outage, whether the connector base is present under a versioned name, whether the recreation tracker has reached its hourly limit, and whether a checkpoint is fresh enough for restoration.

### Orphaned Connectors Remain

Orphan deletion is opt in. Set `openframe.debezium.reconcile.delete-orphans=true`, ensure known tool specifications are available, and verify that Kafka Connect returns a nonempty list. The module intentionally skips deletion when it cannot distinguish an outage from a genuinely empty cluster.

### Recovery Is Deferred Repeatedly

Review the recreation limit and tracker implementation. Mongo-backed tracking can deny recreation when MongoDB is unavailable. In-memory tracking can retain events for one hour and may be independently affected by pod restarts or multiple replicas.

### Backfill Produces Too Much Data

For MySQL, provide a `backfill` filter for large tables and ensure the filter uses `{from}`. For MongoDB, verify the included collections and the generated ObjectId lower-bound behavior. Full-table or full-collection rereads may be expected when no bounded filter is configured.

## Related Runtime Modules

The Debezium Initializer is used alongside the library's data Kafka, data Mongo, stream service, and event processing capabilities. The data Kafka module defines the Debezium message representation and Kafka configuration, while the stream service handles the resulting Debezium events. The data Mongo modules provide integrated tools, connector recreation events, checkpoints, and repositories. These relationships are runtime dependencies rather than additional documentation files generated in this run.

## Source Scope

This documentation covers the Debezium Initializer components supplied in the module tree: connector status handling, startup initialization, naming strategies, recreation trackers, source gap dialects, recreation requests, scheduled health checks, connector specification normalization, and Debezium logging conventions.
