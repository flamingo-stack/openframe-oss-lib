# Types Navigation

The Types Navigation module defines the shared TypeScript contracts for OpenFrame's web navigation surfaces. It provides serializable site-navigation models for headers, mega menus, mobile menus, footers, and calls to action, together with interactive sidebar contracts for desktop, tablet, mobile, and responsive drawer experiences.

The module is part of the `@flamingo-stack/openframe-frontend-core` library. Its source is `openframe-frontend-core/src/types/navigation.ts`. The module contains type declarations only: rendering, routing, persistence, and event handling are implemented by consuming components and host applications.

## Module Responsibilities

The Types Navigation module establishes a common vocabulary for two related navigation systems:

- **Site navigation** describes public or marketing-facing navigation as plain, serializable data.
- **Sidebar navigation** describes authenticated application navigation, including active-state matching, responsive behavior, loading placeholders, grouping, slots, resizing, and collapse behavior.
- **Generic navigation items** support reusable sliding-sidebar components that need lightweight React-aware items.
- **User presentation data** provides the identity fields needed by a unified sidebar account area.

The module intentionally separates data that can be resolved on the server from behavior that belongs to the client. Site navigation is serializable and contains no functions or React elements. Application sidebar types can contain React nodes and callbacks because they describe a live interactive component boundary.

## Architecture Overview

```mermaid
flowchart LR
    Resolver["Server Navigation Resolver"] --> SiteNav["SiteNav Model"]
    SiteNav --> Header["Site Header"]
    SiteNav --> MegaMenu["Mega Menus"]
    SiteNav --> MobileNav["Mobile Navigation Sheet"]
    SiteNav --> Footer["Site Footer"]
    Host["Application Host"] --> SidebarConfig["NavigationSidebarConfig"]
    SidebarConfig --> Sidebar["Navigation Sidebar"]
    SidebarConfig --> MobileSidebar["Mobile Burger Menu"]
    Sidebar --> Slots["Host Slots"]
    Sidebar --> Match["Active-State Matching"]
    Sidebar --> Responsive["Responsive Layout State"]
    UnifiedUser["UnifiedSidebarUser"] --> Sidebar
```

## Type Families

### Site Navigation Types

`SiteNav` is the root model for a platform's public navigation. It contains the primary menus, optional mobile-specific menus, footer columns, authentication links, the primary call to action, legal information, and brand metadata.

The model is designed around a single declaration of each link. A `NavLink` can be reused in menus, the footer, sign-in controls, closing bands, and brand areas. This prevents the header, mobile menu, and footer from drifting when a label or destination changes.

The main site-navigation relationships are:

```mermaid
flowchart TD
    SiteNav["SiteNav"] --> Menus["NavMenu[]"]
    SiteNav --> MobileMenus["Optional Mobile NavMenu[]"]
    SiteNav --> FooterColumns["NavGroup[] Footer Columns"]
    SiteNav --> SignIn["Optional NavLink"]
    SiteNav --> Cta["Primary CTA"]
    SiteNav --> Legal["Legal Metadata"]
    SiteNav --> Brand["Brand Metadata"]
    NavMenu["NavMenu"] --> Columns["NavGroup[] Columns"]
    NavMenu --> SideLinks["NavLink[] Side Links"]
    NavMenu --> Features["NavFeature[]"]
    NavGroup["NavGroup"] --> Links["NavLink[]"]
    NavFeature["NavFeature"] --> CaseStudy["CaseStudyCardData"]
```

#### `NavLink`

`NavLink` is the reusable, serializable representation of a destination. Its fields cover:

- Stable identity through `id`.
- Display text through `label`.
- Internal paths, anchored paths, or absolute URLs through `href`.
- Optional descriptions for mega-menu and mobile-sheet supporting text.
- Optional named icons or server-configured icon objects.
- Optional product provenance through `builtOn`.
- Resolver-provided counts and host-provided live badge keys.
- A resolver-owned `external` flag indicating that the destination leaves the site.

The `external` field is explicitly derived by the resolver rather than supplied by configuration. This keeps URL classification consistent across rendering surfaces.

#### `NavGroup`

`NavGroup` organizes links under an optional title. It is used for menu columns, footer columns, and other grouped site-navigation presentations.

#### `NavMenu`

`NavMenu` represents either a plain link or a menu. A menu with only `href` behaves as a direct navigation item. A menu with one column behaves as a list, while multiple columns form a mega menu. Optional side links, a side title, featured case-study cards, social links, and path-prefix matching extend the menu without changing its basic shape.

The `match` field contains path prefixes used to identify the current site section. This is a presentation-level section match and is distinct from the more expressive query-aware matching used by application sidebars.

#### `NavFeature`

`NavFeature` associates a navigation destination with a `CaseStudyCardData` record. The navigation layer owns placement and linking, while the shared case-study card owns the detailed feature presentation.

#### `SiteNavPrimaryCta`

`SiteNavPrimaryCta` supports standard calls to action such as `trial`, `waitlist`, and `none`, as well as a custom label and destination. This gives a host a constrained common vocabulary while preserving an escape hatch for a site-specific CTA.

### Generic Navigation Types

`NavigationItem` is a lightweight, React-aware item model for reusable navigation components. It supports nested children, optional icons, badges, active state, click handlers, and a fully custom `element`.

`SlidingSidebarConfig` wraps these items with the state and layout controls required by a sliding sidebar:

- `isOpen` and `onClose` control visibility.
- `position` selects the left or right edge.
- `footer` adds arbitrary footer content.
- `className` permits host-level styling extensions.

This family is intentionally less opinionated than `NavigationSidebarConfig`. It is suitable when a component needs a simple open or close drawer rather than the responsive application-sidebar state machine.

### Application Sidebar Types

`NavigationSidebarConfig` is the central contract for the application sidebar. It combines navigation entries with responsive layout, state persistence, active matching, loading behavior, slots, and accessibility-oriented rendering decisions.

```mermaid
flowchart TD
    Config["NavigationSidebarConfig"] --> Items["NavigationSidebarItem[]"]
    Items --> Children["Optional One-Level Children"]
    Config --> Loading["Loading Placeholder Configuration"]
    Config --> Active["currentPath and Match Rules"]
    Config --> Layout["Responsive and Width Options"]
    Config --> Slots["Top, Section, and Footer Slots"]
    Config --> Groups["flat, grouped, or sectioned Variants"]
    Config --> Persistence["Collapse, Width, and Group Persistence"]
    Config --> Controls["Reveal and Dismiss Signals"]
```

#### `NavigationSidebarItem`

`NavigationSidebarItem` describes an application entry. It includes:

- A stable `id`, visible `label`, and required React `icon`.
- An optional `path` used for navigation and, when no explicit `match` exists, active-state resolution.
- Optional unread counts and short badges such as `Beta`.
- Explicit `isActive` control for hosts that already know the active entry.
- Declarative or functional `match` rules for hosts that want the sidebar to derive active state.
- Optional click behavior.
- One-level `children` for grouped or sectioned presentations.
- A `section` marker that separates primary and secondary entries.

The flat variant ignores `children`, while grouped and sectioned variants interpret them as hierarchy.

#### Sidebar Variants

The `variant` field selects the visual and interaction model:

- **`flat`**: the original layout, with each entry rendered as a 56-pixel row and child entries ignored.
- **`grouped`**: entries with children become expandable groups. A group uses a parent row and a bordered child card. Only one group is open by default, unless multi-group mode is enabled.
- **`sectioned`**: each entry with children becomes its own section with a category row, fold state, and child rows.

The `groupMode` and `groupsStorageKey` options refine grouped behavior. Single mode limits the open set to one group; multi mode persists independently opened groups when a storage key is supplied.

### Active-State Matching

The sidebar supports progressively more expressive active-state strategies. An explicit `isActive` value always wins. Otherwise, the sidebar uses `match`, or falls back to the item's `path` when `currentPath` is available.

```mermaid
flowchart TD
    Location["currentPath"] --> Parse["Parse Pathname and Query"]
    Parse --> Explicit["Explicit isActive?"]
    Explicit -->|"Yes"| Result["Use Host Decision"]
    Explicit -->|"No"| Rule["Evaluate match or path"]
    Rule --> Function["Function Rule"]
    Rule --> Declarative["String or Object Rule"]
    Function --> Result
    Declarative --> Specificity["Rank Path Segments and Query Constraints"]
    Specificity --> Result
```

`NavigationSidebarMatch` accepts four forms:

- A URL-like string, such as `/monitoring?tab=policies`.
- A `NavigationSidebarMatchRule` object.
- An array of strings or rule objects, where any matching rule qualifies.
- A function receiving `NavigationSidebarLocation` and returning a boolean.

`NavigationSidebarMatchRule` provides segment-aware path matching and optional query constraints. A path such as `/scripts` matches `/scripts` and `/scripts/details`, but not `/scriptsx`. The `exact` flag limits a rule to the pathname itself. Query values can be required, required to be absent with `null`, or selected from an array of alternatives.

When multiple declarative entries match, the most specific rule wins: more path segments are preferred first, followed by more query constraints. A function rule outranks declarative rules because it represents the host's final decision.

### Responsive Sidebar State

`NavigationSidebarConfig` models several surfaces without requiring the host to duplicate state logic:

- A desktop sidebar can be expanded or minimized to a 56-pixel rail.
- A tablet overlay can open above content with a scrim and close on Escape, outside clicks, or selection.
- A drawer mode can remove the sidebar from document flow until revealed.
- A mobile burger menu renders the navigation at full width below the mobile breakpoint.
- `desktopFromMd` can select desktop behavior from the medium breakpoint upward.
- `side` supports left or right placement and mirrors the overlay and resize affordances.

The `collapsed` and `onCollapsedChange` pair makes desktop collapse controlled. If omitted, the component can use its persisted preference. `revealSignal` and `dismissSignal` are change-based commands: changing their numeric values requests a reveal or dismissal without requiring the host to know the sidebar's internal state.

```mermaid
stateDiagram-v2
    [*] --> Minimized
    Minimized --> Expanded: Toggle or reveal signal
    Expanded --> Minimized: Collapse toggle
    Minimized --> OverlayOpen: Tablet reveal
    Expanded --> OverlayOpen: Overlay mode
    OverlayOpen --> Minimized: Escape, outside click, dismiss signal, or pick
    OverlayOpen --> Expanded: Close overlay and restore desktop state
    Expanded --> DrawerOpen: Drawer reveal
    DrawerOpen --> Minimized: Drawer dismiss
```

### Width and Resizing

`expandedWidth` controls the expanded sidebar width for grouped and sectioned variants. Widths at or below 140 pixels are raised to 141 pixels so the component can reliably switch to its expanded row layout. The flat variant retains its fixed behavior.

`NavigationSidebarResizeConfig` adds user resizing on desktop:

- `minWidth` and `maxWidth` constrain the drag and keyboard range.
- `minContentWidth` preserves room for adjacent page content.
- `storageKey` persists a chosen width and allows a host to seed the same value before first paint.

The resize configuration does not make the minimized rail resizable. A double click restores the default width, while keyboard controls can use arrows, Home, and End.

### Slots And Host-Owned Content

The sidebar exposes three slot concepts:

- `topSlot` renders host content above primary navigation, such as an update action.
- `sectionSlot` renders content below the navigation tree, such as chat history.
- `footerSlot` renders content above the collapse control, such as an account row.

A slot can be a static React node or a function receiving `NavigationSidebarSlotState`. The function form is important because the sidebar owns the resolved minimized and drawer state. Hosts do not need to reconstruct that state from breakpoints, persisted preferences, or overlay status.

`sectionDivider` controls the visual boundary before the section slot, and `sectionFill` allows the section to consume spare sidebar height. `footerInset` controls whether the footer slot receives the default inset. `toggle` selects a row toggle, an icon toggle, or no built-in toggle.

`NavigationSidebarSlotState` reports:

- `minimized`, indicating the sidebar's current visual state.
- `inDrawer`, indicating that the content is rendered in the mobile burger menu.
- An optional `toggle` callback for hosts that draw their own collapse control.

### Loading Placeholders

The `loading` flag lets a host render geometry-preserving placeholder rows while permissions, tenant configuration, feature flags, or server navigation data are unresolved. This prevents the sidebar from shifting as entries appear and avoids displaying entries that may ultimately be hidden.

`loadingRows` controls the expected shape:

- `primary` sets the primary placeholder count.
- `secondary` sets the secondary placeholder count.
- `sections` describes section IDs and row counts for the sectioned variant.

Section IDs correspond to loaded section IDs so persisted fold state can be applied consistently during loading and after handoff. The `topSlot` remains available during loading because host-owned actions are independent of navigation resolution.

### User Identity

`UnifiedSidebarUser` supplies optional account information for a unified sidebar presentation:

- `name`
- `email`
- `avatarUrl`
- `role`

The type contains display data only. Account menus, authentication behavior, and profile navigation remain responsibilities of the consuming application.

## Data and Interaction Flows

### Site Navigation Resolution Flow

```mermaid
sequenceDiagram
    participant Resolver as Server Resolver
    participant Model as SiteNav Model
    participant Header as Site Header
    participant Mobile as Mobile Sheet
    participant Footer as Site Footer
    Resolver->>Model: Build serializable menus and links
    Model-->>Header: Render shared NavLink records
    Model-->>Mobile: Render mobileMenus or menus
    Model-->>Footer: Render footerColumns and brand data
    Header-->>Model: Use match and external metadata
    Mobile-->>Model: Use descriptions and menu grouping
```

The resolver is the source of truth for serializable site navigation. Client components consume the resulting model and do not need to reconstruct menu relationships independently.

### Sidebar Navigation Flow

```mermaid
sequenceDiagram
    participant Host as Application Host
    participant Sidebar as Navigation Sidebar
    participant Location as Current Location
    participant Storage as Browser Storage
    Host->>Sidebar: Provide config and items
    Sidebar->>Location: Read current path and query
    Location-->>Sidebar: Return NavigationSidebarLocation
    Sidebar->>Sidebar: Resolve active item and presentation variant
    Sidebar->>Storage: Read persisted collapse, width, or group state
    Storage-->>Sidebar: Return stored preferences when available
    Sidebar-->>Host: Invoke slot render functions with sidebar state
    Host-->>Sidebar: Return host-owned slot content
    Sidebar-->>Host: Notify navigation or collapse callbacks
```

## Design Invariants

The types encode several important invariants for maintainers:

1. **Serializable site models remain behavior-free.** `SiteNav` and its nested site types contain plain data only.
2. **Links are declared once and reused.** Shared `NavLink` records keep header, mobile, and footer destinations synchronized.
3. **Explicit active state has priority.** A supplied `isActive` value is not overridden by an inferred rule.
4. **Path matching is segment-aware.** Prefix matching must not treat `/scriptsx` as a child of `/scripts`.
5. **Host slots use component-owned state.** Slot render functions receive the sidebar's resolved state instead of relying on host breakpoint calculations.
6. **Loading preserves layout.** Placeholder counts and section IDs are intended to match the eventual navigation geometry.
7. **Responsive surfaces share one configuration.** Desktop, tablet, drawer, and mobile behavior are represented by one `NavigationSidebarConfig`.
8. **Persistence is opt-in by key.** Width and group choices persist only when the corresponding storage key is supplied; collapse persistence follows the component's uncontrolled behavior.
9. **Hierarchy is intentionally shallow.** Sidebar groups support one level of children, keeping the interaction and active-group model predictable.

## Integration Guidance

When defining public site navigation, start with `NavLink` records, compose them into `NavGroup` and `NavMenu` values, and expose them through `SiteNav`. Use `mobileMenus` only when the mobile information architecture differs from the desktop menu structure.

When defining application navigation, use `NavigationSidebarItem` and provide `currentPath` when the sidebar should derive active state. Prefer an explicit `match` rule for query-sensitive pages. Use a function match only when the host needs logic that cannot be represented by path and query constraints.

Choose the sidebar variant based on information architecture rather than screen size:

- Use `flat` for a simple, ungrouped application.
- Use `grouped` when related entries should open as interactive clusters.
- Use `sectioned` when categories should remain visible and independently foldable.

Use `loadingRows` when navigation depends on asynchronous permissions, flags, or tenant settings. Use slots for host content that belongs visually near the sidebar but is not itself a navigation entry.

## Package and Consumers

The module is published as part of the `@flamingo-stack/openframe-frontend-core` npm package at version `0.0.108` in the repository ecosystem metadata. The OpenFrame OSS Frontend consumes this package through a package preview URL, and the module is therefore a cross-repository contract. Changes to exported names, field semantics, matching precedence, or serializability can affect downstream applications.

The source file currently contains 18 exported navigation-related types and interfaces:

- `NavigationItem`
- `NavLink`
- `NavGroup`
- `NavFeature`
- `NavMenu`
- `SiteNavPrimaryCta`
- `SiteNav`
- `SlidingSidebarConfig`
- `NavigationSidebarResizeConfig`
- `NavigationSidebarConfig`
- `NavigationSidebarSlotState`
- `NavigationSidebarSlot`
- `NavigationSidebarLocation`
- `NavigationSidebarMatchRule`
- `NavigationSidebarMatch`
- `NavigationSidebarLoadingSection`
- `NavigationSidebarItem`
- `UnifiedSidebarUser`

The list includes the type alias and interface exports defined in the source; the sidebar contracts are the primary integration surface for application navigation.

## Maintenance Considerations

Treat this module as a compatibility boundary rather than an internal collection of convenience types. Before changing an exported field:

- Check every navigation renderer that consumes the field.
- Preserve serializability for `SiteNav` and all of its nested values.
- Keep active-state precedence and specificity behavior documented and stable.
- Consider mobile, tablet overlay, desktop, and drawer behavior together.
- Preserve loading geometry when changing sidebar row or section behavior.
- Consider persisted storage keys and pre-paint width or collapse seeding.
- Verify downstream frontend consumers before removing or renaming public types.
