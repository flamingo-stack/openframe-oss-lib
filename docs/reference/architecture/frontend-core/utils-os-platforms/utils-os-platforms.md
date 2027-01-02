# Utils Os Platforms

The Utils Os Platforms module provides the canonical set of operating-system platform options used by the OpenFrame frontend. It combines a stable platform identifier, a display name, and a React SVG icon into one reusable option shape. The module currently models Windows, Linux, and macOS, and supplies Windows as the default platform.

## Purpose and Scope

The Utils Os Platforms module is a small, data-oriented frontend utility located at `openframe-frontend-core/src/utils/os-platforms.ts`. Its responsibilities are limited to:

- Defining the allowed operating-system platform identifiers.
- Describing the shape of an operating-system option.
- Associating each platform with its user-facing name.
- Associating each platform with a generated brand-logo icon component.
- Providing the ordered platform collection used by platform selectors and badges.
- Providing the default platform identifier.

The module does not perform operating-system detection, persistence, filtering, rendering, or API communication. Those concerns remain with the components and hooks that consume these values.

## Architecture Overview

The module acts as a typed catalog between generated icon components and frontend features that present or select an operating-system platform.

```mermaid
flowchart LR
    Consumers["Frontend Consumers"] --> Catalog["OS_PLATFORMS Catalog"]
    Catalog --> Option["OSPlatformOption"]
    Option --> Identifier["OSPlatformId"]
    Option --> WindowsIcon["WindowsClassicIcon"]
    Option --> LinuxIcon["LinuxIcon"]
    Option --> MacosIcon["MacosIcon"]
    Default["DEFAULT_OS_PLATFORM"] --> Identifier
```

### Module Boundary

The module exports three public concepts:

| Export | Kind | Responsibility |
| --- | --- | --- |
| `OSPlatformId` | Type | Restricts identifiers to `windows`, `linux`, or `darwin`. |
| `OSPlatformOption` | Interface | Defines the identifier, display name, and SVG icon contract. |
| `OS_PLATFORMS` | Constant | Provides the canonical ordered list of supported platforms. |
| `DEFAULT_OS_PLATFORM` | Constant | Identifies Windows as the default platform. |

The icon implementations are imported from generated brand-logo components. The utility stores the component reference rather than rendering an SVG itself.

## Type Model

### OS Platform Identifier

`OSPlatformId` is a string-literal union with three values:

| Identifier | Display Name | Icon |
| --- | --- | --- |
| `windows` | Windows | `WindowsClassicIcon` |
| `linux` | Linux | `LinuxIcon` |
| `darwin` | MacOS | `MacosIcon` |

The `darwin` identifier represents the macOS platform at the operating-system level. The display name is intentionally `MacOS`, matching the current catalog value.

### OS Platform Option

`OSPlatformOption` contains the data required to present one platform consistently:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `OSPlatformId` | Stable value for selection, comparison, or serialization. |
| `name` | `string` | Human-readable label shown by a consumer. |
| `icon` | `ComponentType<SVGProps<SVGSVGElement>>` | React component that renders the platform brand icon as an SVG. |

The icon type accepts standard SVG properties through React's `SVGProps<SVGSVGElement>`. This lets consuming components render the selected icon while controlling normal SVG presentation properties such as size, class name, or accessibility attributes.

## Platform Catalog

`OS_PLATFORMS` is the canonical array of `OSPlatformOption` values. Its current order is:

1. Windows
2. Linux
3. MacOS

Consumers should use this catalog rather than recreating platform labels or icon mappings. Centralizing the values prevents identifier and presentation drift across platform selectors, filters, device summaries, and other frontend surfaces.

```typescript
import { DEFAULT_OS_PLATFORM, OS_PLATFORMS } from './os-platforms';

const defaultPlatform = OS_PLATFORMS.find(
  (platform) => platform.id === DEFAULT_OS_PLATFORM,
);
```

The example illustrates lookup only. The module itself does not expose a lookup helper; consumers can choose the access pattern appropriate to their feature.

## Default Platform

`DEFAULT_OS_PLATFORM` has the value `windows`. It provides a shared fallback for features that need an initial or otherwise unspecified operating-system platform.

The default is an identifier, not an entire option object. A consumer that needs the label or icon should resolve the identifier against `OS_PLATFORMS` or use another appropriate presentation path.

```mermaid
flowchart TD
    Start["Platform Value Required"] --> HasValue{"Explicit Value?"}
    HasValue -->|"Yes"| UseValue["Use OSPlatformId Value"]
    HasValue -->|"No"| UseDefault["Use DEFAULT_OS_PLATFORM"]
    UseDefault --> Windows["windows"]
    UseValue --> Resolve["Resolve Against OS_PLATFORMS"]
    Windows --> Resolve
    Resolve --> Render["Render Name and Icon"]
```

## Component Interaction

A typical consumer follows a simple sequence:

1. Import the catalog and, when needed, the default identifier.
2. Select or receive an `OSPlatformId`.
3. Resolve the identifier to an `OSPlatformOption`.
4. Render the option's `name` and `icon`.
5. Pass SVG properties from the consuming UI to the icon component.

```mermaid
sequenceDiagram
    participant Consumer as Frontend Consumer
    participant Catalog as OS_PLATFORMS
    participant Icon as Platform Icon
    Consumer->>Catalog: Read platform options
    Catalog-->>Consumer: Return OSPlatformOption values
    Consumer->>Consumer: Select an OSPlatformId
    Consumer->>Catalog: Resolve selected identifier
    Catalog-->>Consumer: Return name and icon reference
    Consumer->>Icon: Render icon with SVG properties
    Icon-->>Consumer: Return platform SVG
```

## Data Flow

The module's data flow is intentionally one-way. Generated icons enter the module as component references. The module adds stable identifiers and labels, then exposes immutable-by-convention catalog values to feature code.

```mermaid
flowchart TD
    GeneratedIcons["Generated Brand Icons"] --> IconReferences["Icon Component References"]
    IconReferences --> PlatformOptions["OSPlatformOption Values"]
    Identifiers["OSPlatformId Literals"] --> PlatformOptions
    Labels["Platform Display Names"] --> PlatformOptions
    PlatformOptions --> PlatformCatalog["OS_PLATFORMS"]
    PlatformCatalog --> FeatureUI["Selectors, Filters, and Summaries"]
    DefaultIdentifier["windows"] --> DefaultExport["DEFAULT_OS_PLATFORM"]
    DefaultExport --> FeatureUI
```

## Supported Usage Patterns

### Rendering a Platform Option

A consumer can render the stored component reference as a React component. The exact JSX wrapper and styling remain the responsibility of the consuming feature.

```typescript
const platform = OS_PLATFORMS[0];
const PlatformIcon = platform.icon;

// Example usage inside a React component:
// <PlatformIcon aria-hidden="true" />
// <span>{platform.name}</span>
```

### Selecting by Identifier

Use the identifier for state and comparison because it is stable and narrowly typed. Use the option object for presentation.

```typescript
function getPlatformOption(id: OSPlatformId): OSPlatformOption | undefined {
  return OS_PLATFORMS.find((platform) => platform.id === id);
}
```

This helper is an example consumer-side pattern, not an export from the Utils Os Platforms module.

### Using the Default

Initialize platform state with `DEFAULT_OS_PLATFORM` when a feature requires a deterministic initial value.

```typescript
const [platformId, setPlatformId] = useState<OSPlatformId>(
  DEFAULT_OS_PLATFORM,
);
```

## Invariants and Design Decisions

The module establishes several useful invariants:

- Every catalog entry has an identifier accepted by `OSPlatformId`.
- Every identifier maps to a platform label and an SVG icon component.
- The default value is one of the supported identifiers.
- Platform presentation is centralized instead of duplicated across features.
- The identifier vocabulary is intentionally small and explicit.
- The catalog order is part of the current presentation contract for consumers that iterate over it directly.

The array is typed as `OSPlatformOption[]`, which validates the shape of entries while allowing ordinary array behavior. Consumers should treat the exported catalog as shared reference data and avoid mutating it.

## Extension Guidance

To add another operating-system platform:

1. Add its identifier to `OSPlatformId`.
2. Import the corresponding generated brand-logo icon.
3. Add an `OSPlatformOption` entry to `OS_PLATFORMS`.
4. Decide whether the default should remain Windows.
5. Review consumers that assume the current three-platform set or rely on catalog order.
6. Add or update tests in the consuming feature where platform behavior is exercised.

To rename a display label without changing behavior, update the `name` field while preserving the identifier. To change an identifier, update all persisted, serialized, or externally exchanged values that use the old identifier; the type definition alone cannot migrate those values.

## Error Boundaries and Limitations

The utility does not validate arbitrary strings at runtime. TypeScript catches invalid identifiers in typed code, but values originating from URLs, API responses, browser storage, or other untyped boundaries must be validated by the consuming feature before they are treated as `OSPlatformId` values.

The utility also does not guarantee that a platform is installed, available, detected, or supported by a particular device. It describes the platform choices available to the frontend presentation layer.

## Maintenance Checklist

When changing this module, verify the following:

- The new or changed identifier is reflected in the `OSPlatformId` union.
- The catalog entry uses the correct generated icon component.
- The display name follows product naming conventions.
- The default identifier remains present in the catalog.
- Consumers that iterate, filter, serialize, or persist platform values remain compatible.
- SVG accessibility and sizing behavior is handled by the consuming component.

## Summary

The Utils Os Platforms module is the frontend's central operating-system platform catalog. `OSPlatformId` defines the supported vocabulary, `OSPlatformOption` defines the presentation contract, `OS_PLATFORMS` supplies Windows, Linux, and MacOS options, and `DEFAULT_OS_PLATFORM` supplies a Windows fallback. The module deliberately keeps platform metadata separate from detection, state management, and rendering orchestration so those responsibilities can evolve independently in their consuming features.
