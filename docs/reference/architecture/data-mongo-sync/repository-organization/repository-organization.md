# Repository Organization

## Overview

The Repository Organization module provides the custom MongoDB access layer for organization records in OpenFrame. It defines the repository contract and implements database-side filtering, text search, total counting, sortable ordering, and cursor-based pagination.

The module contains two Java components:

- `CustomOrganizationRepository` defines the query and pagination operations consumed by higher-level organization services.
- `CustomOrganizationRepositoryImpl` implements those operations with Spring Data MongoDB's `MongoTemplate`.

The implementation is part of the `data-mongo-sync` library. It focuses on query construction and execution rather than HTTP, GraphQL, DTO mapping, or organization lifecycle orchestration.

## Responsibilities

The Repository Organization module is responsible for:

1. Building a reusable organization query from an optional `OrganizationQueryFilter` and free-text search value.
2. Applying default active-status behavior when no explicit status is supplied.
3. Executing unpaginated filtered searches.
4. Executing keyset-pagination queries with stable sorting and an `_id` tie-breaker.
5. Supporting legacy ID-only cursors when the requested sort uses another field.
6. Counting the base query independently of pagination.
7. Validating supported sort fields and exposing the default sort field.

It deliberately leaves authorization decisions, request validation, cursor creation, response shaping, and transaction orchestration to callers.

## Architecture Overview

The interface separates the repository API from its MongoDB implementation. A caller first builds a base query, then may use that same query for either a filtered read, a cursor-paginated read, or a total count.

```mermaid
flowchart TD
    Caller["Organization Service or API Caller"] --> Contract["CustomOrganizationRepository"]
    Contract --> Implementation["CustomOrganizationRepositoryImpl"]
    Implementation --> QueryBuilder["Filter and Search Query Builder"]
    Implementation --> CursorPaging["Keyset Pagination and Sorting"]
    Implementation --> MongoTemplate["Spring Data MongoTemplate"]
    MongoTemplate --> MongoDB["MongoDB Organization Collection"]
    QueryBuilder --> MongoTemplate
    CursorPaging --> MongoTemplate
```

## Component Responsibilities

### Custom Organization Repository

`CustomOrganizationRepository` is the repository contract. It exposes the following operations:

| Operation | Purpose |
| --- | --- |
| `buildOrganizationQuery(filter, search)` | Produces the base MongoDB query for filters and search text. |
| `findOrganizationsWithFilters(filter, search)` | Builds and executes an unpaginated filtered query. |
| `findOrganizationsWithCursor(query, cursor, limit, sortField, sortDirection)` | Applies an optional cursor, limit, and deterministic sort before reading organizations. |
| `countOrganizations(query)` | Counts documents matching the unpaginated base query. |
| `isSortableField(field)` | Checks whether a requested field is in the allowlist of sortable fields. |
| `getDefaultSortField()` | Returns `_id`, the default sort field. |

The interface documents an important invariant for counting: the supplied query must represent the base filter and search criteria before cursor conditions or limits are added.

### Custom Organization Repository Implementation

`CustomOrganizationRepositoryImpl` is a Spring `@Repository` backed by a required `MongoTemplate`. It owns the MongoDB-specific criteria, sorting rules, cursor compatibility behavior, and debug logging.

Its static configuration establishes:

- `_id`, `name`, `organizationId`, `createdAt`, and `updatedAt` as the allowed sortable fields.
- `_id` as the default sort field.
- `_id` as the stable tie-breaker for value-based ordering.
- `DESC` as the recognized descending direction token. Any other direction is treated as ascending.

## Query Construction

### Status Behavior

Status handling is applied whenever a filter is present and also when the filter is absent:

- An explicit status produces an exact match on `status`.
- A missing status defaults to organizations whose status is `ACTIVE` or whose status field does not exist.

This default preserves visibility of legacy documents that predate the status field while excluding explicitly inactive organizations.

### Category and Employee Filters

When supplied, category is matched case-insensitively as a complete value. The category is quoted with `Pattern.quote`, so filter text is treated as a literal rather than as an arbitrary regular expression.

Employee bounds are independent:

- `minEmployees` becomes `numberOfEmployees >= minEmployees`.
- `maxEmployees` becomes `numberOfEmployees <= maxEmployees`.

If both are present, both conditions must match.

### Contract-State Filter

The `hasActiveContract` filter compares the current local date with the contract boundaries:

- `true` requires a non-null start date on or before today and a non-null end date on or after today.
- `false` accepts a missing boundary, a future start date, or an already-ended contract.
- `null` does not add contract criteria.

### Last-Activity and Exclusion Filters

The last-activity range is implemented against `updatedAt`, which is the persistence field backing the organization last-activity value:

- `lastActivityFrom` is inclusive through `updatedAt >= value`.
- `lastActivityTo` is inclusive through `updatedAt <= value`.

A non-empty exclusion set adds a `nin` condition against `organizationId`.

### Free-Text Search

A non-blank search value is quoted and matched case-insensitively against three fields:

- `name`
- `organizationId`
- `category`

Search matches any of those fields, while the search expression and all structured filters must match together.

### Criteria Composition

The implementation collects individual conditions and combines them under one `$and` expression. This keeps status, category, range, contract, exclusion, and search behavior composable. The resulting query is returned without pagination or ordering so that it can be reused for reads and counting.

```mermaid
flowchart TD
    Start["Build Organization Query"] --> Status["Add Status Criteria"]
    Status --> Category["Add Category Criteria"]
    Category --> Employees["Add Employee Bounds"]
    Employees --> Contract["Add Contract-State Criteria"]
    Contract --> Activity["Add Last-Activity Bounds"]
    Activity --> Exclusions["Add Organization Exclusions"]
    Exclusions --> Search["Add Name, ID, or Category Search"]
    Search --> Combine["Combine Criteria with AND"]
    Combine --> BaseQuery["Return Base Query"]
```

## Read and Count Operations

### Filtered Read

`findOrganizationsWithFilters` calls `buildOrganizationQuery`, logs the resulting query at debug level, and delegates to `MongoTemplate.find` with `Organization.class`. No limit or sort is added by this method, so it is intended for callers that do not need cursor pagination.

### Count

`countOrganizations` delegates to `MongoTemplate.count` for `Organization.class`. Because it accepts a query from the caller, the caller must pass the base query before cursor criteria and limits are applied. This allows a paginated response to report a total that represents the complete filtered result set rather than only the current page.

```mermaid
flowchart LR
    Inputs["Filter and Search Inputs"] --> BaseQuery["Base Query"]
    BaseQuery --> Read["Filtered Find"]
    BaseQuery --> Count["Total Count"]
    BaseQuery --> Pagination["Cursor-Paginated Find"]
    Read --> Organizations["Organization Documents"]
    Count --> Total["Matching Document Count"]
    Pagination --> Page["Ordered Organization Page"]
```

## Cursor Pagination

`findOrganizationsWithCursor` uses keyset pagination rather than skip-based pagination. This avoids the instability and increasing offset cost associated with large result sets.

The method performs these steps:

1. Treats the direction as ascending unless it equals `DESC`, ignoring case.
2. Resolves a non-blank cursor into an `OrganizationKeysetCursor`.
3. Adds criteria representing rows after the cursor in the active direction.
4. Applies the requested result limit.
5. Adds deterministic MongoDB sorting.
6. Executes the query through `MongoTemplate.find`.

The caller supplies the cursor, limit, sort field, and sort direction. Sort-field allowlisting is exposed through `isSortableField`; callers should validate requested fields before invoking pagination.

### Sort Ordering

When sorting by `_id`, only `_id` is used. For all other supported fields, the implementation sorts by the requested field first and `_id` second, using the same direction for both fields.

The `_id` tie-breaker is essential: two organizations can share the same name, category-independent sort value, or timestamp. The compound order ensures that equal primary values still have a deterministic position and are not repeated or skipped between pages.

### Keyset Predicate

For ascending pagination, the next page contains values greater than the cursor value. For descending pagination, it contains values less than the cursor value. For value-based sorting, equal sort values use the cursor `_id` as the tie-breaker.

Conceptually, the predicate is:

```text
Ascending:  sortField > cursorValue OR (sortField = cursorValue AND _id > cursorId)
Descending: sortField < cursorValue OR (sortField = cursorValue AND _id < cursorId)
```

When sorting directly by `_id`, only the ID comparison is required.

## Cursor Compatibility and Errors

The implementation supports two cursor representations:

- A compound cursor containing the row ID and the value of the active sort field.
- A legacy bare ID cursor.

A bare ID cursor is accepted when sorting by a field other than `_id`. The implementation loads the anchor organization by ID, extracts the requested sort value, creates a compound cursor, and then applies normal keyset logic. If the anchor organization cannot be found, it throws `InvalidCursorException`.

For non-legacy cursors, parsing and validation are delegated to `OrganizationKeysetCursor`. The implementation therefore relies on that cursor type to reject malformed or incompatible cursor values.

```mermaid
flowchart TD
    Request["Cursor-Paginated Request"] --> HasCursor{{"Cursor Present?"}}
    HasCursor -->|"No"| LimitAndSort["Apply Limit and Deterministic Sort"]
    HasCursor -->|"Yes"| BareId{{"Bare ID with Value Sort?"}}
    BareId -->|"Yes"| LoadAnchor["Load Anchor Organization by ID"]
    LoadAnchor --> AnchorFound{{"Anchor Found?"}}
    AnchorFound -->|"No"| Invalid["Throw InvalidCursorException"]
    AnchorFound -->|"Yes"| Encode["Encode Sort Value and ID"]
    BareId -->|"No"| Parse["Parse Compound Cursor"]
    Encode --> Keyset["Apply Keyset Predicate"]
    Parse --> Keyset
    Keyset --> LimitAndSort
    LimitAndSort --> Execute["Execute MongoDB Find"]
```

## Data and Dependency Boundaries

The module depends on the following runtime abstractions and domain types:

| Dependency | Role |
| --- | --- |
| `MongoTemplate` | Executes queries, counts, and anchor lookups against MongoDB. |
| `Organization` | MongoDB document type returned by repository reads. |
| `OrganizationQueryFilter` | Carries structured organization filtering options. |
| `OrganizationKeysetCursor` | Encodes and parses cursor state containing the row ID and sort value. |
| `InvalidCursorException` | Signals that a cursor cannot be resolved or used. |
| Spring `Query`, `Criteria`, and `Sort` | Represent MongoDB filters and ordering. |

The module does not directly publish an API endpoint and does not decide which tenant or user is authorized to access an organization. Those policies must be established by the calling service and its surrounding security layer before repository execution.

## Operational Considerations

### Performance

Filtering and search are pushed into MongoDB instead of being performed after loading documents into application memory. Keyset pagination also avoids scanning and discarding all preceding pages as an offset grows.

The most important operational considerations are:

- Index fields commonly used by organization filters and sort orders.
- Align indexes with the base criteria plus the selected sort field and `_id` tie-breaker.
- Keep page limits bounded at the calling layer.
- Use debug logging selectively because rendered MongoDB queries can be verbose.

The implementation itself does not create indexes. Index lifecycle and deployment-specific index policy belong to the broader MongoDB configuration.

### Consistency

Keyset pagination provides stable traversal relative to the chosen ordering, but concurrent inserts or updates can still change the result set between requests. Consumers that require a snapshot-like experience should apply an appropriate higher-level consistency strategy.

### Input Safety

Category and search values are passed through `Pattern.quote`, preventing user-provided text from changing the intended regular-expression structure. Sort fields are not dynamically accepted by the implementation's allowlist helper, so callers should reject unsupported fields before constructing a paginated request.

## Source Components

The implementation is defined in the following verified source files:

- [`CustomOrganizationRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/CustomOrganizationRepository.java)
- [`CustomOrganizationRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/organization/CustomOrganizationRepositoryImpl.java)

## Summary

The Repository Organization module is a focused MongoDB repository extension. Its central design is to build one reusable, database-executable base query, then layer on either a full filtered read, a total count, or deterministic keyset pagination. Explicit status defaults, literal case-insensitive search, inclusive ranges, legacy cursor compatibility, and `_id` tie-breaking provide predictable behavior while keeping organization retrieval efficient and reusable across higher-level OpenFrame services.
