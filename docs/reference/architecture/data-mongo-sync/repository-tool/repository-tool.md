# Repository Tool

The Repository Tool module provides the MongoDB persistence boundary for integrated tools in OpenFrame. It defines a custom repository contract and a Spring Data MongoDB implementation for filtering, searching, sorting, and discovering distinct tool metadata.

The module is implemented in the `openframe-data-mongo-sync` library under `com.openframe.data.repository.tool`. It is a small, focused repository slice with two core components:

- [`CustomIntegratedToolRepository`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tool/CustomIntegratedToolRepository.java) defines the query and metadata operations.
- [`CustomIntegratedToolRepositoryImpl`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tool/CustomIntegratedToolRepositoryImpl.java) implements those operations with Spring Data's `MongoTemplate`.

## Purpose and Scope

The Repository Tool module centralizes read-oriented access to `IntegratedTool` documents. It keeps query construction, free-text search, sorting, and distinct-value discovery out of higher-level services and controllers.

Its responsibilities are to:

- Translate a `ToolQueryFilter` into MongoDB criteria.
- Search tool names and descriptions using a case-insensitive literal substring match.
- Retrieve tools with or without explicit sorting.
- Expose distinct values for tool type, category, and platform category.
- Define the supported sortable fields and the default sort field.
- Delegate execution to the injected `MongoTemplate`.

The module does not define the `IntegratedTool` document or `ToolQueryFilter`; those are collaborators from the data document and filter packages. It also does not perform pagination, authorization, mutation, or validation of the requested sort field during query execution.

## Architecture Overview

The repository follows a conventional interface-plus-implementation design. Callers depend on the repository contract, while the implementation owns MongoDB-specific query construction and execution.

```mermaid
flowchart LR
    Caller["Service or Data Access Caller"] --> Contract["CustomIntegratedToolRepository"]
    Contract --> Implementation["CustomIntegratedToolRepositoryImpl"]
    Implementation --> Filter["ToolQueryFilter"]
    Implementation --> Query["MongoDB Query and Criteria"]
    Implementation --> Template["Spring Data MongoTemplate"]
    Template --> Collection["IntegratedTool Collection"]
    Implementation --> Result["IntegratedTool Results or Metadata"]
```

### Component Responsibilities

| Component | Responsibility |
| --- | --- |
| `CustomIntegratedToolRepository` | Stable application-facing contract for tool queries and metadata lookups. |
| `CustomIntegratedToolRepositoryImpl` | Builds `Query` objects, applies sorting, executes reads, and normalizes metadata results. |
| `ToolQueryFilter` | Supplies optional enabled, type, category, and platform-category constraints. |
| `MongoTemplate` | Executes queries and distinct-field reads against MongoDB. |
| `IntegratedTool` | Domain document type returned by tool queries and used as the distinct-query target. |

## Query Construction

`buildToolQuery` starts with an empty MongoDB `Query` and adds criteria only when corresponding inputs are present.

The supported filter fields are:

| Filter property | MongoDB field | Matching behavior |
| --- | --- | --- |
| `enabled` | `enabled` | Exact boolean or value match. |
| `type` | `type` | Exact value match. |
| `category` | `category` | Exact value match. |
| `platformCategory` | `platformCategory` | Exact value match. |

A null filter produces an unconstrained query. A non-null filter may still produce an unconstrained query if all of its properties are null.

```mermaid
flowchart TD
    Start["Build Tool Query"] --> FilterPresent{{"Filter present?"}}
    FilterPresent -->|"No"| SearchCheck{{"Search contains text?"}}
    FilterPresent -->|"Yes"| EnabledCheck["Add enabled criterion when present"]
    EnabledCheck --> TypeCheck["Add type criterion when present"]
    TypeCheck --> CategoryCheck["Add category criterion when present"]
    CategoryCheck --> PlatformCheck["Add platform category criterion when present"]
    PlatformCheck --> SearchCheck
    SearchCheck -->|"No"| QueryReady["Return query"]
    SearchCheck -->|"Yes"| TextCriteria["Add case-insensitive name or description regex"]
    TextCriteria --> QueryReady
```

### Free-Text Search

When `search` is non-null and contains non-whitespace text, the implementation:

1. Leaves leading and trailing whitespace in the supplied value only after using `trim()` to determine whether the input is blank.
2. Escapes the value with `Pattern.quote` so user input is treated as a literal search term rather than an arbitrary regular expression.
3. Adds an `orOperator` matching either `name` or `description`.
4. Uses the MongoDB `i` option for case-insensitive matching.

Consequently, search criteria are combined with filter criteria using an implicit logical AND, while the name and description alternatives are combined with OR.

## Read Operations

### Unsorted Reads

`findToolsWithFilters` delegates query construction to `buildToolQuery` and executes the resulting query with `mongoTemplate.find(query, IntegratedTool.class)`. It returns the matching `IntegratedTool` documents in the order supplied by MongoDB because it does not add a sort clause.

### Sorted Reads

`findToolsWithFiltersAndSort` applies the same filters and search behavior before adding a sort. Direction handling is intentionally simple:

- `DESC`, in any letter case, maps to descending order.
- Every other value maps to ascending order.

The implementation supports the following sort fields:

- `_id`
- `name`
- `type`
- `category`
- `enabled`

The default sort field is `_id`.

When sorting by `_id`, the query receives a single sort order. For every other requested field, the query receives the requested field first and `_id` second, both using the same direction. The `_id` tie-breaker makes ordering deterministic when multiple tools have the same primary sort value.

`isSortableField` exposes the allowlist to callers, but `findToolsWithFiltersAndSort` itself does not call it. Callers should validate or normalize a requested sort field before invoking the sorted read. The implementation otherwise passes the supplied field to Spring Data's sort builder.

```mermaid
sequenceDiagram
    participant Caller as "Repository Caller"
    participant Repo as "CustomIntegratedToolRepositoryImpl"
    participant Mongo as "MongoTemplate"
    participant Store as "IntegratedTool Collection"

    Caller->>Repo: findToolsWithFiltersAndSort(filter, search, field, direction)
    Repo->>Repo: Build filter and search criteria
    Repo->>Repo: Map DESC or default to sort direction
    Repo->>Repo: Add primary field and _id tie-breaker
    Repo->>Mongo: find(query, IntegratedTool.class)
    Mongo->>Store: Execute MongoDB read
    Store-->>Mongo: Matching documents
    Mongo-->>Repo: List of IntegratedTool
    Repo-->>Caller: Sorted tool results
```

## Distinct Metadata Lookups

The implementation provides three metadata queries. Each uses `findDistinct` with an empty `Query`, the requested field, `IntegratedTool.class`, and `String.class`:

- `findDistinctTypes` reads `type`.
- `findDistinctCategories` reads `category`.
- `findDistinctPlatformCategories` reads `platformCategory`.

All three operations apply the same result normalization:

1. Remove null values.
2. Sort values in natural ascending order.
3. Collect the result into a list.

These methods are suitable for populating filter controls or validating available metadata values. They are global lookups over the `IntegratedTool` collection and do not accept a filter argument.

## API Contract

| Method | Input | Output | Notes |
| --- | --- | --- | --- |
| `buildToolQuery` | Optional `ToolQueryFilter`, optional search text | `Query` | Builds but does not execute a query. |
| `findToolsWithFilters` | Optional filter and search text | `List<IntegratedTool>` | Executes an unsorted read. |
| `findToolsWithFiltersAndSort` | Optional filter, search text, sort field, sort direction | `List<IntegratedTool>` | Adds a primary sort and usually an `_id` tie-breaker. |
| `findDistinctTypes` | None | `List<String>` | Null-free, naturally sorted type values. |
| `findDistinctCategories` | None | `List<String>` | Null-free, naturally sorted category values. |
| `findDistinctPlatformCategories` | None | `List<String>` | Null-free, naturally sorted platform-category values. |
| `isSortableField` | Candidate field name | `boolean` | Trims only for the allowlist check. |
| `getDefaultSortField` | None | `String` | Returns `_id`. |

## Operational Considerations

### Sorting Validation

The sortable-field allowlist is part of the repository contract, but the sorted query method does not enforce it internally. A service or controller should call `isSortableField` before passing external input to `findToolsWithFiltersAndSort`, and should use `getDefaultSortField` when no valid field is supplied.

One subtlety is that `isSortableField` trims the value for comparison, while the sorted query method uses the original `sortField`. Callers should pass the normalized, trimmed field to avoid accepting one value during validation and querying with another.

### Search Safety and Semantics

`Pattern.quote` prevents search input from introducing regex operators. The search remains a substring-style regex over `name` and `description`, and the query is case-insensitive. Blank or whitespace-only input does not add text criteria.

### Result Ordering

Unsorted reads have no explicit ordering guarantee. Sorted reads are deterministic for equal primary values because `_id` is used as a secondary key except when `_id` is itself the primary field.

### Data Access Boundary

The implementation is annotated as a Spring repository and uses constructor injection through Lombok's `@RequiredArgsConstructor`. The only infrastructure dependency is `MongoTemplate`, which keeps the module independent of generated Spring Data repository methods for these custom query shapes.

## Source Map

The module's verified source files are:

- [`CustomIntegratedToolRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tool/CustomIntegratedToolRepository.java)
- [`CustomIntegratedToolRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tool/CustomIntegratedToolRepositoryImpl.java)

## Summary

The Repository Tool module is a focused MongoDB query adapter for integrated-tool documents. Its interface exposes reusable filtering, search, sorting, and metadata operations, while its implementation translates those operations into safe, composable Spring Data MongoDB queries. The central design points are literal case-insensitive search, optional exact-match filters, an explicit sort allowlist, `_id`-based tie-breaking, and sorted distinct metadata results.
