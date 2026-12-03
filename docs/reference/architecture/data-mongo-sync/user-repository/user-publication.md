# User Publication

The User Publication module keeps user identity data synchronized with denormalized ticket views in MongoDB. It defines the published user event shape, identifies the `users` aggregate type, updates copied ticket names when a user's name changes, and reconciles existing ticket projections against their source users.

The module is part of the `data-mongo-sync` library and is consumed by the user repository publishing path. Its three primary components are:

- `UserAggregateSpec`, which maps a `User` aggregate to a published event and registers the ticket projection.
- `UserOnTicketsProjection`, which applies user-name changes to ticket copies and detects projection drift.
- `TicketUserView`, which contains only the ticket fields required for reconciliation.
- `UserFullNames`, which builds tenant-aware source-name lookups for reconciliation.

## Purpose and Scope

A ticket stores display-name copies for users referenced by assignment and resolution fields. Those copies make ticket reads efficient, but they can become stale when a user's first or last name changes. The User Publication module provides the projection contract that keeps those copies aligned without requiring every ticket query to join the user collection.

The module is responsible for:

1. Publishing a compact event containing the user's identifier and name parts.
2. Registering the `user-on-tickets` projection for the `users` aggregate.
3. Updating assigned-user and resolving-user names in ticket projections.
4. Processing updates in batches when a projection contains many tickets.
5. Reconciling copied ticket names with the current tenant-scoped user records.
6. Preserving existing ticket copies when a user has no usable name or the source user has been deleted.

It does not define the complete user document, ticket document, repository query implementation, or publication transport. Those concerns are supplied by the surrounding data, persistence, and publishing infrastructure.

## Module Position

The module is located under the user repository area of `data-mongo-sync`. At runtime, it connects user aggregates to the ticket projection repository and the user repository:

```mermaid
flowchart LR
    UserAggregate["User aggregate"] --> AggregateSpec["UserAggregateSpec"]
    AggregateSpec --> UserEvent["UserEvent"]
    UserEvent --> Projection["UserOnTicketsProjection"]
    Projection --> TicketRepository["TicketProjectionRepository"]
    TicketRepository --> TicketView["TicketUserView"]
    Projection --> UserRepository["UserRepository"]
    UserRepository --> FullNames["UserFullNames"]
    FullNames --> Reconciliation["Reconciliation result"]
```

The aggregate specification is the composition point. It declares the aggregate type, converts a source user to an event, and exposes the projection list. The projection then uses the ticket repository for writes and the user repository for reconciliation reads.

## Core Components

### User Aggregate Specification

`UserAggregateSpec` is a Spring component implementing `AggregateSpec<User, UserEvent>`.

Its public contract is:

- Aggregate type: `users`.
- Source aggregate: `User`.
- Published event: `UserEvent`.
- Registered projection: `UserOnTicketsProjection`.

The event conversion copies only `id`, `firstName`, and `lastName`. This keeps the publication payload focused on the fields needed by the downstream projection:

```java
UserEvent.builder()
        .userId(user.getId())
        .firstName(user.getFirstName())
        .lastName(user.getLastName())
        .build();
```

The class comment also establishes that `AuthUser` extends `User`, so an `AuthUserRepository` can use the same aggregate specification. The specification therefore serves both ordinary user persistence and the authentication-user subtype where that repository participates in publication.

### User Event

`UserEvent` is the published representation of a user-name change. It contains:

| Field | Meaning |
| --- | --- |
| `userId` | Source user identifier. |
| `firstName` | Current first name, which may be absent. |
| `lastName` | Current last name, which may be absent. |

The `fullName()` method derives the display name used by ticket copies. The static `fullName(firstName, lastName)` helper:

1. Ignores null or blank parts.
2. Trims each remaining part.
3. Joins the remaining parts with one space.

Consequently, a missing first or last name does not produce leading, trailing, or repeated separator spaces. If both parts are missing or blank, the derived full name is empty.

`fullName()` is intentionally a derived convenience method rather than a bean property. The source comment notes that it is not a getter, so the derived value is not included as an additional event payload field.

### User-on-Tickets Projection

`UserOnTicketsProjection` implements `Projection<UserEvent, TicketUserView>` and is registered under the name `user-on-tickets`.

The projection declares:

- Projected source event: `UserEvent`.
- Projected target entity: `Ticket`.
- Reconciliation view: `TicketUserView`.
- Write dependency: `TicketProjectionRepository`.
- Source lookup dependency: `UserRepository`.

It has three operational paths:

- `apply`, for applying a single publication record.
- `countChanges`, for counting affected ticket copies up to a caller-provided limit.
- `applyBatch`, for updating ticket copies incrementally from a supplied last identifier.

It also implements `reconcile`, which compares ticket copies with current users.

### Ticket User View

`TicketUserView` is a lightweight Mongo projection model. It is annotated with Spring Data's `@Id` and contains only the fields needed to locate copied user names:

| Field | Role in reconciliation |
| --- | --- |
| `id` | Ticket identifier used in mismatch reporting and batch progression. |
| `tenantId` | Tenant boundary for source-user lookup and comparison. |
| `assignedTo` | Identifier of the assigned user. |
| `assignedName` | Copied name of the assigned user. |
| `resolvedById` | Identifier of the resolving user. |
| `resolvedByName` | Copied name of the resolving user. |

The view intentionally mirrors the ticket property names used by the projection query. It does not represent the complete ticket document.

### User Full Names

`UserFullNames` is a stateless utility that converts a list of source users into a map keyed by `TenantScopedId`. Each key combines a tenant identifier and user identifier, preventing an identifier from one tenant from being compared with a user from another tenant.

For every source user, it computes the same normalized display name as `UserEvent.fullName(firstName, lastName)`. The resulting map is used only during reconciliation and is not persisted by this module.

## Publication Flow

The normal publication path begins with a user aggregate and ends with updates to copied names on tickets:

```mermaid
sequenceDiagram
    participant Source as User Repository
    participant Spec as User Aggregate Spec
    participant Bus as Publishing Framework
    participant Projection as User on Tickets Projection
    participant Tickets as Ticket Projection Repository

    Source->>Spec: Provide User aggregate
    Spec->>Spec: Convert User to UserEvent
    Spec->>Bus: Publish type users
    Bus->>Projection: Deliver UserEvent record
    Projection->>Projection: Derive normalized full name
    alt Full name is empty
        Projection-->>Bus: Keep existing ticket copies
    else Full name is available
        Projection->>Tickets: Update copied names for tenant and user
        Tickets-->>Projection: Return updated count
    end
```

The tenant identifier comes from the published record, while the user identifier and name parts come from the event. The projection passes the tenant and user identity to the ticket repository so updates remain tenant-scoped.

## Applying Records

### Single-Record Application

`apply` derives the full name from the event. If that name is empty, it logs a debug message and returns without changing ticket copies. This behavior is deliberate: a blank user name must not erase a previously stored ticket display name because that copy may contain a useful email-based display value created during assignment.

When a name is available, `apply` calls the ticket projection repository's `updateUserNames` operation with:

- Tenant identifier from the publication record.
- User identifier from the event.
- Normalized full name from the event.

The returned update count is logged for diagnostics.

### Bounded Change Counting

`countChanges` uses the same empty-name rule as `apply`. For a non-empty name, it asks the ticket projection repository to count ticket copies that need the new name, passing the caller's `limit`. This enables bounded planning or progress reporting without scanning an unbounded result set.

### Batch Application

`applyBatch` also skips empty names. Otherwise, it calls `updateUserNamesBatch` with:

- Tenant identifier.
- User identifier.
- Normalized full name.
- `lastId`, representing the caller's current position.
- `batchSize`, limiting the work performed in one invocation.

The method returns the repository's next position value. An empty name returns `null`, indicating that no batch work is required for that record.

```mermaid
flowchart TD
    Start["Receive UserEvent"] --> Name["Build normalized full name"]
    Name --> HasName{{"Name is non-empty?"}}
    HasName -->|"No"| Keep["Keep existing ticket copies"]
    HasName -->|"Yes"| Count["Count or update matching tickets"]
    Count --> Batch{{"Batch mode?"}}
    Batch -->|"No"| Complete["Log update count"]
    Batch -->|"Yes"| Cursor["Return next ticket cursor"]
```

## Reconciliation Flow

Reconciliation checks whether copied names still match the current user records. It is designed to be safe around deleted users and tickets that do not reference users.

The process is:

1. Filter the supplied ticket views to records with either an assignee or resolver.
2. Return an all-match result when no ticket references a user.
3. Collect tenant identifiers and referenced user identifiers.
4. Remove null user identifiers before querying the user repository.
5. Load users for the collected tenant and user sets.
6. Build a tenant-and-user keyed map of normalized full names.
7. Check the assignee copy first.
8. If the assignee matches, check the resolver copy.
9. Return mismatches for copies whose source exists and whose name differs.

```mermaid
flowchart TD
    Views["TicketUserView records"] --> Referenced["Keep views with assignee or resolver"]
    Referenced --> Empty{{"Any referenced tickets?"}}
    Empty -->|"No"| AllMatch["Return all-match result"]
    Empty -->|"Yes"| Keys["Collect tenant and user identifiers"]
    Keys --> Load["Load source users"]
    Load --> Names["Build tenant-scoped full-name map"]
    Names --> CompareAssigned["Compare assigned-name copy"]
    CompareAssigned --> CompareResolved["Compare resolved-name copy when needed"]
    CompareResolved --> Result["Return mismatch list"]
```

### Assignee Precedence

For each ticket, reconciliation checks `assignedTo` and `assignedName` before checking `resolvedById` and `resolvedByName`. If the assignee copy is mismatched, that mismatch is returned and the resolver copy is not evaluated for that ticket. If the assignee is absent or matches, the resolver copy is considered.

This produces at most one mismatch per ticket and gives the assignee copy deterministic precedence.

### Deleted Sources

A ticket copy is retained when its source user no longer exists. Reconciliation therefore treats a missing tenant-and-user key as a match rather than reporting a mismatch. This preserves historical ticket display data and avoids treating deletion as a name inconsistency.

### Empty Source Names

A source user whose normalized name is empty also produces no mismatch. This is consistent with the apply path, which preserves existing copies when a publication event has no usable name.

## Data and Identity Rules

The module applies several rules consistently across publication and reconciliation:

- Names are normalized by ignoring blank parts and trimming non-blank parts.
- Tenant identity is always paired with user identity through `TenantScopedId` during reconciliation.
- Empty names do not overwrite existing ticket copies.
- Missing source users do not create reconciliation mismatches.
- A ticket may reference a user through assignment, resolution, or both.
- The event contains source identity and name parts, not a precomputed payload `fullName` field.

These rules prevent accidental cross-tenant comparisons and preserve useful historical display values.

## Dependencies and Integration Boundaries

The module relies on the following surrounding contracts:

| Dependency | Use |
| --- | --- |
| `AggregateSpec<User, UserEvent>` | Defines aggregate type, event conversion, and projection registration. |
| `Projection<UserEvent, TicketUserView>` | Defines application, counting, batching, and reconciliation hooks. |
| `User` | Supplies source identifier, tenant identifier, and name parts. |
| `UserEvent` | Carries the published user identity and name data. |
| `TicketProjectionRepository` | Counts and updates copied names on ticket projections. |
| `UserRepository` | Loads source users for reconciliation. |
| `TenantScopedId` | Provides tenant-aware lookup keys. |
| `Ticket` | Declared as the projected domain class by `UserOnTicketsProjection`. |
| Spring and Lombok | Supply component discovery, data methods, constructors, and logging support. |

The implementation does not expose an HTTP endpoint. Its integration boundary is the publication framework and the Mongo repositories that it composes.

## Operational Considerations

### Observability

The projection emits debug logs for two important outcomes:

- A record was skipped because the user had no usable name.
- A user name was applied to a reported number of ticket copies.

These messages include the projection name, user identifier, tenant identifier, and, for successful updates, the number of changed ticket copies.

### Bounded Work

Use `countChanges` with a limit and `applyBatch` with a batch size for large ticket populations. The repository-provided cursor returned by `applyBatch` should be passed back as `lastId` on the next invocation.

### Consistency Model

Ticket names are denormalized copies. They may temporarily differ from their source user between publication and projection processing. Reconciliation provides a separate correction-detection path, while the apply path performs the normal forward update.

### Safe Name Removal

Because blank names intentionally leave copies unchanged, removing a user's name does not clear assignment or resolution display values on existing tickets. Any workflow that needs to clear those values must be implemented by a separate, explicitly defined policy rather than inferred from this projection.

## Source Files

- [`UserAggregateSpec.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/UserAggregateSpec.java)
- [`UserEvent.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/UserEvent.java)
- [`UserOnTicketsProjection.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/UserOnTicketsProjection.java)
- [`TicketUserView.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/TicketUserView.java)
- [`UserFullNames.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/user/publishing/UserFullNames.java)
