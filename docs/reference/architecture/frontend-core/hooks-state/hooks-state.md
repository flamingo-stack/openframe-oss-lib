# Hooks State

The Hooks State module provides URL-backed state primitives for the OpenFrame frontend. It keeps filters, search terms, pagination, and GraphQL variables synchronized with the browser query string while preserving type information and predictable navigation behavior.

The module supports two API styles:

- `useQueryParams` derives a parameter schema from a GraphQL document and, when available, GraphQL introspection.
- `useApiParams` consumes an explicit REST-oriented schema and exposes typed read and write operations.
- `useCursorPager` builds cursor pagination on top of `useApiParams`, including history-aware previous-page behavior and stale-cursor protection.

## Responsibilities

Hooks State concentrates URL state concerns that would otherwise be duplicated across tables and data views:

1. Parse GraphQL variable definitions at runtime.
2. Resolve nested GraphQL input objects through authenticated introspection.
3. Flatten nested fields into shareable URL parameters.
4. Convert URL values into typed REST or GraphQL inputs.
5. Apply defaults, required flags, array handling, and custom parameter names.
6. Keep writes shallow and preserve unrelated query parameters.
7. Provide cursor pagination that remains safe when filters change.

## Architecture Overview

```mermaid
flowchart TD
    QueryDocument["GraphQL DocumentNode"] --> GraphQLParser["GraphQL AST Parser"]
    GraphQLParser --> VariableDefinitions["Variable Definitions"]
    VariableDefinitions --> Introspector["GraphQL Introspector"]
    Introspector --> FlattenSchema["Schema Flattening"]
    VariableDefinitions --> FlattenSchema
    FlattenSchema --> QueryParams["useQueryParams"]
    SearchParams["Browser Query String"] --> QueryParams
    QueryParams --> GraphQLVariables["GraphQL Variables"]

    ManualSchema["REST Parameter Schema"] --> ApiParams["useApiParams"]
    SearchParams --> ApiParams
    ApiParams --> UrlSearchParams["Typed URLSearchParams"]
    ApiParams --> CursorPager["useCursorPager"]
    CursorPager --> CursorVariables["Relay Cursor Variables"]
    CursorPager --> PaginationUi["Pagination Controls"]
    CursorPager --> SearchParams

    Introspector --> SchemaCache["Memory and localStorage Cache"]
```

## Component Groups

### GraphQL Parsing and Schema Discovery

[GraphQL Parser](hooks-state/graphql_parser/graphql_parser.md) extracts variable names, scalar types, list wrappers, and non-null requirements from a GraphQL AST. [Introspection](hooks-state/introspection/introspection.md) optionally loads the server schema, caches it for 24 hours, and exposes input-object fields to the flattening layer.

### URL Schema Construction

[Schema Flattening](hooks-state/schema_flattening/schema_flattening.md) turns top-level variables and nested input fields into `FlattenedParam` records. It also merges defaults, identifies array and required fields, and rejects URL-name conflicts.

### REST URL State

[API Parameters](hooks-state/api_parameters/api_parameters.md) implements the manual-schema path. It parses values using the shared search-parameter utilities, keeps returned references stable when content is unchanged, supports prefixed keys, and batches reset-key removal with filter changes.

### GraphQL URL State

[Query Parameters](hooks-state/query_parameters/query_parameters.md) orchestrates AST parsing, optional introspection, schema construction, URL conversion, and shallow router updates. It exposes readiness and initialization error state because schema generation can be asynchronous.

### Cursor Pagination

[Cursor Pager](hooks-state/cursor_pager/cursor_pager.md) stores the cursor, display page, and direction in URL state. It emits Relay-style `first` or `last` variables, chooses between browser history, first-page navigation, and server-side backward paging, and removes cursors that no longer match the active filters.

## Data Flow

```mermaid
sequenceDiagram
    participant View as "Data View"
    participant Hook as "Hooks State"
    participant Router as "Next Navigation"
    participant Api as "GraphQL or REST API"

    View->>Hook: Declare query or parameter schema
    Hook->>Hook: Parse and normalize URL state
    Hook-->>View: Return typed params and variables
    View->>Api: Fetch using returned variables
    Api-->>View: Return rows and page information
    View->>Hook: Set filter or cursor
    Hook->>Router: Replace or push query string
    Router-->>Hook: Commit URL state
    Hook-->>View: Recompute typed state
```

## URL State Semantics

### Canonical Encoding

Scalar values are represented by one query parameter. Array values use repeated keys, preserving URL order. Empty values and values equal to a declared default are omitted by the shared parameter utilities. Objects are serialized according to the shared search-parameter contract rather than by each hook independently.

### Namespacing

`useApiParams` and `useCursorPager` accept a prefix. A schema key such as `search` with prefix `cve` is stored as `cveSearch` in the URL while the hook continues to expose `search` to consumers. This allows multiple tables or stateful panels to share one URL without colliding.

### History

Ordinary parameter writes use replacement navigation to avoid filling browser history with filter edits. Cursor page changes use push navigation so Back can return to the previous page. A filter hook can pass `cursor`, `page`, and `dir` as reset keys so filter changes clear pagination in the same navigation.

## GraphQL Initialization Flow

```mermaid
flowchart TD
    Start["useQueryParams Called"] --> Parse["Extract Variables from AST"]
    Parse --> CacheCheck{{"Introspection Needed?"}}
    CacheCheck -->|"No"| Flatten["Flatten with Available Schema"]
    CacheCheck -->|"Yes"| Fetch["Load Cached or Remote Schema"]
    Fetch --> FetchResult{{"Fetch Successful?"}}
    FetchResult -->|"Yes"| Flatten
    FetchResult -->|"No"| Fallback["Continue Without Nested Flattening"]
    Fallback --> Flatten
    Flatten --> Mapping["Apply Parameter Mapping"]
    Mapping --> Defaults["Merge Default Values"]
    Defaults --> Validate["Validate URL Names"]
    Validate --> Ready["Expose Ready GraphQL Variables"]
```

Initialization is cancellable. If the query changes while introspection is in flight, the superseded run cannot overwrite the schema belonging to the newer query. Introspection failures are logged and treated as a fallback unless schema construction or validation itself fails.

## Cursor Paging Flow

```mermaid
flowchart TD
    Current["Current Page"] --> Next{{"Next Cursor Available?"}}
    Next -->|"Yes"| PushNext["Push Cursor and Increment Page"]
    Next -->|"No"| Stay["Remain on Current Page"]
    Current --> Previous["Previous Requested"]
    Previous --> History{{"Previous History Entry Matches?"}}
    History -->|"Yes"| Back["Use Browser Back"]
    History -->|"No"| PageTwo{{"Current Page Is Two?"}}
    PageTwo -->|"Yes"| First["Push First Page"]
    PageTwo -->|"No"| ServerPrev{{"Server Backward Paging Enabled?"}}
    ServerPrev -->|"Yes"| Server["Request last and before"]
    ServerPrev -->|"No"| Disabled["Disable Previous"]
```

## Public Contracts

The principal exported contracts are:

- `FlattenedParam`: URL name, GraphQL path, JavaScript type, default, required flag, and array flag.
- `UseApiParamsOptions` and `UseApiParamsReturn`: manual schema configuration and typed REST URL operations.
- `UseQueryParamsOptions` and `UseQueryParamsReturn`: GraphQL-derived schema configuration, variables, readiness, and lifecycle errors.
- `CursorPageInfo`, `UseCursorPagerOptions`, and `UseCursorPagerReturn`: Relay page information and pagination controls.
- `GraphQLIntrospector` and the shared `introspector`: schema loading, inspection, and cache management.

## Operational Considerations

- Introspection sends a POST request containing the standard GraphQL introspection query and accepts caller-provided authentication headers.
- The introspection cache is versioned and stored under a fixed local-storage key. It expires after 24 hours.
- Browser storage failures are non-fatal; the introspector continues with memory state or a fresh request.
- A cursor is never sent after its filter dependency changes. The pager drops it through replacement navigation and shows the first page.
- `useApiParams` tracks pending writes so rapid updates rebase on the latest issued URL rather than a stale committed URL.
- Query and parameter setters are no-ops until their schema is ready or when a requested key is unknown.

## Testing and Maintenance Guidance

When changing this module, preserve the distinction between URL names and application-facing schema keys, and keep reading and writing on the same omission and coercion rules. Changes to public types or exported helpers can affect downstream consumers of the published `@flamingo-stack/openframe-frontend-core` package.

The module is part of the `@flamingo-stack/openframe-frontend-core` artifact published by OpenFrame OSS Library.
