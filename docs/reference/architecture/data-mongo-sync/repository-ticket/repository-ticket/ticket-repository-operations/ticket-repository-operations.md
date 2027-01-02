# Ticket Repository Operations

The Ticket Repository Operations module is the tenant-aware MongoDB persistence boundary for tickets. It centralizes query construction, keyset pagination, status transitions, aggregate metrics, denormalized-field maintenance, activity updates, and repeat deduplication.

## Components

- `TicketRepositoryOperations` defines the repository contract.
- `TicketRepositoryOperationsImpl` implements the contract with Spring Data MongoDB and is conditional on `openframe.tenant-isolation.enabled=true`.

## Query Construction

`buildTicketQuery` combines ticket filters, literal case-insensitive search, explicit ticket-ID restrictions, activity criteria, date ranges, external references, and `ClientOwnerScope` visibility. Search covers title, device hostname, organization name, and assignee name; numeric-only search can also match an exact ticket number.

Legacy compatibility is intentional: missing ticket types match `SUPPORT_REQUEST`, absent boolean flags behave as false for negative filters, and missing activity timestamps fall back to `createdAt`. Owner visibility combines owner machine and organization criteria with linked requester-email visibility when applicable.

```mermaid
flowchart TD
    filter["Ticket Query Filter"] --> criteria["Mongo Criteria"]
    owner["Client Owner Scope"] --> visibility["Visibility Union"]
    search["Search Text"] --> text["Literal Text Criteria"]
    activity["Activity Filter"] --> activityCriteria["Activity Criteria"]
    criteria --> query["Combined Tenant Query"]
    visibility --> query
    text --> query
    activityCriteria --> query
```

## Keyset Pagination

Supported sort fields are `_id`, `ticketNumber`, `statusKind`, `organizationName`, `assignedName`, `deviceHostname`, `createdAt`, `updatedAt`, `resolvedAt`, `lastActivityAt`, and `order`. Every sort uses `_id` as a tie-breaker. Cursors preserve field, direction, sort value, and ticket ID. Invalid cursor positions, IDs, directions, or numeric values raise `InvalidCursorException`.

The cursor bound is merged under `$and` so existing search `$or` clauses and other query criteria remain intact. Forward and backward traversal reverse the fetch direction as needed.

## Metrics and Status Operations

The implementation provides tenant-scoped counts by status kind and status ID, total count, and average resolution time for records having both `createdAt` and `resolvedAt`. Status reassignment updates all matching records, while single-ticket movement checks the expected source status before applying the transition. Audit reads use a narrow primary-read projection.

## Targeted Updates

The repository updates titles, pending approval, copied organization and device names, assignee and resolver names, requester references, activity timestamps, and awaiting-client state. Activity and repeat updates use targeted writes with a zero version increment so chat messages and alert storms do not create avoidable optimistic-lock conflicts or redefine `updatedAt`.

Title updates optionally use `OutboxPublisher` and `TicketAggregateSpec` so projection changes are published. Without those collaborators, the update is written directly. A concurrent optimistic-lock conflict is retried because the title operation is an idempotent plain `$set`.

## Repeat Deduplication

Repeat operations target only open tickets whose `dedupKey` matches and whose key is active. `recordRepeat` increments the repeat count and stamps repeat and activity timestamps. `isDedupKeyHeldByAnotherOpenTicket` checks ownership by another ticket, and `updateLastRepeatDigest` performs a compare-and-set update to prevent a later repeat from overwriting a newer digest.

## Consistency Boundaries

The implementation extends `TenantAwareRepositorySupport` and uses `TenantAwareMongoTemplate`. Count and aggregation methods explicitly apply tenant criteria. Denormalized-field maintenance targets only records whose source ID matches and whose copied value differs. Requester removal can preserve the final display name and either set or unset the phone number.

```mermaid
sequenceDiagram
    participant Service as "Ticket Service"
    participant Repo as "Repository Operations"
    participant Mongo as "MongoDB"
    Service->>Repo: Build query or targeted mutation
    Repo->>Repo: Apply tenant and visibility rules
    Repo->>Mongo: Execute bounded query or update
    Mongo-->>Repo: Ticket, count, aggregate, or update result
    Repo-->>Service: Repository result
```

## Source Components

- [`TicketRepositoryOperations.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketRepositoryOperations.java)
- [`TicketRepositoryOperationsImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/ticket/TicketRepositoryOperationsImpl.java)
