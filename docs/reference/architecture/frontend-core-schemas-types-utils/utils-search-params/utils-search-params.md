# Utils Search Params

The Utils Search Params module is the shared URL parameter grammar and serialization layer for the OpenFrame frontend. It gives server routes, data-access code, and client-side state a single interpretation of query parameters, including integer parsing, defaults, absent values, arrays, object values, and omission rules.

The module is a JSX-free utility leaf in the frontend core package. Its source is [`src/utils/search-params.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/search-params.ts).

## Purpose And Scope

Utils Search Params addresses a common integration failure: the client and server independently parsing the same URL with slightly different rules. It centralizes four concerns:

- **Reading:** Accept `URLSearchParams`, framework-style search-parameter records, or no input.
- **Coercion:** Convert strings into strings, numbers, integers, booleans, arrays, or JSON objects.
- **Writing:** Convert values into `URLSearchParams` or a query string.
- **Normalization:** Apply consistent defaults, integer bounds, array behavior, and omission rules.

```mermaid
flowchart LR
    URL["Browser URL"] --> Reader["parseSchemaParams"]
    Schema["ParamSchema"] --> Reader
    Reader --> Typed["Typed parameter object"]
    Values["Application values"] --> Serializer["serializeSchemaParams"]
    Schema --> Serializer
    Serializer --> Query["Query string"]
    Query --> Path["withQuery"]
    Path --> URL
```

## Module Architecture

The module is organized around a small set of pure functions and type-level contracts rather than stateful services.

```mermaid
flowchart TD
    Grammar["Integer grammar"] --> Pagination["Pagination helpers"]
    Grammar --> Scalar["Scalar coercion"]
    Input["ParamInput"] --> Reader["Schema reader"]
    Schema["ParamSchema"] --> Reader
    Reader --> Parsed["InferParsedParams"]
    Values["Value record"] --> Omission["Omission rule"]
    Schema --> Omission
    Omission --> Writer["Search parameter writer"]
    Writer --> Query["Serialized query"]
    Query --> Path["Path plus query"]
```

### Runtime Layers

1. **Integer and pagination layer** — `positiveInt`, `PAGE_PARAM_LIMITS`, `pageCount`, and `clampPageToTotal` provide reusable numeric rules.
2. **Schema layer** — `defineParamSchema`, `ParamConfig`, and related types describe the contract for each key.
3. **Reading layer** — `firstParamValue`, internal array collection, scalar coercion, and `parseSchemaParams` produce normalized values.
4. **Writing layer** — `shouldIncludeInUrl`, `createSearchParams`, `serializeSchemaParams`, and `withQuery` produce compact URLs.

## Type System And Schema Contracts

### Supported JavaScript Types

`JSType` recognizes these schema types:

| Type | Parsed output | Input representation |
| --- | --- | --- |
| `string` | `string` | The first string value |
| `number` | finite `number` | Numeric text parsed with `Number` |
| `int` | integer `number` | Numeric text truncated and bounded by `min` and `max` |
| `boolean` | `boolean` | `true` or `1` means `true`; all other present values mean `false` |
| `array` | `string[]` | Repeated keys or a comma-delimited value |
| `object` | `Record<string, unknown>` | JSON text |

`OutputTypeForJSType<T>` maps a `JSType` literal to its corresponding output type. `BaseParamConfig` adds an optional `default` and `required` flag, while `IntParamConfig` adds optional integer bounds.

The `required` property is descriptive metadata. The runtime parser does not throw for a missing required value; callers must enforce required-field behavior separately.

### Defining A Schema

`defineParamSchema` is an identity helper that preserves literal key and value types. This allows TypeScript to infer the exact schema shape instead of widening it to a generic record.

```typescript
const searchSchema = defineParamSchema({
  page: { type: 'int', default: 1, min: 1, max: 10000 },
  pageSize: { type: 'int', default: 25, min: 1, max: 100 },
  query: { type: 'string', default: '' },
  tags: { type: 'array' },
  includeArchived: { type: 'boolean', default: false },
});
```

`fromKeys` creates a `Record<K, V>` from a key tuple while preserving the key union. It is useful when several derived schema keys share one configuration.

## Integer Grammar

### `positiveInt`

`positiveInt` is the single integer grammar used by URL parameters, environment-style values, and page sizes.

Its behavior is:

- `null`, `undefined`, and an empty string return the fallback.
- Other values are converted with `Number` and then passed through `Math.trunc`.
- Non-finite values and values below `min` return the fallback.
- Parsed values and numeric fallbacks are capped at `max` when a maximum is supplied.
- A non-numeric fallback, such as `null`, is returned unchanged.

The conversion intentionally accepts values such as `'12.9'`, which becomes `12`, and `'0x10'`, which becomes `16`. It rejects values such as `'12abc'` instead of partially parsing them.

```typescript
const page = positiveInt(rawPage, 1, { min: 1, max: 10000 });
const optionalLimit = positiveInt(rawLimit, undefined, { min: 1, max: 100 });
```

### Pagination Helpers

`PAGE_PARAM_LIMITS` defines the shared ceilings:

- `maxPage`: `10000`
- `maxPageSize`: `100`

`pageCount(total, pageSize)` returns the number of pages and always returns at least `1`. Invalid totals, invalid page sizes, and non-positive page sizes also produce `1`, making an empty or invalid result safe to render as page one of one.

`clampPageToTotal(page, totalPages)` limits a requested page to the range from `1` through `totalPages`. A non-positive `totalPages` is treated as one for the upper bound.

```mermaid
flowchart TD
    Total["Total rows and page size"] --> Count["pageCount"]
    Count --> Pages["At least one page"]
    Requested["Requested page"] --> Clamp["clampPageToTotal"]
    Pages --> Clamp
    Clamp --> SafePage["Page in valid range"]
```

## Reading Parameters

### Input Sources

`ParamInput` accepts:

- A native `URLSearchParams` instance.
- A record whose values are strings, string arrays, or `undefined`.
- `null` or `undefined`.

This accommodates browser URLs and framework server inputs without requiring callers to adapt both into a third format.

### First-Value Rule

`firstParamValue(input, key)` reads one value for scalar parameters. For `URLSearchParams`, it uses the first value returned by `get`. For a record, it returns the first element of an array or the scalar value directly.

Therefore, a duplicated scalar key such as `?page=2&page=4` resolves to `2`.

### Array Values

Array parameters are collected from repeated keys. A single comma-delimited value is also supported:

```text
?tag=security&tag=automation
?tag=security,automation
```

Both forms produce `['security', 'automation']`. Empty values are removed. Array parameters resolve to an empty array when no values are supplied, even when the schema's absent mode is `null`.

### `parseSchemaParams`

`parseSchemaParams(schema, input, options)` is the canonical reader. For scalar parameters, an absent or empty value uses the declared `default`, if present, and otherwise uses the configured absent value. For array parameters, the result is always an array.

`ParseSchemaOptions.absent` supports two modes:

- `'undefined'`, the default, returns `undefined` for an undefaulted absent scalar.
- `'null'` returns `null`, which is useful when an explicit unset value must survive JSON or `URLSearchParams` boundaries.

The `InferParsedParams` type reflects these rules. Defaulted scalar keys and all array keys are non-nullable in the inferred result, while undefaulted scalars carry the selected absent value.

```typescript
const parsed = parseSchemaParams(searchSchema, new URLSearchParams('page=2&tags=security,automation'));

// parsed.page is 2
// parsed.pageSize is 25
// parsed.tags is ['security', 'automation']
// parsed.includeArchived is false
```

The scalar coercion rules are:

| Schema type | Behavior for missing or invalid input |
| --- | --- |
| `string` | Missing values become the declared default or absent value |
| `number` | Non-finite numeric text becomes absent, then uses the default or absent value |
| `int` | Uses `positiveInt` with the configuration bounds and fallback |
| `boolean` | A present value is `true` only when it is `true` or `1` |
| `object` | Invalid JSON becomes absent, then uses the default or absent value |

```mermaid
sequenceDiagram
    participant Caller
    participant Reader as parseSchemaParams
    participant Input as ParamInput
    participant Schema as ParamSchema
    Caller->>Reader: Provide schema and URL input
    Reader->>Input: Read first scalar or all array values
    Reader->>Schema: Apply type, default, and bounds
    Schema-->>Reader: Normalized field values
    Reader-->>Caller: InferParsedParams result
```

## Writing Parameters

### The Omission Rule

`shouldIncludeInUrl(value, config)` is the single omission policy. It excludes:

- `null`
- `undefined`
- An empty string
- An empty array
- A value equal to the declared default

The function accepts either a schema configuration with `default` or a legacy flattened configuration with `defaultValue`. This keeps old callers compatible while allowing new schema-based callers to share the same behavior.

Objects, `false`, and numeric zero are not omitted merely because they are falsy. They are included unless they match a declared default.

### `createSearchParams`

`createSearchParams(params, options)` builds a native `URLSearchParams` object. It applies the empty-value half of the omission rule but does not know a schema, so it cannot omit values solely because they match schema defaults.

Array behavior is configurable:

- By default, each non-empty element repeats the key.
- With `arrayJoin`, elements are joined into one value using the supplied separator.
- Empty array elements are removed before serialization.

Objects are serialized with `JSON.stringify`; all other included values are converted with `String`.

```typescript
const search = createSearchParams({
  page: 2,
  tags: ['security', 'automation'],
  filters: { owner: 'platform' },
});

// page=2&tags=security&tags=automation&filters=%7B%22owner%22%3A%22platform%22%7D
```

### `serializeSchemaParams`

`serializeSchemaParams(schema, params, options)` is the preferred schema-aware writer. It first applies `shouldIncludeInUrl` with each key's schema configuration, then delegates encoding to `createSearchParams`.

This produces URLs that contain only values that differ from their defaults or carry meaningful user input.

```typescript
const query = serializeSchemaParams(searchSchema, {
  page: 1,
  pageSize: 25,
  query: 'laptop',
  tags: ['security', 'automation'],
  includeArchived: false,
});

// query=...&tags=security&tags=automation
```

### `withQuery`

`withQuery(path, queryString)` appends `?` and the query string when the query is non-empty. When the query is `null`, `undefined`, or an empty string, it returns the original path unchanged.

```typescript
const url = withQuery('/devices', query);
```

## End-To-End Data Flow

```mermaid
flowchart LR
    Form["Filter or pagination state"] --> SchemaWriter["serializeSchemaParams"]
    SchemaWriter --> Encoding["URLSearchParams encoding"]
    Encoding --> Route["Path plus query"]
    Route --> Request["HTTP request"]
    Request --> ServerReader["parseSchemaParams"]
    ServerReader --> Handler["Typed route or data-access logic"]
    Handler --> Response["Response data"]
```

The same schema should be shared or reproduced consistently at the boundary where a URL is written and where it is read. This prevents differences such as one side treating an empty page parameter as zero while the other treats it as page one.

## Behavioral Guarantees

- **One integer grammar:** Integer parsing, minimum validation, truncation, and maximum clamping have one implementation.
- **One scalar duplicate policy:** The first value wins.
- **One array model:** Repeated keys and one comma-delimited value are normalized to a string array.
- **One absent-value model:** Callers choose `undefined` or `null` for undefaulted scalars.
- **One omission policy:** Empty values and declared defaults do not unnecessarily pollute URLs.
- **Stable pagination boundaries:** Page counts never fall below one, and shared maximums are available through `PAGE_PARAM_LIMITS`.
- **Type-preserving schemas:** TypeScript retains exact schema keys and derives parsed output types.

## Usage Guidance

Use `parseSchemaParams` for route handlers, server-side data access, and client state that reads URL parameters. Use `serializeSchemaParams` when a schema is available and defaults should be omitted. Use `createSearchParams` for schema-independent serialization, such as a small ad hoc parameter set.

Prefer explicit integer bounds for every paginated field. Use `absent: 'null'` only when the distinction between an absent value and an undefined JavaScript property must cross a serialization boundary. For arrays, choose repeated keys by default for conventional query parsing, or `arrayJoin` when the receiving API requires one delimited value.

## Edge Cases

- A numeric fallback is capped by `max`; a non-numeric fallback is returned exactly as supplied.
- `positiveInt` truncates numeric strings rather than rounding them.
- `positiveInt` rejects partially numeric strings such as `'12abc'`.
- An invalid number or JSON object is treated as absent and then resolves through default or absent-value precedence.
- A present boolean value other than `true` or `1` resolves to `false`.
- An array with only empty elements is omitted during writing.
- A cleared multi-select therefore does not leave a trailing `?tags=` parameter.
- `pageCount` returns one for invalid or non-positive page sizes.
- `withQuery` does not add a trailing question mark for an empty query.

## API Summary

| Export | Role |
| --- | --- |
| `PositiveIntOptions` | Configures integer minimum and maximum values |
| `positiveInt` | Applies the shared integer grammar |
| `PAGE_PARAM_LIMITS` | Provides maximum page and page-size constants |
| `pageCount` | Computes a safe total page count |
| `clampPageToTotal` | Clamps a page to the available page range |
| `JSType` | Lists supported schema types |
| `OutputTypeForJSType` | Maps schema types to output types |
| `BaseParamConfig` | Describes a general parameter |
| `IntParamConfig` | Describes a bounded integer parameter |
| `ParamConfig` and `ParamSchema` | Describe schema entries and schemas |
| `defineParamSchema` | Preserves literal schema types |
| `fromKeys` | Builds a key-preserving record |
| `ParamInput` | Describes supported reader inputs |
| `firstParamValue` | Reads the first value for a key |
| `ParseSchemaOptions` | Selects the absent scalar representation |
| `AbsentValue` and `InferParsedParams` | Derive parsed result types |
| `parseSchemaParams` | Reads and coerces a URL according to a schema |
| `shouldIncludeInUrl` | Applies the shared omission rule |
| `CreateSearchParamsOptions` | Configures array serialization |
| `createSearchParams` | Builds `URLSearchParams` from values |
| `serializeSchemaParams` | Serializes values with schema-aware omission |
| `withQuery` | Joins a path and query string |

## Summary

Utils Search Params is the URL contract layer for OpenFrame frontend code. Its schema-driven reader and writer make query parameters predictable across browser and server boundaries, while its shared integer grammar, pagination helpers, array rules, and omission policy eliminate several classes of inconsistent URL behavior.
