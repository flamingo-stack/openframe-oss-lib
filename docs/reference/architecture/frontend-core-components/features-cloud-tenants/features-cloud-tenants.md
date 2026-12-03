# Features Cloud Tenants

## Purpose

The Features Cloud Tenants module provides the reusable frontend presentation and table infrastructure for browsing cloud directory tenants. It supports two related views:

- **Single-customer tenants**, where each tenant belongs to one customer and the list shows tenant, customer, access, and an open action.
- **Multi-customer tenants**, where one directory can serve several customers and the list additionally shows licence usage and column filters.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. It is a presentation-layer module: hosts supply rows, navigation URLs, filter options, pagination or infinite-loading callbacks, and the relative-time clock. The module renders those inputs consistently without owning data fetching or GraphQL types.

## Module Boundaries

The module is implemented under `openframe-frontend-core/src/components/features/cloud-tenants/` and is composed of eight focused files:

| File | Responsibility |
| --- | --- |
| `tenants-table-view.tsx` | Public table entry point, multi-customer table, discriminated view selection, filtering, pagination, loading, and responsive layout. |
| `single-customer-tenants-table-view.tsx` | Single-customer table variant and its customer/access cell implementations. |
| `tenant-row.ts` | Shared row contracts for single-customer and multi-customer data. |
| `tenant-presentation.ts` | Provider marks, access-state labels, date formatting, user-count labels, unattributed-user labels, and licence summaries. |
| `tenant-cell.tsx` | Tenant provider mark, tenant name, and domain cell. |
| `tenant-customer-cell.tsx` | Multi-customer customer summary and user-count cell. |
| `tenant-access-cell.tsx` | Access status, last-read, and paused-sync cell. |
| `tenant-licenses-cell.tsx` | Assigned, purchased, unused, and unavailable-licence cell. |
| `tenants-table-columns.ts` | Shared responsive column metadata and widths. |

The table also consumes shared library primitives such as `DataTable`, `useDataTable`, `useLoadingScope`, `Tag`, `TruncateText`, `SquareAvatar`, and the generated provider icons. Those primitives own generic table behavior and visual controls; Features Cloud Tenants supplies tenant-specific contracts and presentation decisions.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host Application"] --> Props["Tenant Table Props"]
    Props --> View["TenantsTableView"]
    View --> Single["Single-Customer View"]
    View --> Multi["Multi-Customer View"]
    Single --> Shared["Shared Tenant Cells and Presentation"]
    Multi --> Shared
    Shared --> Table["DataTable Primitives"]
    Shared --> Rows["Tenant Row Contracts"]
    Shared --> Layout["Responsive Column Metadata"]
    Table --> UI["Cards or Grid UI"]
```

The host owns the data lifecycle. It may provide already-loaded rows, stale rows during a deferred search, a cursor pager through `metaRow`, or an infinite-loading callback. The table keeps those concerns at the boundary and remains usable with ordinary arrays of row objects.

## Public Entry Point and Variant Selection

`TenantsTableView` accepts a discriminated union of props:

- `variant: 'multi-customer'` selects the multi-customer implementation.
- Omitting `variant` selects the single-customer implementation.
- Single-customer props reject `filters` at compile time with `filters?: never`.
- Multi-customer props require `variant: 'multi-customer'` and accept optional filter configuration.

This design prevents a host from accidentally passing multi-customer rows to the single-customer renderer. It also preserves the default behavior expected by existing hosts while allowing the newer multi-customer experience to opt in explicitly.

```mermaid
flowchart TD
    Input["TenantsTableView Props"] --> Decision{{"variant is multi-customer?"}}
    Decision -->|"yes"| Multi["Multi-Customer Tenant Table"]
    Decision -->|"no"| Single["Single-Customer Tenant Table"]
    Multi --> MultiRows["MultiCustomerTenantRow[]"]
    Single --> SingleRows["TenantRow[]"]
```

## Data Model

### Shared Tenant Fields

`TenantRowBase` contains the fields rendered by both variants:

- `id`: stable row identity used by the data table.
- `name`: the tenant name in the connected directory.
- `provider`: a provider enum value represented as a string at this library boundary.
- `domain`: optional tenant domain.
- `userCount`: users read from the directory, absent before the first read.
- `accessState`: the result of the latest access probe.
- `lastReadAt`: the last directory data-read instant, absent when no read has occurred.

The library deliberately accepts provider and access values as strings. This keeps the package independent of generated product schema types and permits a backend to be ahead of the frontend schema. Unknown values receive neutral fallback presentation rather than causing the list to fail.

### Single-Customer Rows

`TenantRow` extends the shared fields with exactly one `customer`. This is the default list model and is rendered by `SingleCustomerTenantsTableView`.

### Multi-Customer Rows

`MultiCustomerTenantRow` extends the shared fields with:

- `customers`: an ordered, possibly empty list of customers.
- `unattributedUserCount`: users not claimed by any customer rule.
- `syncPaused`: whether a person paused synchronization.
- `licenses`: optional licence usage data.

`TenantLicenseSummary` contains `assigned`, optional `purchased`, and optional `unused` values. When purchased seats are unavailable, the presentation reports that total availability is not provided instead of fabricating a denominator.

## Rendering And Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host Application"
    participant View as "TenantsTableView"
    participant Table as "DataTable"
    participant Cell as "Tenant Cells"
    participant Browser as "Browser"

    Host->>View: Provide rows, navigation, filters, and loading state
    View->>View: Select single or multi-customer variant
    View->>Table: Build typed columns and row identity
    Table->>Cell: Render tenant-specific cells
    Cell->>Cell: Apply presentation and loading rules
    Table->>Browser: Render cards or responsive grid
    Browser->>Host: Invoke row navigation, filters, or load-more callbacks
```

## Single-Customer View

`SingleCustomerTenantsTableView` renders four columns:

1. **Tenant**: provider mark, tenant name, and domain.
2. **Customers**: customer avatar, customer name, and synchronized user count.
3. **Access**: access-state tag and, on wider layouts, the last-read value.
4. **Open**: an icon button that opens the row destination in a new tab.

The row itself is a link through `rowHref`. The open action intentionally uses a button and `openInNewTab` rather than nesting an anchor inside the row link. While loading, that action is disabled and remains visually present as stable table chrome.

The single-customer list does not accept filters or licence data. Its `search` value is used only to explain an empty result, for example that no tenant matches a name, domain, or customer search.

## Multi-Customer View

The multi-customer renderer adds two columns to the shared tenant and access columns:

1. **Tenant**
2. **Customers**
3. **Licences**
4. **Access**
5. **Open**

The customer cell names the first customer, displays a `+N` count for additional customers, and shows the synchronized user count below. It can instead show an unattributed-user warning or `Never read` when the directory has not yet been read.

The licence cell displays assigned seats over purchased seats, followed by unused or over-assigned seats. When purchased seats are unavailable, it displays the assigned count and `Total not available`.

The access cell displays the connection state and either a relative or calendar-formatted last-read value. When `syncPaused` is true, it displays `Sync paused` instead of the last-read line.

## Filtering

The multi-customer view supports optional header funnels for four columns:

- tenant
- customer
- licenses
- access

The host provides `DataTableFilterOption` arrays and the current selection map through `TenantsTableFilters`. The view translates selections into the data table's `ColumnFiltersState`, then converts table updates back into a plain record for `onChange`.

Filtering is intentionally controlled by the host. The table draws controls and reports selections, but it does not fetch or filter the source collection itself. A column omitted from `options` has no funnel. A column supplied with an empty option list still has a header-level filter surface, which can be useful while options are loading. The optional `pending` flag keeps those controls inert while filter choices are in flight.

## Responsive Layout

`TENANT_COLUMNS` and `SINGLE_CUSTOMER_TENANT_COLUMNS` provide the same layout metadata to live cells and grid settings. This avoids layout shifts between skeleton rows and loaded rows.

Responsive behavior is deliberately asymmetric:

- The tenant column is flexible but never narrower than the provider mark and the beginning of the tenant name.
- Customer columns disappear at the configured breakpoint in compact layouts.
- Licence columns disappear earlier than the other desktop-only content.
- Access remains visible on narrow screens as a compact tag.
- The open action remains a fixed-width trailing control.
- Grid mode receives dedicated one-line cell renderers and marks the open action as an action column.

The `layout`, `tableMaxHeight`, and `tableSettings` values are passed to shared `dataTableLayoutProps`, allowing the host to choose cards or grid without changing tenant-specific rendering logic.

## Loading, Pending, And Pagination

### Initial Loading

The views read `useLoadingScope()` and create placeholder rows with `dataTableLoadingRows`. Each real cell remains mounted and draws its own loading state. This keeps the skeleton structurally equivalent to loaded content and avoids a second, divergent skeleton implementation.

The default skeleton size is 20 rows and can be overridden with `skeletonRows`. Loading rows contain stable synthetic IDs, empty text fields, and the minimum shape required by the selected row contract.

### Pending Refetches

`isPending` represents stale rows during a deferred search or similar refetch. Existing rows stay mounted and receive reduced opacity rather than disappearing. The associated meta row is also marked as loading so controls do not imply that stale results are final.

### Cursor Pagination

A host can provide `metaRow` with pager controls. When the meta row is present, it replaces the infinite-load footer and can display the current range and total count. Pager controls wait during pending work while the range remains visible.

### Infinite Loading

When no pager is supplied, `onLoadMore` enables `DataTable.InfiniteFooter` after the current rows. `hasNextPage` and `isFetchingNextPage` control whether the footer offers another request and whether that request is in progress.

## Presentation Rules

### Provider Marks

`providerMark` maps known providers to accessible generated logos:

- `MICROSOFT_365` uses the Microsoft 365 mark.
- `GOOGLE_WORKSPACE` uses the Google mark.

Unknown providers retain their raw value as the accessible label and use a neutral coding-fork mark. This provides a visible and accessible fallback for forward-compatible backend values.

### Access States

`accessStateTag` maps known access states to stable labels and tag variants:

| State | Label | Variant |
| --- | --- | --- |
| `DISCONNECTED` | Disconnected | Error |
| `NOT_AUTHORISED` | Not authorised | Error |
| `CONSENT_REVOKED` | Consent revoked | Error |
| `READ_ONLY` | Read only | Grey |
| `WRITE_AVAILABLE` | Write available | Outline |
| `WRITE_ENABLED` | Write enabled | Success |

Unknown or empty states render their raw value, or the shared empty marker `—`, using the neutral grey variant.

### Last-Read Formatting

`formatLastRead` treats the timestamp as the time directory data was read, not the time of the access probe. Valid timestamps less than one day old use relative time. Older timestamps use a calendar date. Invalid, missing, or empty timestamps use `—`.

The parser normalizes timestamps with more than three fractional-second digits before constructing a `Date`, improving compatibility with browsers that reject extended fractional precision.

### User Counts And Attribution

The single-customer view uses title-case `User` and `Users`. The multi-customer view uses lowercase `user` and `users` to match its list design. Missing counts use `—`.

When `unattributedUserCount` is positive, the multi-customer customer cell shows either `N unattributed` or `N of M unattributed` and applies warning styling. A zero or absent unattributed count has no warning treatment.

### Licence Summaries

`licenseSummaryLines` handles three cases:

1. No summary: `—` with no detail line.
2. No purchased total: assigned count over `Total not available`.
3. Purchased total available: assigned of purchased over unused, or over-assigned when the calculated unused value is negative.

Unused seats receive warning styling when they are at least 10 percent of purchased seats. This threshold is centralized in `tenant-presentation.ts`.

## Accessibility And Interaction Details

- Provider logos receive an accessible label when rendered as standalone marks.
- Customer avatars use the customer name as their alternative text and fallback.
- The open action has an explicit `Open [tenant] in new tab` label.
- Long tenant names, domains, customer names, and status details use truncation components rather than overflowing the table.
- Nested anchors are avoided because the entire row is navigable.
- Loading controls are disabled or inert while their associated data is being read.
- The access and licence cells preserve semantic text even when their visual form is a skeleton.

## Integration Contract

A host integrating the module should:

1. Choose the row type that matches the desired variant.
2. Supply a stable `id` for every row.
3. Pass a `getHref` function that returns the tenant details destination.
4. Keep filtering, search, and data fetching outside the component.
5. Pass `totalCount` when the visible rows are only a page or partial result.
6. Use `metaRow` for cursor pagination or `onLoadMore` for infinite loading, not both for the same list.
7. Pass a fixed `now` value when a parent needs deterministic relative-time rendering, such as tests or coordinated refreshes.
8. Provide `syncPaused`, attribution counts, and licence values only for the multi-customer variant.

## Failure And Forward-Compatibility Behavior

The module is intentionally defensive at presentation boundaries. Unknown providers and access states remain renderable, invalid timestamps become the empty marker, missing licence totals are explicit, and missing customer or user data does not prevent the row from rendering. This allows a backend rollout to precede a frontend schema update without blank cells or a table-wide failure.

## Related Library Responsibilities

Features Cloud Tenants relies on shared components from the same frontend library for generic concerns:

- Data table state, column filters, row links, meta rows, skeleton rows, and infinite footers come from the UI data-table primitives.
- Loading scope propagation comes from the loading-scope primitive.
- Tags, truncation, avatars, buttons, and generated provider icons provide the visual and accessibility primitives.
- Date and presentation utilities provide relative-time, calendar-date, and enum-fallback behavior.

Those dependencies are intentionally not reimplemented here. Changes to their public contracts can affect this module's rendering and should be treated as a library compatibility change.

## Source Location

The implementation is published from the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib) under `openframe-frontend-core/src/components/features/cloud-tenants/`. The package is consumed by OpenFrame frontend applications through the published frontend-core artifact.
