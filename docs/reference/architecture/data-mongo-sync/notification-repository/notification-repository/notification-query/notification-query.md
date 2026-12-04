# Notification Query

The Notification Query sub-module implements recipient-scoped notification retrieval in `CustomNotificationRepositoryImpl`, behind the `CustomNotificationRepository` contract. It combines read-state records with notification documents and returns `NotificationWithStatus` entries inside a `NotificationPage`.

## Responsibilities

- Build tenant- and recipient-scoped MongoDB criteria.
- Apply read status, category, type, severity, entity, and title filters.
- Support forward and backward cursor pagination.
- Fetch only notification identifiers and statuses during the first query.
- Hydrate notification documents while preserving read-state order.
- Count matching recipient read-state rows.

## Query Flow

```mermaid
sequenceDiagram
    participant Caller as "Repository Caller"
    participant Repo as "Custom Notification Repository"
    participant States as "Read State Collection"
    participant Docs as "Notification Collection"

    Caller->>Repo: Request page with recipient, filters, cursor, and limit
    Repo->>States: Query tenant and recipient criteria
    States-->>Repo: Ordered notification IDs and read statuses
    Repo->>Docs: Fetch notifications by ObjectId set
    Docs-->>Repo: Matching notification documents
    Repo->>Repo: Restore read-state order and attach statuses
    Repo-->>Caller: Notification page
```

## Filtering

The repository always constrains queries by `recipientId` and `recipientType`, in addition to tenant scope. A null read filter excludes `DELETED` states. A true read filter includes `READ` and `ARCHIVED`, while false selects `UNREAD`.

Optional list filters use MongoDB `in` predicates for categories, notification types, and severities. Entity filtering requires both `entityType` and a non-blank `entityId`; supplying only one half intentionally does not narrow the query. Title search uses a quoted, case-insensitive regular expression, so search text is treated as literal text rather than a regular-expression expression.

## Cursor Semantics

The default direction is descending. A non-blank cursor must be a valid MongoDB `ObjectId` string. Descending scans select identifiers less than the cursor, while ascending scans select identifiers greater than it. Backward pagination reverses the effective direction before both sorting and cursor comparison are applied.

The repository rejects malformed cursors with `InvalidCursorException`. A blank cursor means that no identifier boundary is added.

## Two-Phase Hydration

The first query projects only `notificationId` and `status`, limits the result, and stores rows in a `LinkedHashMap`. The second query converts valid identifiers to `ObjectId` values and retrieves matching `Notification` documents. Invalid identifiers are ignored during hydration. A map indexes fetched documents by identifier, and the final loop follows the ordered read-state map so MongoDB's `$in` result order cannot change page order.

If no read-state rows match, or no identifiers can be hydrated, the result is an empty page. The count operation counts matching `NotificationReadState` rows rather than notification documents.

## Public Contract

`CustomNotificationRepository` exposes a filter-object overload and convenience overloads accepting `readFilter` and `search`. The convenience methods build `NotificationReadStateFilter` instances and default the direction to descending when it is not explicitly supplied.
