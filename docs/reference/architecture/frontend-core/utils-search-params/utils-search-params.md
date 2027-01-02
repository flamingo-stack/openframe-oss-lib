# Utils Search Params

The Utils Search Params module provides the shared URL-parameter grammar used by OpenFrame frontend code. It defines how query parameters are read, coerced, defaulted, omitted, serialized, and used to construct paginated URLs.

The module is a JSX-free utility layer in `openframe-frontend-core/src/utils/search-params.ts`. Its central design goal is contract consistency: server-side route handlers, data-access code, and client-side hooks can apply the same schema, integer rules, omission rules, and serializer instead of independently interpreting the same URL.

## Purpose and Scope

Utils Search Params addresses several common sources of URL and API inconsistency:

- Different callers parsing the same integer with different rules.
- Duplicate query keys being interpreted differently across browser and server inputs.
- Empty filters producing noisy query strings such as `?tags=`.
- Default values being serialized unnecessarily.
- Array filters using either repeated query keys or a delimiter-separated representation.
- Pagination links disagreeing about how page 1 should be represented.
- Server and client code using different representations for an absent value.

The module does not perform network requests, manage browser history, or own application state. It supplies typed primitives for those layers.

## Architecture Overview

The module is organized around a read-and-write pipeline. Schema definitions describe the expected parameter types, the reader converts URL inputs into typed values, and the writer converts values back into a canonical query string.

```mermaid
flowchart TD
    Schema["Parameter Schema"] --> Reader["Schema Reader"]
    Input["URLSearchParams or Record Input"] --> Reader
    Reader --> Coercion["Scalar and Array Coercion"]
    Coercion --> Parsed["Typed Parsed Parameters"]
    Parsed --> Application["Client Hooks or Server Code"]
    Application --> Values["Parameter Value Record"]
    Schema --> Writer["Schema Serializer"]
    Values --> Writer
    Writer --> Omission["Omission Rule"]
    Omission --> Search["URLSearchParams"]
    Search --> Query["Canonical Query String"]
```

## Core Design Principles

### One Integer Grammar

`positiveInt` is the single integer parser for URL parameters, environment-like values, and page sizes. It uses `Math.trunc(Number(raw))` rather than permissive `parseInt` behavior.

The grammar has these important properties:

- `null`, `undefined`, and the empty string use the fallback.
- Numeric strings and numbers are accepted.
- Decimal input is truncated.
- Hexadecimal numeric strings follow JavaScript `Number` conversion.
- Non-finite values and values below `min` use the fallback.
- Parsed values and numeric fallbacks are capped at `max` when a maximum is supplied.
- Non-numeric fallbacks, such as `undefined` or `null`, are returned unchanged.

This makes invalid or underspecified input resolve predictably without allowing a parsed value to exceed its configured ceiling.

### One Omission Rule

`shouldIncludeInUrl` owns the decision about whether a value belongs in a query string. It omits:

- `null`
- `undefined`
- The empty string
- Empty arrays
- Values equal to a declared schema default or legacy `defaultValue`

The omission rule is intentionally separate from value encoding. `createSearchParams` uses the same emptiness behavior, while `serializeSchemaParams` additionally applies schema defaults.

### One First-Value Rule

Scalar reads use the first value for a repeated key. For example, a query containing `a=1&a=2` resolves `a` to `1`. Array reads preserve repeated values and can also split a single comma-delimited value.

### One Pagination Address

`pagedHref` keeps the current query parameters, changes only the selected page parameter, and removes the page parameter for page 1. Consequently, the list's base address is also its canonical first-page address.

## Public Types

### `JSType`

`JSType` is the supported schema type vocabulary:

- `string`
- `number`
- `int`
- `boolean`
- `array`
- `object`

### `PositiveIntOptions`

`PositiveIntOptions` configures `positiveInt`:

| Property | Type | Default | Meaning |
|---|---|---:|---|
| `min` | `number` | `1` | Smallest accepted parsed value. |
| `max` | `number` | none | Largest accepted parsed value and numeric fallback. |

### `BaseParamConfig`

`BaseParamConfig<T>` describes a non-specialized schema entry:

| Property | Type | Meaning |
|---|---|---|
| `type` | `JSType` | Runtime conversion to apply. |
| `default` | Type-specific output | Value used when a scalar is absent or cannot be coerced. |
| `required` | `boolean` | Metadata indicating whether the caller considers the value required. |

The parser does not throw for a missing `required` parameter. Requiredness is declarative metadata for consumers to enforce.

### `IntParamConfig`

`IntParamConfig` specializes `BaseParamConfig<'int'>` with optional `min` and `max` bounds. Integer schema entries use the same `positiveInt` grammar as direct integer parsing.

### `ParamConfig` and `ParamSchema`

`ParamConfig` maps the `int` type to `IntParamConfig` and all other types to `BaseParamConfig`. `ParamSchema` is a record from parameter names to configuration entries.

### `ParseSchemaOptions`

`ParseSchemaOptions` currently controls scalar absence:

| `absent` value | Undefaulted scalar result |
|---|---|
| omitted or `'undefined'` | `undefined` |
| `'null'` | `null` |

Array parameters always resolve to an array, normally `[]`, and do not use the `absent` setting.

### `CreateSearchParamsOptions`

`CreateSearchParamsOptions` provides `arrayJoin`. When set, array elements are joined into one query value using the supplied separator. When omitted, each element is emitted as a repeated key.

## Public Functions and Constants

### `positiveInt`

```typescript
positiveInt<TFallback = number>(
  raw: string | number | null | undefined,
  fallback: TFallback,
  options?: PositiveIntOptions,
): number | TFallback
```

Use this function when a value must be a whole number with a lower bound and optional ceiling.

```typescript
const page = positiveInt(search.get('page'), 1, { min: 1, max: 10_000 });
const pageSize = positiveInt(search.get('pageSize'), 25, { min: 1, max: 100 });
```

A numeric fallback is capped by `max`; a non-numeric fallback is preserved as supplied.

### `PAGE_PARAM_LIMITS`

`PAGE_PARAM_LIMITS` defines shared pagination ceilings:

```typescript
const PAGE_PARAM_LIMITS = {
  maxPage: 10_000,
  maxPageSize: 100,
} as const;
```

The constant centralizes limits, but callers still select the fallback, minimum, and parameter names appropriate to their endpoint.

### `pageCount`

```typescript
pageCount(total: number, pageSize: number): number
```

`pageCount` returns the number of pages for a row count and page size. It always returns at least `1`, including when `total` is zero. Invalid or non-positive totals and page sizes also resolve to `1` rather than producing `NaN`, infinity, or zero pages.

### `clampPageToTotal`

```typescript
clampPageToTotal(page: number, totalPages: number): number
```

This function prevents a requested page from exceeding the available page count and also ensures the effective total is at least page 1. It does not independently normalize a negative requested page to 1; callers should validate or clamp the requested page before using it when that distinction matters.

### `defineParamSchema`

```typescript
defineParamSchema<T extends ParamSchema>(schema: T): T
```

`defineParamSchema` is an identity helper for preserving literal keys and configuration types in a schema object. It improves inference without changing runtime behavior.

```typescript
const deviceSchema = defineParamSchema({
  page: { type: 'int', default: 1, min: 1, max: 10_000 },
  pageSize: { type: 'int', default: 25, min: 1, max: 100 },
  status: { type: 'string' },
  tags: { type: 'array' },
});
```

### `fromKeys`

```typescript
fromKeys<K extends string, V>(keys: readonly K[], value: V): Record<K, V>
```

`fromKeys` creates a record containing the same value for every supplied key while preserving the exact key union in the type system. It is useful when deriving related schema entries from a known key tuple.

### `firstParamValue`

```typescript
firstParamValue(input: ParamInput, key: string): string | undefined
```

`firstParamValue` accepts `URLSearchParams`, a plain record, or a nullish input. It returns the first value for a repeated key and returns `undefined` for missing input or missing keys.

For a plain record, a string array is treated as an already-parsed collection and its first element is returned.

### `parseSchemaParams`

```typescript
parseSchemaParams<
  TSchema extends ParamSchema,
  Opts extends ParseSchemaOptions = Record<string, never>,
>(
  schema: TSchema,
  input: ParamInput,
  options?: Opts,
): InferParsedParams<TSchema, AbsentValue<Opts>>
```

`parseSchemaParams` is the primary reader. For every schema entry it:

1. Reads array values using the all-values rule or scalar values using the first-value rule.
2. Coerces the raw value according to its declared type.
3. Uses the declared default when coercion produces no value.
4. Uses `undefined` or `null` for an undefaulted scalar, based on `ParseSchemaOptions`.
5. Resolves array parameters to values or their declared default, otherwise `[]`.

Scalar conversion behavior is:

| Schema type | Conversion behavior |
|---|---|
| `string` | Keeps the raw string. |
| `number` | Uses `Number` and rejects non-finite results. |
| `int` | Uses `positiveInt` with the entry's bounds and default. |
| `boolean` | `true` for `true` or `1`; `false` for every other present value. |
| `array` | Reads repeated values or splits one comma-delimited value. |
| `object` | Parses JSON and returns `undefined` when parsing fails. |

An empty scalar is treated as absent. An empty array element is removed from array results, and empty arrays fall back to their schema default or `[]`.

```typescript
const schema = defineParamSchema({
  page: { type: 'int', default: 1, min: 1, max: 10_000 },
  archived: { type: 'boolean', default: false },
  tags: { type: 'array' },
  options: { type: 'object' },
});

const parsed = parseSchemaParams(
  schema,
  new URLSearchParams('page=2&archived=1&tags=mac&tags=windows'),
);

// parsed.page      -> 2
// parsed.archived  -> true
// parsed.tags      -> ['mac', 'windows']
// parsed.options   -> undefined
```

### `shouldIncludeInUrl`

```typescript
shouldIncludeInUrl(
  value: unknown,
  config: OmissionConfig | undefined,
): boolean
```

This function answers whether a value should be serialized. The configuration may be a schema entry or a legacy flattened parameter with `defaultValue`. A value equal to a declared default is omitted, but only when the default is present and not itself `undefined`.

### `createSearchParams`

```typescript
createSearchParams(
  params: Record<string, unknown>,
  options?: CreateSearchParamsOptions,
): URLSearchParams
```

`createSearchParams` encodes a value record:

- Scalars are converted with `String`.
- Objects are encoded with `JSON.stringify`.
- Arrays repeat the key by default.
- Arrays use one joined value when `arrayJoin` is provided.
- Nullish and empty values are omitted.
- Nullish or empty array elements are removed before encoding.

```typescript
const search = createSearchParams({
  q: 'laptop',
  tags: ['mac', 'windows'],
  page: 2,
});

search.toString();
// q=laptop&tags=mac&tags=windows&page=2
```

For APIs that expect a delimiter-separated list:

```typescript
const search = createSearchParams(
  { tags: ['mac', 'windows'] },
  { arrayJoin: ';' },
);

search.toString();
// tags=mac%3Bwindows
```

### `serializeSchemaParams`

```typescript
serializeSchemaParams<TSchema extends ParamSchema>(
  schema: TSchema,
  params: Record<string, unknown>,
  options?: CreateSearchParamsOptions,
): string
```

`serializeSchemaParams` is the schema-aware writer. It filters values through `shouldIncludeInUrl` with each parameter's configuration, then delegates encoding to `createSearchParams`.

This produces compact URLs because default values are not emitted. It also ensures that arrays, objects, and scalar values follow the same encoding rules as direct `createSearchParams` calls.

### `withQuery`

```typescript
withQuery(
  path: string,
  queryString: string | null | undefined,
): string
```

`withQuery` appends `?queryString` only when the query string is non-empty. Otherwise it returns the path unchanged.

### `PAGE_PARAM`

`PAGE_PARAM` is the default page key, with the value `'page'`. Consumers can pass another key to `pagedHref` when a list uses a different page parameter.

### `pagedHref`

```typescript
pagedHref(
  path: string,
  query: { toString(): string } | null | undefined,
  page: number,
  pageParam?: string,
): string
```

`pagedHref` constructs the address for a requested list page:

- Existing query parameters are preserved.
- The selected page key is replaced.
- Page 1 removes the page key.
- Pages greater than 1 receive the page key.
- An empty resulting query is not appended to the path.

```typescript
pagedHref('/devices', new URLSearchParams('status=online'), 2);
// /devices?status=online&page=2

pagedHref('/devices', new URLSearchParams('status=online&page=3'), 1);
// /devices?status=online
```

## Read Path

The read path accepts both browser-native and framework-friendly input forms. This allows a client hook using `URLSearchParams` and a server route receiving a plain search-parameter record to share the same parser.

```mermaid
flowchart LR
    UrlSearch["URLSearchParams"] --> FirstRule["First-Value Rule"]
    RecordInput["Plain Record"] --> FirstRule
    FirstRule --> Scalar["Scalar Coercion"]
    UrlSearch --> AllRule["All-Values Rule"]
    RecordInput --> AllRule
    AllRule --> Array["Array Collection"]
    Scalar --> Defaults["Declared Default or Absent Value"]
    Array --> Defaults
    Defaults --> Typed["InferParsedParams Result"]
```

### Scalar Inputs

Scalar parameters read only the first occurrence. Missing and empty values are treated as absent before type coercion. A coercion failure also resolves through the default or absent-value path.

Boolean parsing is deliberately narrow: only `true` and `1` produce `true`. A present value such as `false`, `0`, or `yes` produces `false` rather than an absent value.

### Array Inputs

Array parameters use all occurrences. A single value containing commas is split into individual values, while repeated values remain separate. Empty values and empty elements are removed.

Examples:

| Input | Result for `tags` |
|---|---|
| `tags=mac&tags=windows` | `['mac', 'windows']` |
| `tags=mac,windows` | `['mac', 'windows']` |
| `tags=mac&tags=` | `['mac']` |
| no `tags` key | `[]` or the declared array default |

The comma rule applies only when there is exactly one raw value. Repeated values are not split again.

## Write Path

The write path deliberately separates inclusion decisions from encoding decisions.

```mermaid
flowchart TD
    Values["Parameter Values"] --> Include["shouldIncludeInUrl"]
    Schema["Schema Defaults"] --> Include
    Include -->|"Included"| Encode["createSearchParams"]
    Include -->|"Omitted"| Skip["No Query Entry"]
    Encode --> Arrays["Repeated or Joined Arrays"]
    Encode --> Objects["JSON Objects"]
    Encode --> Scalars["String Scalars"]
    Arrays --> QueryString["Query String"]
    Objects --> QueryString
    Scalars --> QueryString
```

A cleared multi-select becomes absent rather than leaving an empty query key. An object is serialized as JSON, so callers should ensure that the receiving endpoint expects JSON-encoded query values.

## Schema Round Trip

A typical flow defines one schema, parses an incoming address, changes application state, and serializes the resulting state back to an address.

```mermaid
sequenceDiagram
    participant Browser
    participant Reader as Schema Reader
    participant App as Application State
    participant Writer as Schema Writer
    Browser->>Reader: URL input
    Reader->>Reader: Read values and coerce types
    Reader-->>App: Typed parameters
    App->>Writer: Updated parameter values
    Writer->>Writer: Apply omission and default rules
    Writer-->>Browser: Canonical query string
```

Using the same schema on both sides prevents a default from being interpreted differently during initial rendering, filtering, pagination, or navigation.

## Pagination Flow

Pagination helpers are intentionally small and composable:

1. Parse page and page size with `positiveInt` and `PAGE_PARAM_LIMITS`.
2. Calculate available pages with `pageCount`.
3. Clamp a requested page with `clampPageToTotal`.
4. Build navigation addresses with `pagedHref`.

```mermaid
flowchart TD
    Request["Requested Page and Page Size"] --> Parse["positiveInt"]
    Parse --> Count["pageCount"]
    Count --> Clamp["clampPageToTotal"]
    Clamp --> Address["pagedHref"]
    Address --> Link["Canonical Page Link"]
```

The helpers do not fetch rows or decide whether a page is authorized. Those responsibilities remain with the consuming list, route, or data-access layer.

## Type Inference Behavior

`InferParsedParams` derives an output shape from a schema:

- Array keys always produce `string[]`.
- Keys with a declared default produce the default's type.
- Undefaulted scalar keys include the configured absent type.
- With `absent: 'null'`, undefaulted scalar keys become nullable at the type level.

This inference makes the schema the source of truth for both runtime conversion and compile-time expectations. It also means a schema should use defaults consistently when a consumer expects a non-nullable value.

## Compatibility Considerations

The writer accepts two configuration spellings for defaults:

- Current schema entries use `default`.
- Legacy flattened parameters may use `defaultValue`.

The union used by `OmissionConfig` keeps these shapes distinct and avoids an overly permissive configuration type. This allows callers using either representation to share the omission behavior without adding an index signature.

## Edge Cases and Expected Results

| Situation | Result |
|---|---|
| Missing scalar without default | `undefined`, or `null` with `absent: 'null'` |
| Missing scalar with default | Declared default |
| Empty scalar | Same result as missing scalar |
| Invalid integer with default | Numeric default, capped by `max` when configured |
| Invalid integer without default | Absent value |
| Integer below `min` | Fallback |
| Parsed integer above `max` | `max` |
| Invalid number | Absent value, then default or absent value |
| Invalid object JSON | Absent value, then default or absent value |
| Missing array | `[]`, or declared array default |
| Empty array during serialization | Omitted |
| Value equal to schema default | Omitted |
| Non-empty object | JSON string |
| Invalid page size | Caller-selected fallback, normally a positive default |
| Zero rows in `pageCount` | One page |
| Page 1 in `pagedHref` | Page parameter removed |

## Usage Guidance

- Define schemas with `defineParamSchema` so parameter keys and literal types remain narrow.
- Use `positiveInt` for every bounded integer URL value instead of open-coding numeric parsing.
- Prefer `parseSchemaParams` over reading individual query keys when a parameter contract exists.
- Use `serializeSchemaParams` when schema defaults should disappear from generated URLs.
- Use `createSearchParams` directly when values have no schema or when only emptiness omission is required.
- Treat `required` as metadata and enforce it explicitly in the consuming layer.
- Use `arrayJoin` only when the receiving API requires a delimited list; repeated keys are the default representation.
- Keep pagination limits centralized through `PAGE_PARAM_LIMITS`.
- Use `pagedHref` instead of manually concatenating page parameters so page 1 remains canonical.
- Remember that object values must be JSON-compatible and that the receiving endpoint must parse the JSON representation.

## Module Boundaries

Utils Search Params is a leaf utility module. It has no JSX or UI responsibilities and does not depend on a particular routing framework. Its input abstractions are intentionally compatible with browser `URLSearchParams`, server-side search-parameter records, and simple query-like objects.

The module supplies contracts to higher-level frontend hooks, list views, route handlers, and data-access code. Those layers remain responsible for state management, navigation effects, validation messages, authorization, and data retrieval.

## Summary

Utils Search Params centralizes URL parameter behavior into a small, typed contract:

- `positiveInt` standardizes bounded integer parsing.
- `parseSchemaParams` converts URL input into a schema-derived shape.
- `shouldIncludeInUrl` defines the shared omission rule.
- `createSearchParams` and `serializeSchemaParams` produce canonical query strings.
- `pageCount`, `clampPageToTotal`, and `pagedHref` standardize pagination calculations and addresses.

Together, these utilities make URL state predictable across client and server boundaries while keeping serialization compact and pagination links consistent.
