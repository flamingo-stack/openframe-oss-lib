# Graphql Parser

The Graphql Parser module extracts variable metadata from a GraphQL `DocumentNode` so URL state management can be generated from a query definition at runtime. It traverses the GraphQL abstract syntax tree, classifies each variable's GraphQL type, and returns a normalized record describing JavaScript representation, nullability, list status, and the original GraphQL type name.

The module is implemented in [`graphql-parser.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/state/graphql-parser.ts) and belongs to the frontend state-management layer. It is intentionally focused on parsing and classification; URL serialization, input-object flattening, and schema introspection are handled by neighboring state utilities.

## Purpose and Scope

Graphql Parser bridges two representations:

- **GraphQL AST types**, such as `String`, `Int!`, `[ID]`, and `LogFilterInput`.
- **URL state types**, represented by the shared `JSType` union and consumed by URL parameter handling.

Its primary entry point, `extractVariablesFromQuery`, supports queries created with a GraphQL document utility such as a `gql` template tag. The function returns one entry per variable definition and does not execute the query or inspect its field selections.

## Architecture Overview

```mermaid
flowchart LR
    QueryDocument["GraphQL DocumentNode"] --> Visitor["GraphQL AST visitor"]
    Visitor --> TypeParser["Graphql type parser"]
    TypeParser --> TypeMapper["Graphql to JavaScript mapper"]
    TypeMapper --> VariableRecord["VariableDefinition record"]
    VariableRecord --> UrlState["URL parameter state"]
    TypeMapper --> JSType["Shared JSType definition"]
    Introspection["Schema introspection"] --> UrlState
```

The parser depends on the `graphql` package for AST node types and traversal. It imports `JSType` from the shared search-parameter utility without re-exporting it. Unknown GraphQL type names are treated as input objects, allowing downstream state logic to flatten them using schema introspection.

## Public API

### `VariableDefinition`

`VariableDefinition` is the exported metadata shape for a GraphQL variable:

| Property | Type | Meaning |
| --- | --- | --- |
| `name` | `string` | Variable name without the GraphQL `$` prefix. |
| `type` | `JSType` | JavaScript-oriented URL state type: scalar values become `string`, `number`, or `boolean`; unknown types become `object`. |
| `required` | `boolean` | Whether the outer GraphQL type is non-null. |
| `isArray` | `boolean` | Whether the variable uses a list type. |
| `graphqlTypeName` | `string` | The underlying named GraphQL type, such as `String` or `LogFilterInput`. |

### `ParsedType`

`ParsedType` is an internal interface used between the AST type parser and the JavaScript type mapper. It contains `typeName`, `isNonNull`, and `isList`. It is not exported and therefore is not part of the module's public contract.

### `extractVariablesFromQuery`

```typescript
function extractVariablesFromQuery(
  query: DocumentNode,
): Record<string, VariableDefinition>
```

The function visits every `VariableDefinition` node in the document. Each variable is keyed by its GraphQL name. If a document contains repeated definitions with the same name, the later visitor result overwrites the earlier record entry.

### `isScalarType`

```typescript
function isScalarType(graphqlTypeName: string): boolean
```

Returns `true` for the five scalar names recognized by this module:

- `String`
- `Int`
- `Float`
- `Boolean`
- `ID`

### `isInputObjectType`

```typescript
function isInputObjectType(graphqlTypeName: string): boolean
```

Returns the inverse of `isScalarType`. This deliberately treats every non-listed name as an input object, including custom scalars or other schema-defined types. Callers should use schema knowledge when a distinction between custom scalars and input objects matters.

## Parsing and Mapping Behavior

### AST Traversal

`extractVariablesFromQuery` initializes an empty record and calls `visit` from `graphql`. For each `VariableDefinition` node, it:

1. Reads the variable name from `node.variable.name.value`.
2. Passes `node.type` to the internal type parser.
3. Maps the parsed named type to a `JSType` value.
4. Stores the resulting metadata under the variable name.

```mermaid
flowchart TD
    Start["Receive DocumentNode"] --> Visit["Visit variable definitions"]
    Visit --> ReadName["Read variable name"]
    ReadName --> ParseType["Parse TypeNode wrappers"]
    ParseType --> MapType["Map named type to JSType"]
    MapType --> Store["Store VariableDefinition"]
    Store --> More{{"More definitions?"}}
    More -->|"Yes"| Visit
    More -->|"No"| Return["Return variable record"]
```

### GraphQL Type Unwrapping

The internal `parseGraphQLType` function handles the common GraphQL wrappers in this order:

1. An outer `NonNullType` sets `isNonNull` to `true` and unwraps once.
2. A `ListType` sets `isList` to `true` and unwraps once.
3. A `NonNullType` directly inside the list is removed.
4. A `NamedType` supplies `typeName`.

This correctly represents common forms such as `String`, `String!`, `[String]`, `[String!]`, and `[String!]!`. The `required` flag describes the outer variable type, not whether each list element is non-null. Consequently, `[String!]` has `required: false` and `isArray: true`.

```mermaid
sequenceDiagram
    participant Caller
    participant Extractor as "Variable extractor"
    participant Parser as "Type parser"
    participant Mapper as "Type mapper"
    Caller->>Extractor: DocumentNode
    Extractor->>Parser: Variable TypeNode
    Parser-->>Extractor: typeName, isNonNull, isList
    Extractor->>Mapper: typeName
    Mapper-->>Extractor: JSType
    Extractor-->>Caller: Record of VariableDefinition values
```

### Scalar Mapping

The scalar map is:

| GraphQL type | JavaScript type |
| --- | --- |
| `String` | `string` |
| `Int` | `number` |
| `Float` | `number` |
| `Boolean` | `boolean` |
| `ID` | `string` |

Any other named type maps to `object`. This includes input objects such as `LogFilterInput`, which are expected to be flattened later using introspection before URL parameters are written.

## Example

Given a document containing the following variable definitions:

```graphql
query GetLogs($search: String, $limit: Int!, $includeArchived: Boolean, $filter: LogFilterInput, $ids: [ID!]) {
  logs(search: $search, limit: $limit, includeArchived: $includeArchived, filter: $filter, ids: $ids) {
    items {
      id
    }
  }
}
```

`extractVariablesFromQuery` produces metadata equivalent to:

```typescript
{
  search: {
    name: 'search',
    type: 'string',
    required: false,
    isArray: false,
    graphqlTypeName: 'String',
  },
  limit: {
    name: 'limit',
    type: 'number',
    required: true,
    isArray: false,
    graphqlTypeName: 'Int',
  },
  includeArchived: {
    name: 'includeArchived',
    type: 'boolean',
    required: false,
    isArray: false,
    graphqlTypeName: 'Boolean',
  },
  filter: {
    name: 'filter',
    type: 'object',
    required: false,
    isArray: false,
    graphqlTypeName: 'LogFilterInput',
  },
  ids: {
    name: 'ids',
    type: 'string',
    required: false,
    isArray: true,
    graphqlTypeName: 'ID',
  },
}
```

The returned object contains metadata only. It does not convert URL strings into typed values, validate values against a schema, or serialize variables back into a URL.

## Data Flow Into URL State

```mermaid
flowchart TD
    GraphqlQuery["GraphQL query document"] --> Parser["Graphql Parser"]
    Parser --> Definitions["Variable definitions"]
    Definitions --> ScalarState["Scalar URL parameters"]
    Definitions --> ObjectState["Input-object parameters"]
    SchemaCache["Schema introspection cache"] --> ObjectState
    ObjectState --> FlattenedState["Flattened object parameters"]
    ScalarState --> ParamsCache["URL parameter state"]
    FlattenedState --> ParamsCache
    ParamsCache --> QueryString["URL query string"]
```

This module supplies the type and shape information needed by the broader state layer. Scalar variables can be handled directly according to `type`. Variables classified as objects require downstream schema-driven flattening. The parser itself remains independent of the schema cache and URL persistence mechanisms.

## Supported and Edge Cases

### Supported Forms

- Named scalar types.
- Non-null scalar types.
- One-dimensional lists of named types.
- Lists whose element type is non-null.
- Custom input-object names, classified as `object`.
- Documents containing multiple operations or fragments, because `visit` traverses the complete document.

### Nested Lists

The implementation is designed around a single list wrapper. For a nested list such as `[[String]]`, the parser marks the variable as a list but does not recursively unwrap every nested `ListType`; the resulting `typeName` can remain empty. Consumers should avoid assuming full nested-list support unless the parser is extended to recurse through all list wrappers.

### Custom Scalars

Custom scalar names are classified as `object` because the scalar registry contains only the five standard names listed above. If a schema uses custom scalar values that should be represented as strings, numbers, or booleans in URL state, the mapping logic must be expanded or customized.

### Invalid or Unrecognized AST Shapes

If the final unwrapped node is not a `NamedType`, `typeName` remains an empty string. The mapper then classifies it as `object`. GraphQL validation is outside this module's scope, so callers should provide validated documents.

## Component Responsibilities

```mermaid
classDiagram
    class GraphQLDocument {
        +definitions
    }
    class VariableDefinition {
        +name: string
        +type: JSType
        +required: boolean
        +isArray: boolean
        +graphqlTypeName: string
    }
    class ParsedType {
        +typeName: string
        +isNonNull: boolean
        +isList: boolean
    }
    class GraphqlParser {
        +extractVariablesFromQuery(query): Record
        +isScalarType(name): boolean
        +isInputObjectType(name): boolean
        -parseGraphQLType(typeNode): ParsedType
        -mapGraphQLTypeToJS(name): JSType
    }
    GraphqlParser --> GraphQLDocument : visits
    GraphqlParser --> ParsedType : creates internally
    GraphqlParser --> VariableDefinition : returns
```

## Operational Considerations

- **Runtime cost:** Parsing is proportional to the size of the GraphQL document and the number of visited variable definitions. The result is not cached by this module.
- **Purity:** The extractor creates and returns a new record and does not mutate the input document.
- **Type ownership:** `JSType` remains owned by the search-parameter utility. Graphql Parser imports it to describe output but does not create a second export location.
- **Validation boundary:** GraphQL syntax and schema validation should happen before extraction. This module is a structural AST reader, not a validator.
- **URL semantics:** Requiredness and list status are descriptive metadata. Enforcement of required parameters, array encoding, object flattening, and query-string persistence belongs to the consuming URL state layer.

## Maintenance Guidance

When changing this module, preserve the distinction between:

1. The GraphQL type name used for schema-aware behavior.
2. The JavaScript type used for URL handling.
3. Outer-variable nullability represented by `required`.
4. List presence represented by `isArray`.

Changes to the scalar map can alter URL encoding behavior for every consumer. Changes to wrapper unwrapping can alter requiredness or list detection, especially for list element nullability. Any extension for nested lists or custom scalars should update both the parser behavior and the `VariableDefinition` contract documentation.

## Source Reference

- [Graphql Parser implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/state/graphql-parser.ts)
