# Navigation Components

The Navigation Components module is the navigation and application-shell layer of `@flamingo-stack/openframe-frontend-core`. It provides reusable React components, hooks, types, and layout algorithms for:

- Global application headers and site headers.
- Responsive navigation sidebars and mobile navigation surfaces.
- Account menus, notification indicators, ticket alerts, and AI launchers.
- Split work areas, docked side panels, in-layout drawers, and composer docks.
- Breadcrumbs, section navigation, documentation trees, and settings-style side menus.
- Responsive loading states, focus management, scroll locking, active-route resolution, and accessibility semantics.

The module is published as part of the npm artifact `@flamingo-stack/openframe-frontend-core` version `0.0.108` in this repository's indexed manifest. Its components are primarily presentational, but several components also own interaction state, responsive geometry, persistence, and coordination between navigation surfaces.

## Architecture Overview

Navigation Components has two closely related layers:

1. **Shell navigation** — `AppLayout`, `AppHeader`, `NavigationSidebar`, mobile drawers, work areas, side panels, and in-layout drawers form the authenticated application frame.
2. **Site and content navigation** — `SiteHeader`, `MobileNavSheet`, `SiteFooter`, breadcrumbs, section navigation, documentation trees, and settings menus form public or page-level navigation.

```mermaid
flowchart TD
    Host["Host Application"] --> AppLayout["AppLayout"]
    AppLayout --> AppHeader["AppHeader"]
    AppLayout --> Sidebar["NavigationSidebar"]
    AppLayout --> WorkArea["AppLayoutWorkArea"]
    AppLayout --> SidePanel["AppLayoutSidePanel"]
    AppLayout --> Drawer["AppLayoutDrawer"]
    AppHeader --> HeaderCells["Header Buttons and Indicators"]
    AppHeader --> MobileBurger["Mobile Burger Menu"]
    Sidebar --> SidebarEntries["Flat, Grouped, or Sectioned Entries"]
    MobileBurger --> MobileNav["Mobile Navigation Surface"]
    WorkArea --> ChatColumn["Chat Column"]
    WorkArea --> PageColumn["Page Column"]
    SiteHeader["SiteHeader"] --> SiteMenus["Desktop Menus and Mega Panels"]
    SiteHeader --> MobileSheet["MobileNavSheet"]
    SiteMenus --> NavRows["NavItemRow"]
    MobileSheet --> NavRows
    PageColumn --> Breadcrumbs["PageBreadcrumbs"]
    PageColumn --> Sections["PageSectionBar and StickySectionNav"]
    PageColumn --> DocTree["MultiLevelNavigation"]
```

## Core Design Principles

### One Navigation Model, Multiple Surfaces

The module deliberately separates navigation data from its rendering surface. `SiteHeader` and `MobileNavSheet` consume the same `SiteNav`, while `NavigationSidebar` and `MobileBurgerMenu` consume the same `NavigationSidebarConfig`. This keeps labels, destinations, badges, active state, and host callbacks consistent between desktop and mobile.

### Layout Geometry Is Owned by the Shell

`TopNavigation` owns bar height, cell sizing, zones, borders, and breakpoint visibility. `AppHeader` and `SiteHeader` decide which controls occupy those zones. Similarly, `AppLayoutWorkArea` owns column geometry, `AppLayoutSidePanel` owns side-panel geometry, and `AppLayoutDrawer` owns in-layout overlay placement.

### Server-Compatible First Paint

Responsive decisions that are available to CSS remain in CSS. The implementation uses breakpoint-scoped classes, container queries, seeded custom properties, hydration gates, and post-hydration effects to avoid layout flashes and hydration mismatches. Persisted sidebar and divider preferences are applied after hydration or through CSS variables rather than by changing server-rendered markup.

### Accessible Transient UI

Mobile menus, mobile side panels, sliding sidebars, and drawers use focus traps, Escape handling, inert closed content, `aria-modal` where appropriate, scroll locking, and guarded focus restoration. Interactive navigation remains real links where possible so modified clicks, new tabs, browser affordances, and assistive technology semantics continue to work.

## Application Shell

### `AppLayout`

`AppLayout` is the composition root for the authenticated application frame. It coordinates:

- An optional full-width top bar.
- A responsive navigation sidebar on either edge.
- A desktop header and mobile burger menu.
- A page column containing `main`, an optional page header, corner controls, composer dock, and composer sheet.
- An optional chat column managed by `AppLayoutWorkArea`.
- An optional docked or overlay side panel managed by `AppLayoutSidePanel`.
- An optional in-layout drawer portal target.
- An optional second sidebar on the right.
- Coordination that prevents the burger menu and in-layout panels from being open simultaneously.

The `adaptive` condition becomes true when a side panel, chat column, or composer dock is present. In that mode, the page column receives content-area tokens and breakpoint context based on its measured width rather than the viewport width.

```mermaid
flowchart LR
    Root["AppLayout Root"] --> TopBar["Optional Top Bar"]
    Root --> Frame["Sidebar and Main Frame"]
    Frame --> StartSidebar["Start Navigation Sidebar"]
    Frame --> MainFrame["Header and Main Frame"]
    Frame --> EndSidebar["Optional End Sidebar"]
    MainFrame --> Header["AppHeader"]
    MainFrame --> PortalTarget["Drawer Container"]
    PortalTarget --> WorkArea["Work Area or Page Column"]
    WorkArea --> Chat["Chat Column"]
    WorkArea --> Page["Page Column"]
    Page --> Main["Scrollable Main"]
    Page --> Composer["Composer Dock"]
    PortalTarget --> LayoutDrawer["AppLayoutDrawer Portal"]
```

### `AppHeader` and `TopNavigation`

`TopNavigation` is the shared cell-based bar used by both `AppHeader` and `SiteHeader`.

- `small` is a 56px bar with 56px cells.
- `big` is 64px below `lg` and 72px from `lg`, with matching cell variables.
- The bar is divided into leading, logo, center, CTA, and side-action zones.
- Each cell owns its own divider, avoiding a shell-wide divider that cannot account for optional cells.
- Opaque backgrounds are the default; callers may deliberately provide another surface.

`AppHeader` specializes this shell for the console. It supports global search, organization filtering, notifications, support-ticket alerts, time tracking, Mingo AI, user actions, custom cells, mobile menu placement, disabled states, and layout-stable loading placeholders.

`HeaderLoadingCell` and `AppHeaderSkeleton` reserve the responsive footprint of controls before feature flags, permissions, user identity, or media queries settle. The `loadingActionCells` shape supports fixed cells, breakpoint-limited cells, and the wide Mingo AI cell.

Supporting header primitives include:

- `HeaderButton` — standard cell or compact sidebar-foot button with optional unread dot.
- `HeaderGlobalSearch` — controlled or uncontrolled search form that submits on Enter.
- `HeaderOrganizationFilter` — organization selector with optional device counts.
- `HeaderMingoButton` — controlled Mingo drawer toggle with active and icon-only states.
- `NotificationsBellButton` — notification drawer toggle with unread state and fallback count.
- `TicketAlertsButton` — attention-only support-ticket indicator that appears only when unread replies exist.
- `CountPill`, `UnreadDot`, and `UnreadCountBadge` — shared indicator primitives.

### Account Navigation

`AccountMenu`, `AccountAvatarButton`, and `AccountPopover` provide two account-menu forms:

- `AccountMenu` is a header avatar that opens a 280px menu aligned below the header.
- `AccountPopover` is the sidebar footer row and opens upward when expanded or beside the rail when collapsed.

`AccountPopoverEntry` supports links, callbacks, danger styling, disabled items, dividers, and unread counts. `toAccountMenuGroups` converts the host-friendly entry list into the design system's grouped action-menu format. The same entries can be reused by `MobileNavAccountGroup`, which removes dividers and preserves link semantics for enabled destinations.

Account triggers preserve their footprint during loading. A missing avatar falls back to name initials, and unread account activity is represented by both an icon count and an avatar dot where appropriate.

## Responsive Sidebar Navigation

### `NavigationSidebar`

`NavigationSidebar` supports flat, grouped, and sectioned navigation. Its main responsibilities are:

- Desktop expanded and minimized widths.
- Tablet rail and optional overlay behavior.
- Optional drawer behavior with no rail while closed.
- Left or right placement.
- Controlled or persisted collapsed state.
- Optional resizable expanded width.
- Loading rows that preserve the loaded sidebar geometry.
- Primary and secondary navigation sections.
- Host-owned top, section, and footer slots.
- Active and pending states.
- Keyboard and pointer resizing.

The desktop preference is persisted under the configured storage key or the default navigation preference. The sidebar publishes its width through `NAVIGATION_SIDEBAR_WIDTH_VAR` or `NAVIGATION_SIDEBAR_END_WIDTH_VAR`, allowing neighboring layout to respond without changing server markup. Container queries use the rail's actual width to control labels and compact footer controls.

`NavigationSidebarToggle` provides the row-shaped collapse control. `NavigationSidebarIconToggle` provides the icon-only footer form. `NavigationSidebarHeader` renders the OpenFrame mark and wordmark while allowing the wordmark to fade out in the rail.

### Active Route Resolution

`navigation-sidebar-match.ts` provides deterministic route matching:

1. Explicit `isActive` values outrank all other rules.
2. A host-provided match function outranks declarative rules.
3. Deeper path segments outrank shorter prefixes.
4. Query constraints increase specificity.
5. Exact matches break ties.
6. A deeper child wins when a parent and child otherwise tie.

`parseNavigationLocation`, `scoreNavigationItem`, and `resolveNavigationActive` keep pathname normalization, query matching, grouped children, and active group selection in one place. `NavigationSidebar` keeps a separate pending state so a clicked item may receive feedback without being announced as the current page before routing commits.

### Mobile Navigation Surfaces

`MobileBurgerMenu` mirrors the sidebar's configured entries below the mobile header. It supports flat grids, grouped trees, sectioned entries, user cards, logout, top and footer slots, portal hosting for popups, focus trapping, and scroll locking. The grouped section slot remains mounted only while open or while its close animation completes, avoiding a permanently mounted duplicate of expensive content.

`MobileSidePanel` is a generic phone-only panel for chat lists or other content. It opens below the top bar, uses a scrim, retains state while closed, traps focus while active, and supports a swipe toward its own edge. The exported `MOBILE_SIDE_PANEL_SWIPE_CLOSE_PX` constant defines the close threshold.

`SlidingSidebar` is a separate full-window, animated sidebar for configurations that need a spring-based drawer. It supports nested items, custom elements, badges, reduced motion, a visible header layer, and a non-modal focus policy that leaves the header reachable.

## Site Navigation

### `SiteHeader`

`SiteHeader` renders a public or platform header from `SiteNav`:

- Logo and optional logo destination.
- Top-level links, dropdowns, and mega menus.
- Active section marking from the pathname.
- Mingo AI launcher.
- Sign-in link, primary CTA, host actions, and trailing cells.
- Mobile menu button and responsive menu handoff.
- Optional auto-hide while scrolling, with an open menu preventing the header from disappearing.

`NavPanel` and `useNavMenus` supply menu interaction, while `NavItemRow` renders consistent icon tiles, labels, descriptions, “Built on” metadata, and live badges across desktop panels, mobile sheets, side lists, and footer columns.

### `MobileNavSheet`

`MobileNavSheet` is the full-screen small-viewport counterpart to `SiteHeader`. It is unmounted while closed, locks page scrolling while open, traps focus, and exposes the same navigation data in named groups. `mobileNavSections` converts menu columns and side links into visible groups, merges groups with the same title, and omits destinations already represented by the account group.

The sheet may include:

- A configured Mingo AI row.
- Plain links and grouped links.
- Social content under the final applicable group.
- Account identity and account actions.
- Host actions.
- Primary CTA and sign-in links pinned after long lists.

`SiteMenuButton` is shared by the header and sheet so the open and close affordances occupy the same location and expose matching accessible names.

### `SiteFooter`

`SiteFooter` consumes the same `SiteNav` and renders the closing CTA band, brand information, social links, feeds, system status, footer columns, legal notes, and legal links. Columns become accordions below `md` when there are more than two groups, but the links remain in the DOM for crawlers and accessibility tooling.

## Work Areas, Side Panels, and Drawers

### `AppLayoutWorkArea`

`AppLayoutWorkArea` renders a chat column and page column in `chat`, `split`, or `page` mode. In split mode:

- A draggable divider controls the chat share.
- Keyboard resizing supports arrow keys, Shift-sized steps, Home, End, and reset by double click through the resize primitive.
- The share may be persisted with `storageKey`.
- Columns remain mounted when hidden, preserving scroll positions and local state.
- Hidden columns are inert and `aria-hidden`.
- `squeezeFloor` allows a column to become narrower on screen while its content retains `minColumnWidth` and scrolls horizontally.
- Edge shadows indicate content that is outside a squeezed column's viewport.

`WorkAreaColumnContext` tells descendants whether their column is squeezed and the minimum content width. `WORK_AREA_RAISE_ATTRIBUTE` provides an escape hatch for document-fullscreen overlays that must paint above surrounding chrome.

### `AppLayoutSidePanel`

The side-panel state machine distinguishes four modes:

- `docked` — a resizable column beside content.
- `full` — the panel covers the content area.
- `hidden` — there is no room to dock and it has not been opened.
- `overlay` — a mobile or header-opened panel covers the content area.

`resolveSidePanelLayout` is a pure geometry function. `useAppLayoutSidePanel` adds persistence, responsive measurement, controlled open state, drag-peek behavior, animated expansion and collapse, reduced-motion handling, and keyboard actions. The render-state callback lets panel content adapt to width and expose close, collapse, and expand controls.

### `AppLayoutDrawer`

`AppLayoutDrawer` is a non-modal drawer rendered inside `AppLayout`'s main-area container rather than in `document.body`. This keeps the header and sidebar visible and interactive while the drawer is open. It differs from the base drawer by:

- Portaling to `AppLayoutDrawerContainerContext`.
- Using absolute positioning clipped to the main-area container.
- Rendering a manual overlay because Radix does not provide one for non-modal dialogs.
- Coordinating with other in-layout panels through `AppLayoutDrawerCoordinationContext`.
- Supporting resizable panels, mobile full-area behavior, persistent mounting, outside-click policy, and popup portal boundaries.

`AppLayoutDrawerContent` can preserve its subtree across close and reopen with `keepMounted`. When persisted but closed, it holds the exit animation's final frame and marks the content inert and hidden from assistive technology.

### Context Contracts

`app-layout-context.ts` contains intentionally independent contexts to avoid module cycles:

- `useAppLayoutDrawerContainer` exposes the main-area portal target.
- `useAppLayoutDrawerCoordination` registers and closes in-layout panels.
- `useComposerDockHeight` exposes the current composer height to page overlays and action bars.
- `NAVIGATION_SIDEBAR_ATTRIBUTE` marks the sidebar root for popup positioning.

## Content Navigation

### Breadcrumbs

`PageBreadcrumbs` renders page headers in `shell` or `page` typography. It measures its row and text font, then delegates fitting to `fitBreadcrumbs`.

The fitting ladder is deterministic:

1. Shrink the longest parents until parent widths equalize, then shrink all parents to four letters.
2. Shrink the current page to ten characters.
3. Shrink parents to three letters.
4. Shrink the current page to five characters.
5. Reduce parents to two letters plus `..`.
6. Fold middle and outer parent levels into one ellipsis menu, then shrink or hide the current page if necessary.

The first parent never folds, order never changes, and the trail never ends with a separator. Loading parents and pages reserve measured space so the header does not jump.

### Section Navigation

`StickySectionNav` supports vertical tables of contents and horizontal sticky section bars. `PageSectionBar` adds header-aware positioning, rendered-section filtering, hash synchronization, anchor scroll margins, optional branding, and an action link.

The active section is supplied by `useScrollSpy` or the simpler `useSectionNavigation` helper. Horizontal navigation automatically scrolls the active tab into view, while vertical navigation exposes `aria-current="location"` and a visible active ribbon.

### Documentation Tree

`MultiLevelNavigation` and `MobileNavigationDropdown` render recursive file and folder trees with desktop and mobile row heights, loading skeletons, expansion state, and selected-document ribbons. A folder containing the configured index file, defaulting to `README.md`, delegates visual selection to that file so folder landing pages identify the actual document being viewed.

### `SideMenu`

`SideMenu` is a settings-style navigation menu. It is a 240px vertical menu at the content `md` step and a horizontally scrollable row on narrower content areas. Items remain real links, active rows expose `aria-current="page"`, and the active item is scrolled into view when necessary. Optional actions such as sign-out render as buttons after the links.

## AI, Notifications, and Attention Indicators

`MingoAiButton` is the stateless launcher used in site menus, page cards, and mobile sheets. It resolves identity from `AssistantRuntime` unless explicitly overridden, dispatches the scoped `ask-ai:open` event when no runtime opener exists, and optionally binds Cmd+K or Ctrl+K. It intentionally remains distinct from `HeaderMingoButton`, which is the controlled drawer toggle used by `AppHeader`.

`NotificationsBellButton` reads the optional notification provider and falls back to a supplied count. `TicketAlertsButton` is intentionally attention-only: it renders no cell when there is no authenticated provider or unread support reply, and it routes to the newest unread ticket through the shared navigation executor. `UnreadNotificationsIndicator` is a row-safe button or non-interactive count display for item-level unread notifications.

## Loading, Persistence, and Responsive Behavior

### Loading Behavior

Loading scopes are propagated through shared primitives such as avatars, breadcrumbs, navigation rows, section navigation, and sidebars. Skeletons are designed to have the same geometry as the loaded component:

- Header cells reserve their final responsive widths.
- Sidebar rows preserve the selected variant and number of expected entries.
- Documentation trees preserve indentation and row heights.
- Breadcrumbs reserve parent and current-page bars.
- Section navigation preserves horizontal or vertical bar geometry.

### Persistence

The module persists only user preferences that should survive navigation or sessions, such as sidebar width, minimized state, and work-area share. Storage reads are validated and resilient to unavailable storage. Session-only fallbacks preserve interaction if storage is blocked by privacy mode, quota, or the embedding environment.

### Breakpoints and Container Queries

Viewport breakpoints decide whether a surface is mobile, tablet, or desktop. Container queries decide whether labels fit in a sidebar or content column. This distinction is important for embedded layouts where a desktop viewport can contain a narrow page column.

## Interaction And Accessibility Contract

When extending this module, preserve the following contracts:

- Use real links for destinations whenever the component represents navigation.
- Preserve modified-click behavior and do not prevent default navigation for new-tab gestures.
- Give drawers and mobile menus an accessible name, focus behavior, Escape handling, and inert closed content.
- Use `aria-current="page"` for route navigation and `aria-current="location"` for section position.
- Keep visible pending feedback separate from committed active state.
- Reuse `UnreadDot`, `UnreadCountBadge`, and `CountPill` rather than duplicating indicator markup.
- Keep loading placeholders in the same footprint as their live control.
- Respect reduced-motion media preferences for width morphs, drawer transitions, and mobile interactions.
- Avoid adding viewport-driven JavaScript branches when CSS can express the first-paint geometry.

## Component Inventory

The module's supplied core components fall into these groups:

| Area | Components and utilities |
| --- | --- |
| Shell composition | `AppLayout`, `AppLayoutWorkArea`, `AppLayoutSidePanel`, `AppLayoutDrawer`, layout contexts |
| Header | `AppHeader`, `TopNavigation`, `HeaderButton`, global search, organization filter, Mingo, notifications, ticket alerts |
| Account | `AccountMenu`, `AccountPopover`, avatar trigger, account entry grouping, mobile account group |
| Sidebar | `NavigationSidebar`, header, toggles, active matching, badges, overlay hook |
| Mobile surfaces | `MobileBurgerMenu`, `MobileNavSheet`, `MobileSidePanel`, `SiteMenuButton`, `SlidingSidebar` |
| Site navigation | `SiteHeader`, `SiteFooter`, `NavItemRow`, `NavIconTile`, mobile section construction |
| Content navigation | `PageBreadcrumbs`, breadcrumb fitting, `PageSectionBar`, `StickySectionNav`, `SideMenu` |
| Documentation navigation | `MultiLevelNavigation`, mobile documentation dropdown, navigation tree types |
| Indicators | `CountPill`, `UnreadDot`, `UnreadCountBadge`, unread notification indicator |
| Theme | `useThemeSwitch` |

## Typical Composition Flow

A host application normally supplies navigation data and slots rather than reimplementing layout behavior:

1. Build a `NavigationSidebarConfig` with items, route matching, loading behavior, and optional slots.
2. Build `AppHeaderProps` with the controls enabled for the current product and permission set.
3. Mount `AppLayout` around the page, passing the sidebar, header, mobile menu, and page content.
4. Add `chatColumn`, `sidePanel`, `composerDock`, or `drawer` only when the product needs those surfaces.
5. Use `AppColumnHeader` and `PageBreadcrumbs` for page-column chrome.
6. Use `PageSectionBar` or `StickySectionNav` for long-page sections.
7. Reuse the same navigation data for mobile and desktop instead of maintaining separate item lists.

```mermaid
sequenceDiagram
    participant Host as "Host Application"
    participant Layout as "AppLayout"
    participant Header as "AppHeader"
    participant Sidebar as "NavigationSidebar"
    participant Page as "Page Content"
    participant Panel as "Drawer or Side Panel"

    Host->>Layout: Provide navigation config and slots
    Layout->>Sidebar: Render route-aware navigation
    Layout->>Header: Render responsive header controls
    Layout->>Page: Render adaptive page column
    Host->>Header: Toggle search, notifications, or Mingo
    Header->>Panel: Open coordinated in-layout surface
    Panel-->>Layout: Register and notify open state
    Layout-->>Sidebar: Keep chrome visible or close conflicting panel
    Sidebar-->>Host: Report navigation or collapse changes
```

## Boundaries And Non-Goals

Navigation Components does not own application routing, authentication, notification storage, ticket synchronization, assistant conversation state, or backend data fetching. It exposes callbacks, navigation executors, contexts, and data contracts so the host can supply those concerns. The module owns the interaction surface and the geometry needed to present them consistently.
