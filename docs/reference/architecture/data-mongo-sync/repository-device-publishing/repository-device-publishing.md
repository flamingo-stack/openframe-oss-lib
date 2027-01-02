# Repository Device Publishing

## Purpose

The Repository Device Publishing module defines how saved machine records become published machine events and how those events reconcile denormalized ticket data in MongoDB. It is part of the `openframe-data-mongo-sync` library and provides the device-specific publishing specification, event payload, projection handlers, and projection views used by ticket reconciliation.

The module addresses two consistency concerns:

- Keeping the device name copied onto tickets synchronized with the machine's preferred name.
- Archiving client tickets that still belong to a previous customer after a machine changes organizations.

The module is intentionally event-driven. A machine change is reduced to a small `MachineEvent`, then delivered to two projections. Each projection supports immediate application, bounded change counting, batch repair, and reconciliation of projected ticket data.

## Module Location

The implementation is in the `openframe-data-mongo-sync` Maven artifact:

- Package: `com.openframe.data.repository.device.publishing`
- Published artifact: `com.openframe.oss:openframe-data-mongo-sync`
- Repository: [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib)

Source files:

- [`MachineAggregateSpec.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/MachineAggregateSpec.java)
- [`MachineEvent.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/MachineEvent.java)
- [`MachineOnTicketsProjection.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/MachineOnTicketsProjection.java)
- [`MachineOnClientTicketsProjection.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/MachineOnClientTicketsProjection.java)
- [`TicketDeviceView.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/TicketDeviceView.java)
- [`TicketClientOwnerView.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/device/publishing/TicketClientOwnerView.java)

## Architecture Overview

`MachineAggregateSpec` is the module entry point. Spring discovers it as a component and injects the two projection beans. The aggregate specification identifies the published type as `machines`, maps a `Machine` document to a `MachineEvent`, and exposes the projections that maintain ticket-side copies.

```mermaid
flowchart LR
    MachineDocument["Machine document"] --> AggregateSpec["MachineAggregateSpec"]
    AggregateSpec --> MachineEvent["MachineEvent"]
    MachineEvent --> DeviceProjection["MachineOnTicketsProjection"]
    MachineEvent --> ClientProjection["MachineOnClientTicketsProjection"]
    DeviceProjection --> DeviceView["TicketDeviceView"]
    ClientProjection --> ClientView["TicketClientOwnerView"]
    DeviceProjection --> TicketRepository["TicketProjectionRepository"]
    ClientProjection --> TicketRepository
    DeviceProjection --> MachineRepository["MachineRepository"]
    ClientProjection --> MachineRepository
    TicketRepository --> TicketCollections["Ticket projections"]
```

The module depends on the event-publishing abstraction supplied by `openframe-event-publishing`. The `AggregateSpec` contract requires a type name, a document-to-event conversion, and the projections associated with that event type. The projection contract supplies application, batch processing, change counting, and reconciliation hooks.

## Event Publication Contract

### Aggregate Type

`MachineAggregateSpec.TYPE` is `machines`. The aggregate type is used by the publishing infrastructure as the machine topic suffix, outbox aggregate type, and related configuration key according to the `AggregateSpec` contract.

### Machine Event

`MachineAggregateSpec.toEvent` copies only the fields needed by downstream projections:

| Field | Source | Purpose |
| --- | --- | --- |
| `machineId` | `Machine.machineId` | Stable business identifier referenced by tickets and insights. |
| `hostname` | `Machine.hostname` | Fallback device name. |
| `nickname` | `Machine.nickname` | Preferred device name when present. |
| `organizationId` | `Machine.organizationId` | Current customer or organization owning the machine. |

`MachineEvent.preferredName()` delegates to the machine naming policy and chooses the nickname before the hostname. The event therefore carries both raw naming fields while projections use one consistent display name.

```mermaid
flowchart TD
    SavedMachine["Saved machine"] --> ToEvent["toEvent"]
    ToEvent --> EventFields["machineId, hostname, nickname, organizationId"]
    EventFields --> PublishedEvent["Published machine event"]
    PublishedEvent --> PreferredName["preferredName"]
    PreferredName --> TicketName["Ticket device hostname"]
```

## Projection: Machine on Tickets

`MachineOnTicketsProjection` maintains the device hostname copied onto tickets that reference a machine.

### Apply Behavior

For each published event, the projection:

1. Reads the tenant ID from the published record.
2. Reads the machine business ID and preferred name from the event.
3. Calls `TicketProjectionRepository.updateDeviceHostname` for the tenant and machine.
4. Logs the number of ticket rows updated.

The event's tenant scope is always passed to the repository, so a machine ID is not treated as globally unique across tenants.

### Batch and Change Counting

The projection exposes bounded repair operations:

- `countChanges` calls `countTicketsToUpdateDeviceHostname` and honors the supplied limit.
- `applyBatch` calls `updateDeviceHostnameBatch`, passing the last processed ticket ID and batch size.
- The returned ID allows the publishing framework to continue from a stable cursor rather than loading all affected tickets at once.

### Reconciliation

`reconcile` accepts `TicketDeviceView` records and checks the copied hostname against the current machine source:

1. Tickets without a device ID are excluded because there is no machine association to verify.
2. Tenant IDs and machine IDs are collected from the remaining views.
3. Machines are loaded in one repository query using both sets.
4. Each ticket is compared with the current machine's preferred name.
5. A `ReconciliationResult.Mismatch` is produced when the copy differs.

A missing source machine is not reported as a mismatch. The implementation deliberately preserves a ticket-side copy when its source machine has been deleted, so reconciliation does not attempt to repair a source that no longer exists.

## Projection: Machine on Client Tickets

`MachineOnClientTicketsProjection` protects customer boundaries for tickets associated with machines. Its purpose is not to rename a ticket. It archives tickets opened under a previous organization when the machine now belongs to a different organization.

### Archive Target Resolution

Before changing a ticket, the projection resolves the machine's current state from repositories:

- The current machine organization is obtained through `findMachineOrganizationId`.
- The tenant's archived ticket status is obtained through `findStatusId` for `TicketStatusKind.ARCHIVED`.
- If either value is unavailable, no archive operation is performed.

This resolution uses the machine's current organization rather than the organization stored in the event. That protects the new customer's tickets when an older event is processed after the machine has moved again.

If the tenant has no `ARCHIVED` status, the projection logs a warning and skips the operation. The same rule applies to counting, batch application, and reconciliation, keeping repair behavior consistent with normal application behavior.

### Apply Behavior

For a resolvable archive target, the projection calls `archiveClientTicketsOfOtherOrganizations` with:

- Tenant ID
- Machine ID
- Current machine organization ID
- Archived status ID

Only client tickets for other organizations are archived. If the machine has no current organization, the projection performs no update.

### Batch and Change Counting

The projection provides the same bounded workflow as the hostname projection:

- `countChanges` counts client tickets belonging to other organizations.
- `applyBatch` archives a page using the last ticket ID and requested batch size.
- When no archive target exists, the count is zero and the batch operation returns no cursor.

### Reconciliation

Reconciliation examines `TicketClientOwnerView` snapshots and only considers tickets that are:

- Not already archived.
- Owned by a client ticket owner.
- Associated with a machine ID.
- Associated with an organization ID.

Tenants without an archived status are removed from the repair set because the normal apply path would also skip them. For the remaining candidates, the projection loads current machines and reports a mismatch only when the ticket's organization differs from the machine's current organization.

A missing machine, a machine without an organization, or a ticket whose organization still matches the machine is treated as non-mismatching. This prevents the repair process from making assumptions about deleted or incomplete source records.

## Projection Views

The view classes define the minimal ticket fields needed by reconciliation. They are data carriers with Spring Data `@Id` fields and Lombok-generated constructors, accessors, and mutators.

### Ticket Device View

`TicketDeviceView` contains:

| Field | Meaning |
| --- | --- |
| `id` | Ticket document identifier and reconciliation cursor identity. |
| `tenantId` | Tenant scope for machine and ticket lookups. |
| `deviceId` | Machine business ID referenced by the ticket. |
| `deviceHostname` | Ticket-side copy of the machine's preferred name. |

The view is used by `MachineOnTicketsProjection` to compare the denormalized ticket hostname with the current machine name.

### Ticket Client Owner View

`TicketClientOwnerView` contains:

| Field | Meaning |
| --- | --- |
| `id` | Ticket document identifier. |
| `tenantId` | Tenant scope for status and machine lookups. |
| `statusKind` | Current ticket status, including the archived state. |
| `owner` | Ticket owner snapshot, inspected for client machine and organization identifiers. |

The view is used by `MachineOnClientTicketsProjection` to identify open client tickets whose organization may no longer match the machine's current organization.

## End-to-End Processing Flow

```mermaid
sequenceDiagram
    participant Writer as "Machine writer"
    participant Spec as "Machine aggregate spec"
    participant Bus as "Publishing infrastructure"
    participant NameProjection as "Machine on tickets"
    participant OwnerProjection as "Machine on client tickets"
    participant Mongo as "Mongo ticket projections"

    Writer->>Spec: Save or publish machine
    Spec->>Bus: Convert machine to MachineEvent
    Bus->>NameProjection: Deliver tenant-scoped event
    NameProjection->>Mongo: Update copied device hostname
    Bus->>OwnerProjection: Deliver tenant-scoped event
    OwnerProjection->>Mongo: Archive tickets of other organizations
    Mongo-->>Bus: Apply result and cursor state
```

The same projections can be used by a repair or reconciliation job. The job reads the corresponding view, counts mismatches, applies bounded batches, and compares source documents with ticket-side copies. This makes normal event handling and recovery behavior converge on the same repository operations.

## Consistency and Safety Invariants

- **Tenant isolation:** Every update, lookup, count, and reconciliation key includes tenant scope.
- **Stable machine identity:** Events use `machineId`, the business identifier referenced by tickets, rather than the MongoDB document ID.
- **Current-state protection:** Client-ticket archiving resolves the machine's current organization at processing time, preventing stale events from archiving the new customer's tickets.
- **Idempotent repair intent:** Applying the same event again updates or archives only rows that still meet the repository predicates.
- **Bounded work:** Count and batch methods accept limits, cursors, or batch sizes to avoid unbounded ticket scans.
- **Deletion tolerance:** Missing machines do not create reconciliation mismatches for copied ticket data.
- **Configuration tolerance:** A tenant without an archived status is skipped consistently rather than partially repaired.

## Testing and Maintenance

The publishing projections are referenced by `MachinePublishingIT` under `openframe-data-mongo-sync/src/test/java/com/openframe/data/repository/device/MachinePublishingIT.java`. Changes to event fields, projection names, repository method arguments, archive eligibility, or reconciliation rules should be validated against that integration test and the publishing framework's projection contract.

When modifying this module, preserve the following boundaries:

1. Keep `MachineEvent` limited to fields required by the registered projections.
2. Keep ticket query and mutation details in `TicketProjectionRepository`; projections should coordinate policy and pass tenant-scoped parameters.
3. Keep `TicketDeviceView` and `TicketClientOwnerView` aligned with the exact ticket properties selected by reconciliation jobs.
4. Keep normal application, batch application, and reconciliation decisions consistent. A row skipped by `apply` should not be reported as repairable by `reconcile`.
5. Treat projection names, aggregate type, event field names, and view field names as integration contracts.

## Summary

Repository Device Publishing is the device-focused bridge between machine persistence and ticket consistency. `MachineAggregateSpec` publishes a compact `MachineEvent` under the `machines` aggregate type. `MachineOnTicketsProjection` synchronizes ticket device names, while `MachineOnClientTicketsProjection` enforces organization ownership by archiving stale client tickets. Their view classes provide the minimal data required for safe, tenant-aware reconciliation and bounded repair.