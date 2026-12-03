# Utils Clickup Drop Down

The Utils Clickup Drop Down module provides a small, pure TypeScript reader for ClickUp drop-down custom fields. It converts the value stored on a task into the selected option's stable identifier and current display name, while safely handling missing fields, empty values, incomplete option metadata, and ClickUp's two supported value representations.

The module is part of the frontend utility and schema layer exposed through the `@flamingo-stack/openframe-frontend-core` package. Its implementation is server-safe and has no framework, network, storage, or runtime-global dependencies.

## Purpose and Scope

ClickUp can represent a selected drop-down option in a task custom field in either of two ways:

- The option's `orderindex`, representing its position in the field's current option list.
- The option's stable `id`, which is preferred when the value is a string matching an option identifier.

The field's `type_config.options` array is the authoritative lookup source. The resolver returns the option identifier together with the current option name from that array. This matters when a field owner renames an option: the identifier remains stable while the name changes.

The module only reads and resolves a field. It does not call ClickUp, mutate a task, modify the option list, or validate the broader task payload.

## Module Architecture

The module has two public interfaces and one public resolver supported by three private normalization and lookup helpers.

```mermaid
flowchart TD
    TaskPayload["Task custom fields"] --> FieldLookup["fieldOf: locate field by id"]
    FieldLookup --> FieldValue["Read field value"]
    FieldValue --> EmptyCheck{{"Value present?"}}
    EmptyCheck -->|"No"| NoResult["Return null"]
    EmptyCheck -->|"Yes"| OptionsLookup["optionsOf: read configured options"]
    OptionsLookup --> IdLookup["Try option id lookup"]
    IdLookup --> PositionLookup["Fallback to orderindex lookup"]
    PositionLookup --> ResolvedOption["Return id and trimmed name"]
    PositionLookup --> NoMatch["No matching option"]
    NoMatch --> NoResult
```

### Public Data Contracts

#### `ClickUpDropDownOption`

`ClickUpDropDownOption` describes one option in a ClickUp drop-down field's configuration:

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable ClickUp option identifier. It is optional because incoming data may be incomplete. |
| `name` | `string` | Display name for the option. It is optional because the response may omit it. |
| `orderindex` | `number \| string` | Position used by ClickUp when a task value is encoded as an index. |

The implementation accepts both numeric and string order indexes, then converts them with `Number` during comparison.

#### `ClickUpCustomFieldValue`

`ClickUpCustomFieldValue` describes the portion of a custom field needed for resolution:

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Field identifier used to select the requested field. |
| `value` | `unknown` | The selected option's id, position, or an empty/missing value. |
| `type_config.options` | `ClickUpDropDownOption[]` | The field's current option definitions. |

The `value` property remains `unknown` deliberately. ClickUp payloads can vary between identifier and positional representations, and the resolver narrows the value at runtime rather than trusting an external payload shape.

## Resolution Algorithm

The public function is:

```typescript
clickUpDropDownOption(
  fields: unknown,
  fieldId: string
): { id: string; name: string | null } | null
```

Resolution proceeds in the following order:

1. **Locate the field** — `fieldOf` first verifies that `fields` is an array, then finds the element whose `id` equals `fieldId`.
2. **Read the selected value** — the resolver reads `field.value` from the matching field.
3. **Reject an empty selection** — `null`, `undefined`, and the empty string return `null` immediately.
4. **Read configured options** — `optionsOf` returns `type_config.options` only when it is an array; otherwise it returns an empty array.
5. **Prefer identifier matching** — when the value is a string, the resolver looks for an option whose `id` exactly equals the value.
6. **Fall back to positional matching** — the value is converted with `Number`. If the result is finite, the resolver compares it with each option's `orderindex`, also converted with `Number`.
7. **Require a stable identifier** — an option without an `id` is not considered resolved, even if its name or position matches.
8. **Normalize the name** — the selected option's name is trimmed. A missing, empty, or whitespace-only name becomes `null`.
9. **Return the result** — a successful lookup returns `{ id, name }`; every unsupported or unmatched case returns `null`.

## Identifier Versus Position Matching

Identifier matching takes precedence over positional matching. This is important for string values because a string can be either an option id or a numeric representation of a position.

For example, if a field contains an option with `id: "2"`, a string value of `"2"` resolves that option by id before the resolver considers the numeric position `2`. If no id matches, the same value can fall back to an option whose `orderindex` is `2`.

Numeric values do not use the id lookup branch. They are converted to a number and matched against normalized `orderindex` values. Consequently, numeric `2` and string `"2"` can resolve through different first-choice paths while still supporting ClickUp's positional representation.

## Data Flow

```mermaid
sequenceDiagram
    participant Caller
    participant Resolver as "clickUpDropDownOption"
    participant Field as "Field lookup"
    participant Options as "Option configuration"
    Caller->>Resolver: "fields, fieldId"
    Resolver->>Field: "Find field by id"
    Field-->>Resolver: "Field or undefined"
    Resolver->>Resolver: "Reject null, undefined, or empty value"
    Resolver->>Options: "Read type_config.options"
    Options-->>Resolver: "Options or empty array"
    Resolver->>Options: "Match value by option id"
    Options-->>Resolver: "Match or none"
    Resolver->>Options: "Match normalized orderindex when needed"
    Options-->>Resolver: "Match or none"
    Resolver-->>Caller: "Resolved id and name, or null"
```

## Input and Output Behavior

### Successful Resolution

A field with a selected option and a valid option identifier produces an object with a stable `id`. The `name` is the current configured display name after trimming whitespace.

```typescript
const fields = [
  {
    id: 'team',
    value: 'design-option',
    type_config: {
      options: [
        { id: 'design-option', name: 'Product', orderindex: 0 },
      ],
    },
  },
];

const result = clickUpDropDownOption(fields, 'team');
// { id: 'design-option', name: 'Product' }
```

The option name can differ from the name used when the option was originally selected. Consumers should therefore use the returned identifier for stable comparisons and the returned name for current display.

### Positional Resolution

A numeric value or a numeric string can resolve against `orderindex` values, including order indexes represented as strings.

```typescript
const fields = [
  {
    id: 'priority',
    value: 1,
    type_config: {
      options: [
        { id: 'low', name: 'Low', orderindex: '0' },
        { id: 'high', name: 'High', orderindex: '1' },
      ],
    },
  },
];

const result = clickUpDropDownOption(fields, 'priority');
// { id: 'high', name: 'High' }
```

### Empty or Unresolved Values

The function returns `null` for all of the following conditions:

- `fields` is not an array.
- No field has the requested `fieldId`.
- The field has no `value`.
- The field value is `null`, `undefined`, or `''`.
- The field has no usable `type_config.options` array.
- No option matches by id or normalized position.
- A matching option does not contain an `id`.
- The value converts to a non-finite number and no id match exists.

A missing option name does not invalidate an otherwise valid match. It produces `{ id, name: null }`.

## Component Responsibilities

### `optionsOf`

`optionsOf` isolates option extraction and defensive shape handling. It prevents malformed or absent `type_config` data from causing an exception and gives the resolver a consistent empty-array fallback.

### `fieldOf`

`fieldOf` isolates field collection handling. It treats the caller's `fields` argument as untrusted input, checks that it is an array, and performs an exact field-id comparison.

### `clickUpDropDownOption`

The public resolver coordinates input validation, identifier-first matching, positional fallback, and output normalization. It is the only function that exposes a result to consumers.

## Complexity and Runtime Characteristics

Let `F` be the number of fields and `O` the number of options in the selected field:

- Field lookup is `O(F)` because it uses `Array.prototype.find`.
- Option lookup is `O(O)` in the worst case. A string value may perform an id scan and then a positional scan if the id is not found.
- Additional memory usage is `O(1)` beyond the input arrays because the resolver does not copy or index the data.

The resolver is synchronous and pure: identical inputs produce identical outputs, and the input arrays and objects are not mutated. It is suitable for browser and server execution, including rendering or request-processing paths where network access is unavailable.

## Integration Guidance

Use the resolver at the boundary where a raw ClickUp task payload becomes application data. This keeps ClickUp-specific details such as `value`, `orderindex`, and `type_config.options` out of downstream presentation and business logic.

Recommended consumer behavior:

- Pass the complete custom-field collection as `fields`; the resolver performs the field selection.
- Pass the ClickUp custom-field identifier as `fieldId`.
- Treat `null` as an absent, malformed, or unresolved selection rather than throwing an error.
- Persist or compare the returned `id` when stable identity is required.
- Display the returned `name` only when it is non-null.
- Avoid deriving a stable identity from the option name, because names can be renamed.

The function does not distinguish between a missing field, an empty selection, and an unmatched option in its return type. If an integration needs those distinctions, it must inspect or validate the raw payload separately before calling the resolver.

## Error Handling and Data Quality

The module intentionally uses a null-result strategy instead of throwing for malformed external data. This makes it safe for optional custom fields and for ClickUp responses that omit configuration details. It also means callers should monitor unresolved results if a missing or changed ClickUp configuration represents an operational problem.

The resolver does not:

- Throw on non-array `fields` input.
- Throw on missing `type_config` or `options`.
- Coerce arbitrary objects into fields or options.
- Accept an option without an `id` as a valid result.
- Trim or normalize ids; id comparison is exact.
- Trim names until after a matching option is found.

## Verification Scenarios

Tests or integration checks for this module should cover at least these cases:

1. A string value matching an option id.
2. A numeric value matching a numeric `orderindex`.
3. A numeric string matching a string `orderindex`.
4. A string value with no matching id but a matching position.
5. A value whose matching option id is missing.
6. A missing field, malformed fields collection, or missing options array.
7. `null`, `undefined`, and empty-string field values.
8. An option with a missing name.
9. An option with a whitespace-only name.
10. A renamed option whose id remains stable and whose current name is returned.

## Source Location

The implementation is in `openframe-frontend-core/src/utils/clickup-drop-down.ts`. The module exports `ClickUpDropDownOption`, `ClickUpCustomFieldValue`, and `clickUpDropDownOption` as part of the frontend core library surface.

For source review, see the [ClickUp drop-down utility](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/clickup-drop-down.ts) in the repository.
