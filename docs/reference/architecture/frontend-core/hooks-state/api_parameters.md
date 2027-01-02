# Api Parameters

The Api Parameters module provides a typed React hook for synchronizing REST API filter, pagination, and view state with the browser URL. It uses a manually declared parameter schema to parse search parameters, coerce values into predictable JavaScript types, omit defaults from canonical URLs, and expose safe write operations for navigation.

The module is implemented in `openframe-frontend-core/src/hooks/state/use-api-params.ts` and belongs to the `hooks-state` area of Frontend Core. It is designed for REST integrations that need URL state without depending on GraphQL schema introspection.

## Purpose And Scope

Api Parameters coordinates four concerns:

- Reading URL search parameters into a typed `params` object.
- Writing one or more parameter values through shallow router navigation.
- Producing a `URLSearchParams` instance suitable for `fetch` or Axios.
- Maintaining stable object, array, and callback references for React consumers.

The hook does not perform the REST request itself. The consuming component or adapter uses `urlSearchParams` to construct a request and uses `params` or `pendingParams` to render the current or latest intended state.

## Position In Frontend Core

Api Parameters is a child module of `hooks-state`. Its immediate responsibilities are URL state management and REST parameter serialization. It reuses the shared search-parameter utilities and the flattened schema shape used by the surrounding state hooks.

```mermaid
flowchart TD
    Consumer["REST Consumer"] --> Hook["Api Parameters Hook"]
    Hook --> Navigation["Navigation Shim"]
    Hook --> SearchUtils["Search Parameter Utilities"]
    Hook --> Schema["Manual Parameter Schema"]
    Hook --> Request["Fetch or Axios Request"]
    Navigation --> BrowserUrl["Browser URL"]
    BrowserUrl --> Hook
```

The provided component set identifies the following related state modules in the same area:

- `query_parameters` provides the GraphQL-oriented URL parameter counterpart.
- `schema_flattening` provides the `FlattenedParam` shape reused while building the REST schema representation.
- `introspection` and `graphql_parser` support GraphQL schema workflows rather than the manual REST schema used here.
- `cursor_pager` can consume URL state for cursor-based navigation, while Api Parameters can clear pagination keys when filters change.

These relationships describe the module tree only; this document does not assume that separate documentation files for those modules exist.

## Architecture Overview

The hook separates canonical URL state, parsed output, pending navigation intent, and request serialization.

```mermaid
flowchart LR
    LiveSearch["Live Search Parameters"] --> SearchString["Canonical Search String"]
    SearchString --> Parser["Schema Parser"]
    Schema["Stable Manual Schema"] --> Parser
    Parser --> Params["Typed Params"]
    Params --> StableArrays["Reference Stability"]
    StableArrays --> ParamsOutput["params"]
    ParamsOutput --> RequestParams["urlSearchParams"]
    Setters["Setters"] --> Writer["URL Writer"]
    Writer --> PendingQueue["Pending Write Queue"]
    PendingQueue --> Navigation["Router Push or Replace"]
    Navigation --> LiveSearch
    PendingQueue --> PendingOutput["pendingParams"]
```

### Core State Concepts

| Concept | Role |
| --- | --- |
| `searchString` | Value-stable string representation of the live search parameters. |
| `stableSchema` | Content-stable schema reference, even when a consumer creates an object literal on every render. |
| `params` | Parsed values from the committed URL, coerced according to the schema. |
| `pendingParams` | Values from the latest write issued by this hook while navigation is still uncommitted. |
| `urlSearchParams` | Request-ready serialization generated from the parsed values. |
| `pendingRef` | Internal ordered queue of URL strings issued but not yet observed as committed. |
| `paramsCache` | Internal cache used to reuse array references across unrelated URL changes. |

## Parameter Schema

The hook accepts a `ParamSchema` from the shared search-parameter utilities. Each entry declares a type and may declare a default, required status, or other parser-supported constraints.

A typical schema is shaped as follows:

```typescript
const schema = {
  search: { type: 'string', default: '' },
  page: { type: 'number', default: 1 },
  tags: { type: 'array', default: [] },
};
```

The supported type mapping is:

| Schema type | Read type | Write type | URL representation |
| --- | --- | --- | --- |
| `string` | `string` | `string`, `null`, or `undefined` | One scalar value. |
| `number` | `number` | `number`, `null`, or `undefined` | One scalar converted to text. |
| `boolean` | `boolean` | `boolean`, `null`, or `undefined` | One scalar converted to text. |
| `array` | `string[]` | An array that may contain nullable entries | Repeated keys, one value per element. |
| `object` | `Record<string, unknown>` | An object, `null`, or `undefined` | JSON serialization. |
| `int` | `number` | `number`, `null`, or `undefined` | One integer-like scalar value. |

The output and input types are intentionally different. Reads are strict and reflect the parsed contract, while writes accept nullable values so callers can clear a field without separately calling `clearParams`.

## Public Type Contracts

### `UseApiParamsOptions`

| Option | Type | Default | Behavior |
| --- | --- | --- | --- |
| `debug` | `boolean` | `false` | Logs parsed, written, and reset state to the console. |
| `absent` | `'undefined' \| 'null'` | `'undefined'` | Controls the value returned for an absent scalar without a declared default. |
| `prefix` | `string` | Empty string | Camel-cases a prefix onto URL keys while preserving schema keys in the returned API. |
| `resetKeys` | `readonly string[]` | Empty array | Keys cleared whenever one of the hook's own parameters changes. |
| `resetHistory` | `'push' \| 'replace'` | `'replace'` | History behavior when a reset key is cleared as part of a changed write. |

For example, a schema key named `search` with `prefix: 'cve'` is stored as `cveSearch` in the URL, while the hook continues to expose `params.search` and `setParam('search', ...)`.

### `ApiParamsWriteOptions`

Each write may override the default history behavior:

```typescript
setParam('page', 2, { history: 'push' });
setParams({ search: 'laptop' }, { history: 'replace' });
```

`replace` is the default and avoids creating a browser history entry for ordinary filter changes. `push` is useful for navigable page changes or writes that the user should be able to undo with Back.

### `UseApiParamsReturn`

The hook returns:

| Member | Description |
| --- | --- |
| `params` | Parsed, strictly typed values from the committed URL. |
| `pendingParams` | The latest values requested by this hook, or `params` when no write is pending. |
| `urlSearchParams` | Request-ready `URLSearchParams` generated from `params`. |
| `setParam` | Type-safe update for one schema key. |
| `setParams` | Batch update for multiple schema keys. |
| `clearParams` | Removes selected schema keys. |
| `resetParams` | Clears all managed keys, or the entire query string when no prefix is configured. |

## Read Path

On every relevant URL or schema change, the hook follows this process:

1. It converts the live navigation search parameters to a canonical string.
2. It stabilizes the schema by JSON content, avoiding invalidation from fresh object literals.
3. It maps prefixed schema keys to their URL names when a prefix is configured.
4. It calls `parseSchemaParams` with the configured absent-value behavior.
5. It maps prefixed results back to the schema's original keys.
6. It reuses array references whose shallow contents did not change.
7. It exposes the result as `params`.

```mermaid
sequenceDiagram
    participant Browser as Browser URL
    participant Hook as Api Parameters
    participant Parser as Schema Parser
    participant Consumer as REST Consumer
    Browser->>Hook: Search string changes
    Hook->>Parser: Parse schema and search values
    Parser-->>Hook: Coerced parameter record
    Hook->>Hook: Reuse unchanged array references
    Hook-->>Consumer: params and urlSearchParams
```

The URL is authoritative for `params`. Parsing and pending intent use the same parser path so that defaults, bounds, and invalid-value handling do not diverge between committed and pending values.

## Write Path

`setParam`, `setParams`, and `clearParams` all converge on the internal URL writer.

```mermaid
flowchart TD
    Caller["Caller Invokes Setter"] --> Validate["Validate Schema Keys"]
    Validate --> Include["Apply Inclusion Rule"]
    Include --> Merge["Merge With Latest Issued URL"]
    Merge --> Reset["Clear Reset Keys If Needed"]
    Reset --> NoOp{{"URL Changed?"}}
    NoOp -->|"No"| Stop["Do Nothing"]
    NoOp -->|"Yes"| Queue["Append Pending URL"]
    Queue --> History{{"History Mode"}}
    History -->|"push"| Push["Router Push"]
    History -->|"replace"| Replace["Router Replace"]
    Push --> Commit["Observe URL Commit"]
    Replace --> Commit
    Commit --> Drain["Drain Pending Queue"]
```

### Single-Parameter Writes

`setParam` validates the key against the stabilized schema. Unknown keys produce a warning and do not navigate. Values that should not be included, such as `null`, `undefined`, an empty value, or a value equal to the configured default, remove the key instead of serializing it.

```typescript
const { params, setParam } = useApiParams({
  search: { type: 'string', default: '' },
  page: { type: 'number', default: 1 },
});

setParam('search', 'laptop');
setParam('page', 2, { history: 'push' });
setParam('search', null);
```

### Batch Writes

`setParams` applies the same inclusion rule to every update. It can therefore update filters and remove default-valued parameters in one navigation.

```typescript
setParams({
  search: 'laptop',
  page: 1,
});
```

In this example, `search` is serialized and `page` is removed when `1` is its declared default.

### Clearing Parameters

`clearParams` removes only the selected schema keys and preserves unrelated query parameters.

```typescript
clearParams(['search', 'tags']);
```

### Resetting Parameters

`resetParams` has two modes:

- With `prefix`, it removes only the keys owned by this hook.
- Without `prefix`, it replaces the current path with no query string, clearing the whole URL query.

This distinction allows several independent tables or panels to share one URL without resetting one another.

## URL Serialization Rules

Serialization is delegated to `createSearchParams` and inclusion is determined by `shouldIncludeInUrl`.

- `null`, `undefined`, and empty values are omitted.
- Values equal to their schema defaults are omitted.
- Arrays produce repeated query keys.
- Objects are JSON-encoded.
- Scalar values are converted to strings.
- Parameters outside the hook's schema are preserved during managed writes.

For the schema below, the resulting URL has repeated `tags` keys:

```typescript
const schema = {
  search: { type: 'string', default: '' },
  page: { type: 'number', default: 1 },
  tags: { type: 'array', default: [] },
};
```

```text
/items?search=laptop&page=2&tags=electronics&tags=sale
```

`urlSearchParams` is generated from the parsed `params`, not directly from the raw browser query. This means request serialization follows the same omission and coercion contract as the reader.

## Prefixes And Shared URLs

A prefix isolates state for multiple consumers that share one query string.

```typescript
const { params, setParam } = useApiParams(
  {
    search: { type: 'string', default: '' },
    page: { type: 'number', default: 1 },
  },
  { prefix: 'cve' },
);

setParam('search', 'kernel');
```

The schema-facing API remains `search` and `page`, while the URL uses `cveSearch` and `cvePage`. `prefixedParamName` performs this transformation by uppercasing the first character of the schema key after the prefix.

## Reset Keys And Pagination Safety

`resetKeys` prevents stale pagination from being combined with a new filter. When a managed parameter changes, the hook checks whether any reset key is present and removes it in the same URL write.

```typescript
const apiState = useApiParams(
  {
    status: { type: 'string', default: '' },
    search: { type: 'string', default: '' },
  },
  {
    resetKeys: ['cursor'],
    resetHistory: 'replace',
  },
);
```

The reset key does not need to be part of the hook's schema. It is addressed using its schema-style name and is prefixed in the same way as managed keys. Combining the filter update and cursor removal into one navigation avoids a request that pairs a new filter with an old cursor.

## Pending Navigation Intent

Router navigation may be asynchronous. During that interval, the committed URL can still describe the previous state even though the user has already selected a new filter or page.

Api Parameters tracks issued URL strings in an ordered queue:

1. A setter derives its base from the last URL issued by this hook, not only from the committed URL.
2. The new URL is appended to the queue.
3. `pendingParams` parses the queue tail and exposes the latest intent.
4. When navigation commits, an effect removes the matching queue entries.
5. A commit that matches none of the queued entries is treated as an external navigation and clears the queue.

This design prevents rapid sequential writes from losing earlier updates when several router operations are issued before the first one commits. It also lets adapters compare against the user's latest intent instead of stale committed state.

## Reference Stability

The hook intentionally preserves references when values have not materially changed.

### Schema Stability

`useContentStable` retains the previous schema object when its JSON content is unchanged. This prevents an inline schema literal from invalidating parser callbacks and derived values on every render.

### Parsed Array Stability

`reuseIfShallowEqual` and `reuseArrayRefs` preserve an array field's previous reference when every element is unchanged. An unrelated URL change therefore does not force consumers that depend on `params.tags` to recompute.

### Callback Stability

The update and setter callbacks depend on value-stable inputs such as the canonical search string, stabilized schema, prefix, and reset configuration. This supports consumers that place setter functions in `useEffect` or `useMemo` dependency arrays.

## History And No-Op Behavior

Writes use `replace` by default. A caller can request `push` per operation, and reset-key behavior can specify its own history mode.

A write whose serialized URL is identical to the current base is ignored. The hook does not enqueue or navigate for no-op writes, which is important because an identical router operation may not produce a commit that could drain the pending queue.

## Debugging Behavior

When `debug` is enabled, the hook logs:

- Parsed parameter records.
- URLs being written.
- Reset operations.

Debug logging is intended for local diagnosis of schema, URL, and navigation behavior. It is disabled by default.

## Usage Pattern

A REST-backed component can use the hook as follows:

```typescript
function DeviceTable() {
  const { params, pendingParams, urlSearchParams, setParams, resetParams } = useApiParams({
    search: { type: 'string', default: '' },
    page: { type: 'number', default: 1 },
    tags: { type: 'array', default: [] },
  });

  const requestUrl = `/api/devices?${urlSearchParams.toString()}`;

  function applySearch(search: string) {
    setParams({ search, page: 1 });
  }

  return {
    requestUrl,
    displayedSearch: pendingParams.search,
    committedSearch: params.search,
    reset: resetParams,
    applySearch,
  };
}
```

A production component would use the returned values in JSX and perform its data request in the surrounding data-fetching layer. `pendingParams` is useful when the UI should immediately reflect a selection while the router is committing the URL.

## Operational Considerations

- Keep schema keys stable and use `prefix` when multiple views share a query string.
- Declare defaults for values that should disappear from canonical URLs when they return to their initial state.
- Use `push` selectively; use `replace` for high-frequency filters to avoid history pollution.
- Include cursor or page keys in `resetKeys` when filters invalidate pagination.
- Treat `params` as committed URL state and `pendingParams` as the latest local navigation intent.
- Pass `urlSearchParams` to the request layer rather than duplicating serialization rules.
- Avoid relying on unknown keys being written; setters intentionally ignore keys outside the schema.
- Enable `debug` only when diagnosing URL parsing or navigation behavior.

## Failure And Edge-Case Behavior

| Situation | Result |
| --- | --- |
| Unknown key passed to `setParam` or `setParams` | A warning is logged and the key is ignored. |
| Value is absent, empty, or equal to its default | The managed URL key is removed. |
| Setter repeats the current serialized URL | No navigation or pending-queue entry is created. |
| Several writes occur before navigation commits | Writes are rebased on the latest issued URL and tracked in order. |
| A foreign Back, Forward, or router navigation commits | The pending queue is invalidated. |
| A prefixed hook is reset | Only that hook's prefixed keys are removed. |
| An unprefixed hook is reset | The current path is retained and the complete query string is removed. |
| An array's content is unchanged during another URL change | Its previous array reference is reused. |

## Summary

Api Parameters is the REST-oriented URL state primitive in Frontend Core. It combines schema-driven parsing, canonical serialization, shallow navigation, pending-intent tracking, prefix isolation, pagination resets, and React reference stability in one hook. Its boundary is deliberately narrow: the module owns URL state and request parameters, while consumers own REST requests, loading state, and presentation.
