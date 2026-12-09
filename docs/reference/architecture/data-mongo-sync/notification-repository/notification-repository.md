# Notification Repository

The Notification Repository module provides tenant-scoped MongoDB persistence for notification delivery state, notification reads, and per-user notification preferences. It is part of the `openframe-data-mongo-sync` library and exposes repository contracts plus conditional implementations backed by `TenantAwareMongoTemplate`.

The module deliberately separates notification content from recipient-specific state. A notification page is first selected through `NotificationReadState` rows, then hydrated from `Notification` documents while preserving the selected order. Read-state writes and settings writes are optimized for idempotency and concurrent updates.

## Scope and Responsibilities

The Notification Repository has three responsibilities:

- Query a recipient's notifications with read-state, category, type, severity, entity, title, cursor, and ordering filters.
- Insert recipient read-state rows in unordered bulk mode while tolerating duplicate-key races.
- Upsert a user's enabled flag and muted notification groups without overwriting omitted legacy preference fields.

All concrete implementations are enabled only when `openframe.tenant-isolation.enabled` is `true`. They inherit tenant-aware query behavior from `TenantAwareRepositorySupport`.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Notification Service or API Caller"] --> Contracts["Repository Contracts"]
    Contracts --> QueryRepo["Custom Notification Repository"]
    Contracts --> ReadRepo["Custom Notification Read State Repository"]
    Contracts --> SettingsRepo["Custom Notification Settings Repository"]
    QueryRepo --> ReadStates["Notification Read State Collection"]
    QueryRepo --> Notifications["Notification Collection"]
    ReadRepo --> ReadStates
    SettingsRepo --> Settings["Notification Settings Collection"]
    QueryRepo --> TenantTemplate["Tenant Aware Mongo Template"]
    ReadRepo --> TenantTemplate
    SettingsRepo --> TenantTemplate
    TenantTemplate --> Mongo["MongoDB with Tenant Scope"]
```

The query repository uses a two-phase read:

1. Select matching read-state rows and project only notification identifiers and statuses.
2. Fetch the corresponding notification documents and reconstruct the order using the identifiers from phase one.

This allows recipient-specific status to travel with the notification while keeping notification content independently stored.

## Sub-Modules

- [Notification Query](notification-repository/notification-query/notification-query.md) — recipient pagination, filtering, cursor validation, and notification hydration.
- [Notification Read State](notification-repository/notification-read-state/notification-read-state.md) — unordered bulk insertion and duplicate-key handling for read-state rows.
- [Notification Settings](notification-repository/notification-settings/notification-settings.md) — atomic preference upserts for enabled state and muted groups.

## Component Relationships

```mermaid
flowchart TD
    Filter["Notification Read State Filter"] --> Criteria["Tenant and Recipient Criteria"]
    Criteria --> Status["Read Status Filter"]
    Criteria --> Facets["Category, Type, Severity, and Entity Filters"]
    Criteria --> Search["Case Insensitive Title Search"]
    Criteria --> Cursor["ObjectId Cursor Boundary"]
    Status --> ReadStateQuery["Read State Query"]
    Facets --> ReadStateQuery
    Search --> ReadStateQuery
    Cursor --> ReadStateQuery
    ReadStateQuery --> OrderedIds["Ordered Notification IDs and Statuses"]
    OrderedIds --> Hydration["Notification Hydration"]
    Hydration --> Page["Notification Page"]
```

## Data and Tenant Isolation

Each implementation delegates MongoDB operations to `TenantAwareMongoTemplate`. Query criteria are built from the current tenant scope and recipient-specific predicates. The repository classes are conditional components rather than universally active beans, so applications must enable tenant isolation for these implementations to be created.

The settings implementation uses an upsert keyed by `userId` within the tenant-aware query scope. Its update sets `enabled` and `updatedAt`, sets `createdAt` only on insertion, and updates `mutedGroups` only when the caller supplies a non-null set. This preserves muted groups for callers that perform a legacy master-only write.

## Pagination and Ordering

Notification pages are ordered by the notification identifier stored in read-state rows. A missing sort direction defaults to descending order. Backward pagination reverses the effective direction, and the cursor boundary uses a less-than comparison for descending scans or a greater-than comparison for ascending scans.

Cursors must be valid MongoDB `ObjectId` strings. Invalid non-blank cursors raise `InvalidCursorException` before the query executes. The returned notification list preserves the order of the read-state query even though hydration uses an `$in` query whose natural result order is not relied upon.

## Error and Concurrency Behavior

Read-state bulk insertion returns immediately for null or empty input. It uses unordered MongoDB bulk operations so independent rows can proceed even when one row conflicts with an existing unique key. A bulk exception is swallowed only when every reported error is Mongo duplicate-key code `11000`; any other error is rethrown.

Settings writes use an upsert and recover from a duplicate-key insert race by issuing a follow-up update. This makes concurrent first writes converge on the existing tenant-and-user settings row.

## Component Inventory

| Component | Role |
|---|---|
| `CustomNotificationRepository` | Public contract for filtered, cursor-based recipient pages and counts. |
| `CustomNotificationRepositoryImpl` | Tenant-aware two-phase read and notification hydration implementation. |
| `CustomNotificationReadStateRepository` | Public contract for bulk read-state insertion. |
| `CustomNotificationReadStateRepositoryImpl` | Unordered bulk insert with duplicate-key-only suppression. |
| `CustomNotificationSettingsRepository` | Public contract for saving user notification preferences. |
| `CustomNotificationSettingsRepositoryImpl` | Tenant-aware upsert with legacy muted-group preservation and race recovery. |

The repository implementation relies on related types from the data layer, including `Notification`, `NotificationReadState`, `NotificationSettings`, `NotificationReadStateFilter`, `NotificationPage`, `NotificationWithStatus`, `ReadStatus`, and recipient and notification classification enums. Those types define the document shape and filter vocabulary; this module owns the persistence behavior described above.

## Integration Notes

The module publishes repository abstractions and their MongoDB implementations through the `com.openframe.oss:openframe-data-mongo-sync` artifact. The surrounding application supplies the notification document types, repository filter/page types, tenant context, and MongoDB configuration. This module does not define transport endpoints or email delivery; those concerns belong to higher-level services.

For the published library version and repository consumers, consult the generated ecosystem metadata for OpenFrame OSS Library. No endpoint or configuration route is defined directly by the components documented here.
