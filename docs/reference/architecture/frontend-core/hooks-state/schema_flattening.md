# Schema Flattening

The Schema Flattening module converts GraphQL query-variable definitions into a URL-friendly parameter schema. It preserves primitive variables at the top level, expands known GraphQL input objects into field-level parameters, merges URL defaults, detects parameter-name conflicts, and identifies array and required parameters for URL-state handling.

The implementation is part of the frontend core package at [`flatten-schema.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/state/flatten-schema.ts). It is a small, pure transformation layer between GraphQL schema metadata and URL parameter utilities.

## Purpose and Scope

GraphQL variables often represent filters as nested input objects. URL state is easier to read and manipulate when those fields are represented as flat parameters. For example, a GraphQL variable path such as `filter.severity` can be exposed as the URL parameter `severity`.

Schema Flattening is responsible for:

- Translating top-level `VariableDefinition` values into `FlattenedParam` records.
- Expanding fields of a known GraphQL input object.
- Preserving primitive variables and arrays without introspection.
- Falling back safely when introspection is unavailable or a type is unknown.
- Adding default values without mutating the input schema.
- Rejecting duplicate URL parameter names.
- Listing array-valued and required parameters for downstream URL serialization and validation.

It does not fetch schemas, parse GraphQL documents, read URL values, or serialize URL parameters. Those responsibilities belong to the GraphQL parsing, introspection, and search-parameter layers that provide or consume its data.

## Position in the Frontend State Flow

Schema Flattening sits between GraphQL variable parsing and URL-state management. A parsed query supplies variable definitions, while the GraphQL introspector supplies fields for nested input types. The resulting mapping can then be used by API-parameter logic to read and write URL state.

```mermaid
flowchart LR
    QueryParser["GraphQL Variable Parser"] --> VariableDefinitions["Variable Definitions"]
    VariableDefinitions --> Flattening["Schema Flattening"]
    Introspection["GraphQL Introspector"] --> Flattening
    Flattening --> FlatSchema["Flattened Parameter Schema"]
    FlatSchema --> Defaults["Default Value Merge"]
    Defaults --> Validation["Conflict Validation"]
    Validation --> UrlState["URL State Handling"]
```

The module uses the shared `JSType` union for URL-oriented type information. The GraphQL introspector produces compatible `VariableDefinition` values by unwrapping GraphQL list and non-null wrappers and mapping scalar names such as `String`, `Int`, `Float`, `Boolean`, and `ID` to JavaScript-oriented types.

## Core Data Model

### Flattened Param

`FlattenedParam` is the public configuration record for one URL parameter.

| Field | Type | Meaning |
| --- | --- | --- |
| `urlParamName` | `string` | Name exposed in the URL. |
| `graphqlPath` | `string` | Dot-separated path back to the GraphQL variable, such as `filter.severity`. |
| `type` | `JSType` | URL handling type: `string`, `number`, `int`, `boolean`, `array`, or `object`. |
| `defaultValue` | `unknown` | Optional default associated with the URL parameter. |
| `required` | `boolean` | Whether the GraphQL variable or input field is required. |
| `isArray` | `boolean` | Whether the value originated from a GraphQL list type. |

The record intentionally stores both `type: 'array'` and `isArray`. The type supports URL handling, while the flag preserves the structural fact that the GraphQL value is a list.

### Input and Output Shape

The flattening function accepts a record keyed by top-level GraphQL variable names and returns a record keyed by URL-facing names.

```typescript
const variables = {
  search: {
    name: 'search',
    type: 'string',
    required: false,
    isArray: false,
  },
  filter: {
    name: 'filter',
    type: 'object',
    graphqlTypeName: 'LogFilterInput',
    required: false,
    isArray: false,
  },
  cursor: {
    name: 'cursor',
    type: 'string',
    required: false,
    isArray: false,
  },
};
```

When `LogFilterInput` contains `severity` and `toolType`, the output conceptually becomes:

```text
search  -> graphqlPath: search
severity -> graphqlPath: filter.severity
toolType -> graphqlPath: filter.toolType
cursor  -> graphqlPath: cursor
```

The output keys are the field names or variable names. The `urlParamName` field repeats that key explicitly so consumers do not need to infer the external name.

## Architecture and Dependencies

```mermaid
flowchart TD
    Parser["GraphQL Parser"] --> Definitions["Record of VariableDefinition"]
    Schema["Loaded GraphQL Schema"] --> Introspector["GraphQL Introspector"]
    Introspector --> Fields["Input Field Definitions"]
    Definitions --> FlattenQueryVariables["flattenQueryVariables"]
    Fields --> FlattenQueryVariables
    FlattenQueryVariables --> SchemaRecord["Record of FlattenedParam"]
    SchemaRecord --> MergeDefaults["mergeDefaults"]
    MergeDefaults --> ValidateSchema["validateSchema"]
    ValidateSchema --> ArrayParams["getArrayParams"]
    ValidateSchema --> RequiredParams["getRequiredParams"]
```

### GraphQL Parser Boundary

The parser supplies `VariableDefinition` records. Schema Flattening only relies on the fields used by the implementation: the JavaScript-oriented `type`, `required`, `isArray`, and, for object variables, `graphqlTypeName`.

### GraphQL Introspector Boundary

`GraphQLIntrospector` provides three operations used by flattening:

- `isLoaded()` determines whether a schema is available.
- `hasType(typeName)` checks whether the referenced GraphQL type exists.
- `getInputTypeFields(typeName)` returns field definitions for a GraphQL input object.

The introspector itself owns schema fetching, caching, GraphQL type unwrapping, and scalar-to-`JSType` mapping. Schema Flattening does not duplicate those responsibilities.

### Search-Parameter Boundary

The shared `JSType` type defines the supported URL-handling categories. Schema Flattening records the category but does not encode or decode query strings. Consumers can use `getArrayParams` to determine whether repeated URL values should be used.

## Processing Flow

```mermaid
flowchart TD
    Start["Start with Query Variables"] --> NextVariable["Inspect One Variable"]
    NextVariable --> Primitive{{"Primitive or Array?"}}
    Primitive -->|"Yes"| KeepTopLevel["Create Top-Level Mapping"]
    Primitive -->|"No"| IntrospectionReady{{"Schema Loaded and Type Exists?"}}
    IntrospectionReady -->|"Yes"| ReadFields["Read Input Object Fields"]
    ReadFields --> FlattenFields["Create Field-Level Mappings"]
    IntrospectionReady -->|"No"| KeepObject["Keep Object Mapping"]
    KeepTopLevel --> MoreVariables{{"More Variables?"}}
    FlattenFields --> MoreVariables
    KeepObject --> MoreVariables
    MoreVariables -->|"Yes"| NextVariable
    MoreVariables -->|"No"| ReturnSchema["Return Flattened Schema"]
```

### Primitive and Array Variables

Any variable whose `type` is not `object` remains at the top level. Its GraphQL path and URL name are both the variable name. Arrays are represented with `type: 'array'` and `isArray: true`; non-array values retain their declared `JSType`.

### Known Input Objects

For an object variable, flattening proceeds only when the introspector is loaded and recognizes `graphqlTypeName`. Each introspected field becomes a separate mapping:

- `urlParamName` is the field name.
- `graphqlPath` is the parent variable plus a dot and the field name.
- `type` is `array` when the field is a list; otherwise it is the field's mapped type.
- `required` and `isArray` come from the field definition.

Flattening is one level deep. The implementation does not recursively inspect nested input-object fields returned inside another input object.

### Unknown or Unavailable Input Objects

If introspection is unavailable or the named type is not present, the object is retained as a single top-level parameter with `type: 'object'`. This avoids silently discarding the variable and allows a consumer to apply manual handling.

## Public Operations

### `flattenQueryVariables`

```typescript
function flattenQueryVariables(
  queryVariables: Record<string, VariableDefinition>,
  introspector: GraphQLIntrospector,
): Record<string, FlattenedParam>
```

Builds the initial URL parameter schema. It does not mutate `queryVariables` and creates new `FlattenedParam` objects for the result.

### `mergeDefaults`

```typescript
function mergeDefaults(
  schema: Record<string, FlattenedParam>,
  defaults: Record<string, unknown>,
): Record<string, FlattenedParam>
```

Returns a new schema with `defaultValue` populated from the defaults record. A supplied default is selected when `defaults[key] !== undefined`; otherwise an existing `param.defaultValue` is retained.

This distinction means an explicit `undefined` does not replace an existing default. Other values, including `null`, `false`, `0`, and an empty string, are preserved because they are not `undefined`.

### `validateSchema`

```typescript
function validateSchema(schema: Record<string, FlattenedParam>): void
```

Checks the `urlParamName` value of every record. It throws an `Error` when two records expose the same URL name:

```text
[FlattenSchema] Conflict: Multiple parameters map to URL param "..."
```

The function does not return a normalized schema and does not alter the input.

### `getArrayParams`

```typescript
function getArrayParams(
  schema: Record<string, FlattenedParam>,
): string[]
```

Returns schema keys whose records have either `type === 'array'` or `isArray === true`. This dual check supports records that preserve list structure through the flag even if their type was constructed independently.

### `getRequiredParams`

```typescript
function getRequiredParams(
  schema: Record<string, FlattenedParam>,
): string[]
```

Returns schema keys whose records have a truthy `required` field. The returned values are keys, not `urlParamName` values; the normal construction path makes those equivalent, but custom schemas should preserve that assumption or use the record directly.

## End-to-End Example

The usual sequence is to flatten variables, add defaults, validate names, and derive serialization metadata.

```typescript
const schema = flattenQueryVariables(queryVariables, introspector);
const schemaWithDefaults = mergeDefaults(schema, {
  search: '',
  severity: ['warning'],
});

validateSchema(schemaWithDefaults);

const arrayParams = getArrayParams(schemaWithDefaults);
const requiredParams = getRequiredParams(schemaWithDefaults);
```

For a loaded `LogFilterInput`, a URL such as the following can be represented without exposing the nested GraphQL object directly:

```text
?search=error&severity=critical&severity=warning&cursor=abc
```

The downstream URL-state layer is responsible for turning those flat values back into the nested GraphQL variables represented by each `graphqlPath`.

## Invariants and Edge Cases

- Every normal output record has a URL name and a GraphQL path.
- Primitive variables retain their original variable names.
- Known input-object fields are flattened only one level.
- Unknown input objects are preserved rather than dropped.
- Array detection is based on both `type` and `isArray` in `getArrayParams`.
- Conflict detection compares external URL names, not GraphQL paths.
- `validateSchema` must be called after all schema entries have been assembled if callers need a complete conflict check.
- A field name can collide with a top-level variable name. Such a collision is not prevented during flattening because the object is represented by a JavaScript record and a later assignment can overwrite an earlier key. Consumers should choose non-colliding GraphQL variable and input-field names or validate the resulting schema as part of integration testing.
- The introspector may map custom GraphQL scalars and unknown named types to `object`; Schema Flattening preserves that type classification.
- Empty or unavailable introspection causes an object fallback, not an exception.

## Operational Considerations

Schema Flattening is synchronous and deterministic for a given variable record and introspector state. It performs no network or storage operations. Introspection network access and schema caching occur before this module, in `GraphQLIntrospector`.

For reliable URL state:

1. Load or refresh the GraphQL schema before flattening object variables.
2. Flatten the parsed query variables.
3. Merge defaults using URL-facing names.
4. Validate the completed schema before serialization.
5. Use array and required parameter lists to configure URL reading and validation.
6. Preserve `graphqlPath` when converting URL values back into GraphQL variables.

## Testing Focus

Tests for this module should cover:

- Primitive string, numeric, boolean, and object variables.
- Top-level arrays and introspected list fields.
- Required and optional variables and fields.
- A loaded introspector with a recognized input type.
- An unloaded introspector.
- A loaded introspector with an unknown input type.
- Default replacement and preservation of existing defaults.
- Falsy defaults such as `false`, `0`, `null`, and an empty string.
- Duplicate URL names detected by `validateSchema`.
- Array detection through either `type` or `isArray`.
- Required-parameter extraction.
- Collisions between flattened field names and top-level variable names.

## Source Reference

The implementation documented here is [`openframe-frontend-core/src/hooks/state/flatten-schema.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/state/flatten-schema.ts). Related type contracts used by the implementation are provided by the frontend core GraphQL parser, GraphQL introspector, and search-parameter utilities.
