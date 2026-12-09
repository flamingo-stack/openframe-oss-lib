# Assignment Repository

The Assignment Repository module provides the tenant-aware MongoDB persistence boundary for item-to-target assignments. It exposes query operations for listing assignments, counting them, grouping counts by target type, and finding items associated with a target. The implementation also standardizes sortable fields and keyset pagination so callers can page through assignment records without offset-based pagination.

The module is part of the MongoDB synchronous data layer and is implemented by two Java types:

- `CustomItemAssignmentRepository` defines the repository contract.
- `CustomItemAssignmentRepositoryImpl` implements the contract with Spring Data MongoDB queries and aggregations.

Source files:

- [`CustomItemAssignmentRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/assignment/CustomItemAssignmentRepository.java)
- [`CustomItemAssignmentRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/assignment/CustomItemAssignmentRepositoryImpl.java)

## Module Position

The Assignment Repository module sits between application services and the `ItemAssignment` MongoDB collection. It inherits tenant and cursor-related support from the MongoDB synchronous data layer rather than owning connection configuration or tenant-resolution logic itself.

```mermaid
flowchart LR
    caller["Application Service"] --> contract["Custom Item Assignment Repository"]
    contract --> implementation["Custom Item Assignment Repository Implementation"]
    implementation --> tenant["Tenant Aware Mongo Template"]
    tenant --> mongo["MongoDB Item Assignment Documents"]
    implementation --> cursor["Keyset Cursor Support"]
    cursor --> caller
```

The implementation is activated only when the `openframe.tenant-isolation.enabled` property is set to `true`. This condition makes tenant isolation an explicit runtime prerequisite for the implementation bean.

## Responsibilities

The module has five primary responsibilities:

1. **Assignment retrieval** — Find assignments for one item and target type, optionally filtered by display name.
2. **Stable pagination** — Apply keyset pagination using the requested sort field, sort direction, cursor position, and page size.
3. **Assignment counts** — Count assignments using the same item, target type, and search criteria as retrieval.
4. **Target-oriented lookup** — Find item identifiers associated with a target, item type, and target type.
5. **Sorting metadata** — Define the supported sortable fields and the default sort field for callers that construct list requests.

## Component Architecture

### Repository Contract

`CustomItemAssignmentRepository` is the application-facing interface. It keeps query construction and MongoDB details out of callers while exposing the capabilities required by assignment list and relationship views.

Its methods fall into three groups:

- **Page retrieval:** `findAssignmentsWithCursor` and `keysetCursor`.
- **Counting:** `countAssignments` and `countByItemIdGroupedByTargetType`.
- **Relationship lookup and sort validation:** `findItemIdsByTarget`, `isSortableField`, and `getDefaultSortField`.

### MongoDB Implementation

`CustomItemAssignmentRepositoryImpl` extends `TenantAwareRepositorySupport` and receives a `TenantAwareMongoTemplate` through constructor injection. The base support class provides access to the current tenant criteria and tenant identifier, while the tenant-aware template performs MongoDB operations in the configured tenant context.

The implementation defines the assignment document fields it queries:

| Field | Role |
|---|---|
| `itemId` | Identifies the item that has an assignment. |
| `itemType` | Identifies the item category used by target-oriented lookup. |
| `targetType` | Identifies the kind of target receiving the assignment. |
| `targetId` | Identifies the assigned target. |
| `displayName` | Searchable and sortable target display name. |
| `createdAt` | Default sortable timestamp. |
| `_id` | MongoDB identifier and deterministic tie-break field. |

## Query Operations

### Find Assignments with a Cursor

`findAssignmentsWithCursor` builds a MongoDB query with these base predicates:

- `itemId` equals the requested item identifier.
- `targetType` equals the requested target type.
- When `search` contains text, `displayName` matches the trimmed search value case-insensitively.

The search value is wrapped with `Pattern.quote`, so user-provided characters are treated as literal text rather than regular-expression operators.

The method then applies an optional cursor boundary, a deterministic sort, and the requested limit. The supported business sort fields are `createdAt` and `displayName`; `_id` is used as a tie-breaker whenever the selected field is not already `_id`.

```mermaid
flowchart TD
    start["List request"] --> base["Filter by item ID and target type"]
    base --> search["Add literal display name search when present"]
    search --> position{{"Cursor present?"}}
    position -->|"No"| sort["Apply field sort and ID tie-break"]
    position -->|"Yes"| anchor["Validate or resolve cursor anchor"]
    anchor --> criteria["Add keyset boundary criteria"]
    criteria --> sort
    sort --> limit["Apply page limit"]
    limit --> result["Return assignment rows"]
```

The effective fetch direction is calculated from both the requested direction and the `backward` flag. This allows the same method to traverse pages in either direction while preserving the caller's logical sort direction.

### Generate a Keyset Cursor

`keysetCursor` converts an assignment row into a `KeysetCursor` containing:

- The active sort field.
- The active sort direction.
- The row's sort value.
- The row's MongoDB identifier.

For `displayName`, the value is encoded as a string cursor value. For `createdAt`, it is encoded as epoch milliseconds. A null sort value is represented by the cursor's null-value convention. The identifier always provides deterministic ordering when multiple rows share the same sort value.

### Count Filtered Assignments

`countAssignments` reuses the same query construction as page retrieval. This keeps the total count aligned with the list's item, target type, and optional display-name search filters.

### Count by Target Type

`countByItemIdGroupedByTargetType` runs an aggregation pipeline:

1. Match the current tenant and requested `itemId`.
2. Group by `targetType`.
3. Count each group.
4. Project the grouped value back as `targetType`.

The result is converted into an `EnumMap<AssignmentTargetType, Long>`. If MongoDB contains a target type that is not represented by the current Java enum, the implementation logs a warning and skips that entry rather than failing the entire result.

```mermaid
flowchart LR
    assignments["Item assignment documents"] --> match["Tenant and item match"]
    match --> group["Group by target type"]
    group --> count["Count each group"]
    count --> map["Map to AssignmentTargetType counts"]
```

### Find Item IDs by Target

`findItemIdsByTarget` performs a relationship lookup using:

- `targetType`.
- `targetId`.
- `itemType`.

The query projects only `itemId`, then maps matching documents to a list of item identifiers. This projection avoids loading complete assignment documents when the caller needs only the owning item IDs.

## Keyset Pagination

The implementation uses cursor-based pagination rather than skip-and-limit offsets. A cursor identifies a position in the ordered result set by combining a sort value and `_id`.

### Cursor Input Forms

The repository accepts the `CursorPosition` variants supported by the shared cursor layer:

- **No cursor:** The first page is read without an additional boundary.
- **Keyset cursor:** The cursor's sort field and direction must match the current request. A mismatch raises `InvalidCursorException`.
- **Row ID cursor:** The repository loads the row identified by the MongoDB ID and derives a keyset anchor from that row.
- **Unrecognised cursor:** The request is rejected with `InvalidCursorException`.

Cursor IDs must be valid MongoDB `ObjectId` values. Invalid IDs are rejected before they are used in a query.

### Ordering and Tie-Breaking

For a selected field other than `_id`, the result is ordered by:

1. The selected field in the effective fetch direction.
2. `_id` in the same direction.

This ensures that rows with equal display names or timestamps still have a stable order. If `_id` itself is selected, it is the only sort field.

### Null Sort Values

The keyset criteria explicitly handles null values. When a cursor's sort value is null, the implementation advances through the null group using `_id` and, for ascending traversal, can continue into non-null values. When a non-null value is used for descending traversal, the criteria also includes the null group so that null-valued rows remain reachable according to the ordering rules.

### Legacy Row ID Anchors

A row ID can be converted into a keyset anchor by loading the corresponding assignment. If the row no longer exists, the implementation can fall back to an ID anchor for the default `createdAt` sort. For other missing-row sort cases, it raises `InvalidCursorException` because it cannot safely reconstruct the ordering value.

## Sorting Contract

The implementation exposes two sort-related methods:

- `isSortableField` returns `true` only for `createdAt` and `displayName`. It trims the supplied value before checking it and returns `false` for null.
- `getDefaultSortField` returns `createdAt`.

The interface does not itself enforce that callers validate the sort field before invoking the page query. Callers should use this contract to reject unsupported sort fields or normalize them to the default before constructing a request.

The implementation treats every direction other than case-insensitive `DESC` as ascending. Request validation at a higher layer should therefore normalize or reject unexpected direction values if strict input validation is required.

## Tenant Isolation

`CustomItemAssignmentRepositoryImpl` is conditional on tenant isolation being enabled and inherits from `TenantAwareRepositorySupport`. The grouped aggregation explicitly begins with `tenantCriteria()` before matching `itemId`, ensuring that the aggregation is scoped to the current tenant.

All MongoDB access is performed through `TenantAwareMongoTemplate`. The repository should therefore be used within an established tenant context. It should not be treated as a general, unscoped MongoDB repository when tenant isolation is disabled.

## Error Handling and Data Compatibility

The repository rejects malformed pagination state through `InvalidCursorException` in several cases:

- A cursor ID is not a valid MongoDB `ObjectId`.
- A keyset cursor does not match the requested sort field or direction.
- A cursor payload cannot be decoded or parsed.
- A row ID cannot be used to reconstruct a safe anchor for the requested sort.

Unknown persisted target-type values are handled differently: the grouped count operation logs a warning and omits the unknown value. This preserves the rest of the count response while making data or version drift visible in logs.

## Typical Read Flow

A caller implementing an assignment list generally follows this sequence:

1. Select or validate the sort field, defaulting to `createdAt` when no sort is supplied.
2. Parse the incoming cursor through the shared cursor abstraction.
3. Call `findAssignmentsWithCursor` with the item ID, target type, search text, sort parameters, cursor position, direction, and limit.
4. Call `keysetCursor` for the final row when a next or previous page token is needed.
5. Optionally call `countAssignments` for the filtered total or `countByItemIdGroupedByTargetType` for target-type summaries.

```mermaid
sequenceDiagram
    participant Caller as "Application Caller"
    participant Repo as "Assignment Repository"
    participant Mongo as "Tenant Aware MongoDB"

    Caller->>Repo: Validate sort and parse cursor
    Caller->>Repo: Find assignments with filters and cursor
    Repo->>Mongo: Query tenant-scoped assignment rows
    Mongo-->>Repo: Ordered page of rows
    Repo-->>Caller: Assignment page
    Caller->>Repo: Create cursor from boundary row
    Repo-->>Caller: Encoded keyset cursor
```

## Operational Considerations

- Use a bounded `limit`; the repository applies the supplied value directly to the MongoDB query.
- Preserve the sort field and direction when requesting the next page. A changed sort invalidates the existing keyset cursor.
- Treat cursor values as opaque tokens at API boundaries. Their internal version, separator, and encoding are owned by the shared cursor implementation.
- Keep the tenant context active for every repository operation.
- Monitor warnings for unknown target types because they indicate persisted data that the current enum model cannot represent.

## Summary

The Assignment Repository module is a focused persistence adapter for assignment relationships. Its contract supports filtered listing, stable bidirectional keyset pagination, aggregate counts, target-to-item lookup, and sort metadata. Its implementation combines tenant-aware MongoDB access with defensive cursor validation and deterministic `_id` tie-breaking, making it suitable for high-volume assignment lists where offset pagination would become increasingly expensive or unstable.
