# Query Parameters

The Query Parameters module provides the `useQueryParams` React hook for synchronizing GraphQL query variables with URL search parameters. It turns a GraphQL query definition into a parameter schema, optionally enriches that schema through GraphQL introspection, converts URL values into correctly shaped variables, and updates the URL without a page reload.

The module is implemented in `openframe-frontend-core/src/hooks/state/use-query-params.ts` and belongs to the frontend core state hooks. It is intended for filterable, searchable, and pageable views where URL state should be shareable, restorable, and usable as the input to Apollo Client or another GraphQL client.

## Responsibilities

Query Parameters coordinates five concerns:

- Extracting variable definitions from a GraphQL `DocumentNode`.
- Optionally loading the GraphQL schema through the shared introspector so nested input types can be flattened.
- Applying custom URL names and default values to the flattened schema.
- Converting URL search parameters into GraphQL variables and GraphQL variables back into URL parameters.
- Updating URL state through shallow router replacement while exposing initialization status and errors.

The hook does not execute the GraphQL query. The caller supplies the returned `variables` to a query client.

## Architecture Overview

The hook is an orchestration layer around query parsing, schema discovery, schema flattening, and URL conversion. The imported helpers own the lower-level representations and conversions; Query Parameters owns their lifecycle and React integration.

```mermaid
flowchart LR
    Query["GraphQL DocumentNode"] --> Parser["GraphQL AST Parser"]
    Parser --> Variables["Query Variable Definitions"]
    Variables --> Flatten["Schema Flattener"]
    Introspector["GraphQL Introspector"] --> Flatten
    Options["Hook Options"] --> Mapping["Mapping and Defaults"]
    Flatten --> Mapping
    Mapping --> Schema["Flattened Parameter Schema"]
    Search["URL Search Parameters"] --> ConvertIn["URL to Variables"]
    Schema --> ConvertIn
    ConvertIn --> GraphQLVariables["GraphQL Variables"]
    GraphQLVariables --> Consumer["GraphQL Query Client"]
    Consumer --> Results["Query Results"]
    GraphQLVariables --> Merge["Merge, Clear, or Update"]
    Merge --> ConvertOut["Variables to URL"]
    Schema --> ConvertOut
    ConvertOut --> Router["Router Replace"]
    Router --> Search
```

### Main Components

| Component | Role in Query Parameters |
| --- | --- |
| `useQueryParams` | React hook that exposes the public API and coordinates initialization, conversion, and URL updates. |
| `UseQueryParamsOptions` | Configuration for defaults, introspection, custom names, and diagnostics. |
| `UseQueryParamsReturn` | TypeScript contract for variables, raw parameters, schema, mutations, and status. |
| `extractVariablesFromQuery` | Reads variable definitions from the GraphQL AST. |
| `introspector` | Optionally fetches and caches GraphQL schema information. |
| `flattenQueryVariables` | Produces URL-addressable entries from query variables and nested input types. |
| `mergeDefaults` | Adds configured default values to the flattened schema. |
| `validateSchema` | Checks the resulting schema before it is made available to callers. |
| `urlParamsToVariables` | Converts the current `URLSearchParams` into GraphQL variable values. |
| `variablesToUrlParams` | Serializes GraphQL variables into URL search parameters. |
| `mergeVariables` | Applies one or more updates to the current variable set. |
| `clearParams` | Removes selected parameter values from the current variable set. |
| `useRouter` and `useSearchParams` | Provide navigation and reactive access to the browser URL through the embed navigation shim. |

## Initialization Flow

Initialization runs when the GraphQL query or the relevant initialization settings change. It follows a deliberate sequence so that URL conversion does not begin until a valid schema is available.

```mermaid
flowchart TD
    Start["Hook Mounted or Query Changed"] --> Extract["Extract Variables from AST"]
    Extract --> ShouldInspect{{"Introspection Enabled and Schema Not Loaded?"}}
    ShouldInspect -->|"Yes"| Endpoint{{"Introspection Endpoint Available?"}}
    Endpoint -->|"Yes"| Fetch["Fetch GraphQL Schema"]
    Endpoint -->|"No"| Flatten["Flatten Query Variables"]
    Fetch --> FetchResult{{"Fetch Succeeded?"}}
    FetchResult -->|"Yes"| Flatten
    FetchResult -->|"No"| Warn["Warn and Continue Without Introspection"]
    Warn --> Flatten
    ShouldInspect -->|"No"| Flatten
    Flatten --> Mapping["Apply Custom Parameter Mapping"]
    Mapping --> Defaults["Merge Default Values"]
    Defaults --> Validate["Validate Flattened Schema"]
    Validate --> Valid{{"Validation Succeeded?"}}
    Valid -->|"Yes"| Ready["Store Schema and Mark Ready"]
    Valid -->|"No"| Failure["Store Initialization Error"]
    Ready --> Idle["Finish Loading"]
    Failure --> Idle
```

### Initialization State

- `isLoading` starts as `true` and becomes `false` after initialization settles.
- `isReady` becomes `true` only after schema flattening and validation succeed.
- `error` contains an initialization error when parsing, flattening, mapping, default merging, or validation fails.
- An introspection request failure is logged and treated as non-fatal. The hook continues with AST-derived information, which means nested input types may not be flattened.
- An initialization run uses a cancellation flag. If the query changes while an asynchronous introspection request is in flight, the superseded run cannot overwrite the schema or readiness state of the newer run.
- Initialization failures are converted into the `error` state rather than escaping as an unhandled promise rejection.

The introspection endpoint is taken from `introspectionEndpoint` when supplied. Otherwise, in a browser environment, the hook derives it from `NEXT_PUBLIC_API_URL` by appending `/graphql`. Introspection headers are passed to the shared introspector when configured.

## URL-to-GraphQL Data Flow

Once the schema is ready, the hook derives variables from the current URL. URL-derived values take precedence over defaults for matching keys.

```mermaid
sequenceDiagram
    participant Browser as Browser URL
    participant Hook as Query Parameters Hook
    participant Schema as Flattened Schema
    participant Client as GraphQL Client

    Browser->>Hook: Search parameter change
    Hook->>Schema: Read parameter definitions and types
    Schema-->>Hook: Conversion metadata
    Hook->>Hook: Convert URL values to GraphQL variables
    Hook->>Hook: Merge defaults, then URL values
    Hook-->>Client: Return variables
    Client->>Client: Execute caller-owned GraphQL query
```

The `params` return value is intentionally separate from `variables`. It preserves the raw URL representation before type conversion. Repeated keys are collected in URL order: the first occurrence is a string, and subsequent occurrences turn the value into a string array.

For example, a URL such as `?search=error&severity=critical` can be represented as raw parameters while the schema-aware conversion exposes a nested GraphQL value such as `filter.severity`. The exact nested shape is determined by the query and the available introspection data.

## URL-to-GraphQL Conversion Rules

The hook delegates conversion details to the URL converter and schema metadata. The following behavior is guaranteed by the hook contract:

- Before readiness, `variables` is the configured default variable object.
- After readiness, the hook converts the current URL and merges the result over the defaults.
- Conversion failures are logged and fall back to the default variable object for that render.
- `variables` is cast to the caller-selected generic type `TVariables`; the hook does not independently verify that the generic matches the supplied query.
- `schema` exposes the flattened parameter metadata used by both directions of conversion.

Because URL state is reactive, a navigation update that changes search parameters causes the hook to recompute both `params` and `variables`.

## Public API

### `UseQueryParamsOptions`

```typescript
interface UseQueryParamsOptions {
  defaultValues?: GraphQLVariables;
  introspectionEndpoint?: string;
  introspectionHeaders?: Record<string, string>;
  skipIntrospection?: boolean;
  paramMapping?: Record<string, string>;
  debug?: boolean;
}
```

- `defaultValues` supplies values used when a parameter is absent from the URL and while the schema is initializing.
- `introspectionEndpoint` overrides the derived GraphQL endpoint.
- `introspectionHeaders` supplies authentication or other HTTP headers for introspection.
- `skipIntrospection` disables schema discovery and limits flattening to information available from AST parsing.
- `paramMapping` changes URL names without changing the GraphQL variable names represented by the schema.
- `debug` enables diagnostic logging for initialization, conversion, and URL updates.

### `UseQueryParamsReturn`

```typescript
interface UseQueryParamsReturn<TVariables = GraphQLVariables> {
  variables: TVariables;
  params: Record<string, string | string[]>;
  schema: Record<string, FlattenedParam>;
  setParam: (key: string, value: unknown) => void;
  setParams: (params: GraphQLVariables) => void;
  clearParams: (keys: string[]) => void;
  resetParams: () => void;
  isReady: boolean;
  isLoading: boolean;
  error: Error | null;
}
```

`setParam`, `setParams`, and `clearParams` are guarded by `isReady`. Calls made before schema initialization completes are ignored and produce a warning. `resetParams` does not require schema readiness because it directly replaces the current path with no search string.

## Updating URL State

All parameter mutations follow the same pattern:

1. Check that the schema is ready.
2. Merge the requested change with the current variables.
3. Serialize the merged variables using the schema.
4. Replace the current URL without scrolling or adding browser history.

```mermaid
flowchart TD
    Action["Caller Changes Parameters"] --> Ready{{"Schema Ready?"}}
    Ready -->|"No"| Ignore["Warn and Ignore Request"]
    Ready -->|"Yes"| Merge["Merge Update with Current Variables"]
    Merge --> Serialize["Serialize Variables to URL Parameters"]
    Serialize --> Replace["Replace URL Without Scroll"]
    Replace --> Recompute["Recompute Raw Parameters and Variables"]
    Recompute --> Query["Caller Query Client Observes New Variables"]
```

### `setParam`

`setParam(key, value)` updates one logical parameter. The update is merged into the current variable set before serialization, so unrelated active filters remain in the URL.

### `setParams`

`setParams(updates)` applies several variable updates as one URL replacement. It is preferable when a user action changes a group of related filters and should produce one coherent URL state.

### `clearParams`

`clearParams(keys)` removes selected logical parameters, serializes the remaining variables, and keeps unrelated parameters intact.

### `resetParams`

`resetParams()` replaces the URL with the current pathname and removes every search parameter. It is the appropriate operation for a full filter reset.

The hook uses `router.replace` rather than a push navigation. This avoids a full page reload and prevents every filter change from adding a separate browser-history entry.

## Schema Construction

The schema is built from the query rather than from a separately maintained list of URL fields:

1. The GraphQL `DocumentNode` is parsed for variable definitions.
2. The shared introspector is used unless introspection is skipped or already loaded.
3. Query variables are flattened into URL-addressable parameter entries.
4. A custom `paramMapping` is applied, if supplied.
5. Default values are merged into the flattened entries.
6. The completed schema is validated.

Custom mapping is applied entry by entry. If a mapping exists for a schema key, the mapped name becomes both the schema key and the entry's `urlParamName`; otherwise the original key and URL name remain in place. Mapping collisions should be avoided because later entries can overwrite an earlier entry in the resulting record.

## React Lifecycle and Memoization

The hook uses React memoization and stable callbacks to avoid unnecessary work:

- Default values are memoized so an omitted options object does not create a new empty object on every render.
- Initialization reads frequently recreated object options from a ref. This prevents inline headers, mappings, and defaults from repeatedly triggering introspection.
- `variables` is memoized from search parameters, schema readiness, defaults, and debug settings.
- Raw `params` is memoized from the search-parameter object.
- URL mutation callbacks are memoized against the current variables, schema, readiness, router, and debug setting.

The initialization effect tracks the query, introspection endpoint, introspection mode, and debug mode. The ref-based option snapshot allows the active initialization run to use the latest headers, mapping, and defaults without making those object identities effect dependencies.

## Typical Usage

The following example shows the intended integration with a GraphQL client. The hook manages URL state; the client remains responsible for executing the query.

```tsx
'use client';

import { gql, useQuery } from '@apollo/client';
import { useQueryParams } from './use-query-params';

const LOGS_QUERY = gql`
  query GetLogs($search: String, $filter: LogFilterInput) {
    logs(search: $search, filter: $filter) {
      items {
        id
        message
      }
    }
  }
`;

export function LogsView() {
  const { variables, setParam, resetParams, isReady, isLoading, error } =
    useQueryParams(LOGS_QUERY, {
      defaultValues: { search: '' },
    });

  const result = useQuery(LOGS_QUERY, {
    variables,
    skip: !isReady,
  });

  if (isLoading) return <p>Preparing filters...</p>;
  if (error) return <p>Unable to prepare filters.</p>;

  return (
    <section>
      <button type="button" onClick={() => setParam('search', 'error')}>
        Show errors
      </button>
      <button type="button" onClick={resetParams}>
        Clear filters
      </button>
      <pre>{JSON.stringify(result.data, null, 2)}</pre>
    </section>
  );
}
```

The `skip` condition in this example is an integration choice. It prevents the client from issuing a query with only provisional defaults, while consumers that can safely query immediately may omit it.

## Operational Considerations

### Introspection Availability

Introspection is optional. It improves handling of nested GraphQL input types, but an unavailable endpoint does not stop the hook from exposing AST-derived parameters. Applications that require complete nested flattening should provide a reachable endpoint and any required authentication headers.

### URL as Shared State

Because the URL is the source for active parameters after initialization, links can preserve filters across reloads and sharing. Consumers should avoid putting secrets or sensitive values into query parameters because the browser may expose them through history, copied URLs, logs, and analytics systems.

### Defaults and Reset Behavior

Defaults are merged into returned variables but `resetParams` clears the URL entirely. After reset, absent URL fields are again supplied from `defaultValues` during variable construction; defaults therefore remain application-level fallback values rather than persistent URL entries.

### Query Changes

Changing the `DocumentNode` starts a new initialization cycle. The cancellation guard prevents an older asynchronous introspection result from becoming the active schema. Consumers should still treat `isReady` and `error` as the authoritative state for the current query.

### Browser Requirement

The hook uses navigation and search-parameter APIs and constructs URLs with `window.location`. It is marked as a client module and should be used from a client-rendered React boundary.

## Troubleshooting

| Symptom | Likely cause | Recommended action |
| --- | --- | --- |
| A setter logs that the schema is not ready | Initialization is still running or failed | Wait for `isReady`, then inspect `isLoading` and `error`. |
| Nested values are missing or not flattened | Introspection was skipped or unavailable | Enable introspection and configure the endpoint and headers. |
| URL values do not become expected GraphQL types | The query-derived schema does not describe the URL field as expected | Inspect `schema` and confirm the query variable definition and input type. |
| A parameter disappears after a custom mapping | Two schema keys map to the same URL name | Use unique values in `paramMapping`. |
| URL changes do not appear in browser history | The hook intentionally uses `router.replace` | Use application-specific navigation if history entries are required. |
| Returned variables do not match the TypeScript generic | `TVariables` is a caller assertion, not runtime validation | Keep the generic aligned with the GraphQL query and inspect the schema during development. |

## Summary

Query Parameters makes GraphQL-driven URL state declarative: the query supplies the variable contract, optional introspection supplies nested type information, and the hook exposes both converted variables and URL mutation helpers. Its readiness, cancellation, fallback, and shallow-replacement behavior allow filter-heavy frontend views to remain shareable without coupling URL parsing logic to each individual screen.
