# Repository Assignment

The Repository Assignment module provides the MongoDB persistence boundary for item-to-target assignments in OpenFrame. It exposes a custom repository contract for retrieving, counting, aggregating, and reverse-looking-up `ItemAssignment` records, while its implementation adds tenant-aware query execution, cursor-based pagination, filtering, and deterministic sorting.

The module is part of the `openframe-data-mongo-sync` Maven artifact, published as `com.openframe.oss:openframe-data-mongo-sync:7.3.41`.

## Purpose and Scope

Repository Assignment is responsible for the data-access concerns surrounding an assignment relationship:

- Finding assignments for one item and target type.
- Excluding already linked target identifiers from a result set.
- Searching assignments by display name.
- Returning stable forward or backward pages with keyset cursors.
- Counting assignments using the same filters as list queries.
- Grouping an item's assignments by target type.
- Finding item identifiers associated with a specified target.
- Advertising supported sort fields and the default sort field.

The module does not define assignment domain types. It consumes `ItemAssignment`, `AssignmentItemType`, and `AssignmentTargetType` from the assignment document model and delegates persistence to the tenant-aware MongoDB infrastructure.

## Architecture Overview

The module has a deliberately small two-layer design. The interface defines the repository API used by application services, while the implementation translates that API into Spring Data MongoDB queries and aggregations.

```mermaid
flowchart LR
    Consumer["Application Service"] --> Contract["Custom Item Assignment Repository"]
    Contract --> Implementation["Custom Item Assignment Repository Implementation"]
    Implementation --> TenantSupport["Tenant Aware Repository Support"]
    Implementation --> MongoTemplate["Tenant Aware Mongo Template"]
    MongoTemplate --> MongoDB["MongoDB Item Assignment Documents"]
    Implementation --> Cursor["Keyset Cursor and Cursor Position"]
    Implementation --> Types["Assignment Item and Target Types"]
```

The implementation is enabled only when the `openframe.tenant-isolation.enabled` property is set to `true`. It extends `TenantAwareRepositorySupport`, receives a `TenantAwareMongoTemplate`, and uses Spring Data `Query`, `Criteria`, `Sort`, and aggregation APIs to access `ItemAssignment` documents.

## Components

### Custom Item Assignment Repository

`CustomItemAssignmentRepository` is the public repository contract. It keeps callers independent of MongoDB query construction and groups operations into four categories:

1. **Paged reads** — two overloads of `findAssignmentsWithCursor` support ordinary reads and reads that exclude target identifiers.
2. **Cursor creation** — `keysetCursor` converts a returned assignment into the cursor required for the next page.
3. **Counts and reverse lookups** — count methods, grouped counts, and `findItemIdsByTarget` support list metadata and relationship queries.
4. **Sort capabilities** — `isSortableField` validates client-provided fields and `getDefaultSortField` supplies the fallback field.

Source: [CustomItemAssignmentRepository.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/assignment/CustomItemAssignmentRepository.java)

### Custom Item Assignment Repository Implementation

`CustomItemAssignmentRepositoryImpl` implements the contract with tenant-aware MongoDB operations. Its responsibilities include:

- Building common assignment criteria.
- Translating sort direction and pagination direction into a fetch direction.
- Adding the MongoDB `_id` as a tie-breaker for deterministic ordering.
- Validating and resolving cursor positions.
- Handling null values in keyset pagination.
- Running grouped aggregation counts.
- Restricting supported sort fields to `createdAt` and `displayName`.

Source: [CustomItemAssignmentRepositoryImpl.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/assignment/CustomItemAssignmentRepositoryImpl.java)

## Assignment Query Model

The implementation uses the following document fields when constructing queries:

| Field | Role |
| --- | --- |
| `itemId` | Identifies the item whose assignments are being queried. |
| `itemType` | Identifies the kind of assigned item for reverse lookups. |
| `targetType` | Restricts assignments to a target category. |
| `targetId` | Identifies the target and supports exclusion and reverse lookup. |
| `displayName` | Supports case-insensitive search and sorting. |
| `createdAt` | Provides the default sort and cursor value. |
| `_id` | Supplies a stable tie-breaker and validates cursor identifiers. |

Every list and count query starts with the requested `itemId` and `targetType`. When an exclusion collection is supplied, the query adds a `targetId` not-in condition. When search text contains non-whitespace characters, it is trimmed, quoted as a literal regular expression, and matched case-insensitively against `displayName`.

## Cursor-Based Pagination

Paged reads use keyset pagination rather than offset pagination. The caller supplies the current `CursorPosition`, sort field, sort direction, backward flag, and page limit. The implementation then:

1. Resolves `DESC` explicitly to descending order; every other direction uses ascending order.
2. Reverses the fetch direction when a backward page is requested.
3. Builds the base assignment query.
4. Resolves the cursor position into a keyset anchor.
5. Adds criteria for records after that anchor in the effective fetch direction.
6. Sorts by the requested field and then `_id`.
7. Applies the requested limit.

```mermaid
flowchart TD
    Start["Paged Assignment Request"] --> Direction["Resolve Sort and Fetch Direction"]
    Direction --> BaseQuery["Filter by Item and Target Type"]
    BaseQuery --> OptionalFilters{{"Search or Exclusions?"}}
    OptionalFilters -->|"Yes"| AddFilters["Add Display Name or Target Filters"]
    OptionalFilters -->|"No"| CursorInput["Resolve Cursor Position"]
    AddFilters --> CursorInput
    CursorInput --> CursorKind{{"Cursor Kind?"}}
    CursorKind -->|"None"| SortLimit["Sort, Tie Break, and Limit"]
    CursorKind -->|"Keyset"| Validate["Validate Sort and Build Anchor Criteria"]
    CursorKind -->|"Row ID"| ResolveRow["Resolve Row or Build ID Anchor"]
    CursorKind -->|"Unrecognised"| Invalid["Throw Invalid Cursor Exception"]
    ResolveRow --> Validate
    Validate --> SortLimit
    SortLimit --> Read["Read Item Assignments"]
```

### Supported Cursor Anchors

- `CursorPosition.None` starts from the beginning of the effective traversal.
- `KeysetCursor` is accepted only when its sort field and direction match the request.
- `CursorPosition.RowId` is converted into a keyset anchor by loading the referenced assignment. If the row is unavailable, an ID fallback is supported for `createdAt`; other unsupported cases raise `InvalidCursorException`.
- `CursorPosition.Unrecognised` always raises `InvalidCursorException`.

Cursor identifiers must be valid MongoDB `ObjectId` values. Invalid identifiers are rejected before the query is executed.

### Stable Ordering and Null Values

For fields other than `_id`, the implementation sorts by the requested field and then `_id` in the same direction. This prevents duplicate or skipped records when multiple assignments have the same sort value.

The keyset criteria also account for null sort values:

- For a non-null anchor, records with a later value in the fetch direction, records with the same value and a later `_id`, and, for descending traversal, null values are considered.
- For a null anchor, the remaining null group is traversed by `_id`; ascending traversal also includes non-null values after the null group according to the query rules.

## Counting and Aggregation

### Filtered Counts

`countAssignments` uses the same item, target, exclusion, and search criteria as the paged read. The overload without excluded identifiers delegates to the overload with an empty collection, keeping query behavior centralized.

### Counts by Target Type

`countByItemIdGroupedByTargetType` runs a MongoDB aggregation that:

1. Matches the tenant context and requested `itemId`.
2. Groups documents by `targetType`.
3. Counts each group.
4. Projects the group key back as `targetType`.
5. Converts known enum names into an `EnumMap<AssignmentTargetType, Long>`.

If MongoDB returns an unknown target type, the implementation logs a warning and omits that entry rather than failing the complete aggregation result.

## Reverse Lookup

`findItemIdsByTarget` finds item identifiers for a combination of:

- `AssignmentItemType`.
- `AssignmentTargetType`.
- `targetId`.

The query projects only `itemId`, then maps the matching `ItemAssignment` documents to a list of item identifiers. This supports workflows that begin with a target and need to discover the items assigned to it.

## Sorting Contract

The repository exposes a narrow sorting contract:

| Sort field | Supported | Cursor value |
| --- | --- | --- |
| `createdAt` | Yes | Instant value plus `_id` |
| `displayName` | Yes | String value plus `_id` |
| `_id` | Used internally as a tie-breaker and supported when supplied to cursor logic | Object ID plus no secondary value |
| Any other field | No | Should be rejected by callers through `isSortableField` |

`getDefaultSortField` returns `createdAt`. `isSortableField` trims the supplied value before checking it, but returns `false` for null input.

## Runtime Flow

```mermaid
sequenceDiagram
    participant Service as "Application Service"
    participant Repository as "Assignment Repository"
    participant Template as "Tenant Aware Mongo Template"
    participant Mongo as "MongoDB"

    Service->>Repository: Request assignments with filters and cursor
    Repository->>Repository: Build tenant, item, target, search, and exclusion criteria
    Repository->>Repository: Resolve keyset anchor and tie-break sorting
    Repository->>Template: Execute limited MongoDB query
    Template->>Mongo: Find ItemAssignment documents
    Mongo-->>Template: Return matching documents
    Template-->>Repository: Return assignment page
    Repository-->>Service: Return assignments and next cursor data
```

## Configuration and Runtime Preconditions

The concrete repository is conditional on the following property:

```yaml
openframe:
  tenant-isolation:
    enabled: true
```

The module therefore expects the tenant-isolation infrastructure and a configured `TenantAwareMongoTemplate` to be available. If tenant isolation is disabled, this implementation is not registered by Spring Boot.

## Error and Edge-Case Behavior

- Invalid cursor IDs cause `InvalidCursorException`.
- A keyset cursor whose sort metadata does not match the request is rejected through `requireSort`.
- Unrecognised cursor variants cause `InvalidCursorException`.
- Blank search input is ignored.
- Search input is treated as literal text rather than an unrestricted regular expression.
- Unknown target-type values returned by the grouped aggregation are logged and skipped.
- Missing cursor rows can fall back to an ID anchor for `createdAt`, but unsupported missing-row cases are invalid.
- The page size is passed directly to the MongoDB query as its limit.

## Integration Boundaries

Repository Assignment belongs to the synchronous MongoDB data-access layer. Higher-level API and service modules should depend on the repository contract rather than constructing assignment queries directly. The repository in turn depends on shared cursor support, tenant-aware repository support, the tenant-aware Mongo template, and the assignment document model.

The published `openframe-data-mongo-sync` artifact is consumed by OpenFrame OSS Tenant as version `7.0.11` according to the repository ecosystem metadata. This module is also part of the library surface that downstream services can receive through that artifact.

## Maintenance Guidance

When changing this module:

- Preserve the `_id` tie-breaker when adding or changing sortable fields.
- Update `keysetOf`, `keysetCriteria`, and `isSortableField` together for every new sort field.
- Keep count filters aligned with list filters.
- Treat cursor format changes as an API compatibility concern for callers that retain cursors.
- Preserve tenant-aware query behavior for all assignment operations.
- Add coverage for forward and backward traversal, duplicate sort values, null sort values, invalid cursors, exclusions, and case-insensitive searches.
