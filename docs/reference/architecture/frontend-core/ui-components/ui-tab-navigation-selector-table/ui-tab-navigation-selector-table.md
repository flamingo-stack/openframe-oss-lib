# Ui Tab Navigation Selector Table

## Overview

The Ui Tab Navigation Selector Table module provides the shared frontend primitives for moving between views and paging through tabular data. It is part of `frontend-core` and is implemented as client-side React and TypeScript components.

The module covers three related concerns:

- `TabNavigation` renders responsive, accessible tabs with optional URL synchronization, deferred tab bodies, loading states, vertical layouts, badges, indicators, tooltips, progress underlines, and overflow scrolling.
- `TabSelector` renders a compact segmented selector for a controlled set of values.
- `TablePagination` and `TableRowsPerPage` render cursor-oriented table navigation and page-size selection.

The components are presentational and state-coordination primitives. Data fetching, tab-panel content, cursor retrieval, and application-specific routing remain the responsibility of the consuming feature.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["Feature Consumer"] --> TabNavigation["Tab Navigation"]
    Consumer --> TabSelector["Tab Selector"]
    Consumer --> TablePagination["Table Pagination"]
    TabNavigation --> TabBar["Responsive Tab Bar"]
    TabNavigation --> VerticalList["Vertical Tab List"]
    TabNavigation --> TabBody["Deferred Tab Body"]
    TabNavigation --> UrlState["URL Query State"]
    TablePagination --> RowsMenu["Rows Per Page"]
    TabNavigation --> SharedUI["Shared Button, Tooltip, Tag, Loading UI"]
    TabSelector --> SharedUI
    TablePagination --> SharedUI
```

## Component Groups

Detailed component references are available in the generated sub-module documents:

- [Tab Navigation](tab_navigation.md)
- [Tab Selector](tab_selector.md)
- [Table Pagination](table_pagination.md)

### Tab Navigation

`TabNavigation` accepts a list of `TabItem` records and coordinates the selected tab. It supports two operating modes:

- **Controlled mode:** the host supplies `activeTab` and receives changes through `onTabChange`.
- **URL-synchronized mode:** the host enables `urlSync`, optionally chooses the query parameter name and push/replace behavior, and lets the component reconcile valid tab IDs with the URL.

The horizontal bar measures the active button and moves one shared underline rather than mounting a separate indicator per tab. It also detects overflow, displays edge fades, translates vertical mouse-wheel input into horizontal scrolling when appropriate, and brings a newly selected tab into view. The first deep-linked placement is immediate, while later indicator movement and tab reveal can animate.

`TabItem` is the public tab model. In addition to `id`, `label`, and an optional panel `component`, it supports icons or avatars, status indicators, badges, tooltips, sublabels, progress, accent colors, and vertical-layout links. `getTabById` and `getTabComponent` provide small lookup helpers for hosts that render panels themselves.

The body render prop receives the deferred active tab and `{ isStale }`. This keeps the tab control responsive while a newly selected panel suspends or loads. Consumers can use `isStale` to communicate that the visible panel belongs to the previous selection.

Loading is integrated with the shared loading scope. The component can render a geometry-matched skeleton, or an inert real tab strip when labels are static. The `TabNavigationVariantProvider` supplies a default visual variant to nested strips, while `orientation="vertical"` delegates the list presentation to `VerticalTabList`.

### Tab Selector

`TabSelector` is a controlled segmented control. `TabSelectorItem` defines an ID, optional text label, optional icon, optional badge, accessible name for icon-only items, and disabled state. The parent supplies `value` and `onValueChange`.

The selector has primary and secondary visual tones, default and compact sizes, optional labels, and a scrollable mode for dynamic sets whose labels may exceed the available width. When rendered inside an actions-menu header, context changes its outer framing so the control fits the surrounding header without call-site-specific restyling.

### Table Pagination

`TablePagination` renders cursor-based table navigation from `TablePagerState`. It supports Previous and Next controls, an optional First control, loading-state disabling, and an optional rows-per-page menu. It deliberately does not render numbered pages because the host model is cursor-oriented.

`isFirstPagerPage` centralizes first-page inference: an explicit `isFirstPage` wins, otherwise an unknown page or page one is treated as the first page. `TABLE_PAGINATION_PENDING` preserves the pager layout while the first page is loading. `DEFAULT_PAGE_SIZE_OPTIONS` supplies 20, 50, and 100 when a host does not provide choices.

`TableRowsPerPage` converts numeric options into radio-style dropdown entries and reports the selected size through `onChange`. The pagination component disables this menu together with navigation controls while the page is being read.

## Interaction Flows

### Selecting a URL-Synchronized Tab

```mermaid
sequenceDiagram
    participant User
    participant Bar as "Tab Navigation"
    participant Router
    participant Body as "Deferred Tab Body"

    User->>Bar: Select tab
    Bar->>Bar: Update active tab immediately
    Bar->>Router: Replace or push query parameter
    Bar->>Body: Defer panel selection
    Router-->>Bar: URL state arrives
    Bar->>Bar: Reconcile owned navigation
    Body-->>User: Render new panel when ready
```

The component tracks in-flight URL values so a delayed router update does not temporarily overwrite a click with the old query parameter. External back/forward navigation wins over stale in-flight writes. Invalid or absent URL values fall back to `defaultTab` or the first available tab.

### Paging a Table

```mermaid
flowchart TD
    Start["Table page displayed"] --> Decision{{"Next page available?"}}
    Decision -->|"No"| Disabled["Disable Next"]
    Decision -->|"Yes"| Cursor["Read end cursor"]
    Cursor --> Load["Invoke onNext cursor"]
    Load --> Wait["Disable controls while loading"]
    Wait --> Start
    Start --> Previous["Previous uses start cursor"]
    Start --> Size["Rows-per-page changes page size"]
    Size --> First["Host returns to first page"]
```

## State and Rendering Contracts

### Tab Navigation Contracts

- Tab IDs should be stable and unique within the supplied list.
- In controlled mode, the host owns the selected ID and should update it from `onTabChange`.
- In URL mode, only valid IDs are selected from the query parameter; invalid values use the configured fallback.
- `children` may run for both the previous and next deferred IDs during a transition, so expensive panel work should be memoized where appropriate.
- `component` is intentionally permissive because embedding applications may use heterogeneous panel prop types. Hosts that need stronger typing should type their own panel map and pass props through the body render function.
- `progress` is clamped to the range 0 through 1. It changes the active underline into a linear progress line and restarts from empty when the active tab changes or progress moves backward.
- Loading skeleton shape can be described explicitly with `skeletonCount`, `skeletonAvatar`, and `skeletonSublabel` when the tab list has not arrived yet.

### Selector Contracts

- `value` is the selected item ID; selection is not stored internally.
- An item without a visible `label` must provide `ariaLabel`.
- The top-level `disabled` flag overrides every item-level enabled state.
- Use `scrollable` for unbounded labels or dynamic item lists; the default layout distributes segments equally.

### Pagination Contracts

- `onNext` is called only when `hasNextPage` and `endCursor` are available.
- `onPrevious` is called only when `hasPreviousPage` is true and receives `startCursor` or an empty string.
- The First control appears only when supplied, when the current page is not the first page, and when the page is not page two.
- The host should set `loading` while a cursor request is in flight to prevent duplicate requests.
- Changing the page size is a host-level signal to reset the data query to its first page.

## Accessibility and Responsive Behavior

The components use buttons for interactive tab and pagination actions, expose pressed or active state through ARIA and data attributes, and preserve keyboard-triggered tooltip behavior. Icon-only selector items require an accessible label. Tab badges are included in the tab's accessible name, while decorative status dots and underline elements are hidden from assistive technology.

Horizontal navigation remains swipeable and trackpad-scrollable. Mouse-wheel handling consumes vertical wheel input only while horizontal movement is possible, allowing normal page scrolling at either edge. Vertical navigation exposes a named list and panel relationship when the host supplies `label` and `panelId`.

## Dependency Boundaries

This module depends on shared `frontend-core` UI infrastructure for buttons, dropdowns, labels, tags, tooltips, loading scopes, skeletons, icons, class-name composition, and vertical tab rendering. It does not directly fetch API data or define table rows. Consumers connect it to feature-specific data loaders, route state, and panel components.

The package is published as `@flamingo-stack/openframe-frontend-core` version `0.0.108` by this repository. The OpenFrame OSS Frontend consumes the frontend package, so changes to these public interfaces should be treated as cross-repository API changes.

## Source Components

- `TabItem`, `TabNavigationUrlSyncOptions`, `TabNavigation`, `getTabById`, and `getTabComponent` are defined in `openframe-frontend-core/src/components/ui/tab-navigation.tsx`.
- `TabSelectorItem`, `TabSelectorProps`, and `TabSelector` are defined in `openframe-frontend-core/src/components/ui/tab-selector.tsx`.
- `TablePagerState`, `TablePaginationProps`, `TablePaginationRowsPerPage`, `TablePagination`, `isFirstPagerPage`, and `TABLE_PAGINATION_PENDING` are defined in `openframe-frontend-core/src/components/ui/table-pagination.tsx`.
- `TableRowsPerPageProps` and `TableRowsPerPage` are defined in `openframe-frontend-core/src/components/ui/table-rows-per-page.tsx`.

## Maintenance Guidance

When changing tab URL behavior, verify controlled mode remains free of search-parameter reads so pages can continue to prerender. When changing the tab bar layout, preserve measurement and resize behavior because label widths can change after web fonts load. When changing pagination, keep disabled and loading guards aligned so repeated cursor requests cannot be submitted. For all public type changes, check downstream OpenFrame OSS Frontend consumers before removing or renaming fields.
