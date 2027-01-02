# Utils Suggestion Url

The Utils Suggestion Url module provides the shared, pure URL composer used by the frontend suggestion sections. It centralizes construction of the `entityType`, `entityId`, and `count` query parameters, while allowing callers to append feature-specific parameters such as an exclusion list. The module is server-safe and does not perform network requests.

Source: [suggestion-url.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/suggestion-url.ts)

## Purpose And Scope

The Utils Suggestion Url module solves a small but important consistency problem: multiple suggestion-oriented UI sections need to call related endpoints with the same query-string shape. Its public contract consists of:

- `SuggestionUrlOptions`, the options object accepted by the URL builder.
- `buildSuggestionUrl`, the pure function that combines a path, an optional API prefix, shared suggestion parameters, and extra parameters.

The function returns a URL string only. Authentication, request execution, response parsing, retries, and server-side validation remain responsibilities of the caller and the service endpoint.

## Architecture Overview

The module sits at the boundary between frontend feature code and suggestion-service URL construction. The FAQ and related-content sections can provide their own endpoint path and feature-specific options while delegating shared query serialization to one implementation.

```mermaid
flowchart LR
    FaqSection["FAQ Section"] --> Builder["buildSuggestionUrl"]
    RelatedSection["Related Content Section"] --> Builder
    Options["SuggestionUrlOptions"] --> Builder
    Builder --> Prefix["Optional API Base URL"]
    Builder --> Shared["Shared Query Parameters"]
    Builder --> Extra["Feature-Specific Parameters"]
    Builder --> Url["Composed Fetch URL"]
```

This design prevents the two suggestion sections from drifting in parameter names, ordering, omission rules, or prefix handling.

## Component Relationships

### SuggestionUrlOptions

`SuggestionUrlOptions` is an optional configuration object with the following fields:

| Field | Type | Behavior |
| --- | --- | --- |
| `apiBaseUrl` | `string` | Prefixes the path. The default is an empty string, which produces a same-origin relative URL. |
| `entityType` | `string` | Participates in entity scoping only when a valid `entityId` is also present. |
| `entityId` | `number \| string` | Participates in entity scoping only when it is not `undefined`, `null`, or an empty string. |
| `count` | `number` | Adds the server `count` parameter whenever it is defined. |
| `extraParams` | `Record<string, string \| undefined>` | Adds additional parameters after the shared parameters. Undefined and empty-string values are skipped. |

`entityType` and `entityId` are intentionally treated as a pair. Supplying only one of them does not produce a partial entity scope; both parameters are omitted instead.

### buildSuggestionUrl

The function has this shape:

```typescript
buildSuggestionUrl(path: string, opts: SuggestionUrlOptions = {}): string
```

Its behavior is deterministic:

1. Create an empty `URLSearchParams` instance.
2. Add `entityType` and `entityId` together when the entity scope is complete.
3. Add `count` when it is defined, including numeric values such as `0`.
4. Iterate over `extraParams` in object-entry order.
5. Skip extra parameters whose values are `undefined` or empty strings.
6. Serialize the query string and append it to the path only when at least one parameter exists.
7. Prefix the path with `apiBaseUrl`, defaulting to an empty string.

## URL Construction Flow

```mermaid
flowchart TD
    Start["Receive Path And Options"] --> Scope{"Complete Entity Scope?"}
    Scope -->|"Yes"| AddScope["Add entityType And entityId"]
    Scope -->|"No"| CountCheck{"count Is Defined?"}
    AddScope --> CountCheck
    CountCheck -->|"Yes"| AddCount["Add count"]
    CountCheck -->|"No"| Extras["Inspect extraParams"]
    AddCount --> Extras
    Extras --> ExtraValue{"Value Is Defined And Nonempty?"}
    ExtraValue -->|"Yes"| AddExtra["Add Extra Parameter"]
    ExtraValue -->|"No"| NextExtra["Skip Parameter"]
    AddExtra --> MoreExtras{"More Parameters?"}
    NextExtra --> MoreExtras
    MoreExtras -->|"Yes"| ExtraValue
    MoreExtras -->|"No"| Serialize["Serialize Query"]
    Serialize --> QueryCheck{"Query Is Nonempty?"}
    QueryCheck -->|"Yes"| WithQuery["Append ?query"]
    QueryCheck -->|"No"| WithoutQuery["Keep Bare Path"]
    WithQuery --> Prefix["Prepend apiBaseUrl"]
    WithoutQuery --> Prefix
    Prefix --> Finish["Return URL String"]
```

## Query Parameter Ordering

The shared parameters are serialized in a stable order because they are inserted in a stable order:

1. `entityType`
2. `entityId`
3. `count`
4. Entries from `extraParams`

This preserves the byte-parity contract with the former FAQ URL builder when only `entityType` and `entityId` are supplied. It also makes generated URLs predictable for tests, logs, cache keys, and integrations that compare serialized URLs.

The order of extra parameters follows the iteration order returned by `Object.entries`. The module does not sort, normalize, or otherwise reorder those keys.

## Construction Examples

The following examples describe the function's observable output. They are illustrative calls to the pure builder and do not issue requests.

### Bare Path

```typescript
buildSuggestionUrl('/api/suggestions')
// "/api/suggestions"
```

With no query parameters, the function does not append a trailing `?`.

### Entity-Scoped URL

```typescript
buildSuggestionUrl('/api/suggestions', {
  entityType: 'ticket',
  entityId: 42,
})
// "/api/suggestions?entityType=ticket&entityId=42"
```

Numeric entity identifiers are converted to strings before serialization.

### Count And Extra Parameters

```typescript
buildSuggestionUrl('/api/suggestions', {
  count: 5,
  extraParams: {
    excludeTypes: 'video,faq',
    unused: undefined,
    empty: '',
  },
})
// "/api/suggestions?count=5&excludeTypes=video%2Cfaq"
```

`URLSearchParams` performs percent encoding. Undefined and empty extra values do not appear in the result.

### API Prefix

```typescript
buildSuggestionUrl('/api/suggestions', {
  apiBaseUrl: 'https://api.example.test',
  entityType: 'organization',
  entityId: 'org-7',
})
// "https://api.example.test/api/suggestions?entityType=organization&entityId=org-7"
```

The module concatenates the prefix and path as supplied. Callers should provide compatible slash conventions rather than expecting the builder to normalize them.

### Partial Entity Scope

```typescript
buildSuggestionUrl('/api/suggestions', {
  entityType: 'ticket',
})
// "/api/suggestions"
```

A missing, `null`, or empty-string `entityId` prevents both entity-scope parameters from being emitted. The same rule applies when `entityId` is supplied without `entityType`.

## Data And Encoding Semantics

`URLSearchParams` is the single serialization mechanism. Consequently:

- Values are converted to strings during insertion.
- Reserved characters are percent-encoded by the platform implementation.
- `entityId` may be numeric or textual without changing the public API.
- `count: 0` is included because the check is against `undefined`, not truthiness.
- `extraParams` values are only accepted as strings or `undefined` by the TypeScript type.
- Empty values are filtered only for `extraParams`; `entityType` and the entity identifier have their own entity-scope checks.

The function does not validate whether `path` is absolute, whether `apiBaseUrl` is a valid origin, or whether `count` is positive. Those policies belong to the caller or the receiving service.

## Integration Boundaries

```mermaid
sequenceDiagram
    participant Section as Suggestion Section
    participant Builder as URL Builder
    participant Server as Suggestion Endpoint
    Section->>Builder: Provide path and options
    Builder->>Builder: Add shared parameters
    Builder->>Builder: Add nonempty extra parameters
    Builder-->>Section: Return composed URL
    Section->>Server: Perform fetch with returned URL
    Server-->>Section: Return suggestion response
```

The module is deliberately limited to the first two steps of this interaction: composing the URL and returning it. A section may then pass the result to `fetch`, a framework data loader, or another request abstraction.

## Compatibility Contract

The implementation documents a compatibility requirement with the original `buildFaqsUrl` behavior:

- With only `entityType` and `entityId`, the serialized order is `entityType`, then `entityId`.
- With no options, the returned value is the original path without a query delimiter.
- Entity scope is all-or-nothing rather than partially serialized.
- Additional parameters are appended after the shared parameters.

This contract allows existing FAQ URL consumers to migrate to the shared builder without changing their generated URLs for the supported legacy cases.

## Operational Considerations

### Server Safety

The builder is pure and server-safe. It uses only its arguments, `URLSearchParams`, and standard string operations. It has no browser globals, storage access, timers, authentication state, or network side effects.

### Reuse And Extension

Use `extraParams` for endpoint-specific query fields that should follow the common `entityType`, `entityId`, and `count` fields. This keeps shared serialization centralized while avoiding a growing list of narrowly named options.

A new shared parameter should be added deliberately because it can affect URL compatibility and ordering. A feature-specific parameter should generally remain in `extraParams` unless it becomes part of the common suggestion contract.

### Testing Guidance

Tests for callers or for the builder should cover:

- A bare path with default options.
- API prefix concatenation.
- Complete entity scope with string and numeric identifiers.
- Partial entity scope and empty identifiers.
- Defined counts, including `0`.
- Undefined and empty extra values.
- Percent encoding of reserved characters.
- Stable ordering of shared and extra parameters.
- The absence of a trailing `?` when no query parameters are emitted.

## Summary

The Utils Suggestion Url module is a focused URL-composition boundary for frontend suggestion features. `SuggestionUrlOptions` describes optional scope, count, prefix, and extension parameters, while `buildSuggestionUrl` applies consistent omission, ordering, encoding, and compatibility rules. By keeping URL construction pure and centralized, the module lets FAQ and related-content sections evolve independently without duplicating query-string logic.
