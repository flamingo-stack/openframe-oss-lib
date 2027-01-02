# Repository User Publishing

## Overview

The Repository User Publishing module defines how user changes are represented as published events and propagated to denormalized ticket data in the synchronous Mongo data layer. It belongs to the `openframe-data-mongo-sync` library and focuses on keeping ticket-level user-name copies aligned with their source `User` records.

The module has three responsibilities:

- Define the user aggregate publication contract through `UserAggregateSpec`.
- Represent the ticket fields needed for projection reconciliation through `TicketUserView`.
- Build tenant-aware user-name lookup data through `UserFullNames`.

The associated `UserOnTicketsProjection` applies user-name changes to ticket copies, performs bounded batch updates, and detects reconciliation mismatches. `UserEvent` supplies the event payload and the shared full-name formatting behavior used by both publication and projection logic.

## Module Position

`Repository User Publishing` is a child of the synchronous Mongo repository layer. It works with the user repository for source records, the publishing API for aggregate and projection contracts, and ticket projection persistence for denormalized updates.

```mermaid
flowchart LR
    UserSource["User Repository"] --> Aggregate["User Aggregate Spec"]
    Aggregate --> Event["User Event"]
    Event --> Projection["User On Tickets Projection"]
    Projection --> TicketStore["Ticket Projection Repository"]
    TicketStore --> TicketCopies["Ticket User Name Copies"]
    UserSource --> Reconcile["Reconciliation Lookup"]
    Reconcile --> Projection
```

## Core Components

### User Aggregate Spec

`UserAggregateSpec` is a Spring component implementing the publishing API's aggregate specification for `User` records.

Its behavior is:

- Publishes the aggregate under the stable type `users`.
- Converts a `User` document into a `UserEvent` containing the user identifier, first name, and last name.
- Registers the `UserOnTicketsProjection` as the projection that consumes the event.
- Applies to `AuthUser` records as well because `AuthUser` extends `User`.

The aggregate specification deliberately publishes only the source identity and name fields needed by downstream projections. Tenant context is supplied by the publishing framework rather than duplicated in the event payload.

### User Event

`UserEvent` is the published representation of a user name change. Its payload contains:

| Field | Purpose |
|---|---|
| `userId` | Identifies the source user within a tenant. |
| `firstName` | The user's first name. |
| `lastName` | The user's last name. |

The event also exposes a derived full name. `fullName(firstName, lastName)` removes missing or blank parts, trims each remaining part, and joins the result with one space. Consequently, it supports all of the following states without producing extra whitespace:

- Both names present: `First Last`.
- Only a first name present: `First`.
- Only a last name present: `Last`.
- Neither name present: an empty string.

The derived full name is used for ticket copies but is not itself serialized as an event field.

### User On Tickets Projection

`UserOnTicketsProjection` is the registered projection for the `users` aggregate. It projects user names onto the ticket fields that store display-name copies.

For an individual event, it:

1. Reads the tenant identifier from the published record.
2. Calculates the normalized full name from the event.
3. Leaves existing ticket copies unchanged when the source user has no usable name.
4. Updates matching ticket copies through `TicketProjectionRepository.updateUserNames` when a name exists.
5. Reports the number of changed ticket copies through logging.

The projection also supports bounded work for large data sets:

- `countChanges` counts tickets whose copied name differs from the event's full name, up to a caller-provided limit.
- `applyBatch` updates a page of ticket copies using a caller-provided last identifier and batch size.

The projected source class is `Ticket`, while the projected view class is `TicketUserView`.

### Ticket User View

`TicketUserView` is a lightweight Mongo projection used during reconciliation. It contains only the ticket fields necessary to compare copied user names with their source users:

| Field | Meaning |
|---|---|
| `id` | Ticket identifier. |
| `tenantId` | Tenant boundary for the ticket and its users. |
| `assignedTo` | Identifier of the assigned user. |
| `assignedName` | Name copied for the assigned user. |
| `resolvedById` | Identifier of the user who resolved the ticket. |
| `resolvedByName` | Name copied for the resolving user. |

The class is a data carrier with an identifier annotation for Mongo projection handling. It intentionally mirrors the ticket property names consumed by the reconciliation job.

### User Full Names

`UserFullNames` creates a lookup map from `TenantScopedId` to normalized full name for a batch of users. The composite key prevents a user identifier from one tenant from being compared with a user from another tenant.

The helper:

- Iterates over the users in a reconciliation batch.
- Builds a tenant-and-user key for each source record.
- Reuses `UserEvent.fullName` so event updates and reconciliation use identical normalization.
- Returns a mutable `Map<TenantScopedId, String>` for efficient mismatch checks.

The class is non-instantiable because it provides only this stateless transformation.

## Event Publication Flow

```mermaid
sequenceDiagram
    participant Source as "User Source"
    participant Spec as "User Aggregate Spec"
    participant Bus as "Publishing Framework"
    participant Projection as "User On Tickets Projection"
    participant Tickets as "Ticket Projection Repository"

    Source->>Spec: Provide User aggregate
    Spec->>Spec: Create User Event
    Spec->>Bus: Publish users event
    Bus->>Projection: Deliver tenant-scoped record
    Projection->>Projection: Normalize first and last names
    alt Full name is empty
        Projection-->>Bus: Keep existing ticket copies
    else Full name is present
        Projection->>Tickets: Update matching ticket user names
        Tickets-->>Projection: Return updated count
    end
```

## Reconciliation Flow

Reconciliation verifies that denormalized ticket names still match their source users. It is intentionally conservative: a missing source user does not produce a mismatch because ticket copies are retained when a source user is deleted.

```mermaid
flowchart TD
    Start["Projected Ticket Batch"] --> Filter["Keep Tickets With Assigned Or Resolving User"]
    Filter --> Empty{{"Any User References?"}}
    Empty -->|"No"| Match["Return All Match"]
    Empty -->|"Yes"| Collect["Collect Tenant And User Identifiers"]
    Collect --> Load["Load Users By Tenant And Identifier"]
    Load --> Names["Build Tenant Scoped Name Map"]
    Names --> Compare["Compare Assigned Copy Then Resolving Copy"]
    Compare --> SourceMissing{{"Source User Missing?"}}
    SourceMissing -->|"Yes"| Ignore["Ignore Retained Copy"]
    SourceMissing -->|"No"| Same{{"Names Match Or Source Name Empty?"}}
    Same -->|"Yes"| Ignore
    Same -->|"No"| Report["Report Name Mismatch"]
    Ignore --> Result["Return Reconciliation Result"]
    Report --> Result
```

## Reconciliation Rules

`UserOnTicketsProjection.reconcile` follows these rules:

1. Tickets with neither `assignedTo` nor `resolvedById` are ignored.
2. User identifiers are collected across the batch and loaded with their tenant identifiers.
3. The assigned-user copy is checked first. If it matches, the resolving-user copy is checked next.
4. A tenant-aware key is required for every comparison.
5. A missing source user is treated as valid because the copied name may intentionally remain after deletion.
6. An empty source full name does not create a mismatch.
7. A mismatch is reported only when a source user exists, has a non-empty normalized name, and the copied name differs.

This ordering produces at most one mismatch per ticket and prioritizes the assigned-user copy when both user references are inconsistent.

## Data and Tenant Boundaries

Tenant isolation is central to this module. User identifiers are not treated as globally unique during reconciliation. Every lookup uses the pair of tenant identifier and user identifier, represented by `TenantScopedId`.

The publication event receives tenant context from the surrounding publishing framework. The event itself carries the user identity and name fields, while the projection combines those fields with the record tenant identifier before writing ticket copies.

## Batch Processing and Operational Behavior

The projection supports both direct and incremental synchronization:

- Direct application updates all matching ticket copies through the ticket projection repository.
- Change counting allows callers to estimate remaining work while respecting a limit.
- Batch application accepts a cursor-like `lastId` and a `batchSize`, allowing large updates to be divided into manageable operations.
- Empty-name events intentionally perform no writes, preserving a previously stored display name such as an email-based assignment label.

Debug logging records whether an update was skipped and how many ticket copies were changed. The module itself does not define retry policy or persistence transaction boundaries; those concerns remain with the publishing framework and repository infrastructure.

## Component Relationships

```mermaid
classDiagram
    class UserAggregateSpec {
        +String TYPE
        +getType()
        +toEvent(User)
        +projections()
    }
    class UserEvent {
        +String userId
        +String firstName
        +String lastName
        +fullName()
        +fullName(firstName, lastName)
    }
    class UserOnTicketsProjection {
        +name()
        +apply(record)
        +countChanges(record, limit)
        +applyBatch(record, lastId, batchSize)
        +reconcile(projectedItems)
    }
    class TicketUserView {
        +String id
        +String tenantId
        +String assignedTo
        +String assignedName
        +String resolvedById
        +String resolvedByName
    }
    class UserFullNames {
        +buildByTenantAndId(users)
    }
    UserAggregateSpec --> UserEvent : creates
    UserAggregateSpec --> UserOnTicketsProjection : registers
    UserOnTicketsProjection --> UserEvent : consumes
    UserOnTicketsProjection --> TicketUserView : reconciles
    UserOnTicketsProjection --> UserFullNames : builds lookup
    UserFullNames --> UserEvent : reuses name normalization
```

## Integration Contract

The module relies on the following surrounding contracts:

- The publishing API supplies `AggregateSpec`, `Projection`, published-record tenant context, and reconciliation result types.
- The user data model supplies `User` records with tenant, identifier, first-name, and last-name properties.
- The ticket projection repository supplies update, count, and batch-update operations for copied user names.
- The synchronous Mongo repository layer supplies the projected ticket data consumed by reconciliation.

These dependencies mean the module is a focused publishing and consistency layer rather than a standalone user-management service.

## Published Artifact Context

The module is packaged as part of the Maven artifact `com.openframe.oss:openframe-data-mongo-sync` at version `7.3.41` in the repository's generated ecosystem metadata. It is consumed transitively by OpenFrame services that use the synchronous Mongo data layer.

## Design Considerations

- **Minimal event payload:** Only fields required by the projection are published.
- **Consistent formatting:** Event application and reconciliation share one full-name normalization function.
- **Tenant-safe comparison:** Reconciliation keys include both tenant and user identifiers.
- **Deletion tolerance:** Retained ticket copies are not reported as mismatches when their source users no longer exist.
- **Name absence preservation:** Empty source names do not erase useful existing ticket display names.
- **Incremental repair:** Count and batch methods support controlled repair of large ticket populations.

## Limitations and Extension Points

The module currently synchronizes user names copied to tickets. It does not publish or reconcile other user attributes, and it does not define behavior for changing the ticket assignment identifiers themselves. Extensions should preserve the tenant-scoped keying strategy, the empty-name preservation rule, and the distinction between source records and denormalized ticket copies.
