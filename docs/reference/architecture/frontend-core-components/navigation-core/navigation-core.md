# Navigation Core

The Navigation Core module is the shared navigation and application-shell layer of the OpenFrame frontend library. It provides the responsive header, navigation sidebar, mobile navigation surfaces, split work area, docked side panels, in-layout drawers, section navigation, unread indicators, and site footer primitives used by host applications.

The module is intentionally slot-driven. Hosts provide routes, navigation items, user and organization data, chat or panel content, and callbacks. Navigation Core owns layout geometry, responsive behavior, accessibility state, persistence of user-selected widths, focus management, and the visual conventions that keep related navigation surfaces consistent.

The module is part of the published npm artifact [`@flamingo-stack/openframe-frontend-core`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core), published by OpenFrame OSS Library at version `0.0.108`.

## Module Responsibilities

Navigation Core covers six related responsibilities:

- **Application chrome:** `AppLayout`, `AppHeader`, `TopNavigation`, `NavigationSidebar`, and their supporting controls compose the console shell.
- **Responsive navigation:** Desktop rails, tablet overlays, phone burger menus, mobile navigation sheets, and sliding sidebars adapt without requiring each host to reimplement focus or scroll handling.
- **Adaptive work areas:** `AppLayoutWorkArea`, `AppLayoutSidePanel`, and `AppLayoutDrawer` coordinate chat, pages, panels, resizing, overlays, and content breakpoints.
- **Site navigation:** `SiteHeader`, `NavItemRow`, `MobileNavSheet`, `StickySectionNav`, `PageSectionBar`, and `SiteFooter` provide reusable marketing, documentation, and product navigation.
- **Navigation state:** Path matching, active-item scoring, group expansion, section folding, pending navigation, and folder-index selection are centralized in navigation helpers.
- **Attention signals:** Count pills, unread dots, notification controls, support-ticket alerts, and account-menu indicators share consistent semantics and presentation.

## Architecture Overview

The console shell is composed from the outside in. `AppLayout` owns the page frame and supplies contexts to drawers, panels, the work area, and mobile navigation. `TopNavigation` supplies the common bar geometry, while `AppHeader` and `NavigationSidebar` fill its zones with host-specific controls. The page area can then be narrowed by a side panel, divided into chat and page columns, or covered by an in-layout drawer.

```mermaid
flowchart TD
    Host["Host Application"] --> Layout["AppLayout"]
    Layout --> TopBar["AppHeader and TopNavigation"]
    Layout --> Sidebar["NavigationSidebar"]
    Layout --> Mobile["MobileBurgerMenu and MobileSidePanel"]
    Layout --> WorkArea["AppLayoutWorkArea"]
    Layout --> SidePanel["AppLayoutSidePanel"]
    Layout --> Drawer["AppLayoutDrawer"]
    WorkArea --> Chat["Chat Column"]
    WorkArea --> Page["Page Column and Main Content"]
    Page --> Dock["Composer Dock or Sheet"]
    TopBar --> Signals["Notifications and Ticket Alerts"]
    Sidebar --> Signals
    Layout --> Coordination["Drawer Coordination Context"]
    Coordination --> Drawer
    Coordination --> Mobile
```

## Console Shell

### AppLayout

`AppLayout` is the orchestration component for the console experience. Its `AppLayoutProps` contract accepts the sidebar configuration, header properties, mobile menu properties, page content, and optional shell extensions.

The component provides these layout capabilities:

- An optional full-width top bar above the rest of the shell.
- A desktop header that can be disabled while retaining the phone header.
- A left navigation sidebar and an optional right navigation sidebar.
- A controlled or uncontrolled mobile burger menu.
- A page column with optional `pageHeader`, `contentCorner`, composer dock, and composer sheet.
- A docked side panel, such as Mingo chat, that narrows content when there is room and becomes an overlay when there is not.
- A two-column chat and page work area with a persistent divider position.
- In-layout drawers that portal into the main-area container rather than covering the header and sidebar.
- Content-width contexts so `<main>`, panels, and docks respond to the width of their own column.

The layout preserves mounted subtrees where state continuity matters. Hidden work-area columns remain inert and inaccessible while retaining their dimensions and scroll state after they have been displayed. Composer dock height is measured synchronously so page actions and sheet layers do not lag behind a growing composer.

### AppHeader

`AppHeaderProps` defines the console header's optional controls:

- Global search with submit handling.
- Organization filtering.
- Notifications and support-ticket alerts.
- Time tracking.
- User profile and logout actions.
- Mingo AI drawer launching.
- Host-defined custom action cells.
- Mobile burger placement at either edge.
- Loading placeholders that reserve the eventual responsive cell footprints.

The header has separate mobile and desktop compositions. On phones, search becomes an icon cell, the logo is shown, and Mingo or the burger can occupy the leading or trailing edge. From the configured breakpoint, the global search occupies the center zone and action cells occupy the right cluster. The loading skeleton uses CSS breakpoint classes instead of a client-only media-query result, avoiding a first-paint layout flash.

### TopNavigation

`TopNavigationProps` is the shared geometry primitive for console and site headers. It divides the bar into `leading`, `logo`, `center`, `cta`, and `sideActions` zones. The `small` size is a 56px bar with 56px action cells; the `big` size is a 72px bar with 72px action cells. `HeaderButton` and custom cells consume the shared `--top-nav-cell` value so dividers and controls remain aligned.

`HeaderButtonProps` adds the common cell behavior: active state, icon content, unread-dot placement, disabled styling, and a compact mode for sidebar footer controls.

### NavigationSidebar

`NavigationSidebarProps` renders a responsive primary or secondary navigation rail. It supports flat, grouped, and sectioned configurations supplied by `NavigationSidebarConfig`. The sidebar can be minimized, controlled, persisted, resized, shown as a tablet overlay, or configured as a drawer that takes no desktop space while closed.

Important behavior includes:

- A 56px minimized rail and an expanded width determined by configuration or persisted user preference.
- Separate left and right width custom properties for two-sidebar shells.
- Tablet overlay behavior that starts minimized on viewport transitions.
- Optional `pushOnTablet` behavior for layouts where opening the sidebar must reduce content width.
- Resizable desktop width with a minimum content-width reserve.
- Pending navigation state that is distinct from committed active state.
- Loading rows that preserve the real sidebar geometry while entries are unavailable.
- Container-query-driven labels and toggle direction, so the visual state follows actual width rather than duplicated React state.

`NavigationSidebarHeaderProps`, `NavigationSidebarToggleProps`, and `NavigationSidebarIconToggleProps` provide the logo and collapse controls. `NavigationItemBadgeProps` renders compact or full warning tags for labels such as `Beta`.

## Header Controls And Attention Signals

### Account And User Controls

`AccountPopoverProps` describes the sidebar account row. It supports links and callbacks, dividers, danger actions, disabled entries, unread counts, avatar fallback initials, controlled open state, avatar-only mode, and collapsed rail alignment. The component converts host entries into the shared actions-menu group format and changes its menu placement from above the expanded row to beside the collapsed rail.

The desktop user cell in `AppHeader` provides the corresponding profile and logout menu. Both surfaces keep the user identity in an accessible name even when only an avatar is visible.

### Search And Organization Filtering

`HeaderGlobalSearchProps` supports controlled and uncontrolled search values. Submission occurs through the form or the Enter key, while `HUBSPOT_DO_NOT_COLLECT_FORM_PROPS` prevents unintended form-data collection.

`HeaderOrganizationFilterProps` accepts organization records, selected organization state, optional device counts, and an organization-change callback. It presents either the selected organization or `All Organizations` and uses a dropdown for selection.

### Mingo AI Launchers

Navigation Core contains two intentionally distinct Mingo controls:

- `HeaderMingoButtonProps` describes the controlled header cell used to open or close an in-layout Mingo drawer. It can collapse to an icon-only cell on mobile and exposes `aria-pressed`.
- `MingoAiButtonProps` describes the stateless assistant launcher used in site navigation, page cards, and mobile navigation sheets. It resolves the assistant name and icon from the assistant runtime when the host does not supply them, optionally binds Cmd+K or Ctrl+K, and dispatches the source-scoped `ask-ai:open` event when no runtime opener is available.

`AskAiOpenDetail` is the event payload. `openAskAi` trims an optional prompt and normalizes an absent source to an empty string so the event matches the mounted chat runtime.

### Notifications And Support Tickets

`NotificationsBellButtonProps` supports header-cell, floating, and compact sidebar variants. It reads the optional notifications provider, toggles the `NotificationDrawer`, and falls back to a supplied unread count when no provider is mounted.

`TicketAlertsButtonProps` is attention-only. It renders only when an authenticated ticket-live provider reports unread support replies. Selecting it builds the canonical ticket deep link and routes through the navigation executor so the host router can open the correct ticket drawer.

`UnreadDotProps` and `UnreadCountBadgeProps` are the shared small attention indicators. `CountPillProps` is the larger expanded-row treatment, and `UnreadNotificationsIndicatorProps` uses it as either a passive status or a nested action that preserves modifier-click behavior.

```mermaid
flowchart LR
    Provider["Notifications or Ticket Provider"] --> State["Unread State"]
    State --> Dot["UnreadDot"]
    State --> Badge["UnreadCountBadge"]
    State --> Pill["CountPill"]
    Dot --> Header["HeaderButton"]
    Badge --> Account["AccountPopover"]
    Badge --> Ticket["TicketAlertsButton"]
    Pill --> Row["UnreadNotificationsIndicator"]
```

## Adaptive Panels And Work Areas

### AppLayoutWorkArea

`AppLayoutWorkAreaProps` manages `chat`, `page`, or `split` presentation. `WorkAreaColumnState` tells descendants whether their column is squeezed below the configured minimum and which minimum width their content should retain.

The work area provides:

- A minimum split-column width of 360px by default.
- A persisted chat-column share rather than a fixed pixel width.
- Pointer dragging, keyboard stepping, Home and End positioning, and double-click reset through `PanelResizeHandle`.
- Optional `squeezeFloor` behavior that lets one column become narrower while its content remains laid out at the minimum and scrolls horizontally.
- Edge shadows that show which content is outside a squeezed column's viewport.
- Inert, `aria-hidden` hidden columns that remain mounted after first display.
- A `data-work-area-raise` escape hatch for page content that must paint above the work-area chrome while in fullscreen mode.

### AppLayoutSidePanel

`AppLayoutSidePanelConfig` defines a panel body, minimum and default widths, content-width reserve, storage key, collapsed-page behavior, accessible label, and optional controlled open state. `useAppLayoutSidePanel` owns the geometry and returns `AppLayoutSidePanelState`.

`resolveSidePanelLayout` is the pure layout policy. It chooses among:

- `docked`: the panel sits beside content and can be resized.
- `full`: the panel covers the content area when there is insufficient room or the user expands it.
- `hidden`: the panel is not open and cannot dock.
- `overlay`: the panel covers the content area on a phone.

The state model distinguishes a temporary morph from settled geometry. A drag can peek into the content area, then release toward either the widest docked width or the full-width state. Reduced-motion preferences disable morph animations while preserving the same final geometry.

### AppLayoutDrawer

`AppLayoutDrawerRootProps` and `AppLayoutDrawerContentProps` implement a non-modal drawer that is scoped to the main area. Unlike a viewport-level drawer:

1. Its portal targets the `AppLayout` drawer container.
2. Its position is absolute and clipped to that container.
3. Its dialog is non-modal, leaving the header and sidebar interactive.

Because Radix does not supply an overlay in non-modal mode, the component renders its own overlay sibling. The overlay catches pointer events over the page so a trigger cannot close and immediately reopen the drawer. Content can be resizable, responsive at a configurable mobile breakpoint, persisted with `keepMounted`, and dismissed only from the main-area overlay while header and sidebar clicks remain usable.

The exported header, title, description, body, and footer aliases preserve the standard drawer visual contract.

### Coordination Contexts

`AppLayoutDrawerCoordination` registers open-panel handles and guarantees that only one in-layout panel is open at a time. Opening a drawer closes the mobile burger menu and other registered panels. `AppLayoutDrawerHandle` is the minimal close contract.

`AppLayoutDrawerContainerContext` supplies the portal target. `ComposerDockHeightContext` supplies measured composer height to page overlays and bottom actions. `NAVIGATION_SIDEBAR_ATTRIBUTE` marks the sidebar root so sidebar-originated popups can position themselves beyond the rail.

## Mobile Navigation

### MobileBurgerMenu

`MobileBurgerMenuProps` supports flat, grouped, and sectioned sidebar configurations. The component locks page scrolling, traps focus, closes on Escape, supports a backdrop close, and keeps the drawer's slot content mounted only while open or during its closing animation. Navigation clicks close the menu after invoking the configured callback or route handler.

Grouped and sectioned configurations reuse the sidebar's active-resolution and expansion logic. The component also handles modified clicks so browser-native new-tab behavior is not swallowed.

### MobileNavSheet

`MobileNavSheetProps` renders a full-screen site navigation sheet from `SiteNav`. Menus with links become accordions, the active section opens initially, the body scrolls independently, and actions, the primary CTA, and sign-in link remain pinned at the bottom. The sheet uses the same `MingoAiButton` identity and event contract as the site header.

### MobileSidePanel And SlidingSidebar

`MobileSidePanelProps` provides a general-purpose phone panel from either edge. It is 320px wide on windows at least 400px wide, otherwise full width. It closes from the scrim, Escape, or a qualifying swipe and keeps its subtree mounted while hidden.

`SlidingSidebarProps` provides a separate animated navigation drawer for legacy or specialized surfaces. It uses Framer Motion for spring movement, keeps the header above the drawer, allows focus to leave the non-modal drawer, and supports nested expandable navigation items and custom elements.

## Site Navigation And Section Navigation

### SiteHeader

`SiteHeaderProps` composes a marketing or platform header from `SiteNav`. It supports a host link renderer, logo link, leading and trailing cells, Mingo AI, mobile sheet toggling, badges, social content, a primary CTA, and optional auto-hide behavior.

Desktop menus render as direct links, dropdowns, or mega menus. Below `lg`, menus and sign-in move to `MobileNavSheet` while host actions, the CTA, and the assistant launcher remain in the top bar. Active sections come from pathname-aware section resolution, and an open menu prevents auto-hide from moving the header away from the panel being read.

### NavItemRow

`NavItemRowProps` is the shared row renderer for desktop panels, mobile sheets, side lists, and footer columns. It supports icon names, server-configured entity icons, descriptions, `Built on` text, live badge counts, host link rendering, and close-on-navigation callbacks.

### MultiLevelNavigation

`NavigationNode` describes a file or folder tree. `MultiLevelNavigation` and `MobileNavigationDropdown` render the tree with loading skeletons, folder expansion, file and folder icons, and selection ribbons. Folder selection follows the README convention: when a folder has a folder-index file, the visual selection moves to that child document. The canonical default folder-index filename is supplied by the document-tree utility.

### StickySectionNav And PageSectionBar

`StickyNavSection` is the section descriptor used by both vertical and horizontal navigation. `StickySectionNav` supports:

- A vertical table of contents with an active ribbon.
- A horizontal sticky bar with scrollable section pills.
- Optional brand and action regions.
- Automatic scrolling of the active horizontal pill into view.
- Loading skeletons that preserve the real row geometry.

`PageSectionBarProps` wraps the horizontal form in page-level sticky behavior. It uses the header's live height, filters out section anchors that render no content, synchronizes the active section with the URL hash, and applies the canonical scroll margin to anchors.

### SiteFooter

`SiteFooterProps` renders the optional closing CTA band, brand identity, tagline, social links, status link, footer columns, custom brand content, and legal line. When more than two columns exist, mobile columns become accordions while all links remain in the DOM for crawler visibility. Footer links reuse `NavItemRow` and the host link renderer.

## Navigation State And Matching

`NavigationActiveState` and `ResolveNavigationActiveOptions` define the active-entry resolver. `parseNavigationLocation` separates pathname, query parameters, and hash fragments. `scoreNavigationItem` and the internal scoring functions rank candidates by:

1. Explicit `isActive` state.
2. Host-supplied match functions.
3. Path specificity by segment count.
4. Query constraints.
5. Exact-path preference.
6. Child depth when scores tie.

The result contains one active entry and, for grouped navigation, the containing group that should open by default. This prevents a parent and child from both claiming the current page and makes route matching consistent across desktop and phone surfaces.

## Interaction And Accessibility Model

Navigation Core consistently applies these interaction rules:

- Dialog-like mobile surfaces lock document scrolling and trap focus.
- Closed panels remain inert and are removed from the accessibility tree where they remain mounted for animation or state retention.
- Header and sidebar controls expose accessible names, pressed state, expanded state, current location, and controlled relationships where applicable.
- Modified link clicks are preserved for new-tab and new-window behavior.
- Escape closes transient overlays, panels, and mobile menus.
- Reduced-motion preferences remove or shorten transitions without changing the resulting layout state.
- Loading placeholders reserve the same geometry as loaded controls to prevent layout shift.
- Unread counts are exposed in words through labels such as `unreadNotificationsLabel`, not only through color or glyphs.

## Persistence And Responsive Behavior

The module persists only user preferences that should survive a session boundary:

- Sidebar minimized state uses the navigation sidebar storage key.
- Resizable sidebar width uses its configured storage key.
- Side-panel width and expanded state use `AppLayoutSidePanelConfig.storageKey` when supplied.
- Work-area divider position uses `workAreaStorageKey` as a chat-column share.

Server rendering and hydration are treated as first-class constraints. Viewport-dependent geometry is expressed through CSS where possible. Client-only values such as local storage are applied after hydration or through seeded custom properties, preventing hydration mismatches and first-paint flashes.

## Component Inventory

The current Navigation Core component set includes:

- **Shell:** `AppLayout`, `AppHeader`, `TopNavigation`, `HeaderButton`, `AppColumnHeader`.
- **Sidebar:** `NavigationSidebar`, `NavigationSidebarHeader`, `NavigationSidebarToggle`, `NavigationSidebarIconToggle`, `NavigationItemBadge`, `AccountPopover`.
- **Responsive surfaces:** `MobileBurgerMenu`, `MobileNavSheet`, `MobileSidePanel`, `SlidingSidebar`.
- **Adaptive content:** `AppLayoutWorkArea`, `AppLayoutSidePanel`, `AppLayoutDrawer`, and layout contexts.
- **Site navigation:** `SiteHeader`, `NavItemRow`, `SiteFooter`, `StickySectionNav`, `PageSectionBar`, `MultiLevelNavigation`.
- **Header actions:** `HeaderGlobalSearch`, `HeaderOrganizationFilter`, `HeaderMingoButton`, `MingoAiButton`, `NotificationsBellButton`, `TicketAlertsButton`.
- **State and indicators:** navigation matching helpers, `UnreadDot`, `UnreadCountBadge`, `CountPill`, and `UnreadNotificationsIndicator`.

## Source Files

The implementation is in the `openframe-frontend-core` package of the OpenFrame OSS Library repository:

- [Application layout](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/app-layout.tsx)
- [Application header](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/app-header.tsx)
- [Navigation sidebar](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/navigation-sidebar.tsx)
- [Work area](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/app-layout-work-area.tsx)
- [Side panel](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/app-layout-side-panel.tsx)
- [In-layout drawer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/app-layout-drawer.tsx)
- [Navigation matching](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/navigation-sidebar-match.ts)
- [Site header](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/site-header.tsx)
- [Mobile navigation sheet](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/mobile-nav-sheet.tsx)
- [Section navigation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/navigation/sticky-section-nav.tsx)

## Integration Guidance

Hosts integrating Navigation Core should keep the same element trees mounted when optional chat, side-panel, or composer slots may appear later. Provide stable storage keys only when a width or divider preference should be shared across visits. Pass the host router through the navigation callbacks or link renderer rather than coupling Navigation Core to a routing framework.

For a console shell, start with `AppLayout`, provide `sidebarConfig`, `headerProps`, and `mobileBurgerMenuProps`, then add `sidePanel`, `chatColumn`, `composerDock`, or `drawer` only where the product surface needs them. For a public or product site, compose `SiteHeader`, `MobileNavSheet`, `PageSectionBar`, and `SiteFooter` from a shared `SiteNav` so desktop, mobile, and footer links use the same source data.
