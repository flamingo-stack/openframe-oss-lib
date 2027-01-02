# Repository Ticket Publishing

## Purpose

The Repository Ticket Publishing module defines how ticket changes are converted into published events and how ticket data is projected for time-entry lookups. It is a small integration boundary inside the synchronous Mongo data layer: the ticket aggregate is mapped to a stable event shape, and a projection is registered to reconcile the ticket fields required by time-entry views.

The module contains two documented components:

- [`TicketAggregateSpec`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/publishing/TicketAggregateSpec.java) — declares the published aggregate type, maps a `Ticket` to a `TicketEvent`, and registers the ticket-to-time-entry projection.
- [`TimeEntryTicketView`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/publishing/TimeEntryTicketView.java) — stores the ticket fields reconciled for time-entry consumers.

## Architecture Overview

The module sits between ticket persistence operations and the publishing framework. `TicketAggregateSpec` is discovered as a Spring component and supplies the publishing framework with the aggregate type, event conversion, and projection list. The projection consumes the resulting ticket event and updates the time-entry-oriented view represented by `TimeEntryTicketView`.

```mermaid
flowchart TD
    TicketRepository["Ticket Repository"] --> TicketSpec["Ticket Aggregate Spec"]
    TicketOperations["Ticket Repository Operations"] --> TicketSpec
    TicketSpec --> TicketEvent["Ticket Event"]
    TicketSpec --> Projection["Ticket On Time Entries Projection"]
    Projection --> TimeEntryView["Time Entry Ticket View"]
    TimeEntryView --> Mongo["Mongo Persistence"]
```

The repository comment identifies two ticket write paths that publish with this specification:

1. `TicketRepository` publishes using the aggregate specification.
2. `TicketRepositoryOperationsImpl.updateTitle` also writes outside the repository path and publishes using the same specification.

This shared specification keeps the event mapping and projection registration consistent across both paths.

## Components

### Ticket Aggregate Spec

`TicketAggregateSpec` implements `AggregateSpec<Ticket, TicketEvent>` and is annotated as a Spring `@Component`. Its responsibilities are:

- Declaring the aggregate publication type as `tickets` through the `TYPE` constant.
- Returning `tickets` from `getType()` so the publishing framework can identify ticket events.
- Converting a `Ticket` into a `TicketEvent` in `toEvent(Ticket ticket)`.
- Copying the ticket identifier into `ticketId`.
- Copying the ticket title into `title`.
- Returning the `TicketOnTimeEntriesProjection` from `projections()` as the module's registered projection.

The event conversion deliberately exposes only the ticket identifier and title in the provided implementation. Other ticket fields are not included by this aggregate specification.

```mermaid
flowchart LR
    Ticket["Ticket"] --> Convert["toEvent"]
    Convert --> Event["Ticket Event"]
    Event --> EventId["ticketId"]
    Event --> EventTitle["title"]
    Event --> Projection["Ticket On Time Entries Projection"]
```

The projection dependency is constructor-injected through Lombok's `@RequiredArgsConstructor`. This makes the projection an explicit part of the aggregate publishing contract rather than an independently discovered side effect.

### Time Entry Ticket View

`TimeEntryTicketView` is a Mongo-oriented view model for ticket information needed by time-entry processing. It uses Spring Data's `@Id` annotation on `id` and Lombok annotations for data access and construction:

- `@Data` supplies standard accessors and value-oriented utility methods.
- `@NoArgsConstructor` supports framework and persistence construction.
- `@AllArgsConstructor` supports complete object construction in application code or tests.
- `@Id` identifies `id` as the persistence identifier.

Its fields are:

| Field | Role |
| --- | --- |
| `id` | Persistence identifier for the view document. |
| `tenantId` | Tenant ownership boundary for the view record. |
| `ticketId` | Identifier of the source ticket. |
| `ticketTitle` | Ticket title reconciled into the time-entry view. |

The source comment states that these are the fields reconciled by `TicketOnTimeEntriesProjection` and that the job reads only these fields. Consequently, this class is a focused read model rather than a complete copy of the `Ticket` aggregate.

## Event and Projection Flow

A ticket write enters the publishing boundary through a repository or repository-operations path. The aggregate specification converts the ticket to a compact event and exposes its projection. The projection then reconciles ticket identity and title into the time-entry view.

```mermaid
sequenceDiagram
    participant Repository as "Ticket Repository"
    participant Spec as "Ticket Aggregate Spec"
    participant Publisher as "Publishing Framework"
    participant Projection as "Ticket On Time Entries Projection"
    participant View as "Time Entry Ticket View"

    Repository->>Spec: Supply Ticket aggregate
    Spec->>Publisher: Return tickets aggregate type
    Spec->>Publisher: Convert Ticket to TicketEvent
    Publisher->>Projection: Apply TicketEvent
    Projection->>View: Reconcile ticketId and ticketTitle
    View-->>Projection: Persisted time-entry ticket view
```

The same flow applies when `TicketRepositoryOperationsImpl.updateTitle` performs a write outside the primary repository implementation, because both paths use the same `TicketAggregateSpec` contract.

## Data Contract

### Published Aggregate Type

The aggregate type is the literal value `tickets`. Consumers of the publishing framework can use this type to distinguish ticket events from other aggregate events.

### Ticket Event Shape

Based on the provided implementation, the event produced by `toEvent` contains:

| Event field | Source |
| --- | --- |
| `ticketId` | `Ticket.getId()` |
| `title` | `Ticket.getTitle()` |

The concrete `TicketEvent` type is imported from the ticket publishing model and is not included among this module's supplied core components. Its full declaration should therefore be treated as an external contract to this module.

### Time-Entry View Shape

The projection-facing view contains tenant and ticket identity plus the ticket title:

```text
TimeEntryTicketView
  id         persistence identifier
  tenantId   tenant boundary
  ticketId   source ticket identifier
  ticketTitle reconciled ticket title
```

The view's field names are intentionally different from the event's title field: the event uses `title`, while the read model stores the reconciled value as `ticketTitle`.

## Integration Boundaries

### Spring Integration

`TicketAggregateSpec` is registered as a Spring component. Spring constructs it with the projection dependency, allowing the publishing framework to consume the specification from the application context.

`TimeEntryTicketView` is a persistence model. Its no-argument constructor and Spring Data identifier annotation support framework-managed materialization and persistence.

### Mongo Persistence

The module does not define a repository interface or a Mongo collection configuration in the supplied components. It provides the view class consumed by the projection and relies on the surrounding Mongo data module for persistence conventions and infrastructure.

### Publishing Framework

The module depends on the publishing abstractions `AggregateSpec` and `Projection`. The aggregate specification is responsible for the event boundary, while the projection is responsible for maintaining a query-oriented view. This separation keeps ticket event mapping independent from the details of time-entry view persistence.

## Operational Considerations

- **Consistency across write paths:** Changes made through both the ticket repository and `TicketRepositoryOperationsImpl.updateTitle` should use the same aggregate specification so that event conversion and projection registration remain aligned.
- **Tenant isolation:** `TimeEntryTicketView` carries `tenantId`; projection and persistence behavior must preserve that tenant association when reconciling records.
- **Partial event payload:** The provided event mapper publishes only the ticket ID and title. Consumers should not assume that the event contains the complete ticket document.
- **Projection scope:** The supplied view comment states that the consuming job reads only the fields declared by `TimeEntryTicketView`. Adding fields to the view should therefore be driven by an actual projection or job requirement.
- **Title updates:** Because the event includes `title`, title changes are directly representable in the published event and can update `ticketTitle` in the time-entry view.

## Testing Guidance

Tests for this module should focus on the contract visible in the supplied components:

1. Verify that `getType()` returns `tickets`.
2. Verify that `toEvent` copies the ticket ID to `ticketId`.
3. Verify that `toEvent` copies the ticket title to `title`.
4. Verify that `projections()` exposes the injected `TicketOnTimeEntriesProjection`.
5. Verify that `TimeEntryTicketView` can be constructed with all four fields and that its persistence identifier is `id`.
6. Verify that a title-change publication updates the time-entry view's `ticketTitle` through the projection integration.
7. Verify that tenant identity is retained when a view is reconciled.

The final projection behavior depends on `TicketOnTimeEntriesProjection`, which was referenced by the supplied component but was not included in the provided core component set. Tests of that behavior should be located with the projection implementation or with the repository integration tests that exercise it.

## Module Boundaries

This is a leaf module under the synchronous Mongo data layer. It does not contain controllers, service orchestration, or a standalone API surface. Its public boundary is the aggregate specification and the projection view used by the surrounding ticket and time-entry persistence workflows.

For deployment, API, and application-level usage, refer to the platform documentation for the service that embeds the OpenFrame OSS Library. No additional module links are included here because the supplied module tree does not provide verified documentation files for those modules.
