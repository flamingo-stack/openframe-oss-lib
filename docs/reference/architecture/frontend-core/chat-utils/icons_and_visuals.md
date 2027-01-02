# Icons And Visuals

The Icons And Visuals module provides the named-icon boundary used by the frontend chat experience. It converts persisted icon names, platform identifiers, and curated picker choices into lazily loaded React icon components while preserving server-rendered SVG markup during hydration.

The module is implemented in two files:

- `openframe-frontend-core/src/components/chat/utils/icon-loading.tsx` contains icon references, lazy loading, caching, platform-mark conventions, and the `NamedIcon` and `PlatformMark` components.
- `openframe-frontend-core/src/components/chat/utils/icon-library.tsx` contains higher-level lookup helpers and the curated `ICON_OPTIONS` list used by the administrative slash-command picker.

## Purpose And Scope

Icons And Visuals separates **icon identity** from **icon rendering**:

- Application data stores a name or an `IconRef`, rather than importing a concrete SVG component.
- The generated icon set and Lucide icons are selected by name.
- Icon modules are loaded only when a browser-rendered icon needs them.
- Server-rendered icons remain visible while the browser loads or adopts the corresponding module.
- Brand marks and platform marks can preserve their own colors instead of inheriting a generic slot color.
- The admin picker exposes a curated, human-readable subset while the runtime can resolve the broader generated icon library.

This module is a frontend utility layer. It does not define the icon artwork, the icon-name tables, or the database schema that stores slash-command icon names. It consumes those contracts through generated icon metadata and named values.

## Architecture Overview

```mermaid
flowchart TD
    Data["Persisted Names And Platform Values"] --> Library["Icon Library Helpers"]
    Data --> Refs["IconRef Data"]
    Library --> Resolver["Icon Reference Resolution"]
    Refs --> Resolver
    Resolver --> Loading["Icon Loading Runtime"]
    Loading --> Generated["Generated Icon Set"]
    Loading --> Lucide["Lucide Dynamic Imports"]
    Loading --> Components["React Icon Components"]
    Components --> Chat["Chat Chips Rows Pickers And Platform Marks"]
```

### Module Responsibilities

| Area | Responsibility | Main API |
| --- | --- | --- |
| Named loading | Select and load generated or Lucide icons by name | `iconFromSet`, `setIcon`, `lucideIcon` |
| Reference rendering | Convert an `IconRef` into a component and apply mark behavior | `iconOf`, `requireIcon`, `NamedIcon` |
| Platform rendering | Select a platform mark or the house fallback | `platformMarkRef`, `PlatformMark` |
| Library lookup | Resolve design, brand, and optional icons for callers | `resolveIcon`, `findIcon`, `brandLogoForName` |
| Picker metadata | Describe the curated slash-command icon choices | `IconOption`, `ICON_OPTIONS` |
| Load coordination | Deduplicate requests, notify subscribers, and retry failures after a delay | `sharedTable`, `loadIcon`, `useSyncExternalStore` |

## Core Data Model

### Icon Ref

`IconRef` is the serializable description of an icon. It may identify either a generated-set export or a Lucide kebab-case name:

- `set` identifies a generated icon export, such as `OpenmspLogoIcon`.
- `lucide` identifies a Lucide icon, such as `megaphone`.
- `size` supplies a default size for the referenced mark.
- `color`, `secondaryColor`, and `tertiaryColor` describe mark colors.
- `ownColor` keeps a mark's stored color independent from the caller's color.
- `oneColor` applies one effective color to all parts of a multi-color mark.

An `IconRef` is intentionally data-first. Tables that contain references do not import every icon module. The component is resolved only when the reference is rendered.

### Icon Component

`IconComponent` is the generated icon component type based on `LoadedIconProps`. The loader additionally accepts SVG properties and mark-specific color fields. This allows a caller to use a common component contract even though the actual implementation may come from the generated set or Lucide.

### Mark Colors

`MarkColors` provides three optional channels:

- `color` for the primary mark color.
- `secondaryColor` for a second mark part.
- `tertiaryColor` for a third mark part.

When a mark has its own colors, `iconOf` wraps the loaded icon and controls which properties are forwarded. This prevents stored mark-only fields from becoming invalid SVG attributes and allows the wrapper to preserve the mark's intended palette.

### Icon Options

`IconOption` is the picker-facing shape:

- `key` is the kebab-case value stored as `icon_name`.
- `label` is the human-readable dropdown label.

`ICON_OPTIONS` is curated by domain, including brands, content, media, dates, places, communication, analytics, finance, security, people, devices, development, and general status. It is not an exhaustive list of all generated icons.

## Loading Architecture

The runtime has two independent icon sources:

1. The generated icon set, addressed by export name and described by `ICON_SET_NAMES`.
2. Lucide, addressed by kebab-case name and described by `LUCIDE_ICON_NAMES`.

The large loader tables are deliberately loaded dynamically. The name sets answer whether a requested name is known without importing the full loader table. The loader table is fetched when the first icon from that source must be loaded.

```mermaid
flowchart LR
    Request["Icon Name Or IconRef"] --> NameSet{{"Known Name?"}}
    NameSet -->|"No"| Missing["Undefined Or Null"]
    NameSet -->|"Generated Set"| SetTable["Shared Generated Loader Table"]
    NameSet -->|"Lucide"| LucideTable["Shared Lucide Loader Table"]
    SetTable --> Module["One Icon Module"]
    LucideTable --> Module
    Module --> Cache["Loaded Icon Cache"]
    Cache --> Render["Rendered Icon Component"]
```

### Per-Icon Caches

The loader maintains separate maps for distinct stages of loading:

- `icons` caches the stable wrapper component for each key.
- `loadedIcons` stores modules that have arrived.
- `iconLoads` stores in-flight promises so repeated renders do not request the same icon twice.
- `iconListeners` stores subscribers that need a redraw when a module arrives.
- `iconFailures` records failed loads and prevents immediate retry storms.
- `refIcons` caches the component produced for each serialized `IconRef`.

The effective cache key distinguishes icon sources. A generated icon uses `set:<exportName>`, while a Lucide icon uses `lucide:<name>`. This prevents an identically named value from colliding across sources.

### Shared Loader Tables

`sharedTable` wraps a table fetcher and returns one promise to all consumers. A successful table remains shared for the lifetime of the module. If the fetch fails, the rejected promise is forgotten so a later icon can make a fresh attempt rather than permanently poisoning all subsequent loads.

### Retry Behavior

An individual icon load failure is recorded for `ICON_RETRY_AFTER_MS`, which is 30 seconds. During that interval, a host re-render does not immediately start another request. After the interval, a later request can retry the icon. A successful load clears the failure timestamp.

## Hydration And Rendering Behavior

The loading component is designed around server-rendered SVG markup and browser hydration.

- On the server, `loadedOnDemand` uses a lazy component so the streaming render can wait for the icon module and emit complete SVG markup.
- In the browser, an SVG already drawn by the server is preserved while the icon module is being adopted.
- An icon first requested in the browser renders an empty SVG with the expected dimensions until its module arrives.
- The module does not suspend the surrounding browser tree while an icon loads.
- Once the module arrives, `useSyncExternalStore` observes the per-icon subscription and causes the wrapper to render the actual component.
- If props change before loading completes, the effect can request the icon so the placeholder catches up with the requested rendering.

This approach avoids layout movement and avoids discarding the server-rendered page because a small icon happened to be inside a suspense boundary.

```mermaid
sequenceDiagram
    participant Server as Server Render
    participant Browser as Browser Hydration
    participant Wrapper as Icon Wrapper
    participant Table as Loader Table
    participant Module as Icon Module

    Server->>Wrapper: Render named icon
    Wrapper->>Module: Resolve icon for server markup
    Module-->>Server: Return SVG component
    Server-->>Browser: Stream complete SVG markup
    Browser->>Wrapper: Adopt existing SVG
    Wrapper->>Wrapper: Preserve server markup
    Wrapper->>Table: Request only when browser loading is needed
    Table->>Module: Dynamically import icon module
    Module-->>Wrapper: Publish loaded component
    Wrapper-->>Browser: Redraw with actual icon component
```

## Resolution APIs

### `iconFromSet`

`iconFromSet(exportName)` checks `ICON_SET_NAMES`. It returns a stable, on-demand component when the generated set knows the export, or `undefined` when the name is not present.

### `setIcon`

`setIcon(exportName)` is the strict generated-set variant. It delegates to `iconFromSet` and throws when the generated set does not contain the requested export. Use it when the absence of an icon indicates a programming or generated-assets error.

### `lucideIcon`

`lucideIcon(name)` checks `LUCIDE_ICON_NAMES` and returns a lazy component for a known Lucide kebab-case name. Unknown names return `undefined` rather than throwing.

### `iconOf`

`iconOf(ref)` selects the generated icon first when `ref.set` is present and falls back to `ref.lucide` when there is no generated icon. It returns `null` when neither source resolves.

For plain references, the selected component is returned directly. For references with size or color semantics, `iconOf` creates a memoized wrapper that applies the reference's mark behavior. The serialized reference is the cache key, so equivalent references share the same wrapper.

### `requireIcon`

`requireIcon(ref)` is the strict form of `iconOf`. It throws with the reference name when no icon is available. `NamedIcon` uses this path because a caller that explicitly supplies an `IconRef` expects a drawable icon.

### `NamedIcon`

`NamedIcon` is the data-to-component bridge for server-oriented code. Callers provide an `IconRef` and normal loaded-icon properties. The component resolves the reference and renders it without requiring callers to import icon implementations.

## Library-Level Resolution

The higher-level helpers in `icon-library.tsx` provide policies for common chat UI needs.

### `resolveIcon`

`resolveIcon(iconName, opts)` always returns a component:

1. It chooses the `design` variant by default, or the `brand` variant when requested.
2. It asks `iconRefFor` for the appropriate reference.
3. It resolves that reference with `iconOf`.
4. If no icon resolves, it returns a fallback.

The brand fallback is the Lucide `file-text` icon. The design fallback is the generated `FileIcon`. This guarantees that chips, rows, and pickers do not become visually empty when a stored name has no mapping.

### `findIcon`

`findIcon(iconName)` resolves only the design set and returns `null` when no icon exists. It is intended for callers that want to render nothing rather than show a fallback glyph.

### `brandLogoForName`

`brandLogoForName(name)` delegates brand-name policy to `brandLogoRefForName`. It returns the brand component when a mapping exists and `null` otherwise.

The selection rules themselves live in `icon-refs`, not in this module. Icons And Visuals therefore acts as the rendering and loading boundary while name-to-reference policy remains centralized elsewhere.

## Platform Mark Convention

`platformMarkRef(platform)` derives a generated-set export name from the platform string:

1. The special value `universal` uses the Lucide `globe` icon.
2. The platform is converted to PascalCase, so a value such as `marketing-hub` becomes `MarketingHub`.
3. The generated set is checked for `<Stem>MarkIcon`.
4. If absent, `<Stem>LogoIcon` is checked.
5. If neither exists, the Flamingo house mark is used with the primary accent color.

`PlatformMark` renders that reference and adds `data-app-type` with the platform value. The attribute allows the surrounding platform palette to provide the platform-specific accent. A platform's own mark remains recognizable wherever it is displayed, including when it appears in a hub or cross-platform view.

```mermaid
flowchart TD
    Platform["Platform Name"] --> Universal{{"Universal Scope?"}}
    Universal -->|"Yes"| Globe["Lucide Globe"]
    Universal -->|"No"| Stem["Build PascalCase Stem"]
    Stem --> Mark{{"Stem Mark Exists?"}}
    Mark -->|"Yes"| MarkIcon["Generated Mark Icon"]
    Mark -->|"No"| Logo{{"Stem Logo Exists?"}}
    Logo -->|"Yes"| LogoIcon["Generated Logo Icon"]
    Logo -->|"No"| House["Flamingo House Mark"]
    Globe --> Palette["Apply Platform Palette Attribute"]
    MarkIcon --> Palette
    LogoIcon --> Palette
    House --> Palette
```

## Curated Picker Flow

The slash-command administration picker uses `ICON_OPTIONS` as a stable, readable list. Each option key is intended to be a value accepted by the icon reference policy and later resolved by `resolveIcon` in chat UI.

```mermaid
flowchart LR
    Admin["Admin Slash Command Editor"] --> Options["ICON_OPTIONS"]
    Options --> Choice["IconOption Key And Label"]
    Choice --> Store["Persist icon_name"]
    Store --> Chat["Chat Chip Or Autocomplete"]
    Chat --> Resolve["resolveIcon"]
    Resolve --> Draw["Named Icon With Fallback"]
```

The picker and chat deliberately share the same name vocabulary. This prevents a selection from appearing valid in the administrative UI but rendering a different fallback in the chat interface. Keys should remain kebab-case to match the `chat_admin_slash_commands.icon_name` convention.

## Failure And Fallback Semantics

| Situation | Behavior |
| --- | --- |
| Generated name is not in `ICON_SET_NAMES` | `iconFromSet` returns `undefined`; `setIcon` throws |
| Lucide name is not in `LUCIDE_ICON_NAMES` | `lucideIcon` returns `undefined` |
| `IconRef` names neither source | `iconOf` returns `null`; `requireIcon` throws |
| Brand or design name has no mapping | `resolveIcon` returns its variant-specific fallback |
| Optional design icon has no mapping | `findIcon` returns `null` |
| Platform has no mark or logo | `PlatformMark` uses the Flamingo house mark |
| Icon module fails to load | Failure is throttled for 30 seconds, then a later render may retry |
| Loader table fails | The shared table promise is cleared so a later request can retry |
| Icon first appears in the browser | A fixed-size empty SVG is shown until the module arrives |

## Integration Guidance

### Choosing An API

- Use `resolveIcon` for user-facing chat elements that must always display an icon.
- Use `findIcon` when the absence of a mapping should produce no visual output.
- Use `brandLogoForName` when the semantic intent is specifically a company or product logo.
- Use `NamedIcon` when the caller already owns an `IconRef` and wants data-driven rendering.
- Use `PlatformMark` for platform identity. Do not manually reconstruct the mark naming convention at call sites.
- Use `setIcon` only when a generated icon is required and missing data should fail loudly.
- Use `lucideIcon` for an optional direct Lucide lookup.

### Adding A Curated Picker Entry

When adding an entry to `ICON_OPTIONS`:

1. Choose a kebab-case key that the icon-reference policy can resolve.
2. Use a concise label suitable for a dropdown.
3. Keep the entry in the appropriate semantic section.
4. Confirm that the same key resolves through `resolveIcon` so the picker and chat do not drift.
5. Avoid treating the curated list as the complete generated icon catalog.

### Adding A Platform Mark

To give a platform its own mark, add the corresponding generated SVG using the generated-set naming convention. The runtime will prefer the `<Stem>MarkIcon` export and then the `<Stem>LogoIcon` export. No additional platform registry entry is required by `platformMarkRef`.

### Preserving Data-First Boundaries

Callers should pass icon names or `IconRef` values rather than importing generated icon modules directly. This keeps bundle loading demand-driven, allows server code to remain data-oriented, and centralizes fallback and color behavior in Icons And Visuals.

## Operational Considerations

### Bundle Size

The generated and Lucide loader tables are intentionally absent from the initial import path. The first icon from a source may fetch its table, but individual icon modules are still loaded by name. A page whose server-rendered icons are already adopted by the browser may avoid reading those tables altogether.

### Layout Stability

The browser placeholder uses the requested size or `ICON_DEFAULT_SIZE` of 24. This gives an icon a stable box while its module is in flight and prevents surrounding chat content from shifting when the SVG paths arrive.

### Hydration Safety

The implementation preserves server markup and uses `suppressHydrationWarning` for the browser placeholder. Any change to the server-versus-browser loading path should be tested against streamed rendering and hydration because icon loading occurs inside otherwise interactive chat surfaces.

### Color Safety

Mark-specific properties are not blindly forwarded as SVG attributes. `iconOf` determines whether a mark owns its color or should be reduced to one color, then forwards only the appropriate properties to the loaded component. Platform marks additionally receive `data-app-type` so palette styling can remain contextual.

## Testing Focus

Tests for this module should cover:

- Generated-set and Lucide name recognition.
- Stable component identity for repeated icon and reference lookups.
- Shared loader-table deduplication and retry after a failed table fetch.
- Per-icon request deduplication and the 30-second failure throttle.
- Server markup preservation and browser placeholder dimensions.
- Redraw notification when a dynamically loaded module arrives.
- Fallback behavior for `resolveIcon` and null behavior for `findIcon`.
- Mark color forwarding for `ownColor`, `oneColor`, and multi-color references.
- Platform mark, logo, universal globe, and house-mark fallback selection.
- Picker key compatibility with the icon-reference policy.

## Summary

Icons And Visuals is the frontend's data-driven icon boundary. `icon-loading.tsx` supplies lazy, cached, hydration-aware rendering for generated and Lucide icons, while `icon-library.tsx` supplies product-level lookup policies and the curated slash-command picker vocabulary. Together they provide consistent fallbacks, stable platform marks, controlled color behavior, and demand-driven loading across chat chips, rows, autocomplete controls, administrative pickers, and other visual surfaces.
