# Types Os

The Types Os module is the centralized operating-system vocabulary for the OpenFrame frontend. It defines the supported operating-system identities, their display metadata, platform identifiers, aliases, and visual assets in one place. Consumers can use the module to normalize values from Fleet MDM, OpenFrame RMM, and GraphQL sources without maintaining separate lists or matching rules.

## Purpose and Scope

The Types Os module provides three related layers:

- **Canonical identities** through `OSTypeValues` and the `OSType` union.
- **Presentation and integration metadata** through `OSTypeDefinition` and `OS_TYPES`.
- **Display-only labels** through `osLabels`.

The module is deliberately data-centric. It does not perform normalization itself; instead, it supplies the canonical values, aliases, labels, icons, and platform identifiers that normalization and UI code can consume consistently.

## Source Location

The implementation is in `openframe-frontend-core/src/types/os.types.ts` and is part of the frontend core library published by this repository.

## Architecture Overview

The module sits between external operating-system values, shared platform identifiers, and frontend presentation components.

```mermaid
flowchart LR
    ExternalSources["Fleet MDM, OpenFrame RMM, and GraphQL"] --> AliasMatching["Alias Matching"]
    AliasMatching --> CanonicalValues["OSTypeValues and OSType"]
    CanonicalValues --> Definitions["OS_TYPES"]
    Definitions --> Labels["Labels"]
    Definitions --> Icons["React SVG Icons"]
    Definitions --> Platforms["OSPlatformId"]
    CanonicalValues --> LabelMap["osLabels"]
```

## Exported Contract

### `OSTypeValues`

`OSTypeValues` is a constant object containing the three canonical operating-system values:

| Key | Value | Meaning |
| --- | --- | --- |
| `WINDOWS` | `WINDOWS` | Microsoft Windows systems |
| `MACOS` | `MACOS` | Apple macOS systems |
| `LINUX` | `LINUX` | Linux distributions and derivatives |

The object uses a literal-preserving declaration, so its values remain string literals rather than widening to the general `string` type.

### `OSType`

`OSType` is derived from the values of `OSTypeValues`. It is therefore limited to:

```typescript
 type OSType = 'WINDOWS' | 'MACOS' | 'LINUX';
```

Deriving the union from the constant object keeps the runtime vocabulary and compile-time vocabulary synchronized.

### `OSTypeDefinition`

`OSTypeDefinition` describes the complete metadata record for one operating system.

| Property | Type | Purpose |
| --- | --- | --- |
| `id` | `OSType` | Canonical operating-system identity |
| `label` | `string` | Human-readable UI label |
| `value` | `string` | Serialized value used by consumers |
| `icon` | `React.ComponentType<React.SVGProps<SVGSVGElement>>` | SVG icon component for UI rendering |
| `platformId` | `OSPlatformId` | Shared platform identifier, such as `darwin`, `windows`, or `linux` |
| `aliases` | `string[]` | Alternative values that can map to the canonical identity |

The `value` field is intentionally represented as a string because it is part of a general metadata shape. Current definitions set it to the corresponding `OSTypeValues` member.

### `OS_TYPES`

`OS_TYPES` is the complete ordered list of operating-system definitions and is the module's primary single source of truth. It currently contains:

| Canonical ID | Label | Platform ID | Icon | Representative aliases |
| --- | --- | --- | --- | --- |
| `MACOS` | `macOS` | `darwin` | `AppleLogoIcon` | `darwin`, `macos`, `mac os`, `osx`, `os x`, `mac` |
| `WINDOWS` | `Windows` | `windows` | `WindowsLogoGreyIcon` | `windows`, `win32`, `win64`, `win` |
| `LINUX` | `Linux` | `linux` | `LinuxLogoIcon` | `linux`, `ubuntu`, `debian`, `centos`, `redhat`, `fedora`, `pop`, `pop!_os`, `arch`, `manjaro` |

The macOS and Windows alias arrays place shorter or more general aliases last. This ordering supports matching implementations that check aliases from left to right and helps reduce false matches, particularly for `mac` and `win`.

### `osLabels`

`osLabels` is a `Record<OSType, string>` mapping canonical IDs to their display labels:

```typescript
const osLabels: Record<OSType, string> = {
  WINDOWS: 'Windows',
  MACOS: 'macOS',
  LINUX: 'Linux',
};
```

Because the record is keyed by `OSType`, adding a new canonical operating system requires its label to be supplied at compile time.

## Operating-System Definitions

### macOS

The macOS definition uses `MACOS` as its canonical ID and `darwin` as its platform identifier. It renders with `AppleLogoIcon` and accepts Apple and macOS naming variants, including `osx` and `mac os`. The broad `mac` alias is intentionally last.

### Windows

The Windows definition uses `WINDOWS` as its canonical ID and `windows` as its platform identifier. It renders with `WindowsLogoGreyIcon` and accepts common Windows runtime and shorthand values such as `win32`, `win64`, and `win`.

### Linux

The Linux definition uses `LINUX` as its canonical ID and `linux` as its platform identifier. It renders with `LinuxLogoIcon` and includes aliases for common distributions and families, including Ubuntu, Debian, CentOS, Red Hat, Fedora, Pop!_OS, Arch, and Manjaro.

## Data Flow

A typical consumer receives an external OS value, finds a matching alias, and then uses the canonical definition for storage, filtering, or rendering.

```mermaid
flowchart TD
    Input["External OS value"] --> Normalize["Compare against aliases"]
    Normalize --> Match{"Alias matches?"}
    Match -->|"Yes"| Definition["Select OSTypeDefinition"]
    Match -->|"No"| Unknown["Handle unknown value in caller"]
    Definition --> Canonical["Use id and value"]
    Definition --> Platform["Use platformId for platform logic"]
    Definition --> Presentation["Use label and icon for UI"]
```

The module does not define the fallback behavior for unknown values. A caller must decide whether to omit the value, show an unknown state, log the input, or apply another product-specific policy.

## Component Interaction

The module's definition records coordinate three kinds of consumers:

1. **Normalization and filtering logic** uses `aliases`, `id`, and `value`.
2. **Platform-aware logic** uses `platformId`, whose type is imported from `utils/os-platforms`.
3. **React presentation code** uses `label` and the SVG component stored in `icon`.

```mermaid
flowchart TD
    TypesOs["Types Os"] --> Normalization["Normalization and filtering"]
    TypesOs --> PlatformLogic["Platform-aware logic"]
    TypesOs --> DeviceViews["Device and OS views"]
    Normalization --> CanonicalState["Canonical OSType state"]
    PlatformLogic --> PlatformActions["Platform-specific behavior"]
    DeviceViews --> IconRender["Render SVG icon and label"]
```

## Normalization Considerations

The aliases are intended to be interpreted as matching inputs, not as values to expose as canonical state. A normalization flow should generally:

1. Convert the incoming value to a consistent comparison form.
2. Compare it with aliases from `OS_TYPES`.
3. Return the matching `id` or full `OSTypeDefinition`.
4. Preserve the canonical value for subsequent filtering, persistence, and display.
5. Apply an explicit unknown-value policy when no alias matches.

The source comments identify alias ordering as significant for implementations that perform substring or ordered matching. More specific aliases should be evaluated before shorter aliases where the matching algorithm could otherwise produce a false positive.

## Rendering Icons

Each definition stores a React SVG component rather than an image URL. This allows UI consumers to render the selected icon with normal SVG properties, including size, class names, and accessibility-related attributes supported by the icon component.

The icon type is:

```typescript
React.ComponentType<React.SVGProps<SVGSVGElement>>
```

Consumers should treat the icon as a component reference and render it according to the conventions of the surrounding design system. The Types Os module owns the association between a canonical OS and its brand icon; individual screens should not recreate that mapping.

## Dependency Relationships

```mermaid
flowchart LR
    OsTypes["os.types.ts"] --> ReactTypes["React SVG component types"]
    OsTypes --> AppleIcon["AppleLogoIcon"]
    OsTypes --> LinuxIcon["LinuxLogoIcon"]
    OsTypes --> WindowsIcon["WindowsLogoGreyIcon"]
    OsTypes --> PlatformTypes["OSPlatformId from os-platforms"]
```

The module has no network, persistence, or runtime service dependency. Its external concerns are limited to React's component type, the generated brand-logo components, and the shared `OSPlatformId` type.

## Invariants

The following invariants should be preserved when changing this module:

- Every entry in `OS_TYPES` has an `id` that is a valid `OSType`.
- Every canonical ID has a corresponding entry in `osLabels`.
- Each definition's `value` remains aligned with its canonical ID unless a deliberate serialization change is made.
- Each definition has a valid `OSPlatformId`.
- Each definition has an icon compatible with the `OSTypeDefinition.icon` type.
- Aliases remain suitable for the matching strategy used by callers.
- Canonical values remain stable because they may be used in API payloads, filters, persisted state, or cross-module contracts.

## Extension Procedure

To add another operating-system category:

1. Add a new literal to `OSTypeValues`.
2. Let the derived `OSType` union include the new literal.
3. Add a complete definition to `OS_TYPES` with a label, icon, platform identifier, and aliases.
4. Add the canonical ID to `osLabels`.
5. Add or update the corresponding platform identifier in `utils/os-platforms` if necessary.
6. Review normalization behavior for alias collisions and ordering.
7. Update consumers that assume the current three-value set, including filters, selectors, and tests.

Avoid adding a one-off OS mapping in a component. The module's purpose is to keep this information centralized.

## Usage Pattern

A consumer that needs the full metadata record can search the shared definitions by canonical ID or use the record after normalization. A consumer that only needs a display label should use `osLabels` rather than duplicating the label text.

```typescript
const definition = OS_TYPES.find((item) => item.id === OSTypeValues.LINUX);

if (definition) {
  const Icon = definition.icon;
  // Render `definition.label`, `definition.platformId`, and Icon as needed.
}
```

The example intentionally checks the result because `Array.prototype.find` can return `undefined`, even though the current list contains the requested Linux definition.

## Operational Boundaries

The Types Os module is a shared frontend contract, not an operating-system detector. It does not:

- Query a device or browser for its operating system.
- Validate that an external alias is genuine.
- Persist normalized values.
- Decide how unknown or conflicting values should be displayed.
- Perform platform-specific actions.

Those responsibilities belong to the consuming utilities, services, or UI features. Types Os supplies the stable vocabulary and metadata they use.

## Summary

Types Os centralizes operating-system identity and presentation metadata for the frontend. `OSTypeValues` and `OSType` define the canonical vocabulary, `OS_TYPES` combines aliases with platform identifiers and icons, and `osLabels` provides type-safe display text. Keeping these exports aligned prevents inconsistent OS handling across Fleet MDM, OpenFrame RMM, GraphQL, and frontend views.
