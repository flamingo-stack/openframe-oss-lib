# Table Pagination

The Table Pagination module provides the reusable pagination footer for cursor-paginated tables in OpenFrame Frontend Core. It combines navigation state, asynchronous loading behavior, and an optional rows-per-page selector into an accessible navigation region.

The module is implemented in `openframe-frontend-core/src/components/ui/table-pagination.tsx` and `openframe-frontend-core/src/components/ui/table-rows-per-page.tsx`. It is part of the `ui-tab-navigation-selector-table` area of Frontend Core and is intended to be placed beside table range metadata rather than inside the scrolling rows.

## Purpose And Scope

Table Pagination is deliberately cursor-oriented:

- It exposes Previous, Next, and optional First actions instead of page-number buttons.
- It passes the current cursor to navigation callbacks so the host can request the next result window.
- It disables navigation while a page is loading, preventing duplicate cursor requests.
- It can render a rows-per-page menu when the host supplies page-size state.
- It preserves a stable layout while the first page is still being fetched through `TABLE_PAGINATION_PENDING`.

The component does not fetch data, own URL state, calculate total pages, or render table rows. The host owns those responsibilities and supplies the pager state and callbacks.

## Architecture Overview

```mermaid
flowchart LR
    HostTable["Table host"] --> PagerState["TablePagerState"]
    HostTable --> Pagination["TablePagination"]
    Pagination --> LoadingScope["useLoadingScope"]
    Pagination --> RowsMenu["TableRowsPerPage"]
    Pagination --> Button["Button"]
    RowsMenu --> Dropdown["DropdownButton"]
    Pagination --> Icons["Chevron icons"]
    Pagination --> CursorCallbacks["Cursor callbacks"]
    CursorCallbacks --> HostTable
```

### Component Responsibilities

| Component or symbol | Responsibility |
| --- | --- |
| `TablePagerState` | Describes the current cursor position, page position when known, available directions, and navigation callbacks. |
| `TablePaginationProps` | Defines the public input contract for the pagination navigation region. |
| `TablePagination` | Coordinates loading state, cursor guards, button visibility, and optional page-size controls. |
| `TablePaginationRowsPerPage` | Configures the optional page-size menu supplied to `TablePagination`. |
| `TableRowsPerPageProps` | Defines the lower-level contract for the page-size menu component. |
| `TableRowsPerPage` | Converts numeric page-size options into radio-style dropdown items. |
| `TABLE_PAGINATION_PENDING` | Supplies a layout-preserving state while the initial page is unresolved. |
| `isFirstPagerPage` | Normalizes explicit first-page state and fallback page-index rules. |

## Public State Model

### `TablePagerState`

`TablePagerState` is the adapter between a host table's data source and the visual pager.

| Property | Type | Meaning |
| --- | --- | --- |
| `hasNextPage` | `boolean` | Enables Next when a later result window exists. |
| `hasPreviousPage` | `boolean` | Enables Previous when a prior result window exists. Defaults to `false`. |
| `isFirstPage` | `boolean` | Explicitly identifies the first page when the host knows it. |
| `page` | `number` | Optional one-based page index used only for First-button rules and fallback first-page detection. |
| `startCursor` | `string \| null` | Cursor representing the beginning of the current result window. |
| `endCursor` | `string \| null` | Cursor representing the end of the current result window. |
| `onNext` | `(cursor: string) => void` | Host callback for moving forward with `endCursor`. |
| `onPrevious` | `(cursor: string) => void` | Host callback for moving backward with `startCursor`, or an empty string when no start cursor exists. |
| `onFirst` | `() => void` | Optional host callback for returning to the first page. |

The state supports both indexed and cursor-only hosts. When `isFirstPage` is omitted, `isFirstPagerPage` treats an absent page index or a page index less than or equal to one as the first page.

### `TablePaginationRowsPerPage`

The optional `rowsPerPage` prop enables the page-size menu. Its `onChange` callback belongs to the host because changing the page size must normally reset the table to its first page and trigger a new query.

| Property | Type | Default |
| --- | --- | --- |
| `pageSize` | `number` | The first configured option, or `0` when no option exists. |
| `options` | `readonly number[]` | `[20, 50, 100]`. |
| `onChange` | `(pageSize: number) => void` | Required callback for requesting a new page size. |

### `TablePaginationProps`

| Property | Type | Meaning |
| --- | --- | --- |
| `pager` | `TablePagerState` | Required navigation state and callbacks. |
| `loading` | `boolean` | Disables all controls while the supplied page is being read. Defaults to `false`. |
| `rowsPerPage` | `TablePaginationRowsPerPage` | Optional page-size configuration. When omitted, no page-size menu is rendered. |
| `className` | `string` | Optional classes merged into the navigation container. |

## Navigation Behavior

The rendered controls follow a small set of intentional rules:

1. Next is always rendered, but it is disabled unless `hasNextPage`, `onNext`, and a usable `endCursor` are present when clicked.
2. Previous is rendered only when `onPrevious` exists. It is disabled when `hasPreviousPage` is false or while loading.
3. First is rendered only when `onFirst` exists, the current page is not the first page, and the page is not page two. On page two, Previous already provides the route to page one.
4. First is a quiet transparent icon button. Previous and Next are outline icon buttons.
5. No page numbers are rendered because the backend contract is cursor-based.
6. The rows-per-page menu appears on the left of the arrow group and is disabled during loading.

```mermaid
flowchart TD
    Start["Receive pager state"] --> FirstCheck{"First page?"}
    FirstCheck -->|"Yes"| NoFirst["Do not render First"]
    FirstCheck -->|"No"| PageCheck{"Page index is 2?"}
    PageCheck -->|"Yes"| NoFirst
    PageCheck -->|"No"| RenderFirst["Render First when onFirst exists"]
    NoFirst --> Previous["Render Previous when onPrevious exists"]
    RenderFirst --> Previous
    Previous --> Next["Render Next"]
    Next --> DisableCheck{"Loading or unavailable?"}
    DisableCheck -->|"Yes"| Disabled["Disable controls"]
    DisableCheck -->|"No"| Ready["Accept cursor navigation"]
```

### Cursor Guards

`handleNext` calls `onNext` only when all of the following are true:

- `hasNextPage` is true.
- `endCursor` is a non-empty string.
- `onNext` exists.

`handlePrevious` calls `onPrevious` only when `hasPreviousPage` is true. It passes `startCursor ?? ''`, allowing a history-backed or index-backed implementation to use an empty cursor when no start cursor is available.

These guards keep a visually enabled-looking callback from issuing an invalid request when a host has incomplete page information.

## Loading And Initial State

The effective loading state is the logical OR of the component's `loading` prop and the loading state returned by `useLoadingScope`. This allows a parent loading scope to coordinate the pager with the table query while still permitting a local loading flag.

When loading is true:

- First, Previous, and Next are disabled.
- The rows-per-page menu is disabled.
- A second Next click cannot resend the same `endCursor`.
- The existing layout remains in place.

`TABLE_PAGINATION_PENDING` is intended for the period before the first response supplies page information. It marks the table as being on its first page, reports no available previous or next page, and supplies no-op callbacks. The host should pass it with `loading: true`; the controls remain present for stable layout but cannot initiate navigation.

```mermaid
sequenceDiagram
    participant Host as Table host
    participant Pager as TablePagination
    participant Scope as Loading scope
    participant Backend as Page backend

    Host->>Pager: Render pending state with loading
    Pager->>Scope: Read scoped loading state
    Scope-->>Pager: Loading is true
    Pager-->>Host: Render disabled controls
    Host->>Pager: Render resolved pager state
    Pager->>Host: User selects Next
    Pager->>Pager: Check hasNextPage and endCursor
    Pager->>Host: Invoke onNext(endCursor)
    Host->>Backend: Request next cursor window
    Backend-->>Host: Return rows and pageInfo
    Host->>Pager: Render updated pager state
```

## Rows-Per-Page Flow

When `rowsPerPage` is supplied, `TablePagination` derives the active option list from `rowsPerPage.options` or `DEFAULT_PAGE_SIZE_OPTIONS`. It derives the displayed size from `rowsPerPage.pageSize` or the first option in that list.

`TableRowsPerPage` uses `useMemo` to map each numeric option to a radio item:

- The item identifier is the string form of the number.
- The label is formatted as `N per page`.
- The item is checked when its number equals the current `pageSize`.
- Selecting an item invokes the host's `onChange` callback.

```mermaid
flowchart LR
    PageConfig["rowsPerPage configuration"] --> Options["Resolve options"]
    Options --> Items["Build radio items"]
    Items --> Dropdown["DropdownButton"]
    Dropdown --> Change["User selects page size"]
    Change --> HostChange["Host onChange callback"]
    HostChange --> Reset["Host resets to first page"]
    Reset --> Query["Host requests new page window"]
```

A host should reset its cursor and page position when the page size changes. The component disables the menu during loading but does not itself perform the reset or data request.

## Layout And Accessibility

The root element is a `nav` with `aria-label="Pagination"` and the `data-table-pagination` marker. The navigation is a flexible, non-shrinking control row:

- The optional rows-per-page control is placed first.
- The arrow group is pushed to the right with an automatic margin.
- Below the content's medium breakpoint, the row can span the available width while retaining the menu-left and arrows-right arrangement.
- `className` is merged with the component's base layout classes through `cn`.

Each button has an explicit accessible label:

- `Go to first page`
- `Go to previous page`
- `Go to next page`

The rows-per-page dropdown uses an accessible label containing the active size, such as `Rows per page: 20`. The dropdown items use radio semantics so the selected size is represented explicitly.

Disabled arrow buttons receive `ARROW_CLASS`, which applies the table-ground background for disabled and `aria-disabled` states while retaining the dimmed icon treatment supplied by the button styling.

## Integration Contract

A typical host supplies cursor state and owns the request lifecycle:

```tsx
const pager: TablePagerState = {
  hasNextPage: Boolean(pageInfo?.hasNextPage),
  hasPreviousPage: Boolean(pageInfo?.hasPreviousPage),
  isFirstPage: currentPage === 1,
  page: currentPage,
  startCursor: pageInfo?.startCursor,
  endCursor: pageInfo?.endCursor,
  onNext: cursor => loadPage({ after: cursor, first: pageSize }),
  onPrevious: cursor => loadPage({ before: cursor, last: pageSize }),
  onFirst: () => loadFirstPage({ first: pageSize }),
};

<TablePagination
  pager={pager}
  loading={isLoading}
  rowsPerPage={{
    pageSize,
    options: [20, 50, 100],
    onChange: nextPageSize => loadFirstPage({ first: nextPageSize }),
  }}
/>
```

The example shows the integration boundary rather than a built-in query implementation. A host may use browser history, route state, GraphQL page information, or another cursor source, provided it maps that source to `TablePagerState`.

## Dependency Relationships

The module has two local component layers and a small set of presentation dependencies.

```mermaid
classDiagram
    class TablePaginationProps {
        +TablePagerState pager
        +boolean loading
        +TablePaginationRowsPerPage rowsPerPage
        +string className
    }
    class TablePagerState {
        +boolean hasNextPage
        +boolean hasPreviousPage
        +boolean isFirstPage
        +number page
        +string startCursor
        +string endCursor
        +onNext(cursor)
        +onPrevious(cursor)
        +onFirst()
    }
    class TablePaginationRowsPerPage {
        +number pageSize
        +number[] options
        +onChange(pageSize)
    }
    class TableRowsPerPageProps {
        +number pageSize
        +number[] options
        +onChange(pageSize)
        +boolean disabled
    }
    TablePaginationProps --> TablePagerState
    TablePaginationProps --> TablePaginationRowsPerPage
    TablePaginationRowsPerPage --> TableRowsPerPageProps
```

Runtime imports used by the implementation are:

- `cn` for merging the caller's classes with the navigation layout.
- Chevron icon components for Previous, Next, and First affordances.
- `Button` for the accessible, disabled-aware icon controls.
- `useLoadingScope` for parent-level loading coordination.
- `TableRowsPerPage` for the optional page-size menu.
- `DropdownButton` inside `TableRowsPerPage` for the radio-style option list.

## Invariants And Edge Cases

- `hasNextPage` alone does not enable a usable Next action; `onNext` must exist and the handler must receive a non-empty end cursor.
- A missing `hasPreviousPage` is treated as false.
- A missing `isFirstPage` is resolved from `page`; no page index is treated as the first page for cursor-only hosts.
- First is hidden on page two even if `onFirst` exists because Previous is sufficient there.
- If `rowsPerPage.options` is empty, the fallback page size is `0`; hosts should provide at least one positive option for a meaningful menu.
- The component does not validate that `pageSize` appears in `options`; the host is responsible for keeping those values consistent.
- The pending state intentionally reports no next page. It is a presentation state for the initial load, not a claim that the eventual data set has no next page.
- The component renders no pager-level empty-state decision. Whether an empty result should hide pagination is determined by the host and its supplied state.

## Testing And Maintenance Guidance

Tests or review checks for this module should cover:

1. First-page fallback when `isFirstPage` is absent and `page` is absent, one, or greater than one.
2. First-button visibility on page one, page two, and page three.
3. Next behavior with missing callback, missing cursor, and `hasNextPage` set to false.
4. Previous behavior with and without `startCursor`.
5. Loading from both the local prop and `useLoadingScope`.
6. Rows-per-page defaults, custom options, checked state, and disabled state.
7. Accessible labels and the `nav` landmark.
8. Stable rendering with `TABLE_PAGINATION_PENDING`.

Changes to `TablePagerState` are public API changes because the component is published as part of the Frontend Core package and its consumers supply this state directly. Preserve cursor semantics and loading guards when extending the contract.

## Source Files

- `openframe-frontend-core/src/components/ui/table-pagination.tsx`
- `openframe-frontend-core/src/components/ui/table-rows-per-page.tsx`
