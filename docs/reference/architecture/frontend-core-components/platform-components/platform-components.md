# Platform Components

The Platform Components module is a focused part of the OpenFrame frontend component library. It provides reusable presentation components for platform-facing data: vulnerability identifiers, script metadata and arguments, shell types, installed software, software sources, and integrated tools.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. The repository graph records the current library publication as version `0.0.108`; the OpenFrame OSS Frontend consumes the package through the repository preview distribution described in the repository ecosystem metadata.

## Purpose and Scope

Platform Components standardizes how operational data is presented across tables, detail views, forms, and cards. The components are intentionally small and composable:

- `CveLink` turns a CVE identifier into a safe external link to the NIST National Vulnerability Database.
- `ScriptArguments` manages editable key-value arguments, including secret values that must remain masked.
- `ScriptInfoSection` presents script identity, shell, platform, category, and author metadata.
- `ShellTypeBadge` pairs a normalized shell label with a shell-specific icon.
- `SoftwareInfo` presents software name, vendor, and optional version information.
- `SoftwareSourceBadge` maps Fleet MDM and osquery source identifiers to readable labels and platform-aware icons.
- `ToolBadge` presents registered or custom OpenFrame tools as inline labels or fixed-height chips, with loading and navigation support.

The module does not own persistence, API calls, authorization, or domain orchestration. It receives display data through typed props and reports editable argument changes through a callback.

## Architecture Overview

Platform Components sits above shared frontend primitives and utility modules. Most components use the shared class-merging helper, while specialized components additionally consume shell, operating-system, tool, image, navigation, loading, and icon abstractions.

```mermaid
flowchart LR
    Consumers["Feature Views and Tables"] --> Platform["Platform Components"]
    Platform --> Presentation["Display and Form Components"]
    Platform --> Utilities["Shared Utilities"]
    Platform --> Primitives["UI Primitives"]
    Platform --> Icons["Generated Icons"]
    Platform --> Runtime["Navigation and Loading Runtime"]
    Utilities --> Labels["Shell, OS, Tool Labels"]
    Presentation --> Outputs["Consistent Platform Metadata"]
```

### Component Groups

| Group | Components | Primary Responsibility |
| --- | --- | --- |
| Security and external references | `CveLink` | Link vulnerability identifiers to NIST NVD with safe external-link behavior. |
| Script authoring | `ScriptArguments` | Edit normal arguments and environment-style secrets while preserving stored-secret semantics. |
| Script metadata | `ScriptInfoSection`, `ShellTypeBadge` | Summarize script identity and render shell-specific metadata. |
| Software inventory | `SoftwareInfo`, `SoftwareSourceBadge` | Display software identity and the source that reported or installed it. |
| Tool identity | `ToolBadge` | Render registered or custom integrated tools, including loading and navigation states. |

## Data Flow

The components are primarily presentational. Data enters through props, is normalized or mapped locally, and is emitted as markup. `ScriptArguments` is the only component with an editing callback.

```mermaid
flowchart TD
    Input["Domain Data or Form State"] --> Props["Typed Component Props"]
    Props --> Normalize["Normalize Labels and Select Visual Configuration"]
    Normalize --> Render["Render Accessible Platform UI"]
    Render --> User["User Interaction"]
    User --> Change["Argument Change Callback"]
    Change --> FormState["Parent Form State"]
    Render --> External["NIST or Platform Navigation"]
```

## Component Reference

### CveLink

Source: [CveLink.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/CveLink.tsx)

`CveLink` accepts a required `cveId` and an optional `className`. It constructs the NIST NVD detail URL from the identifier and renders the identifier with an external-link icon. The link opens in a new tab and sets `rel="noopener noreferrer"` to prevent the destination from receiving the opener context.

The component uses the shared `cn` helper so consumers can add styling without replacing the component's baseline layout and hover styles. The CVE value is displayed as supplied; callers should provide a correctly formatted identifier such as `CVE-2024-1234`.

```tsx
<CveLink cveId="CVE-2024-1234" />
```

### ScriptArguments

Source: [ScriptArguments.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ScriptArguments.tsx)

`ScriptArguments` renders an editable list of `ScriptArgument` records. Each row contains a key input, a value input, and a delete button. The component is controlled: the parent owns the array and receives updates through `onArgumentsChange`.

#### Argument Model

`ScriptArgument` contains:

- `id`: stable row identity used for updates and React keys.
- `key`: argument name or environment-variable name.
- `value`: argument value; an empty value can represent a flag argument.
- `secret`: marks the pair as secret and changes the value field to password input behavior.
- `hasStoredValue`: indicates that the server has a secret value that is deliberately not returned.

The stored-secret behavior is important. A stored secret is represented by an empty `value` and a placeholder mask, rather than by putting the mask into the controlled value. This lets the parent distinguish “keep the existing secret” from “replace the secret with a typed value.” Stored secret keys are read-only because renaming the key could detach the existing secret from its intended name.

The component supports:

- Adding ordinary key-value arguments.
- Optionally adding secret arguments when `addSecretButtonLabel` is supplied.
- Editing keys and values.
- Removing rows.
- Disabling all controls through `disabled`.
- Customizing labels, placeholders, title scale, and styling.

New rows receive a generated identifier from the shared `randomId` utility. Secret inputs use `autoComplete="new-password"` to reduce unwanted password-manager autofill.

```tsx
<ScriptArguments
  titleLabel="Environment Variables"
  arguments={[
    { id: 'port', key: 'PORT', value: '3000' },
    { id: 'token', key: 'API_TOKEN', value: '', secret: true, hasStoredValue: true },
  ]}
  addSecretButtonLabel="Add Secret"
  onArgumentsChange={nextArguments => setArguments(nextArguments)}
/>
```

### ScriptInfoSection

Source: [ScriptInfoSection.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ScriptInfoSection.tsx)

`ScriptInfoSection` displays a script header and a responsive metadata grid. Its required data is `headline` and `category`; shell type, supported platforms, and author information are optional.

The component delegates label conversion to shared utilities:

- `getShellLabel` converts shell identifiers into display labels.
- `getOSLabel` converts platform identifiers such as `windows`, `darwin`, and `linux` into human-readable names.
- An empty or missing platform list displays `All Platforms`.
- An author photo is displayed when available; otherwise, supplied initials or initials derived from the name are used.

On smaller layouts, metadata is presented as two rows of two cells. At the desktop breakpoint, the cells become a four-column row. Category and author cells are rendered in the appropriate responsive layout rather than duplicated in the visible layout at the same breakpoint.

```tsx
<ScriptInfoSection
  headline="System Backup Script"
  subheadline="Creates a managed backup of important system files."
  shellType="BASH"
  supportedPlatforms={['linux']}
  category="System Maintenance"
  author={{ name: 'OpenFrame Automation' }}
/>
```

### ShellTypeBadge

Source: [ShellTypeBadge.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ShellTypeBadge.tsx)

`ShellTypeBadge` renders a shell icon and a readable shell label. It accepts a typed `ShellType`, normalizes the incoming value to uppercase, and selects an icon from a complete `Record<ShellType, ShellIconConfig>` mapping.

The supported shell mappings are PowerShell, CMD, Bash, Python, Nushell, Deno, and the generic Shell type. Unknown runtime values use the generic shell icon as a fallback while still passing the normalized value to `getShellLabel`.

The typed map makes additions explicit: adding a new shell type requires updating the icon configuration rather than silently leaving a type unrepresented. Consumers can customize the wrapper and icon classes independently.

```tsx
<ShellTypeBadge shellType="PYTHON" />
```

### SoftwareInfo

Source: [SoftwareInfo.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/SoftwareInfo.tsx)

`SoftwareInfo` presents a required software `name`, with optional `version` and `vendor` values. The version is rendered as a compact secondary badge beside the name, while the vendor appears below it. This makes the component suitable for inventory rows where the software identity is primary and package metadata is secondary.

```tsx
<SoftwareInfo name="Visual Studio Code" vendor="Microsoft" version="1.96.0" />
```

### SoftwareSourceBadge

Source: [SoftwareSourceBadge.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/SoftwareSourceBadge.tsx)

`SoftwareSourceBadge` translates a closed set of Fleet MDM and osquery software-source identifiers into a label and icon. The `SoftwareSource` union covers application stores, browser extensions, language package managers, Linux package systems, Windows software, and macOS package formats.

The source mapping groups sources by presentation family:

- macOS sources use a macOS icon where the source is an application or Homebrew package.
- Linux package sources use a Linux icon for APT, DEB, RPM, YUM, and Portage.
- Windows sources use a Windows icon for Chocolatey and installed programs.
- Browser, language, and generic package sources use the package icon.

The component retains a defensive fallback for runtime values outside the TypeScript union, displaying the raw source with a generic package icon. This is useful when data comes from an evolving inventory service.

```tsx
<SoftwareSourceBadge source="python_packages" />
```

### ToolBadge

Source: [ToolBadge.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ToolBadge.tsx)

`ToolBadge` represents an integrated tool in either `inline` or `chip` form. A built-in tool can be supplied through `toolType`, which obtains its label and mark from shared tool utilities and the tool registry. A non-registry tool can instead provide a custom `label` and `icon`.

The component supports three important presentation states:

1. **Inline mode**: a compact mark and label for table cells or surrounding text.
2. **Chip mode**: a fixed-height, bordered badge for card footers and “built on” tool lists.
3. **Loading mode**: a matching skeleton layout supplied by the shared loading scope.

Navigation behavior is selected from the available props:

- With `href` and `targetPlatform`, navigation uses `NavLinkAnchorViaRuntime`, allowing the host's shared navigation rule to resolve the destination.
- With `href` alone, navigation uses an external link that opens in a new tab.
- Without `href`, the badge is rendered as non-link content.

`TOOL_CHIP_HEIGHT` is exported as `2rem` so parent layouts can reserve stable space for chip rows. Custom icons are supported through `icon`, while `iconClassName` customizes registry-derived marks.

```tsx
<ToolBadge
  toolType={registeredToolType}
  variant="chip"
  href={toolDirectoryUrl}
  targetPlatform={targetPlatform}
/>
```

## Accessibility and Safety Considerations

- External destinations opened in a new tab use `noopener noreferrer`.
- Interactive argument controls use native inputs and buttons with labels, including an explicit delete-button accessible name.
- Secret values are rendered as password inputs and are not replaced with a fake mask in controlled state.
- Stored secret keys are read-only to preserve the server-side key-to-secret relationship.
- Tool links expose focus-visible styles for keyboard navigation.
- Author images include meaningful alternative text derived from the author name.
- Labels and icons are kept separate so visual marks do not need to carry the complete meaning alone.

## Extension Guidelines

When adding a platform component:

1. Keep domain data in typed props and avoid embedding API or persistence behavior in the component.
2. Reuse existing label utilities for shell, operating-system, and tool names.
3. Add explicit configuration entries for closed unions such as shell and software-source types.
4. Preserve loading dimensions when introducing asynchronous registry-backed content.
5. Keep secret values out of rendered controlled values unless the user has explicitly typed a replacement.
6. Provide keyboard focus behavior and accessible names for new interactive elements.
7. Add the component under `openframe-frontend-core/src/components/platform` and export its public prop types through the package's normal frontend entry points.

## Integration Context

Platform Components is one of the frontend-facing areas within OpenFrame OSS Library. It complements the broader frontend component, schema, context, hook, and utility modules in the repository. It also consumes shared frontend primitives rather than duplicating button, input, image, loading, icon, and navigation implementations.

At the repository level, the library publishes many Maven artifacts alongside the frontend package. This module specifically belongs to the npm artifact `@flamingo-stack/openframe-frontend-core`; the Java, Rust, and service-core artifacts listed in the repository ecosystem metadata are separate publication surfaces and are not direct dependencies of these React components.

## Source Files

- [CveLink.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/CveLink.tsx)
- [ScriptArguments.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ScriptArguments.tsx)
- [ScriptInfoSection.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ScriptInfoSection.tsx)
- [ShellTypeBadge.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ShellTypeBadge.tsx)
- [SoftwareInfo.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/SoftwareInfo.tsx)
- [SoftwareSourceBadge.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/SoftwareSourceBadge.tsx)
- [ToolBadge.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/platform/ToolBadge.tsx)
