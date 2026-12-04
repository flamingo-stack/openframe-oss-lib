# Features Devices

## Overview

The Features Devices module is the reusable device-directory experience in the OpenFrame frontend library. It provides the shared contracts and presentation components used to search, filter, select, inspect, and navigate devices across fleet pages, assignment pickers, monitoring surfaces, and product demonstrations.

The module is intentionally query-agnostic. Host applications own data fetching, URL state, pagination, Relay or React Query connections, and device-detail routes. Features Devices receives already narrowed rows and server-provided facet counts, then renders consistent tables, cards, filters, status indicators, loading states, and selection behavior.

The module is published as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108`.

## Responsibilities

Features Devices is responsible for:

- Defining the minimal `DeviceRow` shape required by list, grid, and picker surfaces.
- Rendering lifecycle, connectivity, and outdated-agent states consistently.
- Resolving the display name and local search behavior for a device.
- Translating server facets into table, grid, and mobile filter options.
- Providing controlled table and grid views with responsive filter placement.
- Providing client-side and server-driven device selection modes.
- Preserving stable layout during loading, refetching, pagination, and infinite scrolling.
- Supplying host-specific routes, image resolution, notification links, and mobile-shell behavior through context.
- Making status and device actions accessible by keyboard, screen reader, hover, and touch.

It does not fetch devices, calculate authoritative facet counts, infer client versions, or decide where device pages live.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host page and query"] --> Rows["Already narrowed DeviceRow list"]
    Host --> Facets["Server DeviceFilters facets"]
    Host --> State["URL and selection state"]
    Rows --> Panel["DevicesPanelView"]
    Facets --> Panel
    State --> Panel
    Panel --> Table["DevicesTableBody"]
    Panel --> Grid["DevicesGrid"]
    Panel --> Toolbar["DevicesFilterToolbar"]
    Table --> Status["Status and name presentation"]
    Grid --> Status
    Toolbar --> FilterOptions["Filter option translation"]
    Panel --> Selector["Device selector surfaces"]
    Selector --> Selection["Client or server selection"]
    Panel --> Config["DevicesViewConfigProvider"]
    Config --> Routes["Host routes and image URLs"]
```

### Data Flow

1. A host queries a device connection and its facets.
2. The host maps the connection into `DeviceRow`-compatible objects.
3. The host stores search, status, connectivity, operating-system, customer, directory, and tag narrowing in URL or local state.
4. The host sends that narrowing back to the server. Features Devices never treats the loaded page as the authoritative full result set.
5. `DevicesPanelView`, `DevicesList`, or `DeviceSelector` renders the current response.
6. User interactions emit controlled state changes to the host.

```mermaid
sequenceDiagram
    participant Host as "Host page"
    participant Query as "Device query"
    participant View as "Features Devices view"
    participant User as "User"

    Host->>Query: Request rows and server facets
    Query-->>Host: DeviceRow page, filtered count, facets
    Host->>View: Pass rows, facets, and narrowing
    View-->>User: Render toolbar, filters, table or grid
    User->>View: Search, filter, select, or open device
    View-->>Host: Emit controlled state change
    Host->>Query: Refetch with new narrowing
    Query-->>Host: New server-scoped result
    Host->>View: Pass the next result
```

## Module Surface

### Device Data Contracts

The central `DeviceRow` contract extends `DeviceNameSource` and contains only fields needed by list-like surfaces. It includes:

- Identity: `id` and `machineId`.
- Naming: required `nickname`, optional `displayName`, and optional `hostname`.
- Lifecycle: `status`, optional `connectivity`, and `clientOutdated`.
- Time and platform: `last_seen`, `lastSeen`, `type`, `osType`, and `operating_system`.
- Customer and directory metadata: organization identifiers, customer presentation data, directory relationship, and directory sources.
- Presentation metadata: tags and unread notification count.

The interface deliberately requires the `nickname` key even though its value may be null or undefined. This prevents callers from silently omitting the field and accidentally changing the name fallback behavior.

`DeviceFilters` represents server-calculated facets. Its `filteredCount`, status counts, connectivity counts, operating-system counts, customer counts, tag keys, and optional directory and agent-version facets must be scoped to the same query as the rows.

`DeviceFilterInput` uses backend field names for statuses, connectivity, device types, operating systems, organizations, tags, directory links, directory sources, and outdated-client filtering.

### Name Resolution

`getDeviceName` is the single display-name rule:

1. Use `nickname` when truthy.
2. Otherwise use `displayName`.
3. Otherwise use `hostname`.
4. Otherwise return an empty string.

`matchesDeviceName` performs a case-insensitive substring match against both the resolved display name and hostname. Hostname remains searchable even after a user assigns a nickname, matching the server's device search behavior. Blank or whitespace-only search matches every row.

### Status Presentation

The module separates lifecycle from current connectivity in the modern display:

- `getDeviceLifecycleConfig` maps lifecycle states to a label, visual variant, and optional icon.
- `getDeviceConnectivityConfig` maps the current connectivity value to Online or Offline.
- `getLegacyDeviceStatusConfig` preserves the earlier single-status presentation for hosts that have not adopted the split.
- `getDeviceStatusConfig` remains as a compatibility mapping for consumers that still need the combined status model.

Lifecycle examples include Managed, Pending, Pending deletion, Deleted, Archived, Inactive, Maintenance, and Decommissioned. `ACTIVE` is presented as Pending. Unknown values are uppercased and rendered with a grey variant rather than causing a failure.

A managed device's lifecycle tag says Managed regardless of whether its connectivity icon is online or offline. A missing connectivity value means the device has never reported and is rendered as an unknown grey connectivity state.

## Presentation Components

### `DevicesPanelView`

`DevicesPanelView` is the page-level composition. It provides:

- Page title and optional back button.
- Table/grid view selection.
- Host-supplied page actions.
- Search and tag toolbar.
- Table or card-grid body.
- Server-scoped total counts.
- Paged or infinite-scroll metadata.
- Loading and narrowing transitions.
- A no-customer warning when a new device cannot yet be assigned.

The view is data-independent. During loading it keeps the real page chrome, view switch, and toolbar in place while locking the content and rendering skeleton rows or cards. During narrowing it dims the previous result instead of tearing it down, preserving context while the next query resolves.

### `DevicesList`

`DevicesList` is the reusable list composition for contexts that already own their page shell. It combines `DevicesFilterToolbar` with `DevicesTableBody` and exposes one `DevicesListNarrowing` shape:

- `search`
- `statuses`
- optional `connectivity`
- `osTypes`
- `organizationIds`
- `tags`

It translates table column filters into that backend-oriented shape and translates mobile modal filters back into it. It never filters `devices` locally and never fetches. The host must apply the narrowing to its query.

`isNarrowed` distinguishes a genuinely empty first page from a query that returned no matches. That distinction keeps the search and filters visible when the user needs them to recover from an empty result.

### `DevicesTableBody`

`DevicesTableBody` builds the device columns, optional directory columns, optional row-action and selection columns, and the open-device column. It supports:

- Card-style and compact grid-style table layouts.
- Sticky headers positioned below the measured toolbar.
- Server total counts and paged metadata rows.
- Infinite footers.
- Loading rows that use the real cell layout.
- Controlled or internal row selection for grid tables.
- Hidden columns and disabled header filters.

Rows are keyed by `machineId` when it is non-empty and otherwise by `id`, which supports devices that have not yet connected an agent.

### `DevicesGrid`

`DevicesGrid` renders responsive device cards in one, two, or three columns. Each card uses the shared device name, operating-system mapping, lifecycle tag, connectivity state, last-seen information, and outdated-agent indicator.

A managed device's modern status line reads `Managed` and optionally includes its formatted last-seen time. Other lifecycle states retain their tag. Infinite scrolling is represented by a sentinel and a full page of next-page skeleton cards. Grid cards do not expose a separate more button; the card itself opens the device when the host provides a route.

### `DevicesFilterToolbar`

`DevicesFilterToolbar` is a controlled presentation layer around search, selected tag chips, the Device Tags modal, and the tag filter button. It supports a sticky mode for page lists and a non-sticky mode for embedded or modal contexts.

The toolbar can publish its measured height through `toolbarRef` and `useStickyToolbar`. The table header and grid filter row use that measurement so they remain directly below a toolbar whose height changes when tag chips wrap or when the content area becomes narrower.

### `DevicesGridFilters`

`DevicesGridFilters` mirrors the table's header filters above the card grid. It only displays filterable columns that have options, except during facet loading when static labels remain visible to preserve layout. It applies one column at a time while preserving the other current filters and can show the server's total result count.

### `DeviceLifecycleTag`

`DeviceLifecycleTag` adapts the shared `Tag` component to the active status-display mode. In lifecycle mode it renders the lifecycle label, variant, and lifecycle icon. In legacy mode it renders Online, Offline, Pending, or Outdated according to the compatibility rules.

The optional pending hint is isolated from surrounding row or card clicks, so a user can inspect why a device is pending without opening it.

### `DeviceConnectivityIcon`

`DeviceConnectivityIcon` communicates current reachability independently of lifecycle:

- Green device icon for online.
- Red device icon for offline.
- Grey device icon for a device that has never reported.

It is keyboard focusable and provides an accessible name with the exact last-seen time. Its tooltip computes relative time when the tooltip opens rather than during render, preventing stale text on a page that remains open. Loading uses the shared media skeleton, and legacy display mode can substitute a caller-provided icon.

### `DeviceOutdatedIcon`

`DeviceOutdatedIcon` renders only when the server marks the client outdated and the lifecycle is not archived or about to be archived. Its accessible label and tooltip instruct the operator to reinstall the agent. The icon is independently focusable and does not propagate a click to the surrounding row or card.

The outdated marker is deliberately not derived from a version string in the frontend. The server owns the supported-version threshold.

## Filtering and Facets

### Filter Option Construction

`buildDeviceFilterOptions` converts `DeviceFilters` into options for status, connectivity, agent version, operating system, customer, directory user, and directory source groups.

Important rules include:

- Duplicate customer options are de-duplicated by identifier, with the first option winning.
- Status facets are merged through the shared status helpers.
- Managed, Online, and Offline may be represented as one Managed lifecycle option in modern display mode.
- Online and Offline are separate connectivity options when the backend provides a connectivity facet.
- Agent version offers Outdated and Up to date only when the `clientOutdated` facet exists.
- Empty optional groups are omitted instead of displaying controls with nothing to select.
- Legacy display places Online and Offline inside the Status group and translates those values back to connectivity when queries are built.

`getDeviceFilterColumns` describes the columns and filter options shared by desktop table headers and responsive filter windows. Directory columns are opt-in, and the `roomyDirectory` setting controls when Sources belongs in the responsive filter window.

### Tag Filter Modal

`useTagFilterModal` adapts the responsive filter modal to content-width breakpoints rather than browser-window breakpoints. This matters when a side panel narrows the content area while the window remains wide.

The modal buffers column changes and flushes them together with tag changes. It removes incomplete tag strings that do not contain a non-empty key and value separated by a colon. It also conditionally writes directory, connectivity, and agent-version parameters only when the current surface supports those groups.

On narrow layouts the modal is the primary filter surface. On wider layouts, table header funnels remain available, while the modal supplies filters whose headers are hidden at the current breakpoint.

## Device Selection

### Client-Side Selection

`DeviceSelectorProps` supports the traditional client-side picker. The component receives an array of devices, a selected-key set, and an optional `onSelectionChange` callback. `useDeviceSelector` provides:

- Search over resolved device name, hostname, and operating-system fields.
- Available and Selected tabs.
- Search reset when changing tabs.
- A configurable device key, defaulting to `machineId` or `id`.

The `singleSelect` option restricts selection to one device, while `isDeviceDisabled` supplies a user-facing reason for unavailable rows.

### Server-Driven Selection

`DeviceSelectorServer` switches the picker to server-owned state. In this mode:

- Available and Selected are separate server queries.
- Search and narrowing are controlled by the parent.
- Facets come from the server rather than the visible page.
- Add and remove actions commit immediately.
- Bulk add and remove apply to the current server-side narrowing.
- `selectedCount` describes the full assignment, not only the current page.
- `totalCount` describes the result currently displayed.

This mode avoids pretending that a paged client array contains enough information to determine whether every device is selected.

### Selection Modes and Infinite Scroll

The selector can expose `specific` and `criteria` modes. Criteria mode renders caller-provided rule content and a resolved preview without adding a second layer of search or row filters. Infinite scrolling is represented by `DeviceSelectorInfiniteScroll`, which carries next-page state, a load-more callback, and the number of skeleton rows.

### Touch Action Arming

`GridActionArming` protects add and remove actions on touch screens. A first touch arms one row action and exposes a confirmation hint. A second touch within `TOUCH_CONFIRM_GUARD_MS`, which is 350 milliseconds, applies the action. Keyboard activation is never treated as a touch confirmation, and only one action can be armed at a time.

## Host Integration

### View Configuration Context

`DevicesViewConfigProvider` supplies host concerns that reusable views cannot infer:

- `getDeviceHref` for device-page navigation.
- `getDeviceNotificationsHref` for unread notification navigation.
- `resolveImageUrl` for customer images stored as paths and content hashes.
- `isMobileShell` for host-specific option visibility.

Without a provider, the views remain safe display components: links are absent and image values are used as supplied.

### Recommended Integration Pattern

1. Query rows and facets using the host's data layer.
2. Map the response to `DeviceRow` fields without changing server status semantics.
3. Store `DevicesListNarrowing` or equivalent state in URL parameters when the surface is navigable.
4. Re-run the query for every narrowing change.
5. Pass the server's filtered count and facets unchanged.
6. Provide a `DevicesViewConfigProvider` above the view when routes or image resolution are available.
7. Use `DevicesPanelView` for a complete page, `DevicesList` for an embedded list, `DevicesGrid` for cards only, and `DeviceSelector` for assignment flows.

### Ownership Boundaries

| Concern | Owner |
|---|---|
| Device query and pagination | Host page and its data layer |
| Authoritative search and filtering | Backend query used by the host |
| Facet counts | Backend query used by the host |
| URL synchronization | Host page |
| Device route | `DevicesViewConfig` provider |
| Lifecycle and connectivity labels | Features Devices |
| Device display-name fallback | Features Devices |
| Loading layout and skeleton shape | Features Devices |
| Selection persistence | Host, or `DeviceSelectorServer` parent callbacks |
| Client-outdated threshold | Backend |

## Accessibility and Interaction Guarantees

Features Devices treats status information as more than color:

- Connectivity icons have accessible names and keyboard focus.
- Connectivity tooltips include Online, Never seen, or an exact last-seen timestamp.
- Outdated-agent warnings have an accessible name matching their remediation text.
- Status hints and outdated-agent controls do not trigger the surrounding row or card.
- Loading regions announce once at the page or list boundary rather than once per skeleton.
- Loading controls retain their dimensions but are inert until their data is ready.
- Touch add and remove actions require an explicit confirmation tap.
- Empty results caused by narrowing keep the recovery controls visible.

## Loading, Empty, and Pagination States

The module distinguishes four important states:

1. **Initial loading:** real headers and toolbars remain in place while rows or cards render skeletons.
2. **Pending narrowing:** the previous rows remain visible but dimmed while the next server response is in flight.
3. **Pristine empty:** no narrowing exists and no devices exist, so the host can render its genuine empty-state content.
4. **Narrowed empty:** the current query has no matches, so the standard recovery message and filters remain visible.

Paged lists use a metadata row with a range and pager. Infinite lists use an infinite footer for tables or a sentinel plus next-page skeleton cards for grids. A paged list does not also render an infinite-scroll sentinel.

## Extension Guidance

When adding a device surface:

- Reuse `DeviceRow` rather than creating a parallel row contract.
- Use `getDeviceName` instead of selecting a different name field.
- Keep lifecycle and connectivity separate in new UI.
- Pass server facets through `DeviceFilters`; do not count the loaded page locally.
- Keep narrowing controlled by the host and send it back to the query.
- Use `DevicesViewConfig` for routes and image resolution instead of importing application navigation.
- Preserve loading dimensions and the distinction between pristine and narrowed empty states.
- Add accessible text for any new status icon and isolate it from row click behavior.
- Use the existing selector server mode when the assignment exceeds the currently loaded page.

## Source Components

The implementation is in the OpenFrame frontend library under `openframe-frontend-core/src/components/features/devices/`:

- [Device data types](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/types.ts)
- [Device name resolution](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-name.ts)
- [Status configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-status.ts)
- [Lifecycle tag](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-lifecycle-tag.tsx)
- [Connectivity icon](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-connectivity-icon.tsx)
- [Outdated-agent icon](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-outdated-icon.tsx)
- [Filter options](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-filter-options.ts)
- [Device list](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-list.tsx)
- [Device panel view](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-panel-view.tsx)
- [Device table body](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-table-body.tsx)
- [Device grid](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-grid.tsx)
- [Device selector types](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-selector/device-selector.types.ts)
- [Device selector state](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/device-selector/use-device-selector.ts)
- [View configuration](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/devices/devices-view-config.tsx)
