# Repository Organization Publishing

## Purpose

The Repository Organization Publishing module adapts persisted organization data for the OpenFrame publishing pipeline. It defines the organization aggregate type, converts an `Organization` document into an `OrganizationEvent`, and registers the projection responsible for reconciling organization information held by tickets.

The module is intentionally small and focused:

- `OrganizationAggregateSpec` is the Spring component that implements the publishing aggregate contract.
- `TicketOrganizationView` is the Mongo-oriented view model containing the ticket fields maintained by the organization projection.

The module belongs to the synchronous Mongo data layer and is packaged with the `openframe-data-mongo-sync` artifact.

## Scope And Responsibilities

### Aggregate Publishing

`OrganizationAggregateSpec` implements `AggregateSpec<Organization, OrganizationEvent>`. It supplies the publishing framework with:

- The aggregate type name, `organizations`.
- A conversion from an `Organization` document to an `OrganizationEvent`.
- The projection list that must be updated when an organization event is published.

The aggregate specification is registered as a Spring `@Component` and uses constructor injection through Lombok's `@RequiredArgsConstructor`.

### Ticket Organization Reconciliation

The aggregate specification registers an `OrganizationOnTicketsProjection`, which is not included among this module's two core components. That projection reconciles organization data on ticket records. `TicketOrganizationView` documents the subset of ticket properties that the reconciliation job reads and updates:

- `id`: the ticket identifier and Mongo document identifier.
- `tenantId`: the tenant boundary for the ticket.
- `organizationId`: the associated organization identifier.
- `organizationName`: the organization name stored on the ticket.

The view deliberately uses ticket property names because the projection operates against the ticket collection rather than the organization collection.

## Architecture Overview

```mermaid
flowchart LR
    organization_doc["Organization document"] --> aggregate_spec["OrganizationAggregateSpec"]
    aggregate_spec --> organization_event["OrganizationEvent"]
    organization_event --> publishing_pipeline["Publishing pipeline"]
    aggregate_spec --> ticket_projection["OrganizationOnTicketsProjection"]
    ticket_projection --> ticket_view["TicketOrganizationView"]
    ticket_view --> ticket_document["Ticket records"]
```

`OrganizationAggregateSpec` is the bridge between the organization persistence model and the publishing API. Its projection registration creates the downstream consistency path from an organization change to ticket organization fields.

## Components

### Organization Aggregate Spec

Source: [OrganizationAggregateSpec.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/publishing/OrganizationAggregateSpec.java)

The `OrganizationAggregateSpec` class has three responsibilities.

#### Aggregate Type

`getType()` returns the constant `organizations`. The publishing framework can use this value to identify organization aggregate events independently of the Java class name.

#### Event Conversion

`toEvent(Organization organization)` builds an `OrganizationEvent` with these values:

| Event field | Source | Conversion |
| --- | --- | --- |
| `organizationId` | `organization.getOrganizationId()` | Passed through |
| `name` | `organization.getName()` | Passed through |
| `isDefault` | `organization.getIsDefault()` | Null-safe Boolean conversion |
| `status` | `organization.getStatus()` | Passed through |

The default flag uses `Boolean.TRUE.equals(...)`. Consequently, only an explicitly true source value becomes true; null and false both become false. This prevents a nullable persistence field from producing a null event flag.

#### Projection Registration

`projections()` returns a singleton list containing `organizationOnTickets`. Returning the projection through the aggregate specification makes it part of the publishing framework's organization update lifecycle.

### Ticket Organization View

Source: [TicketOrganizationView.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/publishing/TicketOrganizationView.java)

`TicketOrganizationView` is a mutable data carrier with Lombok-generated accessors and constructors:

- `@Data` generates getters, setters, equality, hash-code, and string representation.
- `@NoArgsConstructor` supports framework and serializer construction.
- `@AllArgsConstructor` supports direct creation with all four fields.
- `@Id` marks `id` as the Mongo identifier for the view.

The class does not contain query or mutation behavior. Its role is to constrain the data shape used while reconciling ticket records, keeping the projection focused on the fields it needs.

## Event And Projection Flow

```mermaid
sequenceDiagram
    participant Store as "Organization store"
    participant Spec as "OrganizationAggregateSpec"
    participant Bus as "Publishing pipeline"
    participant Projection as "OrganizationOnTicketsProjection"
    participant Tickets as "Ticket collection"

    Store->>Spec: Supply Organization document
    Spec->>Spec: Convert document to OrganizationEvent
    Spec->>Bus: Identify aggregate type organizations
    Bus->>Projection: Apply organization event
    Projection->>Tickets: Reconcile organization fields
    Tickets-->>Projection: Return TicketOrganizationView data
```

The exact scheduling and transport behavior belongs to the publishing framework and the projection implementation. This module provides the aggregate adapter and the projection read model needed by that framework.

## Data Contracts

### Organization Event Contract

The converter emits an `OrganizationEvent` containing the organization identity, display name, default-organization flag, and status. The event is assembled with the builder API, which keeps the mapping explicit and avoids exposing the persistence document directly to downstream consumers.

The event type itself is imported by `OrganizationAggregateSpec` through the package-level publishing model. Its full definition is outside the two supplied core components, so consumers should treat the event class and the `AggregateSpec` interface as external contracts of the publishing API.

### Ticket View Contract

The ticket projection reads the following logical record shape:

```json
{
  "id": "ticket identifier",
  "tenantId": "tenant identifier",
  "organizationId": "organization identifier",
  "organizationName": "organization display name"
}
```

The values are strings in the Java view model. Tenant and organization identifiers are retained together so reconciliation can remain tenant-aware and can associate the ticket with the correct organization.

## Integration With The Mongo Data Layer

The module is located under `openframe-data-mongo-sync` and participates in the synchronous Mongo repository boundary. Its design separates concerns:

1. The organization document remains the source model for the aggregate.
2. `OrganizationAggregateSpec` defines the event-facing representation.
3. The publishing framework dispatches the resulting event.
4. The registered organization-on-tickets projection updates denormalized ticket fields.
5. `TicketOrganizationView` limits projection reads to the ticket fields required for reconciliation.

This arrangement supports denormalized read data without requiring ticket consumers to resolve organization details for every read.

## Operational Considerations

### Tenant Isolation

`TicketOrganizationView` includes `tenantId`, making tenant context part of the projection data shape. Any projection query or update using this view should preserve tenant boundaries and avoid matching records solely by organization identifier.

### Null Handling

The organization default flag is normalized during event conversion. A missing `isDefault` value does not propagate as null. Other mapped fields are passed through without local normalization in this module, so validation and domain constraints remain the responsibility of the organization model or publishing pipeline.

### Projection Consistency

Organization names are copied to ticket records through the registered projection. If an organization name changes, the publishing flow must process the resulting event so existing ticket denormalizations converge to the new value. The aggregate specification makes that projection part of the event's declared downstream work.

### Persistence Shape

`TicketOrganizationView` is a projection view, not a replacement for the ticket domain model. Its four fields should be treated as the minimum read shape required by organization reconciliation. Adding fields should be driven by a verified projection requirement rather than by general ticket model expansion.

## Extension Guidance

When changing this module:

- Preserve the aggregate type `organizations` unless the publishing contract is intentionally versioned.
- Keep event mapping explicit and review each field for nullability and semantic changes.
- Update the projection registration when adding another denormalized organization consumer.
- Preserve `tenantId` in ticket reconciliation paths to maintain tenant isolation.
- Keep `TicketOrganizationView` aligned with the Mongo field names consumed by the projection.
- Confirm compatibility with the publishing API before changing `AggregateSpec`, `Projection`, or `OrganizationEvent` integration points.

## Summary

Repository Organization Publishing is the organization-to-event adapter for the synchronous Mongo publishing layer. `OrganizationAggregateSpec` identifies organization aggregates, creates normalized `OrganizationEvent` instances, and registers the ticket reconciliation projection. `TicketOrganizationView` supplies the tenant-aware ticket fields used by that projection. Together, these components keep organization data and denormalized ticket organization data aligned while keeping persistence, event conversion, and projection responsibilities separate.
