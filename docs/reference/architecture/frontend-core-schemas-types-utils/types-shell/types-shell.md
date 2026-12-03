# Types Shell

The Types Shell module is the centralized TypeScript definition layer for shell and script types used across the OpenFrame frontend. It provides a single, strongly typed catalog that combines stable identifiers, execution values, display labels, and React icon components for supported shell environments.

The module is implemented in `openframe-frontend-core/src/types/shell.types.ts` and currently exposes one public interface, one constant-value map, one union type, one catalog, and one label map.

## Purpose and Scope

The Types Shell module standardizes shell metadata at the frontend boundary. Consumers can use the same definitions to populate selectors, render script or command metadata, display human-readable names, and associate each shell type with its brand icon.

The module is intentionally declarative. It does not execute scripts, validate commands, detect the host operating system, or select a runtime. Those responsibilities belong to the consuming feature or service. The module only defines the shared vocabulary and presentation metadata required to represent supported shell types consistently.

## Architecture Overview

The module has four layers of information:

1. **Identifiers** — `ShellTypeValues` defines the canonical uppercase identifiers.
2. **Type safety** — `ShellType` derives a string-literal union from those identifiers.
3. **Presentation catalog** — `SHELL_TYPES` associates every identifier with a label, runtime value, and icon component.
4. **Label lookup** — `shellLabels` provides constant-time conversion from an identifier to its display label.

```mermaid
flowchart TD
    Values["ShellTypeValues constant"] --> Union["ShellType union"]
    Values --> Catalog["SHELL_TYPES catalog"]
    Union --> Labels["shellLabels map"]
    Catalog --> Icons["Brand icon components"]
    Union --> Consumers["Typed frontend consumers"]
    Labels --> Consumers
    Catalog --> Consumers
```

## Public API

### `ShellTypeValues`

`ShellTypeValues` is a readonly-style constant object created with `as const`. It defines the canonical identifiers supported by the module:

| Identifier | Canonical value | Display label | Runtime value |
| --- | --- | --- | --- |
| `POWERSHELL` | `POWERSHELL` | PowerShell | `powershell` |
| `CMD` | `CMD` | Batch | `cmd` |
| `BASH` | `BASH` | Bash | `bash` |
| `PYTHON` | `PYTHON` | Python | `python` |
| `NUSHELL` | `NUSHELL` | Nu | `nushell` |
| `DENO` | `DENO` | Deno | `deno` |
| `SHELL` | `SHELL` | Shell | `shell` |

The uppercase values are intended for application-level identity, persisted state, and type-safe branching. The lowercase runtime values are kept separate in `SHELL_TYPES` because display and execution integrations may use a different spelling convention.

### `ShellType`

`ShellType` is derived from `ShellTypeValues`:

```typescript
type ShellType = (typeof ShellTypeValues)[keyof typeof ShellTypeValues];
```

This creates a union of the seven supported identifiers rather than permitting arbitrary strings. Adding a new shell type should begin by adding a new entry to `ShellTypeValues`, after which TypeScript will require dependent maps and definitions to account for the new value.

### `ShellTypeDefinition`

`ShellTypeDefinition` describes the metadata for one supported shell type:

```typescript
interface ShellTypeDefinition {
  id: ShellType;
  label: string;
  value: string;
  icon: ComponentType<IconProps>;
}
```

| Field | Type | Role |
| --- | --- | --- |
| `id` | `ShellType` | Canonical application identifier. |
| `label` | `string` | Human-readable name shown in the interface. |
| `value` | `string` | Runtime or integration-facing value. |
| `icon` | `ComponentType<IconProps>` | React component used to render the associated brand icon. |

The `icon` field is typed as a React `ComponentType<IconProps>`, so catalog consumers can render icons through the shared icon contract instead of depending on a particular function or component implementation.

### `SHELL_TYPES`

`SHELL_TYPES` is the complete ordered catalog of shell definitions. Its order is meaningful to presentation consumers because it can directly determine selector and list ordering.

Each entry connects one identifier to its display metadata and icon:

```typescript
const SHELL_TYPES: ShellTypeDefinition[] = [
  {
    id: ShellTypeValues.POWERSHELL,
    label: 'PowerShell',
    value: 'powershell',
    icon: PowershellLogoIcon,
  },
  {
    id: ShellTypeValues.CMD,
    label: 'Batch',
    value: 'cmd',
    icon: CmdIcon,
  },
  {
    id: ShellTypeValues.BASH,
    label: 'Bash',
    value: 'bash',
    icon: BashIcon,
  },
  {
    id: ShellTypeValues.PYTHON,
    label: 'Python',
    value: 'python',
    icon: PythonLogoIcon,
  },
  {
    id: ShellTypeValues.NUSHELL,
    label: 'Nu',
    value: 'nushell',
    icon: NushellIcon,
  },
  {
    id: ShellTypeValues.DENO,
    label: 'Deno',
    value: 'deno',
    icon: DenoIcon,
  },
  {
    id: ShellTypeValues.SHELL,
    label: 'Shell',
    value: 'shell',
    icon: ShellIcon,
  },
];
```

The catalog imports the following generated brand-logo components:

- `PowershellLogoIcon`
- `CmdIcon`
- `BashIcon`
- `PythonLogoIcon`
- `NushellIcon`
- `DenoIcon`
- `ShellIcon`

These icon components are presentation dependencies. The Types Shell module does not define their visual implementation; it only selects the appropriate component for each shell definition.

### `shellLabels`

`shellLabels` is a `Record<ShellType, string>` keyed by every supported shell identifier. It is useful when a consumer has an identifier but does not need the full catalog entry or icon.

```typescript
const label = shellLabels[ShellTypeValues.BASH];
```

The result is the display label `Bash`. Because the record is keyed by `ShellType`, TypeScript checks that all supported identifiers have a label and prevents callers from indexing it with an unrelated shell string without an explicit conversion or validation step.

## Data Flow

A typical consumer starts with a canonical identifier, resolves metadata from the catalog, and renders the label and icon. Runtime integrations can use the separate `value` field without coupling execution behavior to presentation text.

```mermaid
flowchart LR
    Input["Stored or selected ShellType"] --> Lookup["Find catalog definition"]
    Lookup --> Identity["Read id"]
    Lookup --> Runtime["Read runtime value"]
    Lookup --> Label["Read display label"]
    Lookup --> Icon["Render icon component"]
    Identity --> State["Typed UI state"]
    Runtime --> Adapter["Script or command adapter"]
    Label --> Text["Visible interface text"]
    Icon --> Visual["Shell identity visual"]
```

## Component Interaction

The module coordinates TypeScript primitives, React typing, shared icon props, and generated icon components. The relationships are compile-time and declarative; there is no runtime service call or asynchronous initialization.

```mermaid
classDiagram
    class ShellTypeValues {
        <<constant>>
        +POWERSHELL
        +CMD
        +BASH
        +PYTHON
        +NUSHELL
        +DENO
        +SHELL
    }
    class ShellType {
        <<union>>
        +POWERSHELL
        +CMD
        +BASH
        +PYTHON
        +NUSHELL
        +DENO
        +SHELL
    }
    class ShellTypeDefinition {
        +ShellType id
        +string label
        +string value
        +ComponentType icon
    }
    class SHELL_TYPES {
        <<catalog>>
        +ShellTypeDefinition[] entries
    }
    class shellLabels {
        <<lookup>>
        +Record~ShellType, string~ entries
    }
    class IconComponent {
        <<React component>>
        +IconProps props
    }

    ShellTypeValues --> ShellType : derives
    ShellType --> ShellTypeDefinition : constrains id
    SHELL_TYPES --> ShellTypeDefinition : contains
    ShellTypeDefinition --> IconComponent : references
    shellLabels --> ShellType : keyed by
```

## Process Flows

### Resolving a Full Definition

Use the catalog when a consumer needs the label, runtime value, and icon together.

```mermaid
flowchart TD
    Start["Receive ShellType"] --> Search["Search SHELL_TYPES by id"]
    Search --> Found{{"Definition found?"}}
    Found -->|"Yes"| Return["Use id, label, value, and icon"]
    Found -->|"No"| Invalid["Handle invalid external input"]
    Return --> Render["Render or pass metadata to a feature"]
    Invalid --> Fallback["Use feature-specific fallback"]
```

The catalog itself contains all values defined by the union, so the not-found branch primarily protects boundaries where input originated outside TypeScript, such as API payloads, storage, or user-controlled data.

### Resolving a Label Only

Use `shellLabels` when a consumer needs display text and does not need an icon or runtime value.

```mermaid
flowchart TD
    Identifier["Receive validated ShellType"] --> LabelMap["Index shellLabels"]
    LabelMap --> Display["Display localized or UI label"]
```

The current map contains fixed English labels. Localization, if introduced later, should preserve the canonical `ShellType` keys while replacing or layering the value source used for display text.

## Invariants and Design Rules

The following invariants keep the module internally consistent:

- Every `ShellTypeValues` member should have exactly one corresponding `SHELL_TYPES` entry.
- Every `ShellTypeValues` member should have exactly one `shellLabels` entry.
- A catalog entry's `id` should use `ShellTypeValues` rather than repeating a string literal.
- The `label` is presentation text and should not be used as a persistence or execution key.
- The `value` is an integration-facing string and should not be assumed to equal the display label.
- Icons should conform to the shared `IconProps` contract.
- Consumers should use `SHELL_TYPES` and `shellLabels` instead of creating local shell-name maps.
- External strings should be validated before being treated as `ShellType` values.

## Extension Workflow

To add a supported shell type:

1. Add a new uppercase identifier to `ShellTypeValues`.
2. Add the corresponding generated or approved icon import.
3. Add a `ShellTypeDefinition` entry to `SHELL_TYPES` with its label and runtime value.
4. Add the identifier and label to `shellLabels`.
5. Search consumers for assumptions about the number or order of shell types.
6. Add or update tests for catalog completeness, label lookup, and rendering behavior in the consuming feature.

Because `ShellType` is derived from `ShellTypeValues`, the compiler can expose incomplete records after the identifier is added. This is a useful change-safety mechanism, but it does not detect consumers that rely on positional ordering or hard-coded lists, so those consumers still require review.

## Usage Guidance

### Use the Catalog for Selectors

A selector that needs both visual and textual metadata should iterate over `SHELL_TYPES` rather than reconstructing the list:

```tsx
import { SHELL_TYPES } from '../types/shell.types';

function ShellOptions() {
  return SHELL_TYPES.map(({ id, label, icon: Icon }) => ({
    id,
    label,
    Icon,
  }));
}
```

The exact import path depends on the consuming file's location. The important constraint is to import the shared catalog from the Types Shell module.

### Use the Label Map for Lightweight Display

```typescript
import { shellLabels, type ShellType } from '../types/shell.types';

function getShellLabel(shellType: ShellType): string {
  return shellLabels[shellType];
}
```

This avoids importing or traversing icon metadata when only text is required.

### Keep Runtime Behavior Separate

The `value` field identifies the spelling expected by an integration, but this module does not run the corresponding interpreter. A command runner should still apply its own platform, permission, availability, and safety checks before execution.

## Error Boundaries and External Data

The compile-time `ShellType` union protects TypeScript callers, but JavaScript and external data can still contain arbitrary strings. API responses, persisted settings, and URL parameters should be checked before indexing `SHELL_TYPES` or `shellLabels`.

A boundary validator should verify that an incoming value matches one of the canonical identifiers. After validation, downstream code can safely use the typed value and shared metadata. Invalid values should be handled by the owning feature rather than silently coerced into a different shell type.

## Testing Considerations

Tests for consumers of the Types Shell module should cover:

- All seven canonical identifiers are represented.
- Every catalog entry has a non-empty label and runtime value.
- Every catalog entry has an icon component.
- `shellLabels` returns the expected label for each identifier.
- Display labels remain independent from runtime values, especially `CMD` versus `Batch`.
- External or invalid strings do not bypass validation and become trusted `ShellType` values.
- Adding a shell type requires updates to both the catalog and label map.

The module is static and has no network, storage, timer, or side-effect behavior, so its direct tests can remain small and deterministic.

## Operational Characteristics

- **Execution model:** Synchronous module initialization.
- **State:** Immutable by convention; the exported arrays and objects should be treated as shared configuration.
- **I/O:** None.
- **Network dependencies:** None.
- **Rendering:** Delegated to imported React icon components.
- **Primary consumers:** Frontend selectors, script metadata views, command-related forms, and shell display utilities.
- **Change sensitivity:** High for UI consistency because the catalog is intended to be the single source of truth.

## Source Location

The implementation is located at `openframe-frontend-core/src/types/shell.types.ts`. Its icon dependencies are under `openframe-frontend-core/src/components/icons-v2-generated/brand-logos/`, and the shared icon prop type is imported from `openframe-frontend-core/src/types/icons`.
