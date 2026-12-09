# Features Logs

The Features Logs module is the reusable frontend presentation layer for browsing platform activity and audit records. It provides the page chrome, responsive table, filter controls, loading and empty states, row actions, source normalization, and a detail drawer. Data retrieval, pagination, filter state, date selection, and full-log fetching remain responsibilities of the host application.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its implementation is in the [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/features/logs).

## Core Components

The module contains nine documented public component or type definitions across five implementation files:

| File | Core components |
|---|---|
| [`log-drawer.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/logs/log-drawer.tsx) | `LogDrawerInfoField`, `LogDrawerProps` |
| [`log-source-labels.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/logs/log-source-labels.ts) | `LogSourceLabels`, `logSourceLabels` |
| [`logs-page-view.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/logs/logs-page-view.tsx) | `LogsPageViewProps` |
| [`logs-table-view.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/logs/logs-table-view.tsx) | `LogsTableViewProps` |
| [`types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/logs/types.ts) | `LogsTableDateFilter`, `LogsTableFacets`, `LogsTableFilterOption`, `UiLogEntry` |

The implementation also exports the `LogsPageView`, `LogCopyIconButton`, `LogsTableView`, `logSourceLabels`, and `logSeverityVariant` functions described in this document. The module tree does not define child sub-modules for Features Logs, so this file is the complete module-level documentation.

## Purpose and Scope

Features Logs presents a consistent way to:

- Search and refresh a log list.
- Display log identifiers, timestamps, severity, tool, source, and details.
- Filter by severity, tool, organization, and date range.
- Render either a card-oriented responsive table or a grid layout.
- Open a log in a new tab, request a quick view, or invoke a host-owned copy action.
- Show skeleton rows while a page is loading.
- Distinguish initial empty states from empty search or filter results.
- Display a log detail drawer with optional status, timestamp, metadata, device card, and custom actions.
- Normalize persisted system-event source values before they reach the table.

The module intentionally does not own API calls or server-side state. This separation lets a standalone logs page, a device-scoped tab, and an organization-scoped view share the same visual and interaction behavior.

## Architecture Overview

The module is organized around a small set of composable view components and display types:

```mermaid
flowchart TD
    Host["Host application"] --> Page["LogsPageView"]
    Host --> Table["LogsTableView"]
    Host --> Drawer["LogDrawer"]
    Host --> Types["UiLogEntry and filter types"]
    Page --> Toolbar["Search and refresh chrome"]
    Page --> Table
    Table --> Columns["Responsive log columns"]
    Table --> Filters["Desktop filters and mobile FilterModal"]
    Table --> States["Loading, empty, and pagination states"]
    Table --> Source["logSourceLabels"]
    Source --> SourceLabel["System or device source label"]
    Drawer --> DrawerFields["Description, metadata, and device card"]
```

### Component Responsibilities

| Component | Responsibility |
|---|---|
| `LogsPageView` | Supplies page layout, refresh action, sticky search toolbar, and the narrow-layout filter trigger. |
| `LogsTableView` | Builds the table columns, applies filter state, renders rows and actions, and coordinates loading, empty, pagination, and mobile-filter behavior. |
| `LogDrawer` | Presents selected log details in a right-side drawer, optionally docked beside the table. |
| `logSourceLabels` | Converts persisted literal `null` source values into user-facing system-event labels. |
| `UiLogEntry` and related types | Define the display-oriented contract between a host data adapter and the views. |
| `logSeverityVariant` | Maps API severity strings to design-system tag variants. |

## Data Contract

The host supplies rows as `UiLogEntry` values. The type is deliberately display-oriented: timestamps are already formatted, status labels are ready for presentation, and descriptions contain the text used by the table and drawer.

```typescript
interface UiLogEntry {
  id: string;
  logId: string;
  timestamp: string;
  status: {
    label: string;
    variant?: LogStatusVariant;
  };
  source: {
    name: string;
    toolType: string;
    icon?: ReactNode;
  };
  device: {
    name: string;
    organization?: string;
  };
  description: {
    title: string;
    details?: string;
  };
}
```

`id` is used as the TanStack table row key. `logId` is the user-visible identifier. The table uses `device` for the Source column because the source display may include both a device and its organization.

### Facets and Filters

`LogsTableFacets` carries the values known by the API:

- `severities` populate the Status filter.
- `toolTypes` populate the Tool filter and are converted to labels through the shared tool utilities.
- `organizations` are already prepared as filter options, allowing the host to control customer naming.

`LogsTableView` receives applied filters as `Record<string, string[]>` and reports changes through `onFilterChange`. Desktop column filters and the mobile filter modal are generated from the same column metadata, so both surfaces expose the same available options.

`LogsTableDateFilter` combines sort direction, an optional date range, and an `onApply` callback. A selected date range counts as an active query, even when no text or column filter is present.

## Page Composition

A typical host composes the views as follows:

```tsx
<LogsPageView
  search={search}
  onSearchChange={setSearch}
  onRefresh={refreshLogs}
  onOpenFilters={openMobileFilters}
>
  <LogsTableView
    logs={logs}
    facets={facets}
    filters={filters}
    onFilterChange={setFilters}
    search={search}
    dateFilter={dateFilter}
    getLogHref={getLogHref}
    onQuickView={openQuickView}
    onLoadMore={loadMore}
    hasNextPage={hasNextPage}
  />
</LogsPageView>
```

The example shows the ownership boundary: the host supplies state and callbacks, while Features Logs supplies layout and interaction rendering. The actual host may add a `metaRow`, custom empty state, copy action, hidden columns, device scoping, organization locking, or a custom table layout.

## Page Chrome and Search

`LogsPageView` wraps its children in `PageLayout` with the title `Logs` and an optional Refresh action. The `showHeader` prop supports embedding the table below a section-specific heading.

The search toolbar:

- Uses a controlled `search` value.
- Calls `onSearchChange` for every input change.
- Remains outside the table so focus is preserved while the host loads results.
- Uses `useStickyToolbar` to publish its measured height through `--sticky-toolbar-h`.
- Keeps the table header flush below the toolbar on layouts with a sticky header.
- Can be hidden when the table reports that there is nothing to search yet.
- Shows a narrow-layout filter button through `onOpenFilters`.

`LogCopyIconButton` is the module's standard copy affordance. It supports a success state through `copied`, a disabled state, and a grid form that uses the table's transparent action-button styling. The host still performs the fetch and clipboard operation.

## Table Layout and Columns

`LogsTableView` supports `layout="cards"` and `layout="grid"`. The same logical columns are rendered through layout-specific metadata:

| Column | Display behavior |
|---|---|
| Log ID | Shows the formatted timestamp above the log identifier. A host can provide a card-layout header containing date controls. |
| Status | Uses a `Tag` with the row's label and mapped variant. |
| Tool | Uses `ToolBadge` after normalizing the tool type and deriving a display label. |
| Source | Shows the device and organization, with system-event normalization applied first. |
| Log Details | Shows a truncated multi-line description. |
| Copy | Invokes the host-provided `renderCopyAction`. |
| Quick View | Calls `onQuickView` for the selected row. |
| Open | Opens the host-provided row URL in a new tab and is hidden below the medium breakpoint in the card layout. |

Columns can be removed with `hiddenColumns`. `organizationLocked` removes the Source filter, which is appropriate when the surrounding page has already fixed the organization. `deviceScoped` changes the empty-state wording and behavior for a device tab.

Row action buttons are protected from row navigation with `data-no-row-click`. During loading they remain visible as static table chrome but are disabled and do not invoke callbacks.

## Filtering and Query State

The table converts the host's `filters` object into TanStack column-filter state. When TanStack reports a new state, the component converts each filter value back into a string array and calls `onFilterChange`.

The following conditions are treated as a query:

- Non-empty search text.
- One or more selected column-filter values.
- A date range.

This distinction controls empty-state behavior. When a query returns no rows, the table keeps its header and controls visible so the user can revise the query. When there is no query and no data, the standalone view can show the onboarding empty state instead.

The mobile `FilterModal` reuses the options generated from the table columns. Its date section commits the date sort and range through the `LogsTableDateFilter` callback together with the filter groups.

## Loading, Empty, and Pagination States

The component has separate handling for initial loading, later-page loading, and empty results:

1. Loading uses placeholder `UiLogEntry` rows, allowing the real cells to draw their own skeleton forms.
2. An empty first page without a query can render the onboarding state titled `No logs yet`.
3. A filtered or searched empty result keeps table controls and displays `No logs found` messaging.
4. A device-scoped empty table explains that logs for that device will appear there.
5. An organization-scoped empty table explains that logs for that customer will appear there.
6. An empty later cursor page is not treated as a global empty state; the pager remains available to return to an earlier page.

The table supports both pagination models:

- A `metaRow` can provide a cursor pager and replace the infinite footer.
- `hasNextPage`, `isFetchingNextPage`, and `onLoadMore` drive `DataTable.InfiniteFooter` when no paged meta row is supplied.

`pageSize` controls the number of skeleton rows for both an initial loading body and a load-more footer.

## Source Normalization

Some historical system-event records persist the literal string `null` in source fields rather than an actual null value. `logSourceLabels` centralizes the compatibility mapping:

- A device name equal to `null` becomes `System`.
- An organization equal to `null` becomes `undefined`.
- Ordinary device and organization names pass through unchanged.

Both the card Source cell and grid Source cell call this helper. Keeping the conversion at the rendering boundary ensures every table presentation handles immutable legacy records consistently without changing the host's data model.

## Detail Drawer

`LogDrawer` renders a right-side `AppLayoutDrawer` titled `Log Details`. Its accessible description is rendered inside the scrollable body rather than in the fixed header, preventing long log text from consuming the panel's usable scroll area.

The drawer accepts:

- `description` for the log body and accessible drawer description.
- An optional status tag and formatted timestamp.
- `infoFields`, rendered as vertically stacked value-and-label pairs.
- `deviceCard`, pinned below the scroll region so it remains visible for long logs.
- `children`, for host actions such as Copy.
- `onClose` and `isOpen` for controlled visibility.
- `docked`, which hides the backdrop and disables outside-click dismissal when the host renders the drawer beside the table.

Empty string values, the em-dash marker, null-like React values, and false values render as the shared em-dash placeholder. String values are truncated with `TruncateText`, while custom React nodes remain available for richer field presentations.

## Severity Mapping

`logSeverityVariant` maps API severity values to design-system tag variants:

| API value | Variant |
|---|---|
| `ERROR` | `error` |
| `WARNING` | `warning` |
| `INFO` | `grey` |
| `CRITICAL` | `critical` |
| Any other value | `success` |

The fallback is intentionally non-throwing so an unfamiliar server value does not prevent a log row from rendering.

## Integration Guidance

When integrating Features Logs:

1. Adapt API records into stable `UiLogEntry` objects before passing them to the table.
2. Format timestamps and status labels in the host adapter.
3. Keep the `logs` array stable between renders where possible, as the table contract expects a stable loaded-row collection.
4. Own server requests, cursor state, search debouncing, date queries, and clipboard access in the host.
5. Pass `facets={null}` while facet data is unknown; the table then renders empty filter option lists rather than inventing values.
6. Provide `getLogHref` only when rows have a valid destination. The Open action remains inert when it is absent.
7. Use `renderCopyAction` when copying requires fetching the complete log payload.
8. Use `deviceScoped` or `organizationLocked` for embedded views so empty text and filter availability match the surrounding context.
9. Use `onHideSearchChange` to let the host hide the page search toolbar during an initial empty state.
10. Keep the detail drawer's long content in `description` or `children`; the drawer body is the intended scroll region.

## Accessibility and Responsive Behavior

The module delegates focus management and drawer semantics to `AppLayoutDrawer`, uses accessible labels for icon-only actions, and keeps interactive row actions separate from row navigation. The page-level filter button has an explicit `Open filters` label, while table actions expose `Copy log details`, `Quick view`, and `Open in new tab` labels.

Responsive behavior is expressed through table column metadata and two presentation layouts. Tool, Source, and Log Details can be hidden at progressively narrower breakpoints, while the grid layout preserves compact secondary lines and action cells. The drawer uses a medium breakpoint width and becomes full-bleed below that breakpoint.

## Extension Points

The module is designed for composition rather than subclassing. Hosts can customize behavior through:

- `renderEmptyState` for branded or workflow-specific onboarding.
- `guideButton` for an onboarding guide action.
- `metaRow` for cursor pagination, result counts, or refresh controls.
- `tableSettings` and `tableMaxHeight` for table container behavior.
- `hiddenColumns` for narrow or embedded contexts.
- `logIdHeader` for date sorting and range controls.
- `renderCopyAction` and `onQuickView` for host-owned row workflows.
- `children` and `deviceCard` in `LogDrawer` for domain-specific detail content.

These extension points preserve a single interaction model while allowing each host surface to supply its own data and navigation rules.
