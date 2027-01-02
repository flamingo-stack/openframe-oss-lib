# Platform Components

## Overview

The Platform Components module is a focused collection of reusable React and TypeScript building blocks in the OpenFrame frontend core library. It presents platform-specific metadata and actions consistently across script management, software inventory, vulnerability records, and integrated-tool views.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. It is intentionally presentation-oriented: components receive domain values through typed props, normalize or format those values where needed, and delegate shared behavior to existing design-system primitives, utility functions, icon components, and navigation shims.

The module contains six primary components and several exported prop contracts:

| Component | Primary Responsibility | Key Exported Contracts |
| --- | --- | --- |
| `CveLink` | Renders a CVE identifier as a secure external NIST NVD link | `CveLinkProps` |
| `ScriptArguments` | Edits script arguments as mutable key-value rows, including optional secrets | `ScriptArgument`, `ScriptArgumentsProps` |
| `ScriptInfoSection` | Presents script identity and metadata in a responsive information card | `ScriptAuthor`, `ScriptInfoSectionProps` |
| `ShellTypeBadge` | Displays a normalized shell type with an appropriate brand icon | `ShellIconConfig`, `ShellTypeBadgeProps` |
| `SoftwareInfo` | Displays software name, optional version, and optional vendor | `SoftwareInfoProps` |
| `SoftwareSourceBadge` | Maps Fleet MDM software sources to labels and platform/package icons | `SoftwareSourceBadgeProps` |
| `ToolBadge` | Displays, skeleton-loads, and optionally links an integrated tool | `ToolBadgeProps` |

## Architectural Position

Platform Components sits at the presentation boundary between platform data and OpenFrame's shared visual system. It does not own data fetching or persistence. Instead, callers provide values such as shell types, supported operating systems, software sources, tool identities, and script arguments.

```mermaid
flowchart LR
    DomainData["Platform and Inventory Data"] --> TypedProps["Typed Component Props"]
    TypedProps --> PlatformComponents["Platform Components"]
    PlatformComponents --> Formatting["Formatting and Normalization Utilities"]
    PlatformComponents --> DesignSystem["Buttons, Inputs, Labels, Icons, and Skeletons"]
    PlatformComponents --> Navigation["Link and Runtime Navigation Shims"]
    PlatformComponents --> RenderedUI["Consistent Platform UI"]
```

The module is consumed as part of the frontend core artifact rather than as an independently published package. Its components can therefore share the frontend core's icon library, design tokens, utility conventions, and runtime adapters.

## Component Relationships

The components divide into three practical groups:

1. **Script presentation and editing**: `ScriptArguments` edits input data, while `ScriptInfoSection` summarizes script metadata and `ShellTypeBadge` provides shell-specific visual identity.
2. **Software and vulnerability metadata**: `SoftwareInfo`, `SoftwareSourceBadge`, and `CveLink` display inventory fields and external references.
3. **Tool identity and navigation**: `ToolBadge` renders a tool mark and label, handles loading states, and optionally routes to a tool directory page.

```mermaid
flowchart TD
    ScriptGroup["Script Presentation"] --> ScriptArguments["ScriptArguments"]
    ScriptGroup --> ScriptInfo["ScriptInfoSection"]
    ScriptGroup --> ShellBadge["ShellTypeBadge"]
    InventoryGroup["Software and Vulnerability Metadata"] --> SoftwareInfo["SoftwareInfo"]
    InventoryGroup --> SourceBadge["SoftwareSourceBadge"]
    InventoryGroup --> CveLink["CveLink"]
    ToolGroup["Integrated Tool Identity"] --> ToolBadge["ToolBadge"]
    ScriptInfo --> ShellUtils["Shell and OS Formatting"]
    ShellBadge --> ShellUtils
    SourceBadge --> PlatformIcons["Platform and Package Icons"]
    ToolBadge --> ToolRegistry["Tool Registry and Tool Icons"]
```

## Cve Link

`CveLink` renders a supplied CVE identifier as an external link to the corresponding NIST National Vulnerability Database detail page. It adds an external-link icon and uses `noopener noreferrer` with a new-tab target to avoid exposing the opener relationship.

### Props

- `cveId`: Required vulnerability identifier. The value is interpolated into the NVD detail URL.
- `className`: Optional additional CSS classes merged with the component's default styles.

### Behavior

- The link destination is constructed as `https://nvd.nist.gov/vuln/detail/{cveId}`.
- The identifier remains visible as the link text.
- The external-link icon changes appearance on hover through the shared group styling.
- Navigation is performed through the frontend link shim, allowing the component to remain compatible with the host application environment.

The component assumes the caller supplies a valid CVE identifier. It does not validate or sanitize the identifier beyond embedding it in the destination path.

## Script Arguments

`ScriptArguments` is a controlled editor for script arguments. Each row contains a key input, a value input, and a delete action. The parent owns the array and receives updates through `onArgumentsChange`.

### Data Model

`ScriptArgument` contains:

- `id`: Stable row identifier used for React keys and update operations.
- `key`: Argument name or environment-variable name.
- `value`: Argument value. An empty value can represent a flag-style argument.
- `secret`: Optional marker indicating that the pair represents a secret.
- `hasStoredValue`: Optional marker indicating that a secret value exists on the server but is not returned to the client.

`ScriptArgumentsProps` also controls labels, disabled state, title presentation, styling, and whether a second button for adding secret arguments is shown.

### Update Flow

```mermaid
sequenceDiagram
    participant Parent as "Parent Form"
    participant Editor as "ScriptArguments"
    participant Input as "Key or Value Input"
    participant Callback as "onArgumentsChange"

    Parent->>Editor: Provide controlled arguments
    Editor->>Input: Render one row per argument
    Input->>Editor: Report edited key or value
    Editor->>Callback: Emit updated argument array
    Callback->>Parent: Replace form state
    Parent->>Editor: Re-render with new arguments
```

### Editing Rules

- Key changes update only the matching row by `id`.
- Value changes update only the matching row by `id`.
- Delete removes the matching row.
- Add creates a new row with a generated identifier and empty key and value.
- The optional secret-add action creates a row with `secret: true`.
- All mutations are no-ops when `onArgumentsChange` is not supplied, allowing the component to render without being editable.
- The entire editor and its controls can be disabled through `disabled`.

### Secret Handling

Stored secrets are deliberately represented by state rather than by a fake value. When an argument is marked as both secret and `hasStoredValue`, an empty `value` causes the field to show a masked placeholder. The mask is not placed in the input value, which prevents an unchanged secret from being submitted as if it were newly entered.

For stored secrets:

- The key is read-only because renaming would disconnect the server-side secret from its original key.
- The value input uses password semantics and `new-password` autocomplete behavior.
- Typing a replacement clears the masked-placeholder presentation and updates the controlled value.
- Deleting the row is the supported way to remove the old secret key before adding a new one.

## Script Information Section

`ScriptInfoSection` presents script metadata in a card with a headline, optional description, and detail cells for shell type, supported platforms, category, and author.

### Formatting

- `shellType` is passed to the shared shell-label formatter.
- Each supported platform is passed to the shared operating-system label formatter.
- An omitted or empty platform list is displayed as `All Platforms`.
- An author photo is rendered when `photoUrl` exists.
- When no photo is available, the component displays supplied initials or derives initials from the author's name.

### Responsive Layout

The details area uses a two-column layout on smaller viewports. Category and author information are placed in a second row at that size. At the large-content breakpoint, all four fields appear in a single row. The title and description remain in a separate header area.

```mermaid
flowchart TD
    ScriptData["Script Metadata"] --> Header["Headline and Description"]
    ScriptData --> ShellCell["Shell Type Cell"]
    ScriptData --> PlatformCell["Supported Platforms Cell"]
    ScriptData --> CategoryCell["Category Cell"]
    ScriptData --> AuthorCell["Author Cell"]
    ShellCell --> SmallLayout["Two-Column Responsive Layout"]
    PlatformCell --> SmallLayout
    CategoryCell --> SmallLayout
    AuthorCell --> SmallLayout
    SmallLayout --> LargeLayout["Four-Column Large Layout"]
```

The component is display-only. It does not provide callbacks for changing script metadata.

## Shell Type Badge

`ShellTypeBadge` combines a shell label and a shell-specific icon. It supports the shell values represented by the shared `ShellType` and `ShellTypeValues` definitions: PowerShell, CMD, Bash, Python, Nushell, Deno, and the generic shell type.

### Resolution Process

1. The incoming value is normalized to uppercase.
2. The normalized value is used to look up an icon configuration.
3. The shared shell formatter produces the human-readable label.
4. Unknown values fall back to the generic shell icon while still using the shared label formatter.
5. The component renders the icon and label in a compact horizontal layout.

The icon map is typed as a record of all supported shell types. This makes additions to the shared shell type union visible at compile time because the mapping must remain complete.

## Software Information

`SoftwareInfo` is a compact display component for inventory rows and detail panels. It always renders the software name and conditionally renders version and vendor information.

- `name` is required and is rendered as the primary value.
- `version` is rendered as a secondary surface badge when provided.
- `vendor` is rendered below the name when provided.
- `className` can extend or override layout styling through the shared class-name merger.

The component does not parse version strings or infer vendors. Those values remain under caller control.

## Software Source Badge

`SoftwareSourceBadge` maps Fleet MDM and osquery software source identifiers to a human-readable label and an icon family. The accepted `SoftwareSource` union covers application inventories, browser extensions, language ecosystems, operating-system package managers, and Windows software sources.

### Source Mapping Categories

| Source Category | Examples | Visual Treatment |
| --- | --- | --- |
| macOS applications and packages | `apps`, `homebrew_packages`, `pkg_packages` | macOS or package icon |
| Browser and editor extensions | `chrome_extensions`, `firefox_addons`, `safari_extensions`, `ie_extensions`, `vscode_extensions`, `atom_packages` | Package icon with source-specific label |
| Language packages | `npm_packages`, `python_packages` | Package icon |
| Linux package sources | `apt_sources`, `deb_packages`, `rpm_packages`, `yum_sources`, `portage_packages` | Linux icon |
| Windows sources | `chocolatey_packages`, `programs` | Windows icon |

The source configuration owns both the display label and icon. The component also includes a defensive fallback configuration for a runtime value outside the declared union, using the raw source value and a generic package icon.

## Tool Badge

`ToolBadge` is the most behavior-rich component in the module. It presents an integrated tool's mark and label in either an inline layout or a fixed-height chip. It also supports loading placeholders and two navigation modes.

### Tool Resolution

A built-in tool can be identified with `toolType`, allowing the component to obtain its label from the tool registry and its mark from `ToolIcon`. A caller can instead provide `label` and `icon` for a connector or package manager that is not part of the built-in registry. Explicit `label` and `icon` values take precedence over registry-derived values.

### Variants

- `inline`: A compact row intended for table cells and surrounding text.
- `chip`: A framed, fixed-height badge intended for card footers or groups of related tools.

The exported `TOOL_CHIP_HEIGHT` constant keeps the chip and its loading skeleton at the same height, helping layouts reserve stable space while tool data loads.

### Loading State

The component reads the shared loading scope. During loading it renders a variant-specific skeleton instead of the final mark and label. The skeleton preserves the main layout, icon presence, and approximate label width, reducing layout shift.

### Navigation Modes

- With `href` and `targetPlatform`, the badge uses `NavLinkAnchorViaRuntime`, which applies the host application's shared platform-navigation rule.
- With `href` but no `targetPlatform`, the badge uses an external-style link that opens in a new tab with `noopener noreferrer`.
- Without `href`, the badge renders as non-interactive content.

Both variants add focus-visible styling when linked. The component does not itself validate the destination or determine whether the target platform is mounted; those responsibilities remain with the host runtime.

```mermaid
flowchart TD
    ToolInput["Tool Type, Label, or Icon"] --> ResolveTool["Resolve Text and Mark"]
    ResolveTool --> LoadingCheck{{"Loading Scope Active?"}}
    LoadingCheck -->|"Yes"| Skeleton["Variant Skeleton"]
    LoadingCheck -->|"No"| LinkCheck{{"Navigation Target Provided?"}}
    LinkCheck -->|"Platform Target"| RuntimeLink["Runtime Navigation Link"]
    LinkCheck -->|"Href Only"| ExternalLink["New-Tab Link"]
    LinkCheck -->|"No Href"| PlainBadge["Plain Badge"]
    RuntimeLink --> Variant["Inline or Chip Layout"]
    ExternalLink --> Variant
    PlainBadge --> Variant
```

## Shared Dependencies And Boundaries

The module deliberately reuses shared infrastructure rather than duplicating application concerns:

| Dependency Area | Used By | Responsibility |
| --- | --- | --- |
| Class-name utility | All components | Merges caller classes with component defaults |
| Shell and operating-system formatters | `ShellTypeBadge`, `ScriptInfoSection` | Converts stored identifiers into display labels |
| Frontend link shims | `CveLink`, `ToolBadge` | Keeps link behavior compatible with the host framework |
| Generated brand and coding icons | Shell, software source, tool, and CVE components | Supplies consistent visual marks |
| UI primitives | `ScriptArguments` | Provides accessible inputs, labels, and buttons |
| Loading scope and skeletons | `ToolBadge` | Preserves layout while tool metadata is loading |
| Runtime navigation adapter | `ToolBadge` | Routes links through a host platform when applicable |

The components do not directly access APIs, databases, NATS, or browser storage. They are suitable for use by higher-level pages and feature modules that already own data loading, authorization, mutation, and routing policy.

## Integration Guidance

When integrating Platform Components:

1. Keep `ScriptArguments` controlled by passing the current array and handling `onArgumentsChange` in the parent.
2. Preserve stable `id` values for script argument rows across renders.
3. Treat an empty stored-secret value as an instruction to retain the server-side secret, not as a literal replacement value.
4. Pass canonical shell and software-source identifiers so the typed mappings produce the intended labels and icons.
5. Use `toolType` for registered tools and explicit `label` plus `icon` for content-defined tools.
6. Supply `targetPlatform` to `ToolBadge` only when the host has mounted the required runtime navigation support.
7. Use `href` on `CveLink` only through its `cveId` prop; the component owns the NVD URL construction.

## Source Organization

The implementation files are located under `openframe-frontend-core/src/components/platform/`:

- `CveLink.tsx`
- `ScriptArguments.tsx`
- `ScriptInfoSection.tsx`
- `ShellTypeBadge.tsx`
- `SoftwareInfo.tsx`
- `SoftwareSourceBadge.tsx`
- `ToolBadge.tsx`

Together, these files form a cohesive presentation layer for platform-facing records while relying on shared frontend-core contracts for types, formatting, icons, navigation, and loading behavior.
