# Repository Ticket

The Repository Ticket module provides the MongoDB persistence operations for tenant-scoped tickets and their attachments. It is part of the `openframe-data-mongo-sync` artifact and sits between ticket-facing services and MongoDB. The module concentrates query construction, keyset pagination, status and denormalized-field maintenance, activity stamping, repeat deduplication, and idempotent attachment insertion.

## Scope and Responsibilities

The module exposes two operation contracts:

- **Ticket Attachment Upsert Operations** stores attachment metadata at most once for a tenant and ticket, while distinguishing a newly inserted record from an existing record.
- **Ticket Repository Operations** queries and mutates `Ticket` documents, including filtering, pagination, status transitions, metrics, copied-name maintenance, requester migration, activity state, and repeat handling.

The implementation is tenant-aware and is enabled when `openframe.tenant-isolation.enabled` is `true`. It uses Spring Data MongoDB through `TenantAwareMongoTemplate` and `MongoTemplate` operations.

## Architecture Overview

```mermaid
flowchart TD
    caller["Ticket-facing Service"] --> contract["Repository Ticket Contracts"]
    contract --> attachment["Attachment Upsert Operations"]
    contract --> ticket["Ticket Repository Operations"]
    attachment --> mongo["MongoDB Ticket Collections"]
    ticket --> mongo
    ticket --> cursor["Cursor Support"]
    ticket --> tenant["Tenant Isolation Support"]
    ticket --> publish["Optional Outbox Publishing"]
    publish --> projections["Ticket Projections"]
```

`TicketRepositoryOperationsImpl` inherits tenant query behavior from `TenantAwareRepositorySupport`. Its optional `OutboxPublisher` and `TicketAggregateSpec` dependencies ensure that title updates can participate in projection publishing when publishing is configured, while allowing direct persistence when those collaborators are unavailable.

## Sub-Modules

- [Attachment Upsert](repository-ticket/attachment-upsert/attachment-upsert.md) — idempotent attachment insertion, deterministic identity, and concurrent duplicate handling.
- [Ticket Repository Operations](repository-ticket/ticket-repository-operations/ticket-repository-operations.md) — ticket filtering, pagination, aggregation, targeted updates, activity tracking, and deduplication.

These child documents contain the detailed component responsibilities and implementation flows for the two operation families.

## Data and Query Flow

```mermaid
flowchart LR
    request["Filter or Mutation Request"] --> scope["Tenant and Owner Scope"]
    scope --> criteria["Mongo Criteria"]
    criteria --> operation["Query, Aggregation, or Targeted Update"]
    operation --> ticket_doc["Ticket Document"]
    ticket_doc --> response["Ticket or Aggregate Result"]
    operation --> event["Optional Outbox Change"]
```

## Ticket Query Behavior

`buildTicketQuery` combines independent criteria into a MongoDB query. Supported dimensions include ticket number, status ID and kind, organization, assignee and unassigned state, device, requester, creation source, type, escalation, pending approval, external references, deduplication key, creation time, update time, activity state, and free-text search.

Owner-scoped queries support device visibility and linked requester email visibility. When an organization assignment cutoff is present, owner-visible tickets are restricted to tickets created at or after that cutoff. Legacy documents remain compatible: missing ticket types are treated as support requests, missing activity timestamps fall back to creation time, and absent boolean flags behave as false for negative filters.

## Pagination and Ordering

The module uses keyset pagination rather than offset pagination. Sortable fields are explicitly allowlisted and include the MongoDB ID, ticket number, status kind, organization name, assignee name, device hostname, creation and update timestamps, resolution time, last activity time, and order. The MongoDB ID is used as a deterministic tie-breaker.

Cursors encode the selected sort field, direction, sort value, and ticket ID. Invalid or unrecognized cursors raise `InvalidCursorException`. Cursor criteria are merged under `$and` so they can safely coexist with search `$or` clauses and other compound criteria.

## Mutation and Consistency Model

Targeted updates deliberately avoid full-document saves when a change should not redefine ticket freshness or create optimistic-lock conflicts:

- Activity and awaiting-client updates modify only activity fields and increment the version by zero.
- Repeat recording increments repeat metadata and stamps activity without conflicting with technician edits.
- Pending-approval updates preserve the version.
- Copied display fields such as organization name, device hostname, assignee name, and resolver name are refreshed with multi-document updates.
- Status movement updates status fields and `updatedAt`; a conditional single-ticket move prevents overwriting an unexpected source status.
- Title updates use the outbox publisher when available and retry a safe plain `$set` after an optimistic-lock conflict.

## Metrics and Projections

The repository provides tenant-scoped counts by status kind and status ID, total ticket count, and average resolution time for tickets with both creation and resolution timestamps. `TicketAggregateSpec` is supplied optionally for publication workflows; the ticket publishing companion in the module tree can consume the resulting aggregate changes.

## Attachment Idempotency

Attachment identity is deterministic from the tenant ID and logical storage path. The implementation uses MongoDB `findAndModify` with upsert semantics and `setOnInsert`, preserving the first committed metadata on retries. If concurrent insertion produces a duplicate-key error outside a transaction, the implementation reads the committed copy from the primary. Inside an active transaction, the duplicate-key exception is rethrown so transaction handling remains explicit.

## Integration Boundaries

The Repository Ticket module depends on concepts supplied by neighboring parts of `openframe-data-mongo-sync`, including tenant-aware repository support, cursor models, ticket documents and filters, ticket publishing specifications, and core exception types. It does not define API endpoints or UI behavior; those concerns belong to higher-level service and API modules.

## Operational Considerations

- Enable tenant isolation for `TicketRepositoryOperationsImpl` to be registered.
- Treat sortable-field validation as part of the request boundary; unsupported sort fields must not be passed to the repository.
- Preserve cursor sort field and direction when fetching subsequent pages.
- Use attachment insertion results when callers need to distinguish an idempotent retry from a new attachment.
- Prefer targeted activity and repeat methods for message or alert updates so ordinary ticket edits do not encounter avoidable optimistic-lock conflicts.
- Keep tenant criteria intact for aggregate and count operations.

## Component Inventory

| Component | Responsibility |
| --- | --- |
| `TicketAttachmentUpsertOperations` | Contract for idempotent attachment insertion. |
| `TicketAttachmentUpsertOperationsImpl` | MongoDB upsert implementation with deterministic IDs and race handling. |
| `TicketRepositoryOperations` | Contract for ticket queries, pagination, metrics, and targeted mutations. |
| `TicketRepositoryOperationsImpl` | Tenant-aware MongoDB implementation of the ticket repository contract. |

## Source Repository

The implementation is maintained in the [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib) repository under `openframe-data-mongo-sync`.
