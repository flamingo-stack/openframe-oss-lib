# Utils Os Platforms

The Utils Os Platforms module provides the canonical set of operating-system platform options used by the OpenFrame frontend. It defines a constrained platform identifier type, pairs each identifier with a display name and React SVG icon, and exposes a Windows-first default for platform-aware user interfaces.

The implementation is intentionally data-oriented: consumers can render a selector, filter, badge, or platform summary from the same typed option list without duplicating operating-system labels or icon mappings.

## Scope And Responsibilities

The Utils Os Platforms module is responsible for:

- Defining the supported operating-system identifiers: `windows`, `linux`, and `darwin`.
- Providing human-readable names for those identifiers.
- Associating each platform with its generated brand-logo React component.
- Publishing the ordered `OS_PLATFORMS` collection.
- Publishing `DEFAULT_OS_PLATFORM`, which is `windows`.

The module does not detect the current browser or host operating system, persist a user preference, perform filtering, or render a user interface. Those behaviors belong to consumers that use this shared platform metadata.

## Source Location

The implementation is in [`openframe-frontend-core/src/utils/os-platforms.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/os-platforms.ts).

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. Its public API is the type and constants exported from the source file.

## Architecture Overview

The module has three layers:

1. `OSPlatformId` constrains platform values to the supported operating-system identifiers.
2. `OSPlatformOption` describes the metadata required by a platform-aware UI.
3. `OS_PLATFORMS` and `DEFAULT_OS_PLATFORM` provide reusable configuration for consumers.

```mermaid
flowchart TD
    PlatformId["OSPlatformId: windows, linux, darwin"] --> PlatformOption["OSPlatformOption"]
    WindowsIcon["WindowsClassicIcon"] --> PlatformOption
    LinuxIcon["LinuxIcon"] --> PlatformOption
    MacosIcon["MacosIcon"] --> PlatformOption
    PlatformOption --> PlatformList["OS_PLATFORMS"]
    PlatformId --> DefaultPlatform["DEFAULT_OS_PLATFORM: windows"]
    PlatformList --> Consumer["Platform-aware UI consumer"]
    DefaultPlatform --> Consumer
```

## Public API

### `OSPlatformId`

`OSPlatformId` is a TypeScript string-literal union:

```typescript
type OSPlatformId = 'windows' | 'linux' | 'darwin';
```

The union prevents consumers from passing arbitrary operating-system strings where a supported platform is required. The value `darwin` is used as the identifier for the user-facing `MacOS` option, matching the operating-system family identifier rather than the display spelling.

### `OSPlatformOption`

`OSPlatformOption` is the metadata contract for one operating-system choice:

```typescript
interface OSPlatformOption {
  id: OSPlatformId;
  name: string;
  icon: ComponentType<SVGProps<SVGSVGElement>>;
}
```

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `OSPlatformId` | Stable machine-readable identifier. |
| `name` | `string` | Display label presented to users. |
| `icon` | `ComponentType<SVGProps<SVGSVGElement>>` | React SVG component used to represent the platform. |

The icon type accepts a React component that receives SVG properties. This allows a consumer to control presentation concerns such as size, class name, accessibility attributes, and color without changing the platform metadata.

### `OS_PLATFORMS`

`OS_PLATFORMS` is the ordered list of supported platform options:

| Order | Identifier | Display Name | Icon |
| ---: | --- | --- | --- |
| 1 | `windows` | `Windows` | `WindowsClassicIcon` |
| 2 | `linux` | `Linux` | `LinuxIcon` |
| 3 | `darwin` | `MacOS` | `MacosIcon` |

The order is part of the shared presentation data. Consumers that iterate over the array will display Windows first, followed by Linux and MacOS.

### `DEFAULT_OS_PLATFORM`

`DEFAULT_OS_PLATFORM` has the value `windows`:

```typescript
const DEFAULT_OS_PLATFORM: OSPlatformId = 'windows';
```

It gives consumers a valid initial selection without requiring them to repeat the default or infer it from the first array item. It is typed as `OSPlatformId`, so the default remains constrained if the supported platform set changes.

## Component Relationships

The module imports three generated icon components and stores their component references in the option objects. No icon is instantiated while the metadata module is evaluated; the references are passed to the eventual React consumer.

```mermaid
classDiagram
    class OSPlatformOption {
        +OSPlatformId id
        +string name
        +ComponentType icon
    }
    class OS_PLATFORMS {
        +OSPlatformOption[] options
    }
    class DEFAULT_OS_PLATFORM {
        +OSPlatformId value
    }
    class WindowsClassicIcon {
        +SVGProps props
    }
    class LinuxIcon {
        +SVGProps props
    }
    class MacosIcon {
        +SVGProps props
    }
    OS_PLATFORMS --> OSPlatformOption : contains
    OSPlatformOption --> WindowsClassicIcon : windows option
    OSPlatformOption --> LinuxIcon : linux option
    OSPlatformOption --> MacosIcon : darwin option
    DEFAULT_OS_PLATFORM --> OSPlatformOption : selects by id
```

## Runtime Data Flow

A typical consumer reads the shared options, chooses an option by identifier, and renders the icon component with normal SVG properties. The utility module supplies metadata only; selection state remains in the consumer.

```mermaid
sequenceDiagram
    participant Consumer as UI Consumer
    participant Registry as OS_PLATFORMS
    participant PlatformOption as OSPlatformOption
    participant Icon as SVG Icon Component
    Consumer->>Registry: Read supported options
    Registry-->>Consumer: Return ordered platform metadata
    Consumer->>PlatformOption: Select by id
    PlatformOption-->>Consumer: Return name and icon reference
    Consumer->>Icon: Render with SVG properties
    Icon-->>Consumer: Render platform icon
```

## Selection Process

A platform selector can follow this process:

```mermaid
flowchart TD
    Start["Initialize selector"] --> ReadDefault["Read DEFAULT_OS_PLATFORM"]
    ReadDefault --> LoadOptions["Load OS_PLATFORMS"]
    LoadOptions --> FindOption["Find option with matching id"]
    FindOption --> Render["Render name and icon"]
    Render --> UserChoice["User chooses a platform"]
    UserChoice --> Validate["Validate against OSPlatformId options"]
    Validate --> Update["Update consumer-owned selection state"]
    Update --> Render
```

The validation step should use the option collection or a type-safe value supplied by the application. The utility does not silently add unknown options or normalize arbitrary strings.

## Usage Pattern

A consumer can use the option metadata to render a generic list. The following example demonstrates the relationship between the option data and the icon component without introducing a separate platform-to-icon mapping.

```tsx
import { DEFAULT_OS_PLATFORM, OS_PLATFORMS } from './utils/os-platforms';

const initialPlatform = DEFAULT_OS_PLATFORM;

function PlatformOptions() {
  return (
    <ul>
      {OS_PLATFORMS.map(({ id, name, icon: Icon }) => (
        <li key={id}>
          <Icon aria-hidden="true" />
          <span>{name}</span>
        </li>
      ))}
    </ul>
  );
}
```

This pattern preserves the stable identifier for keys and state while using the display name and icon only for presentation.

## Invariants And Design Decisions

- Every entry in `OS_PLATFORMS` has an `id` accepted by `OSPlatformId`.
- The three identifiers are unique, so a consumer can use `id` as a stable key.
- Display names are presentation values and should not be used as persistence keys.
- `darwin` maps to the display name `MacOS`; consumers should not substitute `macos` as an identifier without changing the public contract.
- The list uses generated icon components rather than string asset paths, keeping icon rendering type-safe and compatible with React SVG properties.
- The default is explicit and independently exported, allowing a consumer to initialize state without depending on array order.
- The array is exported as mutable TypeScript array data. Consumers should treat it as shared configuration and avoid mutating it at runtime.

## Integration Boundaries

The module is a low-level frontend utility and is suitable for:

- Operating-system selectors.
- Device or agent platform filters.
- Platform badges and summary cards.
- Forms that need a supported operating-system value.
- Empty-state or onboarding interfaces that present platform choices.

It does not define backend identifiers, device detection rules, API request shapes, persistence formats, or platform capabilities. Code that needs those concerns should establish an explicit mapping at its integration boundary rather than expanding this metadata object with unrelated behavior.

## Error Handling And Edge Cases

The module has no runtime error handling because it contains static metadata. Consumers should account for the following cases:

- A persisted identifier may no longer be supported after a future platform-set change; fall back to `DEFAULT_OS_PLATFORM` after validating it against `OS_PLATFORMS`.
- A consumer may receive an undefined lookup result when searching for an identifier; it should handle that result before rendering an icon or label.
- SVG accessibility behavior is consumer-controlled. Decorative icons can use `aria-hidden`, while contextually meaningful icons should receive an appropriate accessible name.
- Display labels may change independently from identifiers, so analytics and persistence should use `id`, not `name`.

## Maintenance Guidance

When adding or removing a platform, update all of the following together:

1. The `OSPlatformId` union.
2. The `OSPlatformOption` entry in `OS_PLATFORMS`.
3. The corresponding generated icon import.
4. Any consumer assumptions about the default, ordering, or supported values.
5. Tests and documentation that assert the supported platform set.

When changing the default, update `DEFAULT_OS_PLATFORM` directly and review consumers that use it for initial state, fallback behavior, or onboarding defaults. Avoid deriving the default implicitly from the first list entry, because explicit configuration makes the behavior easier to review.

## Summary

Utils Os Platforms centralizes the frontend representation of Windows, Linux, and MacOS choices. Its small public API combines a constrained identifier type, a reusable option shape, an ordered option registry, and an explicit Windows default. React consumers can use the registry to render consistent platform-aware interfaces while retaining ownership of selection state, validation, persistence, and accessibility behavior.
