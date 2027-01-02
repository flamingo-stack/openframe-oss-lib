# Machine Delivery

The Machine Delivery module coordinates the reliable delivery of commands and other device-directed work to OpenFrame machines. It provides the shared policy model, delivery identity rules, scheduling entry points, Kafka hand-off message, rollout processing hook, and audit-event construction used by services that create or execute deliveries.

The module is a Spring Boot library published as `com.openframe.oss:openframe-machine-delivery` at version `7.3.41`. It is designed to be embedded in OpenFrame services rather than run as a standalone application.

## Purpose and Scope

Machine Delivery separates delivery orchestration from the service that owns a particular delivery type. A delivery seed identifies the work, configuration resolves retry and offline behavior, schedulers advance pending work, and a sink forwards the resulting command to a client-facing delivery service when the application does not provide a local sink.

The module is responsible for:

- Defining the stable identity of a machine delivery, rollout, and deduplicated payload.
- Accepting delivery seeds for one machine or an audience of machines.
- Resolving global defaults and per-delivery-type policy overrides.
- Running retry, fast-retry, watchdog, offline-close, and rollout passes.
- Handing dispatches to Kafka through the tenant Kafka producer when configured.
- Preserving scheduling metadata such as due time, offline behavior, reconnect windows, and event lineage.
- Producing an audit entry when delivery processing ends.
- Recording scheduler timing and isolating failures by pass through `DeliveryMetrics`.

The module does not define the command-specific payload format. A `DeliverySeed` identifies the work, while the command payload is produced by the delivery implementation that consumes the seed.

## Architectural Overview

Machine Delivery sits between delivery producers and the client-side execution path. Delivery persistence and service implementations are supplied by the surrounding OpenFrame libraries, while this module supplies the orchestration contract and scheduler wiring.

```mermaid
flowchart LR
    Producer["Delivery Producer"] --> Seed["Delivery Seed"]
    Seed --> Policy["Policy Resolution"]
    Policy --> Store["Delivery Persistence"]
    Store --> Sweep["Retry and Watchdog Sweeps"]
    Store --> Rollout["Rollout Scheduler"]
    Sweep --> Dispatch["Delivery Dispatch"]
    Rollout --> Dispatch
    Dispatch --> Sink["Delivery Sink"]
    Sink --> Kafka["Tenant Kafka"]
    Sink --> Client["Client Delivery Service"]
    Client --> Machine["OpenFrame Machine"]
    Sweep --> Audit["Delivery Audit Entry"]
    Dispatch --> Metrics["Delivery Metrics"]
    Rollout --> Metrics
```

### Main Collaborators

| Collaborator | Responsibility in the delivery flow |
| --- | --- |
| `DeliverySeed` | Identifies a delivery type, target, and machine audience. |
| `DeliveryProperties` | Supplies validated sweep settings and type-specific delivery policy. |
| `DeliverySweepScheduler` | Starts retry, watchdog, fast-retry, and offline passes. |
| `DeliveryRolloutScheduler` | Advances rollout work independently from retry and watchdog work. |
| `DeliveryDispatchMessage` | Carries a serialized command and delivery metadata to the client-facing service. |
| `DeliveryAutoConfiguration` | Registers delivery components and selects Kafka hand-off when the required producer is present. |
| `DeliveryId` | Creates deterministic keys for machine rows, rollouts, and payloads. |
| `DeliveryAuditEntries` | Builds the terminal audit record for a delivery attempt or request. |
| `DeliveryMetrics` | Times scheduler passes and supports operational measurement. |

## Delivery Lifecycle

A typical delivery begins with a type-specific seed and ends when the client reports a result, the request expires, or policy determines that it should be closed. The concrete persistence and sweep services are injected into the schedulers by the surrounding delivery implementation.

```mermaid
sequenceDiagram
    participant Producer as "Delivery Producer"
    participant Delivery as "Machine Delivery"
    participant Store as "Delivery Store"
    participant Kafka as "Tenant Kafka"
    participant Client as "Client Service"
    participant Machine as "OpenFrame Machine"

    Producer->>Delivery: Create delivery seed
    Delivery->>Store: Persist delivery state
    Delivery->>Kafka: Publish dispatch when due
    Kafka->>Client: Deliver dispatch message
    Client->>Machine: Send command
    Machine-->>Client: Return delivery result
    Client-->>Store: Record acknowledgement or result
    Delivery->>Store: Retry, close, or rerun according to policy
```

The dispatch message can include `dueAt`, allowing a newer client service to delay publication until the requested time. It can also carry request-level offline and reconnect settings. Older clients may ignore these optional fields, so deployments that depend on scheduled dispatch or request-level offline behavior must account for client compatibility.

## Core Components

### Delivery Auto-Configuration

`DeliveryAutoConfiguration` is the Spring Boot entry point. It scans `com.openframe.delivery` and runs after tenant Kafka auto-configuration by name. The module intentionally selects the delivery sink using configuration properties rather than only bean presence. This prevents startup ordering from producing a service with no sink when Kafka auto-configuration has not yet registered its producer.

The nested `KafkaHandOff` configuration is active when `OssTenantKafkaProducer` is on the classpath. It creates a `KafkaDeliverySink` only when both of these properties are configured:

- `openframe.delivery.dispatch-topic`
- `spring.oss-tenant.kafka.enabled`

The sink is conditional on the absence of another `DeliverySink`, allowing a client-oriented application to provide a local sink. If a `DualWriteKafkaProducer` exists, it is preferred; otherwise the standard `OssTenantKafkaProducer` is used. The selected producer, object mapper, metrics component, and dispatch topic are passed to the Kafka sink.

### Delivery Properties and Policy

`DeliveryProperties` binds configuration under `openframe.delivery`. It contains four operational areas:

- `sweep`: interval and batch size for sweep work.
- `defaults`: the baseline policy for enabled delivery types.
- `types`: sparse per-type overrides merged over the defaults.
- `enabled`: an explicit per-type enablement map. Types not listed are disabled.
- `dispatchTopic`: the Kafka topic read by the client-facing service.

A type-specific policy is resolved by copying the default policy and replacing only non-null override values. Backoff is merged field by field as well. This allows a delivery type to change only, for example, its acknowledgement threshold without duplicating the complete default configuration.

#### Policy Fields

| Field | Meaning |
| --- | --- |
| `ackThresholdSeconds` | Wait before an unacknowledged dispatch becomes eligible for retry. |
| `maxAttempts` | Maximum delivery attempts governed by the normal retry policy. |
| `backoff` | Multiplier, maximum interval, and jitter for retry timing. |
| `offlineBehavior` | Action when the target machine is offline. |
| `reconnectWindowSeconds` | Time allowed for a machine to reconnect under the offline policy. |
| `resultTimeoutSeconds` | Time allowed for a dispatched command to produce a result. |
| `ttlSeconds` | Lifetime of the delivery request. |
| `fastSweep` | Marks the type for the separate fast retry pass. |
| `maxRuns` | Maximum number of runs, including reruns after terminal run outcomes. |
| `rerunAfterSeconds` | Delay between the end of one run and publication of the next run. |
| `minAgentVersion` | Minimum client version for the current delivery subject; older or unknown clients use the legacy route. |

`hasRunsLeft(int reruns)` treats the initial run as run one and reports whether another run may be created. Backoff waits are based on the acknowledgement threshold multiplied by the configured multiplier for each attempt, capped by `maxIntervalSeconds`, then randomized by the configured jitter.

All required sweep and default policy values are validated. Positive constraints protect intervals, limits, and timeouts, while backoff multiplier and jitter constraints prevent invalid retry behavior.

### Delivery Seeds

`DeliverySeed` is the input contract for creating a delivery. Implementations provide:

- `getType()`: the `DeliveryType` being delivered.
- `getTargetId()`: the request or target identifier.
- `getMachineId()`: the target machine identifier.
- `getAudience()`: the audience, defaulting to `DeliveryAudience.MACHINE`.

A machine audience carries one machine by default. A seed targeting every machine leaves the machine identifier absent and uses the audience to describe the broader target.

### Dispatch Messages

`DeliveryDispatchMessage` is a Kafka message containing the command and the context needed by the client service. Its fields are:

- `audience`: whether the dispatch targets one machine or a broader audience.
- `machineId`: the machine identifier for a machine-specific dispatch; absent for an all-machine audience.
- `payload`: the JSON command as the agent receives it. The payload's delivery block carries the type, target identifier, and dispatch identifier.
- `dueAt`: optional time at which the command should reach the machine.
- `offlineBehavior`: optional request-level override of the type policy.
- `reconnectWindowSeconds`: optional request-level reconnect window.
- `parentEventId` and `rootEventId`: event lineage fields for tracing related work.

The class implements `KafkaMessage`, so it can be serialized by the shared Kafka infrastructure. Optional fields support rolling upgrades: older client services can ignore fields they do not understand and continue with their type-level behavior.

### Scheduling

`DeliverySweepScheduler` is enabled only when `openframe.delivery.sweep.enabled` is `true`. It defines three independently scheduled methods:

1. `tick()` runs the regular retry pass and the acknowledgement watchdog under the `deliverySweep` lock.
2. `fastTick()` runs fast retry work under the separate `deliveryFastSweep` lock.
3. `offlineTick()` closes rows selected by offline policy under the `deliveryOfflineSweep` lock. Its interval defaults to five minutes when no explicit offline interval is supplied.

Each pass is timed through `DeliveryMetrics`. Exceptions are caught per pass and logged, so a failed retry pass does not prevent the watchdog or a later scheduled pass from running.

`DeliveryRolloutScheduler` is a separate scheduled job and lock. It advances rollout work under the `deliveryRollout` lock and records the pass as `rollout`. Keeping rollout processing separate prevents a large machine batch from delaying retry and watchdog processing and makes rollout failures operationally distinct.

The schedulers use ShedLock annotations so multiple service instances do not process the same scheduled pass concurrently. `lockAtMostFor` protects against abandoned locks, while the regular sweep also uses `lockAtLeastFor` to control pass cadence.

### Delivery Identity

`DeliveryId` creates deterministic, colon-separated identifiers:

| Method | Format | Uniqueness boundary |
| --- | --- | --- |
| `of(type, targetId, machineId)` | `TYPE:targetId:machineId` | A delivery row for one machine. |
| `rollout(tenantId, type, targetId)` | `tenantId:TYPE:targetId` | A rollout of one target within a tenant. |
| `payload(tenantId, type, hash)` | `tenantId:TYPE:hash` | A payload body by content within a tenant and delivery type. |

The tenant prefix is important because multiple tenants share one database. Payload identity uses a content hash supplied by the caller, allowing identical bodies to be recognized within the relevant tenant and type.

### Delivery Audit Entries

`DeliveryAuditEntries.endOf` creates an `AuditEntry` with the `DEVICE_DELIVERY_END` action. It records the outcome, reason, tenant, and machine target. Its details map contains:

- `DELIVERY_TYPE`: the delivery type.
- `REQUEST_ID`: the target or request identifier supplied to the method.

This gives audit consumers a consistent terminal event regardless of which delivery type produced the request.

## Configuration Model

The following example illustrates the shape of the module configuration. Values are illustrative and should be selected for the deployment's delivery latency and reliability requirements.

```yaml
openframe:
  delivery:
    sweep:
      enabled: true
      interval: 30000
      batch-size: 100
      fast-interval: 5000
      offline-interval: 300000
      lock-at-most-for: PT2M
      lock-at-least-for: PT5S
      fast-lock-at-most-for: PT30S
    defaults:
      ack-threshold-seconds: 30
      max-attempts: 3
      offline-behavior: CLOSE
      reconnect-window-seconds: 300
      result-timeout-seconds: 900
      ttl-seconds: 3600
      fast-sweep: false
      max-runs: 1
      rerun-after-seconds: 60
      min-agent-version: ""
      backoff:
        multiplier: 1.0
        max-interval-seconds: 300
        jitter: 0.2
    enabled: {}
    types: {}
    dispatch-topic: openframe.machine.delivery.dispatch
spring:
  oss-tenant:
    kafka:
      enabled: true
```

The exact property names for scheduler lock durations are consumed by the scheduler annotations and should be defined in the service configuration used by the deployment. The default policy and sweep objects are required by validation. A delivery type must be explicitly enabled before it participates in the fast-type calculation or normal delivery processing.

## Integration Boundaries

### Kafka And Client Delivery

In services with the tenant Kafka producer, the module can hand dispatches to a configured Kafka topic. The client-facing service reads `DeliveryDispatchMessage`, routes the command to the appropriate machine, and reports the result through the surrounding client and delivery infrastructure.

The module also supports an application-provided `DeliverySink`. This is the extension point for a service that already has a local client delivery path, such as a client-oriented service that includes local delivery components.

### Persistence

The module's schedulers depend on delivery persistence and service implementations supplied by the broader OpenFrame libraries. The repository's Mongo support includes delivery repository components such as `CustomMachineDeliveryRepository`, payload replacement, rerun publication, and machine-delivery sequence implementations. Those persistence components are outside this module's ten core classes but provide the state that the sweep and rollout services advance.

### Event And Audit Infrastructure

Delivery audit records use shared audit document types and can be emitted through the repository's audit and Kafka infrastructure. Event lineage fields on dispatch messages allow delivery work to remain associated with a parent event and its root event when a command is created as part of a larger workflow.

### Repository Ecosystem

The library publishes `com.openframe.oss:openframe-machine-delivery` version `7.3.41`. The repository is consumed by OpenFrame service repositories through the broader OpenFrame OSS library artifact set. The generated ecosystem snapshot identifies OpenFrame OSS Tenant as a Maven consumer of several library modules; consumers should pin compatible library versions because delivery message fields and policy semantics participate in cross-service rollout behavior.

## Operational Behavior

### Concurrency And Isolation

- Regular sweep, fast sweep, offline sweep, and rollout each have independent ShedLock names.
- Each scheduler catches and logs its own pass failures.
- Rollout processing is isolated so a large batch does not delay retry or watchdog work.
- A custom sink prevents the Kafka sink from being registered when the application owns local delivery.
- The Kafka sink is selected using property conditions to avoid Spring bean-registration ordering problems.

### Retry And Rerun Semantics

Retry attempts and reruns are separate concepts. `maxAttempts` controls attempts under the delivery policy. `maxRuns` controls whether a completed or failed run may be published again as a new dispatch. A rerun waits for `rerunAfterSeconds`; offline behavior can close a request without consuming a rerun. Backoff is bounded and jittered to avoid synchronized retry bursts.

### Compatibility Considerations

The dispatch message is intentionally forward-compatible. A client service older than the version that understands `dueAt` may publish immediately. A client service older than the version that understands request-level offline fields may use the delivery type's policy instead. Therefore, services should deploy client support before enabling scheduling or request-level policy features that depend on those fields.

## Extension Guidance

To add a new delivery type:

1. Define the type in the shared delivery model used by `DeliveryType`.
2. Implement a `DeliverySeed` for the type and provide its target and audience semantics.
3. Add the type to service configuration only when the delivery path is ready.
4. Resolve a type-specific policy only for fields that differ from the defaults.
5. Ensure the client service understands the payload and delivery block.
6. Add audit and metrics coverage through the shared delivery flow.
7. Validate retry, offline, reconnect, timeout, TTL, and rerun behavior under both machine-online and machine-offline conditions.

When changing `DeliveryDispatchMessage`, preserve optional-field behavior so mixed-version deployments remain safe. When changing `DeliveryId`, treat the change as a persistence migration because existing delivery rows, rollout records, or payload deduplication keys may no longer match.

## Summary

Machine Delivery is the orchestration layer for dependable, observable machine command delivery. Its policy resolver determines how each type behaves, its schedulers advance pending work without cross-pass interference, its dispatch message bridges service boundaries, and its deterministic identifiers protect persistence and deduplication. The module remains intentionally extensible: applications can provide a local sink, while Kafka-enabled services receive a default hand-off through the shared tenant messaging infrastructure.
