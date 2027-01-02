# Repository Notification

The Repository Notification module provides the MongoDB-backed persistence boundary for user and recipient notifications. It stores and queries notification read states, persists per-user notification preferences, and applies customer visibility rules in tenant-isolated deployments.

The module is part of the `openframe-data-mongo-sync` library. Its public repository interfaces are implemented by Spring Data MongoDB adapters that extend the shared tenant-aware repository support layer. The module does not publish HTTP endpoints or independently deliver notifications. Instead, higher-level API and notification services use these repositories to read notification pages, calculate unread indicators, record read-state rows, and save settings.

## Module Scope

Repository Notification contains four public abstractions and three tenant-isolated implementations:

- `CustomNotificationRepository` queries notification read states and joins them to notification documents.
- `CustomNotificationReadStateRepository` inserts read-state rows and calculates unread existence and category counts.
- `CustomNotificationSettingsRepository` saves a user's enabled state and muted notification groups.
- `NotificationCustomerCriteria` centralizes customer-scoped visibility filtering.
- `CustomNotificationRepositoryImpl` implements filtered, cursor-based notification retrieval.
- `CustomNotificationReadStateRepositoryImpl` implements idempotent bulk insertion and unread aggregation.
- `CustomNotificationSettingsRepositoryImpl` implements upsert-based settings persistence.

All implementations are enabled when `openframe.tenant-isolation.enabled` is `true`. They receive a `TenantAwareMongoTemplate`, so tenant criteria are applied through the shared repository support layer rather than being assembled independently in each query.

## Architecture Overview

The module separates notification data into three persistence concerns: notification presentation, recipient-specific read state, and user settings. A notification page is assembled from read-state rows first, then enriched with the corresponding notification documents.

```mermaid
flowchart LR
    Caller["API or notification service"] --> Interfaces["Notification repository interfaces"]
    Interfaces --> PageRepo["Notification repository"]
    Interfaces --> ReadRepo["Read-state repository"]
    Interfaces --> SettingsRepo["Settings repository"]
    PageRepo --> ReadStates[("Notification read states")]
    PageRepo --> Notifications[("Notifications")]
    ReadRepo --> ReadStates
    SettingsRepo --> Settings[("Notification settings")]
    TenantSupport["Tenant-aware repository support"] --> PageRepo
    TenantSupport --> ReadRepo
    TenantSupport --> SettingsRepo
```

### Component Responsibilities

| Component | Responsibility | Main Data | Key Behavior |
| --- | --- | --- | --- |
| `CustomNotificationRepository` | Defines notification search and paging operations | Notification read states and notifications | Supports read status, search, category, type, severity, entity, customer, cursor, direction, and count filters |
| `CustomNotificationRepositoryImpl` | Executes recipient queries and joins results to notifications | `NotificationReadState`, `Notification` | Fetches read-state rows in cursor order, performs a notification lookup, and preserves read-state order |
| `CustomNotificationReadStateRepository` | Defines read-state insertion and unread summary operations | `NotificationReadState` | Supports unordered batch insertion, duplicate reconciliation, unread existence, and category counts |
| `CustomNotificationReadStateRepositoryImpl` | Implements read-state writes and aggregations | `NotificationReadState` | Treats duplicate-key conflicts as concurrent-write wins when all bulk errors are duplicate-key errors |
| `CustomNotificationSettingsRepository` | Defines user preference persistence | `NotificationSettings` | Saves enabled state and muted groups |
| `CustomNotificationSettingsRepositoryImpl` | Implements preference upsert behavior | `NotificationSettings` | Preserves muted groups when the caller omits them and retries a lost insert race |
| `NotificationCustomerCriteria` | Builds customer visibility criteria | `organizationIds` in read-state rows | Includes rows with no customer and rows associated with at least one permitted customer |

## Data Model Relationships

The repository layer treats read-state documents as the recipient-specific index over notification documents. A read-state row identifies a recipient, recipient type, notification, status, category, and optionally the organizations related to that notification. Settings are independent user-level documents.

```mermaid
flowchart TD
    Notification["Notification document"] -->|"notificationId"| ReadState["Notification read-state row"]
    Recipient["Recipient identity"] -->|"recipientId and recipientType"| ReadState
    Customer["Customer or organization"] -->|"organizationIds"| ReadState
    ReadState -->|"status, category, filters"| Page["Notification page result"]
    User["User identity"] -->|"userId"| Settings["Notification settings"]
    Settings -->|"enabled and muted groups"| Preferences["Effective preferences"]
```

## Notification Retrieval

`CustomNotificationRepository` exposes two operations:

- `findPageForRecipient` returns a `NotificationPage` for a recipient.
- `countForRecipient` counts matching read-state rows.

The convenience overloads accept a nullable read filter and a search string, construct a `NotificationReadStateFilter`, and default the sort direction to descending. The full operation also accepts a cursor, backward-navigation flag, sort direction, and page limit.

### Supported Filters

`CustomNotificationRepositoryImpl` begins with tenant, recipient ID, and recipient type criteria. It then applies optional filters:

- **Read status:** A null read filter excludes deleted rows, `true` selects read and archived rows, and `false` selects unread rows.
- **Category:** Matches one of the requested notification categories.
- **Type:** Matches one of the requested notification types.
- **Severity:** Matches one of the requested severity values.
- **Search:** Performs a case-insensitive, quoted regular-expression search against the notification title field stored on the read-state row.
- **Entity:** Applies an entity type and entity ID only when both are present. A type without an ID is intentionally ignored.
- **Customers:** Restricts rows through `NotificationCustomerCriteria` when customer IDs are supplied.

The count operation counts read-state rows rather than notification documents. This keeps count semantics aligned with the recipient's current status and filters.

### Cursor Paging

The cursor is a notification ID. The implementation validates non-blank cursors as MongoDB `ObjectId` values before querying. Descending traversal selects notification IDs less than the cursor, while ascending traversal selects IDs greater than the cursor. Backward paging reverses the effective direction.

The query projects only `notificationId` and `status` from read-state rows, sorts by notification ID, and fetches a bounded batch. It then loads matching notification documents in a second query and reconstructs results in the original read-state order. Invalid notification IDs and read-state rows whose notification document no longer exists are omitted from the returned items.

A refill loop can execute up to 20 batches. It starts with the requested page size and increases the batch size up to 500, or the requested limit when that is larger. This compensates for read-state rows that do not yield a usable notification document while maintaining a bounded query process. If the loop cannot fill the requested page because read states have no matching notification, the implementation returns the available items and logs a warning.

```mermaid
flowchart TD
    Start["Receive recipient page request"] --> Validate["Validate cursor and derive effective direction"]
    Validate --> ReadQuery["Query matching read-state rows"]
    ReadQuery --> HasRows{{"Enough rows for page?"}}
    HasRows -->|"No"| LoadNotifications["Load referenced notification documents"]
    HasRows -->|"Not enough and more rows exist"| Refill["Increase bounded batch and query after last notification ID"]
    Refill --> ReadQuery
    LoadNotifications --> Preserve["Preserve read-state order and attach status"]
    Preserve --> ReturnPage["Return page limited to requested size"]
```

## Read-State Writes and Unread Summaries

`CustomNotificationReadStateRepository` supports two insertion forms:

- `bulkInsertUnordered` performs unordered insertion and does not return inserted rows.
- `insertNewRows` returns only rows inserted by the current batch, excluding rows that lost a duplicate-key race to another writer.

Empty input is a no-op and returns an empty list. The implementation uses unordered MongoDB bulk operations to allow independent rows to be processed efficiently. If the bulk operation is acknowledged, all input rows are returned. If MongoDB reports only duplicate-key errors, the implementation reconciles inserted indexes and duplicate indexes, then returns the rows that were not duplicates.

Non-duplicate errors, write-concern errors, or an accounting mismatch between inserted rows, duplicate rows, and input rows are rethrown. This prevents infrastructure failures from being misclassified as harmless concurrent insertion races.

### Unread Existence and Counts

Unread queries constrain results by tenant, recipient ID, recipient type, unread status, and customer visibility. `existsUnreadForCustomers` performs an existence query. `unreadCountsByCategoryForCustomers` groups matching rows by category and returns category counts.

The customer condition is shared with notification paging. Rows with no customer association remain visible, as do rows associated with at least one requested customer.

## Customer Visibility Rules

`NotificationCustomerCriteria` defines the `organizationIds` read-state field and narrows a query with an `$in`-style criterion containing the requested customer IDs plus `null`.

This has two intentional effects:

1. A notification about no customer remains visible to a person restricted to a customer set.
2. Older rows that predate customer naming, represented by a missing or null `organizationIds` field, remain visible for backward compatibility.

Rows associated with at least one requested customer also remain visible. The helper mutates the supplied Spring Data `Criteria`, allowing it to be composed with tenant, recipient, status, and other notification predicates.

## Notification Settings

`CustomNotificationSettingsRepository` exposes `saveSettings`, which accepts a user ID, an enabled flag, and an optional set of muted notification groups.

`CustomNotificationSettingsRepositoryImpl` performs an upsert keyed by `userId`:

- `enabled` is always updated.
- `updatedAt` is set to the current instant.
- `createdAt` is set only when a document is inserted.
- `mutedGroups` is updated when a non-null set is supplied.
- A null `mutedGroups` argument means that the caller did not send that field, so the previously stored muted set is preserved.

If two writers race to insert a settings document and the unique index causes a `DuplicateKeyException`, the implementation follows the failed upsert with a plain update. The existing document is therefore settled with the requested values instead of exposing an avoidable race failure.

## Tenant Isolation and Activation

Each implementation is conditional on the `openframe.tenant-isolation.enabled` property being set to `true`. Each extends `TenantAwareRepositorySupport` and receives `TenantAwareMongoTemplate` through constructor injection.

Tenant criteria are applied to notification and read-state queries through `tenantCriteria()`. Settings use a user ID query, while the tenant-aware template and repository configuration provide the surrounding tenant isolation contract. Consumers should configure the tenant-isolation infrastructure before relying on these implementations as active Spring beans.

## Operational and Consistency Characteristics

- **Idempotent read-state creation:** Unique-key conflicts are interpreted as a competing writer having already created the row, but only when the bulk result contains exclusively duplicate-key failures.
- **Unordered batch writes:** Read-state insertion favors throughput and independent row progress over input ordering.
- **Bounded page refill:** Notification retrieval limits refill attempts to 20 batches and caps refill batches at 500 unless the requested page is larger.
- **Eventual document consistency:** A read-state row without a matching notification document is skipped. The page may contain fewer items than requested, and a warning is logged after the refill limit is reached.
- **Cursor stability:** Paging is based on notification IDs and effective sort direction, rather than offsets.
- **Preference preservation:** Omitted muted groups do not erase previously saved groups.
- **Race recovery:** Settings insertion races are recovered by updating the document after the duplicate-key failure.

## Integration Flow

A typical notification read flow combines recipient identity, customer scope, status filters, and pagination. A typical notification creation flow inserts read-state rows, where duplicate reconciliation makes retries safe for rows protected by a unique index.

```mermaid
sequenceDiagram
    participant Caller as "API or notification service"
    participant ReadRepo as "Read-state repository"
    participant PageRepo as "Notification repository"
    participant Mongo as "MongoDB"

    Caller->>ReadRepo: Insert recipient read-state rows
    ReadRepo->>Mongo: Unordered bulk insert
    Mongo-->>ReadRepo: Inserted rows or duplicate-key details
    ReadRepo-->>Caller: New rows or reconciled result
    Caller->>PageRepo: Request recipient page with filters
    PageRepo->>Mongo: Query matching read-state rows
    Mongo-->>PageRepo: Ordered IDs and statuses
    PageRepo->>Mongo: Load referenced notifications
    Mongo-->>PageRepo: Notification documents
    PageRepo-->>Caller: Notification page with statuses
```

## Extension and Maintenance Guidance

When changing this module, preserve the distinction between notification documents and recipient read-state rows. Filtering, counts, and paging should remain based on read-state status because status is recipient-specific. Notification lookup should continue to preserve the order established by the read-state query.

Changes to customer visibility should be made through `NotificationCustomerCriteria` so paging and unread summaries retain the same semantics. Changes to duplicate handling should continue to distinguish duplicate-key races from write-concern and other bulk-write failures.

When adding a new notification filter, update both the page criteria and the count criteria through the shared recipient-criteria path. When changing settings behavior, retain the null-versus-empty distinction for muted groups: null means not supplied, while an empty set explicitly clears muted groups.

## Published Library Context

The Repository Notification module is included in the `com.openframe.oss:openframe-data-mongo-sync` Maven artifact published by OpenFrame OSS Library at version `7.3.41`. It is consumed as part of the broader OpenFrame service library set, including by OpenFrame OSS Tenant according to the repository ecosystem metadata.
