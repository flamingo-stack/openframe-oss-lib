# Utils Suggestion Url

The Utils Suggestion Url module provides the shared, server-safe URL composer used by suggestion-oriented frontend sections. It centralizes construction of the `entityType`, `entityId`, and `count` query parameters so FAQ and related-content requests use the same URL contract.

The module is intentionally small and pure. It does not perform network requests, inspect browser state, or depend on a runtime framework. Callers provide a path and optional URL-building values, and the module returns a relative or prefixed URL.

Source: [Utils Suggestion Url implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/suggestion-url.ts)

## Purpose and Scope

Utils Suggestion Url has two responsibilities:

- Define the `SuggestionUrlOptions` input contract.
- Implement `buildSuggestionUrl`, which combines an optional API base URL, a request path, shared suggestion parameters, and caller-specific extra parameters.

It deliberately does not define endpoint paths, validate server-side limits, fetch suggestions, or interpret the response. Those concerns remain with the FAQ and related-content sections that consume the generated URL.

## Architecture Overview

The module sits between suggestion-section request code and the HTTP client. Both suggestion sections can provide their own path and optional extra parameters while sharing one serialization policy for the common parameters.

```mermaid
flowchart LR
    FaqSection["FAQ Section"] --> Builder["buildSuggestionUrl"]
    RelatedContent["Related Content Section"] --> Builder
    Options["SuggestionUrlOptions"] --> Builder
    Builder --> RequestUrl["Relative or Prefixed Request URL"]
    RequestUrl --> HttpClient["HTTP Client"]
    HttpClient --> SuggestionApi["Suggestion API"]
```

The shared builder prevents small differences in parameter names, parameter order, omission rules, or base-URL handling from appearing in separate section implementations.

## Core Components

### Suggestion Url Options

`SuggestionUrlOptions` is an optional configuration object for `buildSuggestionUrl`.

| Property | Type | Behavior |
| --- | --- | --- |
| `apiBaseUrl` | `string` | Prefixes the path. An omitted value uses an empty prefix, producing a same-origin relative URL. |
| `entityType` | `string` | Participates in entity scoping only when a usable `entityId` is also supplied. |
| `entityId` | `number \| string` | Participates in entity scoping only when it is not `undefined`, `null`, or an empty string. It is serialized as text. |
| `count` | `number` | Adds the `count` query parameter whenever it is not `undefined`. The server can apply its default when this option is omitted. |
| `extraParams` | `Record<string, string \| undefined>` | Adds caller-specific parameters after the shared parameters. Undefined and empty-string values are omitted. |

The options object itself defaults to `{}`, so the builder can be called with only a path.

### Build Suggestion Url

`buildSuggestionUrl(path, opts)` returns a `string` with this general shape:

```text
[apiBaseUrl][path][?query parameters]
```

The implementation creates a `URLSearchParams` instance, adds parameters in a defined sequence, serializes the query, and appends `?` only when at least one parameter is present.

Conceptually, the function behaves as follows:

```typescript
function buildSuggestionUrl(
  path: string,
  opts: SuggestionUrlOptions = {},
): string
```

The function is pure for the same inputs: it has no observable side effects and does not mutate `opts` or `extraParams`.

## URL Construction Rules

### Base URL and Path

The result begins with `opts.apiBaseUrl ?? ''`, followed by `path`. When `apiBaseUrl` is omitted, the result remains same-origin relative. The function does not insert or remove slashes, so callers are responsible for supplying a compatible prefix and path.

For example, a base URL ending in `/` and a path beginning with `/` will preserve both slashes. This keeps composition predictable for reverse proxies and third-party embed contexts.

### Entity Scope

`entityType` and `entityId` are written together, in that order, only when all of the following are true:

- `entityType` is truthy.
- `entityId` is not `undefined`.
- `entityId` is not `null`.
- `entityId` is not an empty string.

If either side of the entity scope is missing, neither shared entity parameter is added. This avoids sending a partial entity scope to the server.

A numeric zero is accepted because the implementation checks `entityId` explicitly rather than using a general truthiness check.

### Count

When `count` is anything other than `undefined`, it is serialized with `String(count)` and added after the entity parameters. This means values such as `0` are intentionally preserved. If `count` is omitted, no `count` parameter is sent and the server's default applies.

### Extra Parameters

`extraParams` is iterated after the shared parameters. Each entry is added only when its value is neither `undefined` nor an empty string. Values are passed to `URLSearchParams`, so reserved characters are encoded according to standard URL query serialization.

Extra parameters can represent section-specific behavior, such as a related-content exclusion list, without requiring the shared builder to know the meaning of that parameter.

### Query Parameter Order

The stable order is:

1. `entityType`
2. `entityId`
3. `count`
4. Entries from `extraParams`, in their object enumeration order

This preserves byte-level compatibility with the former FAQ URL construction when only `entityType` and `entityId` are present. If no parameters are present, the result is the bare path without a trailing `?`.

## Data Flow

The following flow shows how input values become the final request URL.

```mermaid
flowchart TD
    Input["Path and Options"] --> Base["Read API Base URL"]
    Base --> EntityCheck{{"Complete Entity Scope?"}}
    EntityCheck -->|"Yes"| EntityParams["Add entityType and entityId"]
    EntityCheck -->|"No"| CountCheck{{"Count Is Defined?"}}
    EntityParams --> CountCheck
    CountCheck -->|"Yes"| CountParam["Add count"]
    CountCheck -->|"No"| ExtraParams["Inspect extraParams"]
    CountParam --> ExtraParams
    ExtraParams --> Filter["Skip Undefined and Empty Values"]
    Filter --> Serialize["Serialize URLSearchParams"]
    Serialize --> Result["Return Base URL, Path, and Optional Query"]
```

## Component Interaction

The builder is a utility boundary rather than a service boundary. A suggestion section owns the endpoint path and any domain-specific options. The utility owns only the common URL representation. The HTTP client remains responsible for executing the request.

```mermaid
sequenceDiagram
    participant Section as Suggestion Section
    participant Builder as URL Builder
    participant Client as HTTP Client
    participant Server as Suggestion API
    Section->>Builder: Provide path and suggestion options
    Builder->>Builder: Add shared parameters in stable order
    Builder->>Builder: Add non-empty extra parameters
    Builder-->>Section: Return serialized URL
    Section->>Client: Send request to returned URL
    Client->>Server: Perform HTTP request
    Server-->>Client: Return suggestion response
    Client-->>Section: Expose response to section
```

## Processing States

The builder has a small set of meaningful output states.

```mermaid
stateDiagram-v2
    [*] --> NoQuery
    [*] --> SharedQuery
    [*] --> ExtendedQuery
    NoQuery --> [*]
    SharedQuery --> [*]
    ExtendedQuery --> [*]
```

- **NoQuery**: no entity scope, count, or usable extra parameter exists. The result is `apiBaseUrl + path`.
- **SharedQuery**: one or more shared parameters are present. Entity scope is emitted as a pair, while `count` may appear independently.
- **ExtendedQuery**: at least one usable extra parameter is appended after the shared parameters.

## Examples

### Bare Path

```typescript
buildSuggestionUrl('/api/suggestions')
// '/api/suggestions'
```

No query marker is emitted when the options object contributes no parameters.

### Entity-Scoped Request

```typescript
buildSuggestionUrl('/api/faqs', {
  entityType: 'device',
  entityId: 42,
})
// '/api/faqs?entityType=device&entityId=42'
```

The entity parameters are emitted together and in the compatibility order.

### Count and API Prefix

```typescript
buildSuggestionUrl('/api/faqs', {
  apiBaseUrl: 'https://api.example.test',
  entityType: 'organization',
  entityId: 'org-7',
  count: 5,
})
// 'https://api.example.test/api/faqs?entityType=organization&entityId=org-7&count=5'
```

The prefix is concatenated with the path exactly as supplied.

### Related-Content Extra Parameters

```typescript
buildSuggestionUrl('/api/related-content', {
  entityType: 'ticket',
  entityId: 101,
  extraParams: {
    excludeTypes: 'faq,video',
    emptyValue: '',
    omittedValue: undefined,
  },
})
// '/api/related-content?entityType=ticket&entityId=101&excludeTypes=faq%2Cvideo'
```

Empty and undefined values are omitted, while reserved characters in retained values are encoded.

### Partial Entity Scope

```typescript
buildSuggestionUrl('/api/suggestions', {
  entityType: 'device',
})
// '/api/suggestions'
```

A partial entity scope does not emit `entityType` by itself.

## Compatibility Contract

The source documents a byte-parity contract with the original `buildFaqsUrl` implementation:

- When only `entityType` and `entityId` are set, the parameter order is `entityType`, then `entityId`.
- When no options contribute parameters, the output is the bare `path` rather than `path?`.
- The shared implementation is intended to keep FAQ and related-content sections from drifting apart.

Consumers that compare URLs as strings should preserve this ordering contract when changing the implementation. Consumers that treat URLs semantically should still account for standard query encoding performed by `URLSearchParams`.

## Edge Cases and Invariants

- `entityId: 0` is valid and is serialized as `entityId=0`.
- `entityId: null` is not part of the TypeScript option type, but the runtime guard treats it as absent.
- `entityId: ''` suppresses the entire entity scope.
- A truthy `entityType` without a usable entity ID produces no entity parameters.
- `count: 0` is serialized because only `undefined` suppresses `count`.
- `extraParams` may be omitted or empty without changing the output.
- Extra parameter keys are not filtered; callers should provide valid query parameter names.
- The function does not normalize slashes between `apiBaseUrl` and `path`.
- The function does not validate whether `count` is positive or whether an entity identifier has an allowed format.
- The function does not encode the base URL or path as query values. Query values are encoded by `URLSearchParams`.

## Testing and Maintenance Guidance

Tests for this module should focus on observable URL strings and the compatibility contract. At minimum, cover:

- A bare path with default options.
- Base URL prefixing.
- Complete entity scope with a numeric identifier.
- Complete entity scope with a string identifier.
- Partial entity scope.
- Zero-valued entity and count inputs.
- Omitted count.
- Extra parameters with retained, empty, and undefined values.
- Query parameter ordering.
- Encoding of spaces, commas, and other reserved characters.
- Preservation of the caller-supplied base URL and path.

Changes should remain narrow. If a new shared parameter is introduced, define its omission rule and append position explicitly so existing byte-parity behavior remains stable. Domain-specific parameters should normally be supplied through `extraParams` rather than added to the shared contract without a compatibility review.

## System Fit

Utils Suggestion Url is part of the frontend utility and type layer represented by the OpenFrame OSS Library. It supports reusable suggestion UI without coupling URL construction to a specific section, framework lifecycle, or transport implementation. Its output can be consumed by same-origin requests, reverse-proxy deployments, and third-party embed contexts through the optional `apiBaseUrl` prefix.

The module has no runtime dependency on the backend modules listed in the broader module tree. Any server endpoint that consumes these parameters must independently define validation and defaults; this utility only serializes the client-side request shape.
