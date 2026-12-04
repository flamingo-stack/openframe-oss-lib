# Machine Delivery

## Purpose

The Machine Delivery module coordinates reliable delivery of machine-scoped work to OpenFrame clients. It provides the configuration, scheduling, identity, and extension points needed to create delivery records, publish dispatches, retry work, detect stalled acknowledgements, and advance multi-machine rollouts.

The module is published as `com.openframe.oss:openframe-machine-delivery` at version `7.3.41`. It is a Spring Boot library rather than a standalone service: applications include it to add delivery orchestration to their runtime. The module consumes tenant Kafka infrastructure when a local delivery sink is not supplied.

## Architectural Overview

Machine Delivery sits between delivery producers, persistence and scheduling services, and the transport-specific dispatch layer. The module deliberately separates orchestration from transport. A producer supplies a `DeliverySeed`; configuration resolves the policy; scheduled services manage retries, rollouts, and watchdog work; and a `DeliverySink` implementation publishes the resulting dispatch.

```mermaid
flowchart LR
    Producer["Delivery producer"] --> Seed["DeliverySeed"]
    Seed --> Orchestrator["Delivery orchestration"]
    Config["DeliveryProperties"] --> Orchestrator
    Orchestrator --> Persistence["Delivery persistence and sequencing"]
    Orchestrator --> Sink["DeliverySink"]
    Sink --> Transport["Local or Kafka transport"]
    Transport --> Client["OpenFrame client"]
    Client --> Results["Delivery results and acknowledgements"]
    Results --> Persistence
    Retry["Retry and watchdog schedulers"] --> Orchestrator
    Rollout["Rollout scheduler"] --> Orchestrator
```

### Runtime Assembly

`DeliveryAutoConfiguration` component-scans `com.openframe.delivery` and is ordered after tenant Kafka auto-configuration. When the tenant Kafka producer and the required dispatch properties are available, it creates a `KafkaDeliverySink` unless another `DeliverySink` already exists. This permits client-oriented applications to provide a local sink while other services hand work to client-service over Kafka.

```mermaid
flowchart TD
    Start["Application starts"] --> Scan["Scan delivery components"]
    Scan --> KafkaClass{{"Tenant Kafka producer present?"}}
    KafkaClass -->|"No"| Existing["Use another configured sink"]
    KafkaClass -->|"Yes"| Properties{{"Dispatch topic and Kafka enabled?"}}
    Properties -->|"No"| Existing
    Properties -->|"Yes"| SinkBean{{"DeliverySink already present?"}}
    SinkBean -->|"Yes"| Existing
    SinkBean -->|"No"| Producer["Choose dual-write producer or tenant producer"]
    Producer --> KafkaSink["Create KafkaDeliverySink"]
```

## Core Responsibilities

| Area | Responsibility |
| --- | --- |
| Configuration | Binds and validates sweep timing, retry policy, backoff, offline behavior, result timeout, TTL, reruns, and minimum client version. |
| Delivery identity | Builds stable identifiers for machine deliveries, tenant-scoped rollouts, and content-addressed payloads. |
| Delivery seeding | Defines the minimum target, machine, and audience information needed to create delivery work. |
| Retry processing | Runs regular and fast retry passes for pending deliveries. |
| Watchdog processing | Reclaims or handles deliveries whose acknowledgement state requires attention. |
| Rollouts | Advances a target across an audience, with a dedicated scheduler and lock. |
| Transport hand-off | Publishes dispatches through a local sink or Kafka-backed sink selected by the host application. |
| Observability | Times each scheduler pass and records failures without preventing later passes from running. |

## Delivery Lifecycle

A typical delivery begins as a seed describing a delivery type, target, and machine. The surrounding delivery services persist or sequence that work, resolve the applicable policy, and publish it through the selected sink. Acknowledgements and results update the delivery state. If the acknowledgement threshold, result timeout, or TTL is reached, a later sweep evaluates whether to retry, rerun, expire, or hand the item to watchdog processing.

```mermaid
sequenceDiagram
    participant Producer as "Producer"
    participant Delivery as "Delivery orchestration"
    participant Store as "Delivery store"
    participant Sink as "Delivery sink"
    participant Agent as "OpenFrame client"
    participant Sweep as "Sweep scheduler"

    Producer->>Delivery: Provide DeliverySeed
    Delivery->>Delivery: Resolve type policy
    Delivery->>Store: Create or sequence delivery
    Delivery->>Sink: Publish dispatch
    Sink->>Agent: Deliver target work
    Agent-->>Store: Acknowledgement or result
    Sweep->>Store: Find pending or stalled work
    Sweep->>Delivery: Retry or watchdog eligible work
    Delivery->>Sink: Republish dispatch when allowed
```

## Scheduling Model

The module has separate scheduled responsibilities so a large rollout does not delay retry or watchdog processing.

### Regular Sweep

`DeliverySweepScheduler` runs only when `openframe.delivery.sweep.enabled` is `true`. Its regular tick uses the `deliverySweep` ShedLock lock and executes two independently measured passes:

1. A retry pass that invokes `DeliverySweepService.retryPending`.
2. A watchdog pass that invokes `DeliveryWatchdogService.reapAcked`.

Each pass catches and logs its own exception. A failure in one pass therefore does not prevent the other pass from being attempted on that tick.

### Fast Sweep

The same scheduler exposes a separate `fastTick` clock and `deliveryFastSweep` lock. It invokes `retryPendingFast` for enabled delivery types whose resolved policy has `fastSweep` enabled. The fast lock intentionally has no minimum duration, allowing a subsequent tick rather than being skipped because of lock-at-least timing.

### Rollout Scheduler

`DeliveryRolloutScheduler` has its own `deliveryRollout` lock and invokes `DeliveryRolloutService.advance`. It is independently timed and measured as the `rollout` pass. This isolates rollout failures and rollout batch duration from retry and watchdog passes.

```mermaid
flowchart LR
    Clock["Scheduled clocks"] --> Regular["Regular sweep"]
    Clock --> Fast["Fast sweep"]
    Clock --> Rollout["Rollout pass"]
    Regular --> Retry["Retry pending"]
    Regular --> Watchdog["Reap acknowledged or stalled work"]
    Fast --> FastRetry["Retry fast-sweep types"]
    Rollout --> Advance["Advance rollout"]
    Retry --> Metrics["Delivery metrics"]
    Watchdog --> Metrics
    FastRetry --> Metrics
    Advance --> Metrics
```

## Configuration

`DeliveryProperties` is bound under the `openframe.delivery` prefix and is validated at startup.

### Required Top-Level Settings

- `sweep` is required and contains a positive `interval` and `batchSize`.
- `defaults` is required and supplies the base `Policy`.
- `types` optionally supplies per-`DeliveryType` overrides.
- `enabled` controls which delivery types are active. Types absent from this map are disabled.
- `dispatchTopic` identifies the Kafka topic used by the hand-off sink and its consumer.

### Policy Resolution

`resolve(type)` returns the default policy when no override exists. When an override exists, only non-null fields replace the default. Nested backoff values are merged field by field rather than replacing the entire backoff object. This makes a type-specific configuration additive and prevents omitted settings from becoming null.

A type is eligible for the fast pass only when it is enabled and its resolved policy has `fastSweep` set to `true`; `fastTypes()` computes that set.

### Retry and Execution Controls

A policy contains:

- `ackThresholdSeconds`, `maxAttempts`, and `backoff` for acknowledgement retries.
- `offlineBehavior` and `reconnectWindowSeconds` for clients that are offline.
- `resultTimeoutSeconds` and `ttlSeconds` for execution and overall validity limits.
- `fastSweep` for short-cycle retry handling.
- `maxRuns` and `rerunAfterSeconds` for rerunning failed or exhausted executions.
- `minAgentVersion` for selecting the engine subject for sufficiently new clients while retaining a legacy route for older or unknown clients.
Backoff waits are bounded by `maxIntervalSeconds` and use a multiplier and jitter. The documented model is `ack-threshold × multiplier^attempt`, capped at the maximum interval and then spread by the configured jitter. `hasRunsLeft(reruns)` treats the first run as run zero and returns true while another run remains within `maxRuns`.

## Delivery Contracts and Identity

`DeliverySeed` is the module's producer-facing contract. Implementations provide a `DeliveryType`, `targetId`, and `machineId`. The default audience is `MACHINE`, representing one machine. A seed that targets every machine for a delivery type can override the audience and omit a machine identifier according to the broader delivery contract.

`DeliveryId` centralizes deterministic identifiers:

| Identifier | Shape | Scope |
| --- | --- | --- |
| Machine delivery | `TYPE:targetId:machineId` | A delivery row for a machine. |
| Rollout | `tenantId:TYPE:targetId` | A target rollout within a tenant. |
| Payload | `tenantId:TYPE:hash` | A body identified by content within a tenant and type. |

The colon separator is part of the identity format. Tenant information is included where the shared database requires tenant isolation, while the machine delivery identifier is intended for the machine-specific row key.

## Sub-Modules

The Machine Delivery implementation is split into focused areas:

- [Delivery Configuration](machine-delivery/delivery_configuration/delivery_configuration.md) covers validated properties, policy merging, enablement, and Kafka sink auto-configuration.
- [Delivery Scheduling](machine-delivery/delivery_scheduling/delivery_scheduling.md) covers regular, fast, rollout, and watchdog scheduler entry points.
- [Delivery Contracts](machine-delivery/delivery_contracts/delivery_contracts.md) covers `DeliverySeed` and deterministic delivery, rollout, and payload identifiers.

## Failure Isolation and Observability

All scheduler entry points measure work through `DeliveryMetrics`. The regular scheduler measures retry and watchdog separately, the fast scheduler measures fast retry, and the rollout scheduler measures rollout. Exceptions are logged at the scheduler boundary rather than propagated to the scheduling framework, allowing future ticks to continue.

ShedLock annotations coordinate execution across application instances. The regular, fast, and rollout jobs use distinct lock names and independently configurable maximum lock durations. Operators should size lock limits for the configured batch size and keep the rollout lock separate from sweep locks.

## Integration Boundaries

The module is designed to be assembled with other OpenFrame OSS artifacts:

- `openframe-data-mongo-common` supplies delivery document types such as `MachineDeliveryRollout` and delivery policy enums.
- `openframe-data-mongo-sync` supplies delivery repositories, payload replacement, rerun publication, and sequencing implementations.
- `openframe-data-nats` supplies delivery specifications, routes, publishers, and result messages for NATS-facing client delivery.
- `openframe-data-kafka` supplies tenant Kafka producers used by the optional Kafka hand-off.
- `openframe-client-core` supplies client-side delivery listeners and result handling when the client runtime is present.

These are integration boundaries rather than links to local documentation files; their implementation details belong to the respective library modules.

## Published Artifact and Consumers

The module is published in the Maven artifact `com.openframe.oss:openframe-machine-delivery` at version `7.3.41`. The repository ecosystem records OpenFrame OSS Tenant as a downstream Maven consumer. Because this module contributes public contracts and configuration properties, changes to `DeliverySeed`, `DeliveryId`, policy fields, or auto-configuration behavior should be treated as cross-repository changes.

## Operational Checklist

- Enable `openframe.delivery.sweep.enabled` only in applications intended to run delivery scheduling.
- Configure positive sweep intervals, batch sizes, lock durations, and all required policy values.
- Enable each `DeliveryType` explicitly; an omitted type is off.
- Set `dispatchTopic` and tenant Kafka enablement when using the Kafka hand-off.
- Provide a custom `DeliverySink` when the host needs local delivery instead of Kafka.
- Validate per-type overrides, especially nested backoff values and client-version routing.
- Monitor the retry, fast-retry, watchdog, and rollout metric pass names independently.
