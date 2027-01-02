# Devices Components

## Overview

The Devices Components module is the shared device-management presentation layer in `openframe-frontend-core`. It provides the types, status rules, filtering metadata, list and grid containers, device selection behavior, and host integration points used by pages that display OpenFrame devices.

The module is intentionally query-agnostic. Its list, grid, table, and selector components receive already-fetched rows and controlled state from their host. This keeps the same device experience reusable for fleet views, customer-scoped lists, assignment pickers, schedules, and other screens without coupling the components to one GraphQL or REST connection.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. The published package version recorded for this repository is `0.0.108`.

## Architecture Overview

```mermaid
flowchart TD
    host["Host Page"] --> config["Devices View Config"]
    host --> rows["Device Rows And Facets"]
    rows --> panel["Devices Panel View"]
    panel --> toolbar["Filter Toolbar"]
    panel --> table["Devices Table Body"]
    panel --> grid["Devices Grid"]
    toolbar --> filters["Filter Metadata And Modal"]
    table --> status["Status And Filter Rules"]
    grid --> status
    panel --> selector["Device Selector"]
    selector --> name["Device Name Matching"]
    table --> name
    grid --> name
    status --> lifecycle["Lifecycle And Connectivity"]
    status --> adornments["MDM And Outdated Marks"]
```

At runtime, a host supplies a `DeviceRow[]`, server-provided `DeviceFilters`, loading state, pagination callbacks, and URL or application-state handlers. The module translates those inputs into a consistent table or card experience. Status configuration and filter construction are shared between the table, grid, mobile filter modal, and selector so that each surface uses the same vocabulary.

## Component Groups

### Device Data Contracts

The central contracts are `DeviceRow`, `DeviceFilters`, `DeviceFilterInput`, `DeviceTag`, `DeviceFilterTag`, `DeviceFilterValue`, and `TagFilterOption`.

`DeviceRow` is deliberately a view model rather than a complete device record. It contains the fields required by rows, cards, pickers, status adornments, directory columns, unread indicators, and customer presentation:

- Identity and naming: `id`, `machineId`, `nickname`, `displayName`, and `hostname`.
- Lifecycle and connectivity: `status`, `connectivity`, `lastSeen` or `last_seen`, `clientOutdated`, and `mdmStatus`.
- Platform and ownership: operating-system fields, organization fields, and directory-user fields.
- Presentation metadata: tags, directory sources, customer image data, and unread notification counts.

`DeviceFilters` represents server-calculated facets. Its counts must not be reconstructed from the currently loaded page: a paged or narrowed list would otherwise expose incomplete and misleading counts. Optional facets control whether their corresponding filter groups appear at all.

Source: [types.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/types.ts)

### Naming And Search

`getDeviceName` defines the single display-name ladder:

1. `nickname`
2. `displayName`
3. `hostname`
4. an empty string when no name is available

`matchesDeviceName` performs case-insensitive substring matching against both the rendered name and hostname. Keeping hostname searchable after a nickname is assigned preserves parity with server-side device search.

The `nickname` property is required on `DeviceNameSource`, although it may be null or undefined. This prevents callers from silently omitting the field and accidentally changing the fallback behavior.

Source: [device-name.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-name.ts)

### Status And Lifecycle Presentation

The status layer separates two concepts:

- **Lifecycle** describes where a device is in its management lifecycle: managed, pending, pending deletion, deleted, inactive, maintenance, or decommissioned.
- **Connectivity** describes whether the device is online now. A null or absent connectivity value is treated as offline for visual purposes, while the icon distinguishes a device that has never reported as `Never seen`.

`getDeviceLifecycleConfig` maps lifecycle values to labels, variants, and optional icons. Managed devices use the successful lifecycle presentation even when connectivity is offline. `getDeviceConnectivityConfig` independently maps connectivity to an online/offline label.

`getDeviceStatusConfig` and `getLegacyDeviceStatusConfig` retain the older combined status behavior for hosts that still use the legacy display. New lifecycle-aware surfaces should use the split configuration instead of deriving lifecycle from connectivity.

Source: [device-status.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-status.ts)

### Status Adornments

`DeviceLifecycleTagProps` and `deviceLifecycleTagProps` render either the lifecycle tag or the legacy combined tag. The lifecycle display can show a pending hint and an icon; the legacy display can show online, offline, pending, or outdated in the older single-tag position.

`DeviceConnectivityIcon` renders an accessible, keyboard-focusable online/offline indicator. Its tooltip is calculated when opened, so a long-lived page does not display stale relative time. It uses `Never seen` for devices that have not reported and exposes an exact-time accessible name for offline devices.

`DeviceOutdatedIcon` appears only when the server flags an outdated client and the lifecycle is not archived or otherwise being removed. Its tooltip tells the operator to reinstall the agent.

`DeviceMdmIcon` recognizes four MDM states:

- `LOCK_PENDING`: warning-colored lock.
- `LOCKED`: error-colored lock.
- `WIPE_PENDING`: warning-colored eraser.
- `WIPED`: secondary-colored eraser.

`showsDeviceMdmMark` is the guard used to decide whether an MDM mark should be drawn. Lock marks expose a tooltip and keyboard focus; eraser marks expose an accessible name without adding a tooltip.

Sources: [device-connectivity-icon.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-connectivity-icon.tsx), [device-lifecycle-tag.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-lifecycle-tag.tsx), [device-mdm-icon.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-mdm-icon.tsx), and [device-outdated-icon.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-outdated-icon.tsx)

### Filter Construction

`buildDeviceFilterOptions` converts server facets into UI options for status, connectivity, agent version, MDM, operating system, organization, directory user, and directory source filters. It removes duplicate organization options by id and preserves the first occurrence.

The status display affects the filter model:

- In lifecycle mode, management statuses remain in the status group and connectivity is a separate group.
- In legacy mode, online and offline are folded back into the status group and represented as connectivity-backed values.

`statusExtraGroups` adds Agent version, Connectivity, and MDM groups only when their server facets contain options. `getDeviceFilterColumns` then describes the columns and filter groups consumed by table headers, grid filters, and the external filter modal.

Source: [device-filter-options.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-filter-options.ts)

### List And Filtering Flow

`DevicesList` is a controlled, query-agnostic list composition. It does not fetch and does not filter its `devices` input. Instead, it reports a `DevicesListNarrowing` object containing search, status, connectivity, operating-system, organization, and tag selections. The host converts that narrowing into its own query variables and returns the next rows and facet counts.

The component keeps column-filter vocabulary separate from backend vocabulary and performs the translation in one place. It also:

- Keeps the toolbar visible when narrowing produces no rows, so the user can undo the filter.
- Uses server totals instead of the number of loaded rows.
- Dims stale rows during a pending refetch rather than replacing them with a skeleton.
- Measures the sticky toolbar and parks the table header directly beneath it.
- Supports cursor pagination or infinite scrolling.

`DevicesFilterToolbar` is presentation-only. It combines search, selected tag chips, a Device Tags action, and the filter modal. `useTagFilterModal` adapts responsive column filters and tag selections into one backend-oriented parameter update, filtering out incomplete tag strings.

Sources: [devices-list.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-list.tsx), [devices-filter-toolbar.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-filter-toolbar.tsx), and [use-tag-filter-modal.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/use-tag-filter-modal.ts)

### Table And Grid Rendering

`DevicesTableBody` builds the shared device columns, applies optional directory columns, hides requested columns, configures header filters, and delegates row rendering to the shared data-table primitives. It supports loading rows, empty states, server totals, sticky headers, optional grid-table selection, row actions, and infinite-footer slots.

`DevicesGrid` renders responsive device cards in one, two, or three columns. It supports full-page loading skeletons, empty states, cursor-style next-page loading, navigation through `DevicesViewConfig`, lifecycle status lines, connectivity, outdated-agent marks, and unread notification indicators.

`DevicesGridFilters` mirrors table-header filters above the card layout. Both views therefore expose the same server facet options while differing only in layout.

`DevicesPanelView` is the page-level composition. It provides the title, subtitle, back button, table/grid switch, actions, organization warning, loading behavior, toolbar, table or grid body, totals, and pagination. Its loading state preserves the real page chrome and makes the content inert, preventing layout shifts and accidental interactions before data is available.

Sources: [devices-table-body.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-table-body.tsx), [devices-grid.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-grid.tsx), [devices-grid-filters.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-grid-filters.tsx), and [devices-panel-view.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-panel-view.tsx)

### Device Selection

`DeviceSelectorProps` supports both client-side and server-driven assignment workflows. A selector can target:

- **Specific devices**, using selected ids and row-level add/remove actions.
- **Criteria**, where a host-provided rule editor defines the narrowing and the table previews the resolved rows.

In server mode, the parent owns the Available and Selected queries, search, filters, counts, pagination, and bulk actions. This is important because the client cannot infer assignment state from a single page of rows. In client mode, `useDeviceSelector` filters by rendered device name, hostname, and operating system, then applies the Available or Selected tab locally.

`GridActionArming` protects touch interactions. The first touch arms an add/remove action and exposes a confirmation hint; a second touch within `TOUCH_CONFIRM_GUARD_MS` confirms it. Keyboard clicks are never treated as touch clicks.

Sources: [device-selector.types.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-selector/device-selector.types.ts), [use-device-selector.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-selector/use-device-selector.ts), and [grid-action-arming.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-selector/grid-action-arming.ts)

### Panel Actions And Host Configuration

`buildDevicePanelActions` creates stable header actions for Trash, Add Customer, and Add Device. It keeps the same buttons and dimensions during loading while removing destinations and click handlers. Add Device is disabled when the tenant has no organizations or while organization state is being checked.

`DevicesViewConfig` supplies the host-specific behavior that generic components cannot know:

- Device-page URL generation.
- Device-notification URL generation.
- Customer-image URL resolution from stored paths and hashes.
- Whether the page is inside a mobile shell.

Without a provider, devices still render as a presentation-only view: links are absent and image values are used as supplied.

Sources: [devices-panel-header.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-panel-header.tsx) and [devices-view-config.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-view-config.tsx)

## Typical Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host Page"
    participant Query as "Device Query"
    participant View as "Devices Panel View"
    participant Filter as "Filter Controls"
    participant List as "Table Or Grid"

    Host->>Query: Request rows and server facets
    Query-->>Host: Device rows, facets, total count
    Host->>View: Pass rows, filters, loading, and callbacks
    View->>List: Render table or cards
    Filter->>Host: Report search and filter narrowing
    Host->>Query: Re-run query with narrowing
    Query-->>Host: New rows and scoped facets
    Host->>View: Update controlled view
```

## Loading, Empty, And Pagination Behavior

The module distinguishes three important states:

1. **Initial loading:** real headers, filters, and layout remain visible while rows become skeletons. Loading announcements are emitted once through the loading-region mechanism.
2. **Pending narrowing:** the previous rows remain mounted and are dimmed while the host fetches the next result. Search focus and the route's visual context are preserved.
3. **Empty result:** a list with active narrowing keeps its toolbar and filter controls so the user can recover. A genuinely empty, unfiltered list can use the host's pristine empty state instead.

Pagination is host-owned. Tables can use a pager in the metadata row or an infinite footer. Grids use a sentinel and next-page skeleton cards when the host selects infinite scrolling. Server totals always describe the current narrowing, not merely the rows already loaded.

## Accessibility And Interaction Guarantees

- Connectivity, outdated-agent, lifecycle-hint, and MDM controls expose meaningful accessible names.
- Tooltip-bearing marks are keyboard focusable as well as hoverable.
- Relative last-seen text is refreshed when a tooltip opens rather than becoming stale during a long page session.
- Touch add/remove actions require an intentional second tap, while keyboard activation remains immediate.
- Loading content is inert when the host has not yet supplied data.
- Color is supplemented by labels, accessible names, icons, and tooltip text.

## Integration Guidance

When integrating the module, hosts should:

1. Supply `DeviceRow` values directly from the relevant connection and preserve the name fields needed by `getDeviceName`.
2. Keep narrowing controlled by the host and translate it into the host's query variables.
3. Pass facet results from the same server scope as the rows; do not calculate counts from the visible page.
4. Provide `DevicesViewConfigProvider` when rows should navigate, show notifications, or resolve customer images.
5. Choose lifecycle or legacy status display deliberately; do not infer lifecycle from connectivity.
6. Pass stable callbacks and column arrays to selector and table components where the props document stability requirements.
7. Use either pager metadata or infinite scrolling consistently for a given connection.

## Source Files

The Devices Components implementation is located under `openframe-frontend-core/src/components/features/devices/` in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/features/devices/). The source files linked above are the verified implementation inputs for this module.
