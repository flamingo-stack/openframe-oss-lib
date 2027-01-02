# Introspection

The Introspection module provides runtime GraphQL schema discovery for URL state management in the OpenFrame frontend. It fetches an authenticated GraphQL introspection result, converts that result into a usable `GraphQLSchema`, and exposes input-object field metadata in the JavaScript-oriented shape expected by URL parameter handling.

The module is implemented in [`openframe-frontend-core/src/hooks/state/introspection.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/state/introspection.ts). It exports the `GraphQLIntrospector` class and a shared `introspector` instance.

## Responsibilities

The Introspection module has four primary responsibilities:

- Fetch a GraphQL schema through a `POST` request containing the standard introspection query.
- Reuse a schema from memory or `localStorage` when the cache is valid.
- Reconstruct a `GraphQLSchema` with `buildClientSchema`.
- Translate GraphQL input-object fields into `VariableDefinition` metadata, including JavaScript type, required status, list status, and the original GraphQL type name.

It is deliberately a schema-consumer rather than a GraphQL data-access layer. It does not execute application queries, mutate server data, or define GraphQL schema types.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["URL State Consumer"] --> Shared["Shared introspector instance"]
    Shared --> Manager["GraphQLIntrospector"]
    Manager --> Memory["In-memory GraphQLSchema"]
    Manager --> Storage["localStorage cache"]
    Manager --> Endpoint["Authenticated GraphQL endpoint"]
    Endpoint --> Result["IntrospectionQuery result"]
    Result --> Builder["buildClientSchema"]
    Builder --> Memory
    Memory --> Metadata["Input field metadata"]
    Metadata --> Consumer
    Manager --> ParserTypes["VariableDefinition and JSType types"]
```

The runtime flow has two levels of caching:

1. The `schema` property avoids repeated reconstruction and network access after a successful load in the current JavaScript session.
2. The `localStorage` entry allows a later page load to rebuild the schema without immediately contacting the GraphQL endpoint.

The source module imports GraphQL schema utilities from the `graphql` package. It also shares `JSType` with the search-parameter utilities and `VariableDefinition` with the GraphQL parser used by the surrounding state-management code.

## Public Components

### `GraphQLIntrospector`

`GraphQLIntrospector` owns schema loading, caching, type inspection, and GraphQL-to-JavaScript type mapping. A new instance starts without a schema loaded. The exported shared instance is the normal application-level entry point.

### `SchemaCache`

`SchemaCache` is an internal cache record with three fields:

- `schema`: The raw `IntrospectionQuery` result required by `buildClientSchema`.
- `timestamp`: The time at which the record was stored, in milliseconds since the Unix epoch.
- `version`: The cache format version, currently `1.0.0`.

`SchemaCache` is not exported and is only used to serialize and validate the `localStorage` representation.

### `introspector`

The module exports `introspector`, a shared `GraphQLIntrospector` instance. Sharing the instance gives consumers one in-memory schema and one cache policy across the application without requiring each caller to coordinate its own schema state.

## Schema Loading

### `fetchSchema`

The primary operation is:

```typescript
async fetchSchema(
  endpoint: string,
  headers: Record<string, string> = {},
  skipCache = false,
): Promise<void>
```

The method follows this sequence:

```mermaid
flowchart TD
    Start["fetchSchema called"] --> Skip{{"skipCache enabled?"}}
    Skip -->|"No"| Load["Read localStorage cache"]
    Skip -->|"Yes"| Request["POST introspection query"]
    Load --> Valid{{"Version and age valid?"}}
    Valid -->|"Yes"| Rebuild["Build schema from cached result"]
    Valid -->|"No"| Request
    Rebuild --> RebuildOk{{"Schema rebuild succeeds?"}}
    RebuildOk -->|"Yes"| Ready["Schema available"]
    RebuildOk -->|"No"| Request
    Request --> Http{{"HTTP response successful?"}}
    Http -->|"No"| Failure["Throw HTTP error"]
    Http -->|"Yes"| GraphqlResult["Parse data and errors"]
    GraphqlResult --> GraphqlErrors{{"GraphQL errors present?"}}
    GraphqlErrors -->|"Yes"| Failure
    GraphqlErrors -->|"No"| Data{{"Introspection data present?"}}
    Data -->|"No"| Failure
    Data -->|"Yes"| Build["Build and save schema"]
    Build --> Ready
```

The request uses:

- Method `POST`.
- `Content-Type: application/json`.
- Caller-provided headers merged after the default content type, so callers can provide authentication headers.
- A JSON body containing `getIntrospectionQuery()` under the `query` property.

The method accepts an endpoint and headers rather than managing authentication itself. This allows callers to initialize the introspector after authentication and pass a bearer token or another server-supported credential.

### Cache Lookup

Unless `skipCache` is `true`, `fetchSchema` reads the `graphql-schema-cache-v1` key from `localStorage`. A cached entry is usable only when:

- It parses as JSON.
- Its `version` matches the current schema cache version, `1.0.0`.
- Its age is less than 24 hours.
- `buildClientSchema` can reconstruct a valid schema from its stored introspection result.

A cache read, version mismatch, malformed value, expired value, or schema reconstruction failure does not prevent a fresh network request. Storage and cache failures are treated as recoverable. Network, HTTP, GraphQL execution, missing-data, and schema-building failures are logged and rethrown by `fetchSchema`.

### Cache Write

After a successful network response, the method builds the schema first and then stores the raw introspection data together with the current timestamp and cache version. Storage failures, including quota errors, are warned about and ignored; the in-memory schema remains available for the current session.

## Input Type Metadata

### `getInputTypeFields`

The method signature is:

```typescript
getInputTypeFields(typeName: string): Record<string, VariableDefinition>
```

It returns an empty object when no schema is loaded, when the named type does not exist, or when the named type is not a GraphQL input object. For a valid input object, each field is converted to a `VariableDefinition` record:

```typescript
type VariableDefinition = {
  name: string;
  type: JSType;
  required: boolean;
  isArray: boolean;
  graphqlTypeName: string;
};
```

The implementation obtains the named type from the loaded schema, verifies it with `isInputObjectType`, then examines every field. GraphQL wrappers are removed before the field is mapped:

```mermaid
flowchart LR
    InputName["Input object name"] --> SchemaLookup["GraphQLSchema.getType"]
    SchemaLookup --> InputCheck{{"Input object?"}}
    InputCheck -->|"No"| Empty["Empty record"]
    InputCheck -->|"Yes"| Fields["Enumerate input fields"]
    Fields --> Unwrap["Unwrap NonNull and List"]
    Unwrap --> Map["Map base GraphQL type to JSType"]
    Map --> Definition["Create VariableDefinition"]
    Definition --> Output["Return field metadata"]
```

### GraphQL Wrapper Handling

The private `unwrapType` helper records three pieces of information:

- `typeName`: The base named GraphQL type.
- `isNonNull`: Whether the outer field type is non-null.
- `isList`: Whether the outer field type is a list.

It handles common forms such as `String`, `String!`, `[String]`, `[String!]`, and `[String!]!`. The outer `NonNull` wrapper determines `required`; an inner non-null wrapper within a list is removed while preserving `isArray`.

The resulting representation intentionally does not preserve every detail of GraphQL wrapper nesting. For example, it distinguishes a list from a scalar and an outer required field from an optional field, but it does not expose whether each list element is non-null as a separate metadata property.

### GraphQL-to-JavaScript Mapping

`mapGraphQLTypeToJS` maps scalar GraphQL types as follows:

| GraphQL type | JavaScript-oriented type |
| --- | --- |
| `String` | `string` |
| `ID` | `string` |
| `Int` | `number` |
| `Float` | `number` |
| `Boolean` | `boolean` |
| Any other type, including custom scalars and input objects | `object` |

The mapping is intended for URL-state handling rather than runtime validation. The original `graphqlTypeName` is retained so downstream code can still distinguish custom types and apply more specific behavior when needed.

## Public State and Lifecycle Queries

### `hasType`

```typescript
hasType(typeName: string): boolean
```

Returns whether the currently loaded schema contains a type with the supplied name. It returns `false` before loading and for unknown names.

### `getSchema`

```typescript
getSchema(): GraphQLSchema | null
```

Returns the reconstructed schema or `null` when loading has not completed successfully. This exposes the GraphQL schema for consumers that need capabilities beyond input-field extraction.

### `isLoaded`

```typescript
isLoaded(): boolean
```

Returns whether the in-memory schema is available. It does not independently validate the `localStorage` cache and does not trigger a load.

### `clearCache`

```typescript
clearCache(): void
```

Attempts to remove the cache entry and clears the in-memory schema. Storage errors are ignored. A subsequent call to `fetchSchema` can therefore load a fresh schema, while a failed removal in an unusual storage environment may leave the persisted entry untouched.

## Interaction with URL State Management

The Introspection module supplies the schema facts needed by URL state code to interpret GraphQL input parameters. A typical conceptual flow is:

```mermaid
sequenceDiagram
    participant App as Frontend application
    participant Intro as GraphQLIntrospector
    participant GraphQL as GraphQL endpoint
    participant State as URL state logic
    App->>Intro: fetchSchema(endpoint, auth headers)
    Intro->>GraphQL: POST standard introspection query
    GraphQL-->>Intro: IntrospectionQuery data
    Intro->>Intro: Build and cache GraphQLSchema
    App->>State: Resolve input type fields
    State->>Intro: getInputTypeFields(type name)
    Intro-->>State: VariableDefinition metadata
    State-->>App: Parse or serialize URL values
```

The module does not decide how a URL parameter is encoded or decoded. It provides the type metadata that enables adjacent URL-state utilities to make those decisions consistently.

## Error Handling

Error behavior is intentionally split between recoverable cache problems and fatal load problems:

| Situation | Behavior |
| --- | --- |
| No cache entry | Fetch from the endpoint |
| Cache version mismatch | Ignore cache and fetch |
| Expired cache | Ignore cache and fetch |
| Invalid cached schema | Warn, then fetch |
| `localStorage` read or write failure | Warn or ignore, then continue where possible |
| Non-2xx HTTP response | Throw an error containing status and status text |
| GraphQL `errors` field present | Throw an error containing serialized errors |
| Missing response `data` | Throw `No data returned from introspection query` |
| Schema construction failure after network fetch | Log and rethrow |
| Query before schema load | Return empty metadata or `false`/`null` according to the method |

Because `fetchSchema` rethrows failures, callers should handle initialization errors and decide whether the surrounding feature should remain disabled, retry, or report an authentication or endpoint problem.

## Configuration and Operational Characteristics

The module has no environment-variable configuration. Its operational settings are private constants:

- Cache key: `graphql-schema-cache-v1`.
- Cache duration: 24 hours.
- Cache format version: `1.0.0`.

The endpoint, authentication headers, and cache bypass behavior are supplied per `fetchSchema` call. A caller can force a refresh with `skipCache = true`, which bypasses local cache lookup and replaces the current schema after a successful response.

## Security and Data Considerations

The introspection request forwards caller-provided headers to the configured GraphQL endpoint. Authentication material is therefore controlled by the caller and should be passed only to the intended endpoint.

The raw introspection result is persisted in browser `localStorage` for up to 24 hours. The result describes schema structure rather than application records, but it can reveal available types and fields to any code running with access to the same origin's storage. Applications with stricter client-side exposure requirements should account for that persistence behavior before using the shared instance.

The module does not persist request headers or tokens in the cache. It also does not use cached data after its timestamp expires, although stale data may remain physically present until replaced or cleared.

## Extension Guidance

When extending the module:

1. Preserve the raw introspection shape stored in `SchemaCache` so `buildClientSchema` can consume it.
2. Bump `schemaVersion` when changing the serialized cache structure or its interpretation.
3. Keep cache failures non-fatal unless the application explicitly requires persistence.
4. Preserve `graphqlTypeName` when adding richer JavaScript mappings so custom scalar information is not lost.
5. Update `unwrapType` deliberately if nested list or non-null semantics become important to URL serialization.
6. Keep authentication outside the module; callers should continue to supply request headers explicitly.

## Summary

The Introspection module is a small runtime schema boundary between an authenticated GraphQL API and frontend URL-state management. It turns a server-provided introspection document into a cached `GraphQLSchema`, exposes safe lifecycle and lookup methods, and reduces input-object fields to metadata that adjacent state utilities can consume. Its shared instance, 24-hour browser cache, and graceful cache-failure behavior are designed to make schema-aware state handling inexpensive during normal frontend navigation while still allowing an explicit refresh when the schema changes.
