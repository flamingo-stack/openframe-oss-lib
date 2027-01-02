# Types Shell

The Types Shell module is the frontend’s centralized type and metadata registry for shell and script runtimes. It defines the supported shell identifiers, their serialized values, display labels, and associated React icons in one place.

The module is intentionally small, but it forms a shared contract between script-related controls, shell selectors, badges, and other platform UI. Consumers should use the exported constants and definitions rather than recreating shell names, labels, or icon mappings locally.

## Module Responsibilities

The Types Shell module provides four related capabilities:

- A closed set of supported shell identifiers through `ShellTypeValues`.
- A TypeScript union, `ShellType`, derived from those identifiers.
- A metadata model, `ShellTypeDefinition`, for presenting a shell consistently.
- A complete registry, `SHELL_TYPES`, plus a label-only lookup, `shellLabels`.

The source file is `openframe-frontend-core/src/types/shell.types.ts`.

## Architecture Overview

The module separates shell identity from presentation metadata while keeping both derived from the same canonical values.

```mermaid
flowchart TD
    Values["ShellTypeValues"] --> Union["ShellType union"]
    Values --> Registry["SHELL_TYPES registry"]
    Values --> Labels["shellLabels lookup"]
    Registry --> Definitions["ShellTypeDefinition records"]
    Definitions --> Icons["Brand logo icon components"]
    Registry --> Selectors["Shell selectors and script forms"]
    Labels --> Badges["Labels, badges, and summaries"]
```

## Supported Shell Types

`ShellTypeValues` contains seven identifiers. The identifier is intended for stable application-level comparisons, while the `value` in each registry record is the lower-case runtime or transport-oriented representation.

| Identifier | Display Label | Serialized Value | Icon |
| --- | --- | --- | --- |
| `POWERSHELL` | PowerShell | `powershell` | `PowershellLogoIcon` |
| `CMD` | Batch | `cmd` | `CmdIcon` |
| `BASH` | Bash | `bash` | `BashIcon` |
| `PYTHON` | Python | `python` | `PythonLogoIcon` |
| `NUSHELL` | Nu | `nushell` | `NushellIcon` |
| `DENO` | Deno | `deno` | `DenoIcon` |
| `SHELL` | Shell | `shell` | `ShellIcon` |

The distinction between `CMD` and its `Batch` label is deliberate: `CMD` is the internal shell identity, while `Batch` is the user-facing terminology used by the registry.

## Core Type Contracts

### `ShellTypeValues`

`ShellTypeValues` is a `const` object containing the canonical shell identifiers. Because it uses a const assertion, its properties retain string-literal types instead of widening to general `string` values.

This object is the preferred source for comparisons and for constructing values that must remain type-safe.

### `ShellType`

`ShellType` is derived from the values of `ShellTypeValues`:

```typescript
type ShellType =
  | 'POWERSHELL'
  | 'CMD'
  | 'BASH'
  | 'PYTHON'
  | 'NUSHELL'
  | 'DENO'
  | 'SHELL';
```

Deriving the union prevents the identifier list and the type definition from drifting apart. Adding a new shell requires updating `ShellTypeValues`; the compiler can then identify downstream code that needs to account for it.

### `ShellTypeDefinition`

Each registry entry follows the `ShellTypeDefinition` interface:

| Property | Type | Purpose |
| --- | --- | --- |
| `id` | `ShellType` | Stable internal shell identifier. |
| `label` | `string` | Human-readable name for UI presentation. |
| `value` | `string` | Lower-case serialized or runtime-facing value. |
| `icon` | `ComponentType<IconProps>` | React component used to render the shell icon. |

The icon contract is intentionally generic. Any icon component accepting `IconProps` can participate in the registry, allowing the same metadata structure to work with selectors, badges, and script editors.

## Registry Design

`SHELL_TYPES` is an ordered array of `ShellTypeDefinition` records. The order is part of the presentation contract and currently begins with PowerShell, followed by Batch, Bash, Python, Nu, Deno, and Shell.

The registry is the source to use when a consumer needs both identity and metadata:

```typescript
import { SHELL_TYPES } from './types/shell.types';

const options = SHELL_TYPES.map((shell) => ({
  value: shell.id,
  label: shell.label,
  icon: shell.icon,
}));
```

The registry avoids several common inconsistencies:

- A selector and a badge use the same label.
- A shell identifier and its icon cannot be paired accidentally in separate local maps.
- The display order is defined once.
- New shell types have one obvious registration point.

## Label Lookup

`shellLabels` is a `Record<ShellType, string>`. It is optimized for consumers that already have a shell identifier and need only its display label.

```typescript
import { shellLabels, ShellTypeValues } from './types/shell.types';

const label = shellLabels[ShellTypeValues.BASH];
```

Because the record is keyed by `ShellType`, every supported identifier must have a label. This gives compile-time coverage when the canonical identifier set changes.

Use `shellLabels` for lightweight text rendering. Use `SHELL_TYPES` when the consumer also needs the icon or serialized value.

## Dependency Structure

The module depends on React’s component type, the shared icon property type, and seven generated brand-logo icon components. It does not contain network calls, state, persistence, or shell execution logic.

```mermaid
flowchart LR
    React["React ComponentType"] --> Definition["ShellTypeDefinition"]
    IconProps["Shared IconProps type"] --> Definition
    Bash["BashIcon"] --> Registry["SHELL_TYPES"]
    Cmd["CmdIcon"] --> Registry
    Deno["DenoIcon"] --> Registry
    Nu["NushellIcon"] --> Registry
    PowerShell["PowershellLogoIcon"] --> Registry
    Python["PythonLogoIcon"] --> Registry
    Shell["ShellIcon"] --> Registry
    Definition --> Registry
```

The icon imports are values because they are stored as component references in `SHELL_TYPES`. `ComponentType<IconProps>` and `IconProps` are type-level dependencies that describe how those components can be consumed.

## Data Flow

The normal flow begins with a canonical identifier and ends with a consistent visual representation.

```mermaid
flowchart TD
    Input["Shell identifier"] --> Match{{"Known ShellType?"}}
    Match -->|"Yes"| Find["Find registry definition"]
    Find --> Identity["Read id and value"]
    Find --> Text["Read label"]
    Find --> Icon["Render icon component"]
    Match -->|"No"| Fallback["Handle unknown input at consumer boundary"]
```

The module itself does not implement the unknown-input fallback. Callers receiving untrusted strings should validate or normalize them before indexing `shellLabels` or selecting a registry entry.

## Component Interaction

The registry is designed to support multiple presentation surfaces without duplicating shell metadata.

```mermaid
sequenceDiagram
    participant Consumer as Shell-aware UI
    participant Values as ShellTypeValues
    participant Registry as SHELL_TYPES
    participant Labels as shellLabels
    participant Icon as Icon Component
    Consumer->>Values: Choose canonical shell id
    Consumer->>Registry: Resolve definition
    Registry-->>Consumer: Return label, value, and icon
    Consumer->>Icon: Render with IconProps
    Consumer->>Labels: Resolve text when only a label is needed
    Labels-->>Consumer: Return display label
```

## Typical Usage Patterns

### Build A Shell Selector

Use the registry when each option needs an icon and both internal and serialized values.

```typescript
import { SHELL_TYPES } from './types/shell.types';

const shellOptions = SHELL_TYPES.map(({ id, label, value, icon }) => ({
  id,
  label,
  value,
  icon,
}));
```

### Render A Shell Label

Use the label map when a component already has a validated `ShellType`.

```typescript
import { shellLabels, type ShellType } from './types/shell.types';

function getShellLabel(shellType: ShellType): string {
  return shellLabels[shellType];
}
```

### Render A Shell Icon

Resolve the definition first, then render the stored component using the shared icon props expected by the generated icon components.

```typescript
import { SHELL_TYPES } from './types/shell.types';

const shell = SHELL_TYPES.find((entry) => entry.id === 'BASH');
const ShellIconComponent = shell?.icon;
```

A real component should handle the missing result from `find`, especially when the input originates outside the typed application boundary.

## Process Flow For Adding A Shell

Adding a shell is a coordinated contract change rather than a local label edit.

```mermaid
flowchart TD
    Start["Identify supported shell"] --> Icon["Provide or select icon component"]
    Icon --> Values["Add identifier to ShellTypeValues"]
    Values --> Registry["Add ShellTypeDefinition record"]
    Registry --> Labels["Add shellLabels entry"]
    Labels --> Compile["Compile consumers"]
    Compile --> Verify["Verify selectors, badges, and script surfaces"]
```

When adding a shell type:

1. Add a new upper-case identifier to `ShellTypeValues`.
2. Add a matching record to `SHELL_TYPES` with its user-facing label, lower-case `value`, and icon component.
3. Add the same identifier to `shellLabels`.
4. Resolve any exhaustive switches or other consumer logic surfaced by TypeScript.
5. Verify the resulting icon and label in every shell-aware UI surface.

The compiler helps enforce the union and label map, but it cannot verify that a serialized value is accepted by a remote service or that an icon is visually appropriate.

## Invariants And Edge Cases

The module relies on the following invariants:

- Every `ShellTypeValues` identifier has exactly one corresponding label in `shellLabels`.
- Every supported shell has one registry definition in `SHELL_TYPES`.
- The `id` in each registry definition is a member of `ShellType`.
- The icon reference accepts the shared `IconProps` contract.
- `value` is distinct from `id` by design: identifiers are upper-case application values, while serialized values are lower-case strings.

The types do not enforce uniqueness of `value` at runtime, nor do they validate arbitrary strings received from APIs, storage, or URL parameters. Consumers integrating external data should normalize and validate that data before treating it as `ShellType`.

## Maintenance Guidance

Keep all shell metadata in this module. Do not introduce parallel maps for labels, icons, or serialized values in feature components. Prefer `ShellTypeValues` for comparisons, `SHELL_TYPES` for complete metadata, and `shellLabels` for label-only rendering.

When changing a label, consider it a user-interface change. When changing an identifier or serialized value, consider it a compatibility change for consumers that persist or transmit shell selections. When replacing an icon, preserve the `ComponentType<IconProps>` contract so existing renderers remain compatible.

## Summary

Types Shell is the single source of truth for the platform’s supported shell and script types. Its literal identifier object establishes the type-safe domain, its registry joins identity with labels and icons, and its label record supports efficient text lookup. Keeping these exports synchronized gives shell-aware frontend features a consistent contract while leaving execution and external validation to their owning layers.
