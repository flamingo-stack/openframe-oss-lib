# Utils Clickup Drop Down

The Utils Clickup Drop Down module provides a small, pure TypeScript reader for ClickUp task custom fields. It resolves the selected option in a drop-down field to a stable option identifier and the option name defined by the field itself.

The module is intentionally server-safe and has no external dependencies, framework assumptions, network access, or mutable state. Its primary responsibility is translating ClickUp's flexible custom-field representation into a predictable result for callers.

## Module Scope

The implementation is located in `openframe-frontend-core/src/utils/clickup-drop-down.ts` and exposes two interfaces plus one public resolver function:

- `ClickUpDropDownOption` describes an option in a ClickUp drop-down field.
- `ClickUpCustomFieldValue` describes the portion of a custom field needed by the resolver.
- `clickUpDropDownOption` finds and resolves the selected option.

The module also contains two private normalization helpers:

- `optionsOf` safely extracts the configured options array.
- `fieldOf` finds the requested field by identifier.

## Design Goals

The resolver addresses three characteristics of ClickUp custom fields:

1. A selected value can be represented by the option's stable identifier.
2. Older or alternate payloads can represent the selected value by the option's `orderindex` position.
3. The option name must be read from the field's current option configuration because a field owner can rename an option without changing its stable identifier.

The returned shape is deliberately narrow:

```typescript
type ResolvedClickUpDropDownOption = {
  id: string;
  name: string | null;
} | null;
```

Returning `null` for missing, empty, malformed, or unresolvable data lets callers handle incomplete ClickUp payloads without exceptions.

## Architecture Overview

The module is a pure boundary adapter. It accepts an unknown collection of fields, narrows the requested field, extracts its value and options, then resolves the value using identifier-first matching followed by numeric position matching.

```mermaid
flowchart TD
    Input["Unknown Custom Field Payload"] --> FieldLookup["Find Field By Field Identifier"]
    FieldLookup --> ValueRead["Read Selected Value"]
    ValueRead --> EmptyCheck{{"Value Missing Or Empty?"}}
    EmptyCheck -->|"Yes"| NullResult["Return null"]
    EmptyCheck -->|"No"| OptionsRead["Read Field Options"]
    OptionsRead --> IdMatch["Try Stable Option Identifier"]
    IdMatch --> PositionMatch["Try Numeric Order Index"]
    PositionMatch --> OptionCheck{{"Option Has An Identifier?"}}
    OptionCheck -->|"No"| NullResult
    OptionCheck -->|"Yes"| NormalizeName["Trim Name Or Use null"]
    NormalizeName --> ResolvedResult["Return id And name"]
```

## Component Relationships

`ClickUpCustomFieldValue` and `ClickUpDropDownOption` model only the fields consumed by the resolver. They are intentionally permissive because ClickUp payloads may omit properties or vary the representation of the selected value.

```mermaid
classDiagram
    class ClickUpCustomFieldValue {
        +string id
        +unknown value
        +type_config options
    }
    class ClickUpDropDownOption {
        +string id
        +string name
        +number|string orderindex
    }
    class Resolver {
        +clickUpDropDownOption(fields, fieldId) ResolvedOption
    }
    ClickUpCustomFieldValue "1" --> "0..*" ClickUpDropDownOption : configures
    Resolver ..> ClickUpCustomFieldValue : reads
    Resolver ..> ClickUpDropDownOption : resolves
```

## Public Data Contracts

### ClickUpDropDownOption

`ClickUpDropDownOption` represents one configured option:

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string \| undefined` | Stable identifier for the option. Required for a successful resolution. |
| `name` | `string \| undefined` | Current display name of the option. Whitespace is removed in the result. |
| `orderindex` | `number \| string \| undefined` | Position used by ClickUp payloads when the selected value is not an option identifier. |

All properties are optional to reflect incomplete or partially decoded payloads.

### ClickUpCustomFieldValue

`ClickUpCustomFieldValue` represents the relevant part of a task custom field:

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string \| undefined` | Field identifier used to select the field. |
| `value` | `unknown` | Selected value. It may be an option identifier, a numeric position, an empty value, or an unsupported value. |
| `type_config.options` | `ClickUpDropDownOption[] \| undefined` | Current options configured for the field. |

The resolver accepts `fields: unknown` rather than requiring an array at the API boundary. This keeps the function safe when called with untrusted or variably shaped task data.

## Resolution Algorithm

The `clickUpDropDownOption` function follows a deterministic sequence:

1. Search the input only when it is an array.
2. Find the first field whose `id` exactly equals `fieldId`.
3. Read the field value.
4. Return `null` when the value is `null`, `undefined`, or an empty string.
5. Read options only when `type_config.options` is an array; otherwise use an empty array.
6. If the value is a string, first compare it with option `id` values.
7. Convert the value to a number and, when finite, compare it with numeric `orderindex` values.
8. Return `null` if no option is found or the matching option has no `id`.
9. Return the option identifier and a trimmed name. A missing or whitespace-only name becomes `null`.

```mermaid
sequenceDiagram
    participant Caller
    participant Resolver as ClickupResolver
    participant Fields as FieldPayload
    participant Options as OptionConfiguration
    Caller->>Resolver: Provide fields and fieldId
    Resolver->>Fields: Verify array and find field
    Fields-->>Resolver: Matching field or undefined
    Resolver->>Resolver: Check value for null, undefined, or empty string
    Resolver->>Options: Read configured options
    Options-->>Resolver: Options or empty array
    Resolver->>Options: Compare string value with option id
    Resolver->>Options: Compare numeric value with orderindex
    Options-->>Resolver: Matching option or undefined
    Resolver-->>Caller: Resolved id and trimmed name, or null
```

## Matching Semantics

### Identifier-First Matching

When the selected value is a string, the resolver first treats it as an option identifier. This preserves stable identity when an option has been renamed. For example, an option whose identifier remains `design-id` can be returned with its current name, such as `Product`, after the field owner changes the label.

### Position Fallback

The resolver then applies numeric conversion to the value and compares the result with `Number(option.orderindex)`. This supports values supplied as either numbers or numeric strings and supports option positions whose `orderindex` is encoded as a string.

Identifier matching takes precedence. Therefore, when a string happens to equal an option identifier and can also be converted to a number, the identifier match wins.

### Name Normalization

The result uses `option.name?.trim() || null`:

- A normal name is returned without leading or trailing whitespace.
- An omitted name returns `null`.
- An empty or whitespace-only name returns `null`.

The resolver does not synthesize a name from the selected value and does not expose the option's `orderindex` in the result.

## Data Flow

```mermaid
flowchart LR
    TaskFields["ClickUp Task Fields"] --> ShapeGuard["Array Shape Guard"]
    ShapeGuard --> FieldSelect["Exact Field ID Selection"]
    FieldSelect --> Value["Selected Value"]
    FieldSelect --> Config["Current Option Configuration"]
    Value --> StableLookup["Stable ID Lookup"]
    Value --> PositionLookup["Position Lookup"]
    Config --> StableLookup
    Config --> PositionLookup
    StableLookup --> Priority["Identifier Match Has Priority"]
    PositionLookup --> Priority
    Priority --> Output["Stable ID And Current Name"]
    Priority --> Missing["null For Unresolved Input"]
```

## Failure And Boundary Behavior

The function is defensive and returns `null` instead of throwing for the following conditions:

- `fields` is not an array.
- No field has the requested `fieldId`.
- The selected value is `null`, `undefined`, or `''`.
- The field has no options array.
- The value does not match an option identifier or numeric position.
- A matching option does not have an identifier.
- The selected value converts to a non-finite number and no identifier match exists.

The function does not validate that the selected field is specifically typed as a ClickUp drop-down. It relies on the presence of the expected `value` and `type_config.options` shape and safely treats absent configuration as no options.

## Process Flow Examples

### Identifier Payload

```text
Input value: "design-id"
Configured option: { id: "design-id", name: "Product", orderindex: 2 }
Result: { id: "design-id", name: "Product" }
```

The option identifier is checked first, so the current configured name is returned even if the name changed after the task was created.

### Position Payload

```text
Input value: "2"
Configured option: { id: "design-id", name: "Product", orderindex: 2 }
Result: { id: "design-id", name: "Product" }
```

The string value is not required to be an identifier. Numeric conversion allows it to match the option's position.

### Missing Or Unresolvable Payload

```text
Input value: "unknown"
Configured options: []
Result: null
```

Callers should treat `null` as “no usable selected option,” rather than assuming that the original task value is valid.

## Usage Guidance

Use the resolver when a caller needs a stable, display-ready representation of a ClickUp drop-down custom field. Pass the task's custom-field collection as received and the identifier of the desired field.

```typescript
const selected = clickUpDropDownOption(task.custom_fields, clickUpFieldId);

if (selected) {
  console.log(selected.id, selected.name);
}
```

The caller should still decide how to present a `null` name. The resolver preserves the distinction between a valid option with no usable display name and an unresolved option by returning an object with `name: null` only when the option itself has a valid `id`.

## Integration Considerations

- **Pure execution:** The function performs no I/O and can run in browser, server, worker, or test environments.
- **No mutation:** Input fields and options are read but never modified.
- **Loose input boundary:** `unknown` input allows callers to pass decoded API data without an unsafe cast at the function boundary.
- **Stable identity:** Consumers should use the returned `id` for comparisons, persistence, and joins.
- **Current labels:** Consumers should use the returned `name` for display because it reflects the field's current configuration.
- **Graceful absence:** Consumers must handle `null` when ClickUp omits data or sends a value that no longer exists in the field options.

## Testing Considerations

A focused test suite should cover the observable contract rather than private helper implementation details:

1. Resolves a string selected value by option identifier.
2. Resolves a numeric selected value by `orderindex`.
3. Resolves a numeric string selected value by `orderindex`.
4. Confirms identifier matching takes precedence over position matching.
5. Trims a configured option name.
6. Converts a missing or whitespace-only name to `null`.
7. Returns `null` for missing fields and empty values.
8. Returns `null` for non-array field input and missing option configuration.
9. Returns `null` when the matching option has no identifier.
10. Leaves the input collection unchanged.

## Operational Summary

Utils Clickup Drop Down is a compact normalization boundary between ClickUp task custom-field payloads and application code. Its key invariant is that a successful result always contains a non-empty option identifier, while its name is optional and reflects the current field configuration. Every other input condition is represented as `null`, making the module safe to compose with rendering, filtering, synchronization, and persistence workflows.
