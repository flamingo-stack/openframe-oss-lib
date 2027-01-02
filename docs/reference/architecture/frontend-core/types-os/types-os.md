# Types Os

The Types Os module is the centralized operating-system type catalog for the OpenFrame frontend. It defines the supported operating-system identifiers, display metadata, platform mappings, aliases, and visual icons used when OS values arrive from Fleet MDM, OpenFrame RMM, GraphQL, or other integrations.

The module has one primary design goal: provide a single, consistent representation of Windows, macOS, and Linux throughout the frontend. Consumers can use the canonical `OSType` identifier for logic, the human-readable label for presentation, the `platformId` for platform-oriented utilities, and the aliases for normalization of external values.

## Module Scope

Types Os is implemented in `openframe-frontend-core/src/types/os.types.ts`. The file exports:

- `OSTypeValues`, an immutable set of canonical OS identifiers.
- `OSType`, a union type derived from those identifiers.
- `OSTypeDefinition`, the metadata contract for one operating system.
- `OS_TYPES`, the complete ordered catalog of supported operating systems.
- `osLabels`, a direct map from canonical identifiers to display labels.

The module is a data-and-types boundary rather than a service. It does not fetch data, persist state, perform rendering itself, or decide how an external value should be matched. Instead, it supplies the shared vocabulary and metadata that components and utilities use to implement those behaviors consistently.

## Architectural Role

Types Os sits between external OS representations and frontend presentation. External systems may use values such as `darwin`, `mac os`, `win64`, or `ubuntu`; frontend code needs stable identifiers such as `MACOS`, `WINDOWS`, and `LINUX`. The catalog also connects those identifiers to platform IDs and brand icons.

```mermaid
flowchart LR
    ExternalSources["Fleet MDM, OpenFrame RMM, and GraphQL"] --> RawValues["External OS Values"]
    RawValues --> Normalization["Consumer Normalization Logic"]
    Normalization --> Catalog["Types Os Catalog"]
    Catalog --> Canonical["OSType Identifiers"]
    Catalog --> Labels["Display Labels"]
    Catalog --> Platforms["OSPlatformId Mappings"]
    Catalog --> Icons["Brand Icon Components"]
    Canonical --> UI["Frontend Components"]
    Labels --> UI
    Platforms --> UI
    Icons --> UI
```

The module depends on two kinds of collaborators:

1. **Brand icon components** from the generated icon area. Each catalog entry stores a React component that can render the relevant OS mark.
2. **`OSPlatformId`** from `utils/os-platforms`. Each catalog entry maps a canonical OS type to the platform vocabulary used by platform-oriented utilities.

## Canonical OS Model

### `OSTypeValues`

`OSTypeValues` is the runtime representation of the supported operating systems:

- `WINDOWS`: the canonical identifier for Microsoft Windows.
- `MACOS`: the canonical identifier for macOS.
- `LINUX`: the canonical identifier for Linux distributions.

The object uses `as const`, so its property values remain string literals rather than widening to `string`. This makes it suitable for both runtime comparisons and compile-time type derivation.

### `OSType`

`OSType` is derived from the values in `OSTypeValues`:

```typescript
type OSType = 'WINDOWS' | 'MACOS' | 'LINUX';
```

Consumers should use this type for state, props, filters, and internal decisions that require a recognized OS. Using the union prevents accidental introduction of an unsupported canonical value.

### `OSTypeDefinition`

`OSTypeDefinition` describes the complete metadata record for one supported OS.

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `OSType` | Canonical identifier used by application logic. |
| `label` | `string` | Human-readable name for UI text. |
| `value` | `string` | Runtime value associated with the catalog entry. |
| `icon` | `React.ComponentType<React.SVGProps<SVGSVGElement>>` | SVG-compatible React component for the OS brand mark. |
| `platformId` | `OSPlatformId` | Platform vocabulary used by platform-aware frontend code. |
| `aliases` | `string[]` | Alternative external values that represent the same OS. |

The interface deliberately keeps display metadata, integration metadata, and normalization metadata together. A consumer that needs to show or classify an OS can use one record instead of maintaining a separate label map, icon map, and alias table.

## Catalog Contents

`OS_TYPES` is the authoritative ordered list of OS definitions.

| Canonical ID | Label | Platform ID | Representative aliases | Icon |
| --- | --- | --- | --- | --- |
| `MACOS` | macOS | `darwin` | `darwin`, `macos`, `mac os`, `osx`, `os x`, `mac` | `AppleLogoIcon` |
| `WINDOWS` | Windows | `windows` | `windows`, `win32`, `win64`, `win` | `WindowsLogoGreyIcon` |
| `LINUX` | Linux | `linux` | `linux`, `ubuntu`, `debian`, `centos`, `redhat`, `fedora`, `pop`, `pop!_os`, `arch`, `manjaro` | `LinuxLogoIcon` |

The list currently contains three entries and is declared as a mutable array type, `OSTypeDefinition[]`. Its intended role is still authoritative catalog data: consumers should read from `OS_TYPES` rather than recreate OS metadata locally.

### Alias Ordering

Aliases are ordered from more specific to less specific values where substring-style matching may be used by a consumer. For example, macOS places `mac` last, and Windows places `win` last, because those shorter forms are more likely to match unrelated text. The ordering is therefore meaningful documentation for normalization implementations, even though Types Os itself does not perform matching.

Linux aliases cover both the generic family name and common distributions. Distribution aliases map to the same canonical `LINUX` identifier because the catalog models the OS family, not individual Linux distributions.

## Display Labels

`osLabels` is a `Record<OSType, string>` that maps canonical identifiers to UI labels:

- `WINDOWS` maps to `Windows`.
- `MACOS` maps to `macOS`.
- `LINUX` maps to `Linux`.

This map is useful when a consumer has an `OSType` but does not need the icon, aliases, or platform mapping. The record is typed against every member of `OSType`, so adding a new canonical OS requires the label map to be updated as well.

The labels intentionally preserve product-standard capitalization, including the lowercase `m` in `macOS`. UI code should use these values rather than formatting canonical identifiers directly.

## Data Flow

A typical OS display flow combines an external value, consumer-side normalization, catalog lookup, and rendering metadata.

```mermaid
flowchart TD
    Input["External value such as win64"] --> Match["Consumer checks catalog aliases"]
    Match --> Definition["Matching OSTypeDefinition"]
    Definition --> Id["Canonical OSType"]
    Definition --> Label["Display label"]
    Definition --> Platform["Platform ID"]
    Definition --> Icon["Icon component"]
    Id --> Filter["Filtering and business logic"]
    Label --> Text["OS text in the interface"]
    Platform --> PlatformLogic["Platform-specific utilities"]
    Icon --> Visual["OS badge or device row"]
```

The separation between matching and catalog data is important. Types Os supplies aliases and canonical results, while a caller determines how to handle case folding, whitespace, null values, unknown values, and matching precedence.

## Component Interaction

The catalog is generally consumed by device lists, filters, badges, selectors, and other UI surfaces that need consistent OS identity.

```mermaid
sequenceDiagram
    participant Source as External Source
    participant Consumer as Frontend Consumer
    participant Catalog as Types Os
    participant Icon as Icon Component
    Source->>Consumer: Provides an OS value
    Consumer->>Catalog: Reads OS_TYPES and aliases
    Catalog-->>Consumer: Returns canonical definition
    Consumer->>Catalog: Reads label, platformId, and icon
    Catalog-->>Consumer: Returns presentation metadata
    Consumer->>Icon: Renders the selected icon
    Icon-->>Consumer: Supplies SVG output
```

A consumer may use the whole definition when it needs rich presentation or use `osLabels` when it only needs text. Both paths are backed by the same canonical identifiers.

## Usage Patterns

### Finding a Definition

Consumers that need all metadata can search `OS_TYPES` by canonical ID:

```typescript
const definition = OS_TYPES.find((entry) => entry.id === OSTypeValues.MACOS);
```

Because the catalog is the source of truth, this is preferable to maintaining a component-local icon or platform map.

### Rendering an Icon

The `icon` field is a React component type compatible with SVG props. A consumer can select the component from the definition and render it with the props appropriate to its UI surface:

```tsx
const os = OS_TYPES.find((entry) => entry.id === OSTypeValues.LINUX);

return os ? <os.icon aria-label={os.label} /> : null;
```

The actual size, color, layout, and accessibility strategy remain the responsibility of the consuming component.

### Rendering a Label

For a canonical value, use `osLabels` when no other metadata is needed:

```typescript
const label = osLabels[OSTypeValues.WINDOWS];
```

This keeps labels consistent across tables, filters, summaries, and empty states.

### Using Platform IDs

When a downstream utility expects the platform vocabulary, use the definition's `platformId` rather than converting the canonical identifier manually:

```typescript
const platformId = OS_TYPES.find(
  (entry) => entry.id === OSTypeValues.MACOS,
)?.platformId;
```

This keeps the relationship between the canonical OS model and `OSPlatformId` centralized.

## Normalization Considerations

Types Os supports normalization by publishing aliases, but it does not expose a normalizer in the provided module. Consumers implementing normalization should establish explicit behavior for:

1. **Case:** compare case-insensitively when external systems vary capitalization.
2. **Whitespace:** trim values before comparison.
3. **Specificity:** evaluate more specific aliases before shorter aliases where matching is substring-based.
4. **Unknown values:** preserve an unknown state or omit the OS rather than silently assigning an unrelated OS.
5. **Distribution names:** map known Linux distributions to `LINUX`.
6. **Nullability:** handle missing integration values before accessing catalog metadata.

A normalized result should be represented with `OSType`, not with an alias string. Alias strings are input vocabulary; canonical IDs are application vocabulary.

## Invariants and Extension Rules

When adding another operating system, update all related parts of the module together:

- Add a property to `OSTypeValues`.
- Ensure `OSType` derives the new literal automatically.
- Add a complete `OSTypeDefinition` entry to `OS_TYPES`.
- Select a stable display label.
- Map the entry to a valid `OSPlatformId`.
- Add the correct icon component.
- Add aliases used by supported external sources.
- Add the corresponding entry to `osLabels`.

The following invariants should remain true:

- Every `OSType` has exactly one catalog definition.
- Every catalog definition has a corresponding display label.
- `id` and `value` represent the same canonical OS identity for each entry.
- Aliases are normalized to one canonical OS rather than treated as separate OS types.
- Platform IDs remain compatible with the platform utility vocabulary.
- Icon components accept SVG props and can be rendered by React consumers.

## Error Handling and Unknown Values

The module does not define an `UNKNOWN` OS value. Therefore, callers receiving an unrecognized or missing external value must decide how to represent it. Typical options include:

- Keep the source value separate and leave the canonical OS unset.
- Display a generic fallback in the consuming UI.
- Reject the value at an integration boundary.
- Add a new supported OS only when the product needs first-class behavior for it.

Consumers should not cast arbitrary strings to `OSType` merely to bypass type checking. Such a cast can produce a value that has no catalog entry, label, icon, or platform mapping.

## Testing Guidance

Tests for consumers of Types Os should verify both canonical behavior and external-value behavior:

- Every current `OSTypeValues` member appears in `OS_TYPES`.
- Every catalog entry has a non-empty label and at least one alias.
- `osLabels` contains a label for every canonical ID.
- Representative aliases resolve to the expected canonical ID.
- The most-specific alias wins when a matcher uses substring comparisons.
- Each icon can be rendered in the intended React context.
- Unknown and missing values follow the consumer's documented fallback behavior.

When the catalog changes, tests should also verify that labels and platform IDs remain stable for existing OS types unless the change is intentional.

## Maintenance Summary

Types Os is a small but high-leverage contract. Its data is reused anywhere the frontend identifies, filters, labels, or renders an operating system. New consumers should prefer `OSTypeValues`, `OSType`, `OS_TYPES`, and `osLabels` over local string literals and lookup tables. Changes to the catalog should be treated as cross-cutting frontend changes because they can affect device views, filters, badges, platform utilities, and any integration that relies on canonical OS identity.
