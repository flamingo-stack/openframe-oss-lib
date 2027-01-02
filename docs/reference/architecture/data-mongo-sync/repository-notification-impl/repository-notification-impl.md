# Repository Notification Impl

## Purpose

The Repository Notification Impl module provides the tenant-aware MongoDB implementations for notification persistence. It sits below the notification repository contracts and turns recipient-facing operations into MongoDB queries, aggregations, bulk writes, and atomic upserts.

The module contains three implementations:

- `CustomNotificationRepositoryImpl` retrieves and counts notification inbox entries for a recipient.
- `CustomNotificationReadStateRepositoryImpl` creates read-state rows and answers unread-state queries.
- `CustomNotificationSettingsRepositoryImpl` stores per-user notification preferences.

All three implementations are enabled only when `openframe.tenant-isolation.enabled` is `true`. They extend `TenantAwareRepositorySupport`, so ordinary queries inherit the active tenant scope through the shared repository infrastructure.

## Location and Published Library

The source belongs to the `openframe-data-mongo-sync` Maven library, published by OpenFrame OSS Library as `com.openframe.oss:openframe-data-mongo-sync:7.3.41` according to the repository ecosystem facts.

Source files:

- [CustomNotificationRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/notification/impl/CustomNotificationRepositoryImpl.java)
- [CustomNotificationReadStateRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/notification/impl/CustomNotificationReadStateRepositoryImpl.java)
- [CustomNotificationSettingsRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/notification/impl/CustomNotificationSettingsRepositoryImpl.java)

## Architecture Overview

The module separates notification content from recipient-specific state. Notification documents hold the message and searchable metadata. Read-state documents connect a notification to a recipient and record whether it is unread, read, archived, or deleted. Settings documents hold user-level enablement and muted category preferences.

```mermaid
flowchart LR
    Caller["Notification caller"] --> Contracts["Notification repository contracts"]
    Contracts --> Impl["Repository Notification Impl"]
    Impl --> Scope["TenantAwareRepositorySupport"]
    Scope --> Mongo["TenantAwareMongoTemplate"]
    Mongo --> Notification["Notification documents"]
    Mongo --> ReadState["Notification read-state documents"]
    Mongo --> Settings["Notification settings documents"]
```

The implementations use three complementary access patterns:

1. **Read-state-first inbox reads**: locate matching read-state rows, then load notification documents and restore the read-state order.
2. **Bulk read-state insertion**: insert rows unordered and treat duplicate-key conflicts as already-existing rows when the failure contains only duplicate-key errors.
3. **Settings upsert**: atomically insert or update the settings row selected by the tenant-scoped user filter.

## Component Responsibilities

### Custom Notification Repository Implementation

`CustomNotificationRepositoryImpl` implements recipient inbox retrieval and counting.

Its main responsibilities are:

- Build recipient criteria from tenant scope, recipient identity, recipient type, and an optional customer restriction.
- Apply read-status, category, type, severity, title-search, and entity filters.
- Reject malformed cursors before querying MongoDB.
- Fetch only notification identifiers and statuses from read-state documents to reduce the first query's payload.
- Load matching notification documents in a second query.
- Reconstruct the result in the exact order returned by the read-state query.
- Refill sparse pages when read-state rows refer to notification documents that are no longer present.
- Count recipient rows without including deleted notifications by default.

The implementation is deliberately read-state-first because read status and recipient membership are properties of the recipient's inbox, not of the shared notification document.

#### Pagination and Refill

`findPageForRecipient` supports cursor-based pagination in either direction. A missing sort direction defaults to descending order. For backward pagination, the effective query direction is reversed so that the database can seek from the cursor in the appropriate direction.

The cursor is the notification identifier from the last fetched read-state row. Descending queries use a less-than position predicate; ascending queries use a greater-than predicate. Invalid non-blank cursors raise `InvalidCursorException` before a database query is issued.

A read-state row may outlive its notification document. To avoid returning a short page unnecessarily, the method fetches progressively larger read-state batches, up to 20 batches and a refill batch size capped at 500. The final page is limited to the requested size. If the refill limit is reached, the implementation logs a warning because some read-state rows could not be matched to notification documents.

```mermaid
flowchart TD
    Start["Request recipient page"] --> Validate["Validate cursor and direction"]
    Validate --> ReadStates["Query tenant-scoped read states"]
    ReadStates --> LoadNotifications["Load matching notifications by identifier"]
    LoadNotifications --> Preserve["Restore read-state order"]
    Preserve --> Enough{{"Requested page filled?"}}
    Enough -->|"Yes"| ReturnPage["Return limited page"]
    Enough -->|"No"| More{{"More rows and refill budget?"}}
    More -->|"Yes"| ReadStates
    More -->|"No"| Warn["Log short-page warning"]
    Warn --> ReturnPage
```

#### Filter Semantics

The recipient criteria always constrain both `recipientId` and `recipientType`. Optional filters are added only when supplied:

| Filter | Behavior |
|---|---|
| Read flag omitted | Includes `READ` and `UNREAD` rows while excluding `DELETED` rows |
| Read flag true | Includes `READ` and `ARCHIVED` rows |
| Read flag false | Includes only `UNREAD` rows |
| Categories | Uses an `in` predicate over notification categories |
| Types | Uses an `in` predicate over notification type values |
| Severities | Uses an `in` predicate over notification severity values |
| Search | Performs a case-insensitive literal regex search against the title |
| Entity | Applies both entity type and entity identifier; an incomplete pair is ignored |
| Customers | Narrows the criteria through `NotificationCustomerCriteria` when present |

The title search uses `Pattern.quote`, making user-provided search text literal rather than allowing it to inject regular-expression operators.

### Custom Notification Read State Repository Implementation

`CustomNotificationReadStateRepositoryImpl` owns recipient read-state writes and unread queries.

Its main responsibilities are:

- Insert read-state rows using unordered MongoDB bulk operations.
- Return an empty result without querying when the input list is empty.
- Treat acknowledged bulk inserts as successful for all supplied rows.
- Reconcile duplicate-key errors so concurrent or repeated creation is effectively idempotent.
- Check whether at least one unread row exists for a recipient and customer set.
- Aggregate unread rows by category.

The class is annotated with `CustomerScopeBypass` because a person's own read state is not filtered by the normal customer scope. Instead, customer membership is explicitly narrowed through `NotificationCustomerCriteria` for the relevant read-state query.

#### Duplicate-Key Reconciliation

Bulk insertion is unordered so independent rows can be processed even when one row conflicts with a unique index. If MongoDB reports only duplicate-key errors with code `11000`, and the inserted count plus duplicate indexes accounts for every input row, the method returns only the rows that were newly inserted. This gives callers a useful distinction between newly persisted rows and rows that already existed.

The exception is rethrown when:

- A write-concern error is present.
- Any bulk error is not a duplicate-key error.
- The reported inserted rows and duplicate indexes do not account for the complete input list.

```mermaid
flowchart TD
    Rows["Read-state rows"] --> Empty{{"Input empty?"}}
    Empty -->|"Yes"| EmptyResult["Return empty result"]
    Empty -->|"No"| Bulk["Unordered bulk insert"]
    Bulk --> Success{{"Acknowledged?"}}
    Success -->|"Yes"| Inserted["Return supplied rows"]
    Success -->|"No"| Failure["Inspect bulk exception"]
    Failure --> DuplicateOnly{{"Only duplicate-key errors and fully accounted?"}}
    DuplicateOnly -->|"Yes"| NewRows["Return non-duplicate rows"]
    DuplicateOnly -->|"No"| Rethrow["Rethrow exception"]
```

#### Unread Queries

`existsUnreadForCustomers` builds a tenant-scoped query constrained by recipient identity, recipient type, `UNREAD` status, and the customer set. It uses MongoDB existence semantics, avoiding retrieval of complete documents when the caller only needs a boolean.

`unreadCountsByCategoryForCustomers` applies the same predicate and groups matching read-state documents by `category`, returning `CategoryCount` projections.

### Custom Notification Settings Repository Implementation

`CustomNotificationSettingsRepositoryImpl` persists a user's notification settings using an upsert.

The update always writes:

- `enabled`, the master notification switch.
- `updatedAt`, set to the current instant.

The update sets `createdAt` only on insert. If `mutedGroups` is non-null, it replaces the stored muted-group set. A null value intentionally means that the field was not sent, so an existing muted-group value survives legacy master-only writes.

The query selects by `userId` and is executed through the tenant-aware MongoDB template. The expected unique index is tenant and user scoped. If two writers race and one loses the insert with `DuplicateKeyException`, the implementation performs `updateFirst` to settle the existing row.

The implementation notes that update-based writes do not receive entity-write tenant stamping callbacks. Tenant isolation therefore depends on the scoped filter and the collection's tenant-aware uniqueness/indexing strategy rather than on callback stamping.

## Data Flow

```mermaid
sequenceDiagram
    participant Caller as "Notification caller"
    participant Repo as "Repository implementation"
    participant Template as "Tenant-aware Mongo template"
    participant Mongo as "MongoDB"

    Caller->>Repo: Request recipient notifications
    Repo->>Repo: Build tenant and recipient criteria
    Repo->>Template: Find read-state rows
    Template->>Mongo: Query read-state collection
    Mongo-->>Template: Ordered identifiers and statuses
    Template-->>Repo: Read-state rows
    Repo->>Template: Find notification documents by identifiers
    Template->>Mongo: Query notification collection
    Mongo-->>Template: Notification documents
    Template-->>Repo: Notification documents
    Repo->>Repo: Restore read-state order and pair status
    Repo-->>Caller: Notification page
```

## Tenant Isolation and Conditional Activation

Each implementation is conditional on the property below:

```yaml
openframe:
  tenant-isolation:
    enabled: true
```

When the property is not enabled, Spring Boot does not register these implementations through their conditional annotations. When enabled, the implementations inherit common tenant behavior from `TenantAwareRepositorySupport` and use `TenantAwareMongoTemplate` for database access.

Tenant isolation is especially important in this module because notification content, read state, and settings are all user-visible. Recipient criteria are combined with the tenant criteria before execution, while customer restrictions are added explicitly where the operation accepts a customer set.

## Operational and Consistency Considerations

- **Concurrent read-state creation:** Duplicate-key reconciliation supports idempotent or concurrent insert attempts, but unexpected write-concern and non-duplicate failures remain visible to callers.
- **Sparse inboxes:** Missing notification documents can cause additional refill queries. The bounded refill loop prevents an unbounded read while logging when a page remains short.
- **Ordering:** The notification lookup uses an `in` query, which does not guarantee the original order. The implementation therefore reconstructs order from the read-state rows in memory.
- **Cursor safety:** Cursors are validated as MongoDB `ObjectId` values and are used as notification-id boundaries, preventing malformed cursor values from reaching the query layer.
- **Search behavior:** Title search is case-insensitive but literal, not a free-form regular-expression API.
- **Settings races:** A duplicate-key race is recovered with a follow-up update. Other database errors are not swallowed.
- **Deleted rows:** Default recipient counts exclude deleted read-state rows, while explicit read filtering can select active read or archived states.

## Maintenance Guide

When changing this module, preserve the following invariants:

1. Every recipient query must retain tenant and recipient identity constraints.
2. Notification-page ordering must remain the ordering of the read-state query, not the order returned by the notification lookup.
3. Cursor predicates must match the effective sort direction.
4. Read-state bulk reconciliation must not hide write-concern or partially accounted failures.
5. A null muted-group input must continue to preserve the stored value unless the contract is intentionally changed.
6. New filters should be applied consistently to both counting and page retrieval paths.
7. Any new notification document lookup must account for read-state rows whose referenced document is missing.

## Related Module Boundaries

The parent repository layer defines notification repository contracts and customer-criteria helpers, while this module supplies their MongoDB-backed implementations. Shared tenant configuration, MongoDB conversion, retry, and indexing behavior belongs to the surrounding data layer. This document intentionally does not duplicate those modules' implementation details.
