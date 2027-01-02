# Types Navigation

The Types Navigation module defines the shared TypeScript contracts for OpenFrame navigation. It covers two related navigation models:

- **Site navigation**, a serializable description of headers, mega menus, mobile menus, footers, calls to action, legal links, social links, and brand metadata.
- **Application navigation**, a React-aware sidebar model with active-route matching, grouped or sectioned entries, responsive overlays, loading placeholders, slots, collapse behavior, and persisted sizing.

The module is a type boundary rather than a renderer. Server-side resolvers can construct `SiteNav` data, while client-side components consume the contracts to render consistent desktop, mobile, and footer experiences.

## Module Responsibilities

The module centralizes navigation vocabulary so that navigation producers and navigation surfaces agree on:

1. The shape and identity of links, groups, menus, and featured content.
2. The rules used to determine the active application route.
3. Responsive sidebar state, including minimized rails, overlays, drawers, and mobile menus.
4. Extension points for host-owned content such as account controls, chat history, update actions, and custom footer content.
5. Loading and persistence contracts that prevent layout shifts when navigation depends on permissions, tenant configuration, or feature flags.

It intentionally contains no fetching, route mutation, persistence implementation, or rendering logic.

## Type Families

```mermaid
flowchart TD
    Root["Types Navigation"] --> Site["Site Navigation"]
    Root --> Sidebar["Application Sidebar"]
    Site --> Menu["NavMenu and NavGroup"]
    Menu --> Link["NavLink"]
    Menu --> Feature["NavFeature"]
    Site --> SiteModel["SiteNav"]
    Sidebar --> Item["NavigationSidebarItem"]
    Sidebar --> Match["NavigationSidebarMatch"]
    Sidebar --> Config["NavigationSidebarConfig"]
    Config --> Slot["NavigationSidebarSlot"]
    Config --> Resize["NavigationSidebarResizeConfig"]
    Config --> Loading["NavigationSidebarLoadingSection"]
```

### Site Navigation Types

| Type | Purpose |
| --- | --- |
| `NavLink` | Serializable link metadata shared by menus, footers, legal areas, and calls to action. |
| `NavGroup` | A titled or untitled list of `NavLink` values. |
| `NavFeature` | A featured customer story link backed by `CaseStudyCardData`. |
| `NavMenu` | A top-level menu that may be a plain link, a column-based menu, or a mega menu. |
| `SiteNavPrimaryCta` | The primary action: `trial`, `waitlist`, `none`, or a custom label and URL. |
| `SiteNav` | The complete serializable site navigation model. |

### Application Navigation Types

| Type | Purpose |
| --- | --- |
| `NavigationItem` | General-purpose hierarchical navigation item for simpler navigation components. |
| `SlidingSidebarConfig` | Open/close and placement configuration for a sliding sidebar. |
| `NavigationSidebarItem` | A sidebar entry with icon, path, badge, active state, matching, and optional children. |
| `NavigationSidebarConfig` | Full configuration for the responsive application sidebar. |
| `NavigationSidebarMatch` | Declarative or functional active-route matching. |
| `NavigationSidebarMatchRule` | Segment-aware path and query matching rule. |
| `NavigationSidebarLocation` | Normalized pathname and parsed query parameters supplied to a matcher. |
| `NavigationSidebarSlot` | Static node or state-aware render function for host content. |
| `NavigationSidebarSlotState` | Sidebar placement and collapse state passed to slot render functions. |
| `NavigationSidebarResizeConfig` | Bounds and persistence settings for user-controlled sidebar width. |
| `NavigationSidebarLoadingSection` | Placeholder row count for a sectioned loading state. |
| `UnifiedSidebarUser` | Optional user identity data for a unified sidebar account area. |

## Site Navigation Model

`SiteNav` is designed to be plain data. It contains no callbacks or React nodes, which makes it suitable for server resolution, serialization, caching, and reuse by multiple surfaces.

```mermaid
flowchart LR
    Resolver["Server Resolver"] --> Model["SiteNav"]
    Model --> Header["Site Header"]
    Model --> Mobile["Mobile Navigation Sheet"]
    Model --> Footer["Site Footer"]
    Model --> Legal["Legal and Brand Areas"]
```

### Links And Groups

`NavLink` is the canonical reusable link record:

- `id` identifies the link across navigation surfaces.
- `label` is the visible menu or footer text.
- `href` accepts an internal path, an internal path with an anchor, or an absolute URL.
- `description` supports explanatory text in mega menus and mobile sheets.
- `iconName` identifies an `EntityIcon` glyph by name.
- `icon` supports a server-configured named or uploaded image icon and takes precedence over `iconName` when rendered.
- `builtOn` supplies a short product or ecosystem descriptor.
- `count` holds a resolver-populated count for labels such as customer-story totals.
- `badgeKey` names a live counter supplied by the host at render time.
- `external` is resolver-owned metadata indicating that the link leaves the current site.

`NavGroup` collects links under an optional title. `NavFeature` adds a featured card beside menu columns and keeps the underlying customer-story data in the shared `CaseStudyCardData` shape.

### Menus

`NavMenu` supports progressively richer menu forms:

1. A menu with only `href` behaves as a plain top-level link.
2. A menu with one `columns` entry behaves as a grouped list.
3. A menu with multiple columns becomes a mega menu.
4. `features` adds featured cards beside columns.
5. `sideLinks` and `sideTitle` add a secondary list.
6. `showSocial` requests social links beneath the menu content.
7. `match` contains path prefixes used to mark the menu as the current section.

`SiteNav.mobileMenus` can replace `menus` when mobile information architecture differs from desktop. If omitted, consumers use `menus` for both surfaces.

### Site-Level Controls

`SiteNav` also defines:

- `footerColumns` for footer link groups.
- An optional `signIn` link.
- `primaryCta`, which may be a standard action or a custom link object.
- An optional `closingBand` with heading, subheading, secondary action, and signed-out visibility behavior.
- `legal` metadata containing company text, notes, and legal links.
- `brand` metadata containing name, tagline, social links, optional feeds, and an optional status URL.

## Application Navigation Model

Application navigation has two levels of abstraction. `NavigationItem` and `SlidingSidebarConfig` support a simpler sliding navigation component. `NavigationSidebarItem` and `NavigationSidebarConfig` describe the full responsive application sidebar.

### General Navigation Items

`NavigationItem` is a reusable recursive item contract. Every item has an `id` and `label`, and may provide:

- `href` for navigation.
- `icon` and `badge` for visual affordances.
- `isActive` for host-controlled active state.
- `children` for nested items.
- `onClick` for an item action.
- `element` for a completely custom React navigation item.

`SlidingSidebarConfig` wraps these items with `isOpen`, `onClose`, optional `footer`, left or right placement, and an optional CSS class name.

### Sidebar Entries

`NavigationSidebarItem` is optimized for the application sidebar. In addition to identity and label, it requires an icon and supports:

- `path`, used as the default active matching rule when `match` is absent.
- `unreadCount`, displayed as an unread indicator.
- `badge`, a short status chip such as `Beta`.
- `isActive`, which explicitly wins over all matching logic when present.
- `match`, which supplies a string, rule, list of rules, or callback.
- `children`, used by the `grouped` variant and ignored by `flat`.
- `section`, which separates `primary` and `secondary` items.
- `onClick`, for host-owned item behavior.

The sidebar supports one level of child entries. Parent behavior depends on the selected variant: in grouped mode it opens or folds a group, while in flat mode child entries are ignored.

## Active Route Matching

The active state precedence is deliberately explicit:

1. `isActive: true` or `isActive: false` on the entry wins.
2. Otherwise, `match` is evaluated against `currentPath`.
3. If `match` is omitted, the entry's `path` becomes the matching rule.
4. If several entries match, the most specific rule wins: more path segments first, then more query constraints.
5. A callback receives the normalized location and decides directly.

```mermaid
flowchart TD
    Location["Current Path"] --> Explicit{"Explicit isActive?"}
    Explicit -->|"Yes"| Result["Use Entry State"]
    Explicit -->|"No"| Rule["Use match or path"]
    Rule --> Parse["Parse Path and Query"]
    Parse --> Candidates["Evaluate Matching Entries"]
    Candidates --> Specificity["Choose Most Specific Match"]
    Specificity --> Active["Mark Active Entry"]
```

### Declarative Rules

A string rule is a URL-like rule. For example, `/monitoring?tab=policies` means a segment-aware `/monitoring` prefix plus a required query value.

A `NavigationSidebarMatchRule` has:

- `path`, a segment-aware prefix. `/scripts` matches `/scripts` and `/scripts/details`, but not `/scriptsx`.
- `exact`, which limits the match to the pathname itself.
- `query`, a map of required query values. A string must equal, `null` means the parameter must be absent, and an array accepts any listed value.

An array of strings or rules matches when any member matches. A callback receives `NavigationSidebarLocation`, whose `pathname` has no trailing slash except for the root `/`, and whose `searchParams` is a `URLSearchParams` instance.

## Sidebar Variants And Responsive Behavior

`NavigationSidebarConfig.variant` selects the visual organization:

| Variant | Behavior |
| --- | --- |
| `flat` | The original 56px-row sidebar. Child entries are ignored. |
| `grouped` | Parent entries with children become expandable bordered groups with 44px rows. |
| `sectioned` | Entries with children become independently foldable sections with category rows and 40px entry rows. |

Grouped mode supports `groupMode: 'single'` or `groupMode: 'multi'`. Multi-group state can be persisted using `groupsStorageKey`; single mode keeps only one group open at a time and ensures the active group is open.

The sidebar can render as:

- A 56px minimized rail.
- An expanded desktop sidebar.
- A tablet overlay with scrim and Escape or outside-click dismissal.
- A drawer with no reserved layout space.
- A mobile burger menu, which renders the same configuration with drawer-aware slot state.

`side` supports left or right placement. `surface` selects the card or panel visual ground. `header`, `toggle`, `footerInset`, and `expandedWidth` tune the shell without changing the item model.

```mermaid
flowchart TD
    Config["NavigationSidebarConfig"] --> Breakpoint{"Viewport and overlay mode"}
    Breakpoint --> Rail["Minimized Rail"]
    Breakpoint --> Desktop["Expanded Desktop Sidebar"]
    Breakpoint --> Overlay["Tablet or Overlay Drawer"]
    Breakpoint --> Mobile["Mobile Burger Menu"]
    Config --> Slots["Top, Section, and Footer Slots"]
    Slots --> Rail
    Slots --> Desktop
    Slots --> Overlay
    Slots --> Mobile
```

## Slots And Host-Owned Content

Slots keep host-specific content out of the navigation item tree while preserving consistent placement across desktop and mobile surfaces.

`NavigationSidebarSlot` is either a React node or a function receiving `NavigationSidebarSlotState`:

- `minimized` indicates whether the sidebar is in its narrow rail state.
- `inDrawer` identifies the mobile burger menu.
- `toggle`, when available, lets a host-owned control invoke the sidebar's own collapse or overlay behavior.

The configuration exposes three slot locations:

- `topSlot` renders above the primary navigation and receives `{ minimized }`. It is rendered even while entries are loading.
- `sectionSlot` renders below the navigation tree, commonly for chat history or another host-owned section. `sectionDivider` controls separation and `sectionFill` lets the section consume spare height.
- `footerSlot` renders above the collapse control and can adapt to minimized or drawer placement.

The mobile menu is always represented as a drawer to slot functions, so a slot can render a full-width mobile form without the host independently reproducing responsive state.

## Loading Without Layout Shift

`loading` displays placeholder rows instead of resolved `items`. This is intended for navigation whose final shape depends on permissions, feature flags, tenant configuration, or server-loaded state.

`loadingRows` controls the expected geometry:

- `primary` sets the primary placeholder row count.
- `secondary` sets the secondary placeholder row count.
- `sections` describes sectioned placeholders by section `id` and row count.

Section IDs are intentionally aligned with loaded section IDs so persisted folds remain meaningful during the loading handoff. The placeholder reuses the sidebar's minimized or expanded geometry, allowing the loaded navigation to replace it without moving surrounding content.

## Collapse, Overlay, And Reveal Controls

The sidebar can be uncontrolled or controlled:

- `collapsed` makes desktop collapse state host-owned.
- `onCollapsedChange` reports user-triggered desktop changes.
- `revealSignal` opens or expands the sidebar whenever its numeric value changes after mount.
- `dismissSignal` closes an overlay whenever its numeric value changes after mount.
- `onOverlayOpenChange` reports every overlay transition, regardless of the source.
- `overlay` selects standard overlay behavior or the `'drawer'` form.
- `desktopFromMd` keeps desktop behavior from the medium breakpoint upward.

The desktop preference and the tablet overlay are separate concepts. Opening or closing a tablet overlay does not alter the persisted desktop collapse preference. This allows a host command, such as a keyboard shortcut, to reveal the navigation temporarily without changing the user's desktop layout choice.

## Resizable Sidebar

`NavigationSidebarResizeConfig` enables user resizing of the expanded desktop sidebar. It defines:

- `minWidth`, raised by the implementation to at least the expanded-row threshold.
- `maxWidth`, constrained so content retains room.
- `minContentWidth`, the minimum width reserved for adjacent content, defaulting to the library's content breakpoint behavior.
- `storageKey`, which identifies the persisted chosen width.

Only an explicit drag or keyboard interaction persists a size. Defaults and clamped values are not written. A double-click on the resize handle restores the default. The minimized rail remains fixed and is never resized.

## Persistence And Pre-Paint Coordination

Several configuration values coordinate with host-side pre-paint setup:

- Sidebar width is exposed through the navigation width custom-property contract described by the implementation.
- A persisted width is stored as a chosen size under the configured storage key.
- Grouped multi-open state may be persisted under `groupsStorageKey`.
- Controlled collapse requires the host to seed the matching width state before first paint.

These types describe the inputs and ownership boundaries; the actual storage, media-query, keyboard, and custom-property behavior belongs to the sidebar implementation.

## Unified Sidebar User

`UnifiedSidebarUser` provides optional account data for a shared sidebar surface:

- `name` and `email` identify the signed-in user.
- `avatarUrl` supplies an optional avatar and explicitly permits `null`.
- `role` supplies optional role text.

All fields are optional so the sidebar can render during partial identity loading or in anonymous contexts.

## Integration Flow

A typical application integration separates server-resolved site navigation from client-owned application sidebar state:

```mermaid
sequenceDiagram
    participant Resolver as Server Resolver
    participant Host as Host Application
    participant Sidebar as Sidebar Component
    participant User as User
    Resolver->>Host: Provide serializable SiteNav
    Host->>Sidebar: Provide NavigationSidebarConfig
    Sidebar->>Sidebar: Resolve active item from currentPath
    User->>Sidebar: Toggle, resize, or select entry
    Sidebar-->>Host: Invoke callbacks and slot render functions
    Host-->>Sidebar: Update controlled state or reveal signals
```

## Usage Guidelines

1. Use `SiteNav` for data that must cross a server/client boundary; do not place React nodes or callbacks in it.
2. Define a link once in `NavLink` and reuse its ID and record across header, mobile, footer, and legal surfaces.
3. Prefer `match` rules over manually duplicating `isActive` state when the sidebar owns route interpretation.
4. Use an explicit `isActive` value when the host has authoritative state that should override route matching.
5. Keep sidebar children to one level because the grouped contract does not define recursive rendering semantics.
6. Use `loadingRows` when navigation entries resolve asynchronously so the loading and loaded layouts have matching heights.
7. Use slots for host actions and secondary content that are not actual navigation entries.
8. Treat `collapsed`, `onCollapsedChange`, and reveal or dismiss signals as a controlled-state boundary; do not mix host state with an independent persistence implementation.
9. Use `NavigationSidebarSlotState.inDrawer` rather than guessing the current viewport from the host.
10. Keep `NavLink.external` resolver-owned so callers do not have to infer whether a URL leaves the current site.

## Architectural Boundaries

The Types Navigation module depends on React's type definitions for renderable values and on the shared case-study type used by `NavFeature`. It does not depend on a router, storage adapter, feature-flag provider, authentication provider, or UI component implementation.

As a result, the module can be consumed by multiple navigation surfaces while leaving these policies to their owners:

- Route parsing and navigation actions remain with the host or router integration.
- Persistence remains with the sidebar and its storage utilities.
- Permission and feature-flag resolution remains with the server or host application.
- Rendering and accessibility semantics remain with the consuming components.
