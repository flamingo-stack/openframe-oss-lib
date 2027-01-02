# Data Device Aspect

## Overview

The Data Device Aspect module keeps the device-oriented analytical view synchronized with changes made to machines, tags, and device tag assignments. It uses Spring AOP to observe repository and writer operations, delegates change handling to a service, rebuilds a complete `MachinePinotMessage`, and publishes that message to the tenant Kafka devices topic.

The module is intentionally event-oriented rather than a primary persistence layer. Machine, tag, and tag-assignment repositories remain the source of truth. The module reacts after successful writes where possible, resolves the current device state, and emits a denormalized device record suitable for downstream indexing and querying.

## Module Responsibilities

The Data Device Aspect module provides the following capabilities:

- Observes machine saves, field-scoped machine writes, tag saves, and device tag-assignment saves.
- Observes tag-assignment deletion before the repository operation completes so the affected machine can be re-synchronized without the removed assignment.
- Resolves the machine, its device tag assignments, and the corresponding tag documents.
- Converts machine state and tag information into a `MachinePinotMessage`.
- Adds tenant context and derived device facets such as MDM status and disk-encryption state.
- Publishes device change messages to the configured tenant Kafka topic.
- Isolates event-processing failures from the original repository operation for save and delete advice, while allowing failures in tag save advice to propagate after logging.

## Architecture Overview

The module has two core components:

| Component | Responsibility |
| --- | --- |
| `MachineTagEventAspect` | Defines AOP pointcuts for machine, tag, and tag-assignment repository or writer operations. It invokes the event service at the appropriate point in each operation. |
| `MachineTagEventServiceImpl` | Resolves related data, builds the denormalized `MachinePinotMessage`, and publishes it through the tenant-aware retrying Kafka producer. |

The service depends on device documents and repositories supplied by the data layer, tenant context supplied by `TenantIdProvider`, device-state derivations supplied by MDM services, and Kafka transport supplied by the data Kafka module.

```mermaid
flowchart LR
    MachineRepo["Machine Repository"] --> Aspect["Machine Tag Event Aspect"]
    MachineWriter["Machine Writer"] --> Aspect
    TagRepo["Tag Repository"] --> Aspect
    AssignmentRepo["Tag Assignment Repository"] --> Aspect
    Aspect --> Service["Machine Tag Event Service"]
    Service --> MachineRepo
    Service --> AssignmentRepo
    Service --> TagRepo
    Service --> Message["Machine Pinot Message"]
    Service --> Producer["Tenant Retrying Kafka Producer"]
    Producer --> Topic["Configured Devices Topic"]
```

## Component Details

### Machine Tag Event Aspect

`MachineTagEventAspect` is a Spring component annotated with `@Aspect`. It is enabled by default and can be disabled with the `openframe.device.aspect.enabled` property.

The aspect does not construct messages itself. Its role is to identify writes and select the correct timing and service operation:

- Machine saves use `@AfterReturning`, ensuring the machine save returned successfully before the event is sent.
- Field-scoped `MachineWriter.update(..)` operations use `@AfterReturning`. If the result contains a `MachineWriteResult`, the aspect publishes the `after()` machine image. Empty or unrelated results produce no event.
- Tag-assignment saves use `@AfterReturning` and forward the saved assignment or assignments.
- Tag-assignment deletes use `@Around` advice. The service is called before `proceed()` so the deleted association can be excluded from the outgoing projection.
- Tag saves use `@Around` advice. The repository operation runs first, and the service processes the resulting tag state after a successful save.

Advice catches and logs processing errors for machine and tag-assignment save/delete handlers. The tag save handlers rethrow caught exceptions after logging, preserving the failure semantics of those around advices.

### Machine Tag Event Service Implementation

`MachineTagEventServiceImpl` contains the event-processing and projection logic. It is a Spring `@Service` with the same `openframe.device.aspect.enabled` condition as the aspect.

Its injected collaborators are:

- `MachineRepository` for loading machines by `machineId`.
- `TagAssignmentRepository` for finding device assignments and affected machines.
- `TagRepository` for resolving tag documents from assignment tag IDs.
- `OssTenantRetryingKafkaProducer` for publishing tenant-scoped device events.
- `TenantIdProvider` for adding the current tenant identifier to each message.

The outbound topic is read from `openframe.oss-tenant.kafka.topics.outbound.devices-topic`.

## Event Triggers

### Machine Save

A single machine save calls `processMachineSave`. The service loads all device tag assignments for the machine, resolves their tags, builds a complete `MachinePinotMessage`, and publishes it using the machine ID as the Kafka key.

`MachineRepository.saveAll(..)` follows the same pattern for each input machine. Each machine receives its own message; the operation is not combined into one batch message by this module.

### Machine Writer Update

`MachineWriter.update(..)` can return an `Optional<MachineWriteResult>`. When a result is present and has the expected type, the aspect uses the post-update machine image from `MachineWriteResult.after()` and sends the same complete machine projection used by a normal machine save. An empty result is treated as a write that changed no device and produces no event.

This post-update behavior is important for field-scoped writes because downstream consumers must see the values after the write, not the values that existed before it.

### Device Tag-Assignment Save

A tag assignment is processed only when its entity type is `DEVICE`. For a device assignment, the service:

1. Loads the associated machine.
2. Loads all device tags assigned to that machine.
3. Builds a complete machine projection with tag keys and assignment values.
4. Publishes the projection using the machine ID as the message key.

For `saveAll`, non-device assignments are skipped. The implementation limits processing to one event per affected machine ID so multiple assignments for the same machine do not create duplicate projections within the input collection.

### Device Tag-Assignment Delete

The aspect intercepts `deleteByEntityIdAndTagIdAndEntityType(..)` before the repository deletion proceeds. For `DEVICE` deletions, the service loads the machine and current assignments, removes the target tag ID from the in-memory projection, resolves the remaining tags, and publishes the projected post-delete state.

The `deleteByTagId(..)` advice handles bulk removal of one tag from every affected machine. It first finds device assignments containing the tag, then publishes one projection per affected machine with that tag excluded. A failure for one machine is logged without preventing processing of the remaining machines.

The delete handlers intentionally publish before the repository delete executes. This lets the module construct a projection that represents the expected post-delete state while the deleted association is still queryable.

### Tag Save

A tag save can affect every machine assigned to that tag, especially when a tag key changes. The service finds all device assignments for the tag, loads each affected machine, reloads its complete tag set, and publishes a fresh machine projection for each machine.

`TagRepository.saveAll(..)` processes each returned tag and applies the same affected-machine fan-out. Tags without an ID in the captured input state are not treated as updates by the around advice.

## Message Construction

The service builds a `MachinePinotMessage` from a machine, its resolved tags, and its device assignments. The projection includes the following categories of data:

| Message field | Source or derivation |
| --- | --- |
| `tenantId` | Current value from `TenantIdProvider`. |
| `machineId` | Machine `machineId`, also used as the Kafka key. |
| `organizationId` | Machine organization identifier. |
| `deviceType` | Machine type converted to a string when present. |
| `status` | Machine status converted to a string when present. |
| `connectivity` | Machine telemetry status name when present. |
| `agentVersionKey` | Machine agent version key. |
| `osType` | Machine operating-system type name when present. |
| `tags` | Tag keys resolved from the machine's device tag assignments. |
| `tagKeyValues` | Assignment values encoded as `tagKey:value` strings. |
| `directorySources` | Directory source enum names, or an empty list when absent. |
| `directoryUserLink` | Directory user-link enum name, or `NONE` when absent. |
| `mdmStatus` | Derived by `DeviceMdmStatuses.of(machine)`. |
| `diskEncryptionState` | Derived by `DiskEncryptionStates.of(machine)`. |
| `ingestionTime` | Current system time in milliseconds at message construction. |

Tag keys are added when non-null. Assignment values are added only when the assignment has a non-empty value collection. The service maps assignments by tag ID, preserving the association between a resolved tag key and its per-device values. Duplicate assignment IDs are resolved by retaining the first assignment encountered.

## Data Flow

```mermaid
flowchart TD
    Write["Successful or intercepted device write"] --> Trigger["Aspect Advice"]
    Trigger --> ResolveMachine["Resolve Machine"]
    Trigger --> ResolveAssignments["Resolve Device Tag Assignments"]
    ResolveAssignments --> ResolveTags["Resolve Tag Documents"]
    ResolveMachine --> Projection["Build Complete Machine Projection"]
    ResolveTags --> Projection
    ResolveAssignments --> Projection
    Projection --> Derive["Derive Device Facets"]
    Derive --> Publish["Publish Machine Pinot Message"]
    Publish --> Kafka["Tenant Devices Kafka Topic"]
```

## Tag Deletion Flow

```mermaid
sequenceDiagram
    participant Caller
    participant Aspect as "Machine Tag Event Aspect"
    participant Service as "Machine Tag Event Service"
    participant Repositories as "Device Repositories"
    participant Kafka as "Tenant Kafka Producer"

    Caller->>Aspect: Delete device tag assignment
    Aspect->>Service: Resolve expected post-delete state
    Service->>Repositories: Load machine and current assignments
    Service->>Repositories: Load remaining tag documents
    Service->>Kafka: Publish projection without removed tag
    Aspect->>Caller: Proceed with repository deletion
```

## Configuration

The module is controlled by two configuration properties:

| Property | Purpose | Behavior |
| --- | --- | --- |
| `openframe.device.aspect.enabled` | Enables the aspect and its service implementation. | Must be `true` to activate the beans. Defaults to enabled when absent. |
| `openframe.oss-tenant.kafka.topics.outbound.devices-topic` | Names the outbound Kafka topic for machine projections. | Required by the service for publication. |

The module does not define a separate persistence store. Its output depends on the current tenant context and the machine, tag, and tag-assignment repositories available in the hosting application.

## Failure Handling and Consistency

The module favors preserving the originating repository operation over guaranteeing immediate publication:

- Machine and tag-assignment event methods catch processing exceptions and log them.
- A missing machine causes the related assignment event to be skipped with a warning.
- Repository lookup failures return an empty or null result where the helper method defines that fallback, allowing the caller to log and stop that event path.
- Bulk tag deletion isolates each machine's processing so one failed machine does not stop the remaining machines.
- Kafka publication is delegated to `OssTenantRetryingKafkaProducer`, which supplies the producer's retry behavior.
- Delete projections are generated before deletion and therefore represent the intended post-delete state. If the deletion later fails, the emitted projection may not match the persisted state and requires the surrounding event or reconciliation mechanisms to correct it.
- Save-triggered projections are built from repository-resolved related data, so a message contains a complete device view rather than only the changed field.

## Integration Boundaries

The Data Device Aspect module participates in a wider data and event pipeline:

- Device document and repository types come from the Mongo data modules.
- `MachinePinotMessage` and the tenant-aware Kafka producer come from the Kafka data module.
- The published devices topic is consumed by downstream indexing or analytical components, including the device view represented in Pinot.
- MDM and disk-encryption status derivation comes from device service logic.
- Tenant identity is supplied by the host application's tenant context.

Because the module publishes a denormalized record, changes to machine fields, tag definitions, or device tag assignments can all result in a refreshed machine projection. Consumers should treat the machine ID as the stable record key and should not expect tag changes to arrive as tag-only payloads.

## Operational Considerations

When diagnosing missing or stale device projections, inspect the following in order:

1. Confirm `openframe.device.aspect.enabled` is enabled or omitted.
2. Confirm the devices topic property resolves to the expected topic.
3. Check aspect debug logs for the intercepted operation.
4. Check service error logs for repository lookup or message-construction failures.
5. Check the tenant context used by `TenantIdProvider`.
6. Check the retrying Kafka producer and the downstream topic consumer.
7. For tag-related changes, verify that assignments use entity type `DEVICE` and that the referenced machine and tag documents still exist.

The module emits one complete machine projection for each relevant machine rather than a minimal delta. This simplifies downstream indexing but means high-cardinality tag changes can fan out to many machine messages, particularly when a shared tag is renamed or removed.

## Summary

The Data Device Aspect module is a synchronization bridge between device persistence and the tenant Kafka device stream. `MachineTagEventAspect` detects writes at repository boundaries, while `MachineTagEventServiceImpl` resolves the affected device state and publishes a complete, tenant-aware `MachinePinotMessage`. Its handling of saves, updates, tag changes, and pre-delete projections keeps downstream device indexing aligned with the machine and tag state maintained by the data layer.