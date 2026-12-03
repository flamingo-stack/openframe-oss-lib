# Delivery Contracts

The Delivery Contracts module defines the small, stable contracts used by machine-delivery workflows to describe delivery work and to derive deterministic identifiers for tracking and persistence. It contains two core components:

- `DeliverySeed`, an interface describing what should be delivered, where it should go, and which machine is involved.
- `DeliveryId`, a utility class that creates composite identifiers for machine deliveries, rollouts, and payloads.

The module is part of the `openframe-machine-delivery` library. It is intentionally narrow: scheduling, configuration, Kafka handoff, persistence, and rollout execution are implemented by neighboring machine-delivery components. This module supplies the shared vocabulary and key-building rules those components can use without depending on one another's implementation details.

## Module Scope

Delivery Contracts separates *delivery intent* from *delivery identity*:

- A delivery seed expresses the target of a delivery and its audience.
- A delivery identifier expresses how a delivery-related record is uniquely addressed.
- `DeliveryType` is supplied by the data-document layer and identifies the kind of delivery.
- `DeliveryAudience` is part of the delivery specification package and provides the default audience for a seed.

The implementation does not perform delivery, access control, serialization, retries, scheduling, or database I/O. Those concerns consume the contracts defined here.

## Architecture Overview

```mermaid
flowchart LR
    DeliveryType["Delivery Type"] --> DeliverySeed["Delivery Seed"]
    DeliverySeed --> DeliveryWorkflow["Delivery Workflow"]
    DeliveryType --> DeliveryId["Delivery ID"]
    DeliveryWorkflow --> DeliveryId
    DeliveryId --> Persistence["Delivery Persistence"]
    DeliveryWorkflow --> KafkaHandoff["Kafka Handoff"]
    DeliveryWorkflow --> Schedulers["Rollout and Sweep Schedulers"]
```

`DeliverySeed` and `DeliveryId` are complementary but independent. A workflow can use a seed to select or construct work, then use `DeliveryId` to derive the key needed for tracking that work. The resulting identifier can be passed to persistence or event handoff layers.

## Component Inventory

| Component | Kind | Responsibility |
| --- | --- | --- |
| `com.openframe.delivery.spec.DeliverySeed` | Java interface | Defines the delivery type, target, machine, and audience associated with a unit of delivery intent. |
| `com.openframe.delivery.track.DeliveryId` | Java utility class | Builds deterministic, colon-separated identifiers for deliveries, rollouts, and payloads. |

## Delivery Seed Contract

The `DeliverySeed` interface is the domain boundary for a delivery request. Implementations provide three required values:

| Method | Return type | Meaning |
| --- | --- | --- |
| `getType()` | `DeliveryType` | The category of content or operation being delivered. |
| `getTargetId()` | `String` | The identifier of the target associated with the delivery. |
| `getMachineId()` | `String` | The machine receiving the delivery when the seed addresses an individual machine. |
| `getAudience()` | `DeliveryAudience` | The scope of the delivery audience. Defaults to `MACHINE`. |

### Audience Default

`getAudience()` is a default method. An implementation that does not override it represents a machine-scoped delivery, because the default is `DeliveryAudience.MACHINE`.

The interface comment describes two modes:

- A seed for one machine uses the machine-oriented default and carries the machine identifier.
- A seed for every machine to which a delivery type applies carries no machine identifier and can override the audience to express that broader scope.

This allows existing seed implementations to remain small while preserving an explicit extension point for broadcast or rollout-oriented delivery.

### Seed Lifecycle

A seed is descriptive rather than executable. A typical workflow is:

```mermaid
flowchart TD
    Source["Delivery Request or Rollout"] --> Seed["Create Delivery Seed"]
    Seed --> ReadType["Read Delivery Type"]
    Seed --> ReadTarget["Read Target ID"]
    Seed --> ReadMachine["Read Machine ID"]
    Seed --> ReadAudience["Read Audience"]
    ReadType --> Validate["Validate Delivery Scope"]
    ReadTarget --> Validate
    ReadMachine --> Validate
    ReadAudience --> Validate
    Validate --> Track["Build Tracking Identifier"]
    Track --> Dispatch["Dispatch or Persist Delivery"]
```

Consumers should resolve the audience before deciding whether a machine identifier is required. The interface itself does not enforce that relationship; it only exposes the values needed by the consuming workflow.

## Delivery ID Contract

`DeliveryId` is a Lombok `@UtilityClass`, so its methods are static and the class is intended to be used without constructing an instance. All identifiers use a colon (`:`) as the separator.

### Machine Delivery Identifier

`DeliveryId.of(DeliveryType type, String targetId, String machineId)` returns:

```text
<delivery-type>:<target-id>:<machine-id>
```

The delivery type is converted with `type.name()`. This means the identifier uses the Java enum constant name rather than a display label or serialized value.

This form identifies a delivery for a specific target and machine. It is appropriate for per-machine tracking rows or work items where the same target may be delivered to multiple machines.

### Rollout Identifier

`DeliveryId.rollout(String tenantId, DeliveryType type, String targetId)` returns:

```text
<tenant-id>:<delivery-type>:<target-id>
```

The method's comment establishes the uniqueness rule: tenants share one database, so a rollout of a target is unique within its tenant and delivery type. Including the tenant identifier prevents otherwise identical targets from colliding across tenants.

### Payload Identifier

`DeliveryId.payload(String tenantId, DeliveryType type, String hash)` returns:

```text
<tenant-id>:<delivery-type>:<content-hash>
```

The payload form identifies content by its hash within the tenant and delivery type that sent it. This supports content-oriented deduplication or persistence without coupling the key to a machine.

### Identifier Matrix

| Method | Identity scope | Key shape |
| --- | --- | --- |
| `of` | Target on one machine | `type:targetId:machineId` |
| `rollout` | Target rollout within a tenant and type | `tenantId:type:targetId` |
| `payload` | Content within a tenant and type | `tenantId:type:hash` |

## Identifier Construction Flow

```mermaid
sequenceDiagram
    participant Workflow as Delivery Workflow
    participant Seed as Delivery Seed
    participant Id as Delivery ID
    participant Store as Tracking Store
    Workflow->>Seed: Read type, target, machine, and audience
    alt Machine-scoped delivery
        Workflow->>Id: Build type, target, and machine key
    else Tenant rollout
        Workflow->>Id: Build tenant, type, and target key
    else Content tracking
        Workflow->>Id: Build tenant, type, and hash key
    end
    Id-->>Workflow: Return deterministic string
    Workflow->>Store: Use key for tracking or persistence
```

## Data and Uniqueness Model

The three identifier methods represent different uniqueness domains rather than interchangeable formats:

```mermaid
flowchart TD
    Tenant["Tenant"] --> RolloutKey["Rollout Key"]
    Type["Delivery Type"] --> RolloutKey
    Target["Target ID"] --> RolloutKey
    Tenant --> PayloadKey["Payload Key"]
    Type --> PayloadKey
    Hash["Content Hash"] --> PayloadKey
    Type --> MachineKey["Machine Delivery Key"]
    Target --> MachineKey
    Machine["Machine ID"] --> MachineKey
```

A consumer should select the method that matches the record's intended uniqueness boundary. In particular, a machine delivery key does not include a tenant identifier, while rollout and payload keys do. The surrounding persistence model must therefore ensure that machine identifiers are globally appropriate for the table or namespace where `of` is used.

## Integration Boundaries

The module sits between delivery orchestration and infrastructure services:

1. A request, rollout, or event supplies a delivery type and target information.
2. An implementation of `DeliverySeed` carries that information through the workflow.
3. The workflow interprets `DeliveryAudience` and determines whether the operation is machine-scoped or broader.
4. `DeliveryId` creates the key appropriate to the tracking operation.
5. Scheduling, Kafka handoff, persistence, and sweep logic use the seed and key to execute or reconcile the delivery.

The module therefore has no direct dependency on a scheduler or storage implementation. The dependency direction is from those consumers toward these contracts.

## Behavioral Considerations

### Stable Delimiter Format

Identifiers are assembled by concatenating values with `:`. The implementation does not escape or encode separator characters inside input values. Callers should use identifiers whose representation is unambiguous in this format, or establish an encoding convention before values reach `DeliveryId`.

### Enum Name Stability

Because `DeliveryId` calls `DeliveryType.name()`, changing an enum constant name changes generated identifiers. Such a change can affect existing tracking records, deduplication behavior, and lookups. Treat delivery type names as part of the persistence-facing contract.

### Null and Validation Policy

`DeliveryId` is a formatting utility and does not validate its arguments. In particular, `type.name()` requires a non-null delivery type. Validation of tenant, target, machine, hash, and audience consistency belongs in the calling workflow or its input model.

### Audience and Machine Consistency

The interface default is machine-scoped, but the interface does not reject a missing machine identifier or require a machine identifier for every machine audience. Consumers should apply the business rule that matches their operation before building a machine delivery identifier.

## Source References

- [`DeliverySeed.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-machine-delivery/src/main/java/com/openframe/delivery/spec/DeliverySeed.java)
- [`DeliveryId.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-machine-delivery/src/main/java/com/openframe/delivery/track/DeliveryId.java)

## Maintenance Guidance

When extending this module:

- Preserve the distinction between delivery intent and identifier construction.
- Add a new identifier method only when it represents a genuinely different uniqueness domain.
- Document the uniqueness rule beside the method that implements it.
- Consider existing persisted identifiers before changing separator rules or delivery type names.
- Keep infrastructure behavior in the consuming scheduling, handoff, and persistence modules rather than adding it to these contracts.
