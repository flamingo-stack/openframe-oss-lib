# Ui Query Report Reopen Responsive

## Overview

The Ui Query Report Reopen Responsive module is a collection of reusable React and TypeScript UI contracts for query-result presentation, ticket reopening, responsive interaction, search, filtering, status display, and supporting table or detail surfaces. It belongs to the OpenFrame frontend component library and is published through the `@flamingo-stack/openframe-frontend-core` package.

The module is primarily presentational. It accepts data, option lists, loading state, and callbacks from feature-level consumers. It does not own server mutations, query execution, ticket state transitions, or navigation policy. Instead, it standardizes how those concerns are rendered and how user intent is returned to callers.

The module's most domain-specific surfaces are:

- **Query reports**: typed result rows, dynamic columns, card or grid layouts, loading skeletons, CSV-export-compatible table contracts, and empty states.
- **Ticket reopening**: separate technician/admin and end-user workflows with validation, optional reasons, assignment, status, and technician handoff.
- **Responsive interaction**: scroll shadows, responsive icon wrappers, mobile-friendly dialogs, adaptive controls, and sticky actions.
- **Search and selection**: debounced search, filter chips, grouped results, server-side option search, remembered selections, and tag management.
- **Ticket and record presentation**: service cards, stacked rows, badges, indicators, notes, attachments, and status metadata.

## Module Architecture

The module is a UI contract layer. Domain consumers supply state and callbacks, while the components provide consistent layout, accessibility semantics, responsive behavior, and loading treatment.

```mermaid
flowchart LR
    Consumer["Feature Consumer"] --> Report["Query Report Contracts"]
    Consumer --> Reopen["Ticket Reopen Dialogs"]
    Consumer --> Search["Search and Selection Controls"]
    Consumer --> Responsive["Responsive and Scroll Utilities"]
    Consumer --> Presentation["Status and Detail Presentation"]
    Report --> DataTable["Data Table Infrastructure"]
    Reopen --> Modal["Modal and Form Controls"]
    Search --> Popover["Popover and Loading Infrastructure"]
    Responsive --> Browser["Viewport and Resize APIs"]
    Presentation --> Loading["Loading Scope and Skeletons"]
```

### Design Principles

1. **Consumer-owned data and mutations**: callbacks such as `onConfirm`, `onSearchChange`, `onExport`, and `onValueChange` return intent to the host.
2. **Stable visual contracts**: component props describe layout, labels, options, loading, and interaction behavior without requiring consumers to duplicate styling rules.
3. **Loading states preserve geometry**: tables, fields, tags, cards, and navigation controls draw skeletons in the same structural positions as loaded content.
4. **Responsive by default**: controls adapt from desktop rows to mobile stacks or bottom-sheet actions using breakpoint classes and flexible sizing.
5. **Accessible interaction semantics**: listboxes, options, dialogs, labels, selected states, status regions, inert loading surfaces, and keyboard paths are built into the components.
6. **Server-search compatibility**: searchable controls distinguish locally filtered options from server-provided result sets and preserve selected options that are temporarily absent from a response.

## Query Report Surface

### Data Model

The query report uses a flexible row shape:

```typescript
type QueryResultRow = Record<string, string | number | null>;
```

`QueryReportTableProps` defines the complete report surface. It supports an optional title, dynamic result rows, loading, empty-state configuration, fixed starting column widths, explicit column ordering, export controls, header actions, visual variants, layout selection, and styling hooks.

Important defaults and behaviors include:

- `loading` defaults to `false`.
- `loadingRegion` allows the report to either announce its own loading state or render inside another loading region.
- The default skeleton shape is eight rows by six columns.
- `emptyState` supersedes the deprecated `emptyMessage` prop.
- Columns are derived from result object keys unless `columnOrder` supplies an explicit order; unlisted keys are appended.
- CSV export is enabled by default and uses `query-results` as the default filename.
- The `default` variant supports card rows or the grid layout. The `compact` variant uses flat rows with separators and ignores the grid layout setting.

### Grid Rendering

`QueryReportTableGrid` renders a bordered, one-line grid table using the shared `DataTable` and `useDataTable` infrastructure. Its behavior is intentionally narrower than a general-purpose sortable table:

- Every result field becomes a column.
- Sorting is disabled because the columns represent the query's returned shape rather than a client-managed data model.
- Each column starts at `columnWidth` pixels and has a minimum width bounded by the shared text grid minimum.
- Null and undefined values render as `-`.
- While loading, unnamed columns are created from `skeletonColumns`, and the table receives an empty data array.
- Rows use their array index as a stable table row identifier for the rendered result set.
- The grid is suitable for wide reports because horizontal overflow is contained within the table surface.

The grid-specific prop contract is `QueryReportTableGridProps`, while the surrounding report API remains responsible for title bars, export, empty state, and variant selection.

```mermaid
flowchart TD
    Query["Query Result Rows"] --> Derive["Derive Column Keys"]
    Derive --> Order["Apply Explicit Column Order"]
    Order --> Grid["Query Report Grid"]
    Grid --> Cells["One-Line Text Cells"]
    Cells --> Nulls["Null Values Become Dashes"]
    Grid --> Loading["Loading Skeleton Columns"]
    Grid --> Export["Report-Level CSV Export"]
```

### Query Report Contracts

The related types in `query-report-table/types.ts` separate responsibilities cleanly:

- `QueryReportTableHeaderProps` describes ordered columns, width, visual variant, and class customization.
- `QueryReportTableRowProps` describes one result row and its ordered columns.
- `QueryReportTableSkeletonProps` describes skeleton row and column counts, width, variant, and loading-region behavior.
- `QueryReportTableProps` is the consumer-facing aggregate contract.

The module does not execute queries or infer backend schemas. Consumers should normalize backend values into `QueryResultRow[]` and provide the resulting column order explicitly when object-key order is insufficient.

## Ticket Reopen Workflows

The module exposes two intentionally different dialogs because reopening has different actors and backend semantics.

### Technician or Admin Reopen

`ReopenTicketModal` is used when a technician or administrator reopens a resolved or archived ticket. It requires a target status and assignee before confirmation.

`ReopenTicketSelection` contains:

```typescript
interface ReopenTicketSelection {
  statusId: string;
  assigneeId: string;
  reason: string | null;
}
```

The dialog provides:

- A status autocomplete with color swatches and the first option as the fallback selection.
- An assignee autocomplete with avatar-rendered options.
- Optional server-side assignee search through `onAssigneeSearchChange`.
- Preservation of the selected assignee's label and avatar when a server search removes it from the current result page.
- An optional reason field capped and trimmed to 1,000 characters.
- A locked close path and disabled controls while `isPending` is true.
- A desktop footer focused on the Reopen action and a mobile Cancel action.

The component is presentational: `onConfirm` receives the validated selection, while the caller performs the status transition and assignment mutation.

### End-User Reopen Request

`ReopenTicketRequestModal` is used by an end user reopening their own resolved ticket from a closed chat. The backend chooses the target state, so the user does not select a status or assignee.

`ReopenTicketRequestSelection` contains the trimmed optional reason and, only when the option is shown, a handoff flag:

```typescript
interface ReopenTicketRequestSelection {
  reason: string | null;
  handoffToTechnician?: boolean;
}
```

The dialog supports two modes:

- **Fae-closed ticket**: shows the optional “Hand off to a Technician” checkbox and can initialize it through `defaultHandoff`.
- **Technician-closed ticket**: hides the checkbox and omits `handoffToTechnician` from the callback payload.

Both reopen dialogs reseed their local inputs when opening. This avoids showing the previous session's selections for one rendered frame when the modal remains mounted while closed.

```mermaid
sequenceDiagram
    participant User as "User or Technician"
    participant Dialog as "Reopen Dialog"
    participant Consumer as "Feature Consumer"
    participant Backend as "Ticket Backend"

    User->>Dialog: Open reopen workflow
    Dialog->>Dialog: Seed selections and reason
    User->>Dialog: Choose options and enter reason
    User->>Dialog: Confirm reopen
    Dialog->>Consumer: Return trimmed selection
    Consumer->>Backend: Execute reopen mutation
    Backend-->>Consumer: Return mutation result
    Consumer-->>Dialog: Update pending or close state
```

### Shared Ticket Lifecycle Patterns

The reopen modal reuses option types and rendering helpers from the ticket take-over surface:

- `TakeOverStatusOption` adds a status color to an autocomplete option.
- `TakeOverAssigneeOption` adds an optional resolved avatar URL.
- `renderTicketStatusOption` renders a swatch, truncated label, and selected check.
- `renderTicketAssigneeOption` renders a round avatar, truncated label, and selected check.
- `withTicketAssigneeAvatars` attaches avatar nodes to options so the selected field can retain its visual after server searches.

This makes “Take Over” and “Reopen Ticket” use the same status and assignment vocabulary without coupling their confirmation payloads.

## Responsive and Scroll Utilities

### Scroll Fades

`useScrollFade` tracks whether a scrollable element has content beyond its edges. It supports vertical, horizontal, or both axes and updates in response to:

- Scroll events.
- Container resize through `ResizeObserver`.
- Child and text changes through `MutationObserver`.

It returns refs, edge visibility flags, and an `update` callback. `scrollFadeMask` creates a CSS mask for surfaces whose background is not known to the component. `ScrollFadeOverlay` creates a color-aware gradient overlay, and `ScrollShadow` packages the complete relative wrapper, scroll container, and edge overlays.

This is particularly useful for wide query-report tables, long option lists, and responsive navigation where the user needs a visual indication that more content exists.

### Responsive Icons Block

`ResponsiveIconsBlock` is a deliberately minimal wrapper accepting optional children and a class name. It provides a stable integration point for consumers that need responsive icon grouping without imposing layout or behavior of its own.

### Sticky Actions

`useBetweenAnchors` reports whether the viewport is between two anchors. It is intended for displaying a single sticky call to action after the primary action has left the viewport but before a later copy of the action appears.

`StickyActionBar` renders a bottom-fixed action region that:

- Slides into view through a transform.
- Includes safe-area padding for mobile home indicators.
- Is inert, non-clickable, and hidden from assistive technology while not visible.

## Search and Selection Controls

### Search Input

`SearchInput` is a general search field with an optional result popover. It supports controlled and uncontrolled values, debounced query interpretation, grouped results, loading rows, filter chips, custom result rendering, keyboard navigation, and modifier-aware result selection.

Key interaction rules:

- Results become eligible after `minQueryLength`, which defaults to two characters.
- `onChange` receives raw input immediately; debounce applies to dropdown visibility and search interpretation.
- Pressing Enter submits the current value or selects the highlighted result.
- Clearing the field submits an empty string so a previously applied search cannot remain active.
- Mouse result selection forwards modifier keys for consumers that implement background-tab navigation.
- Filter chips are automatically limited to the available width, with hidden chips exposed through a popup.
- Loading results use a status region and skeleton rows rather than a listbox containing invalid option content.

### Searchable Select

`SearchableSelect` is a select-style popover whose first item is a search field. It supports list and grid layouts, custom option rendering, labels, validation errors, loading states, and both local and server search.

In local mode, labels and `keywords` are matched in the browser. In server mode:

- `options` is treated as the server's answer rather than a list to filter.
- The component reports raw queries through `onSearchChange`.
- The query resets to an empty string when the popover closes.
- Settled options remain visible while a new server request is loading.
- The selected option can be remembered after it leaves the current server result page.

### Tag Search and Tag Selection

`TagSearchInput`, `TagSelectDropdown`, `TagKeyValueFilter`, and `TagsManager` cover progressively richer tag workflows:

- `TagSearchInput` displays selected tags inline with automatic overflow handling and a controlled search value.
- `TagSelectDropdown` supports multi-select, search, optional creation, and optional deletion.
- `TagKeyValueFilter` models selections as `key:value` strings and retains an empty key marker so an active key's value section remains visible.
- `TagsManager` supports selection, asynchronous create, rename, delete, retry-safe failure handling, and inline editing.

All tag controls preserve keyboard paths and use shared `Tag`, `Input`, `Button`, and popover primitives.

## Supporting Presentation Components

### Service and Stacked-Row Surfaces

`ServiceCard` presents a service title, subtitle, icon, optional tag, and labeled value rows. It includes standard copy, open, and reveal actions, masks secrets until revealed, avoids exposing masked values in tooltips, and renders value skeletons without removing the row actions from the layout.

`StackedRowsPanel` renders a bordered card of rows with one or more columns, optional arbitrary content, links, leading icons, alignment, breakpoint-based hiding, preview truncation, and list-item loading markers. Its loading rows use the same value and label geometry as loaded rows.

### Status and Text

The status components provide distinct semantics:

- `StatusBadge` is a one-line pill for categorical or generation labels and can render a loading skeleton.
- `StatusIndicator` combines a colored dot and label, with optional external linking.
- `StatusLine` is a plain one-line feed or chat state with working, waiting, success, error, or muted tones.
- `TruncateText` binds truncation to ODS typography and opens a tooltip only when text actually overflows.
- `Tag` provides selected, semantic, outline, badge, compact, large, sentence, and loading variants.
- `SourceTooltip` exposes cited source references as safe external links with optional context and location notes.

### Ticket Detail Surfaces

`TicketInfoSection` composes organization, assignee, device, status, creation date, description, attachments, tags, and notes. Expanded content is intentionally optional and consumer-driven.

The ticket detail supporting components include:

- `TicketDetailSection` for labeled sections.
- `TicketAttachmentsList` for downloadable or deletable files with compact and default densities.
- `TicketNoteCard` for own-note editing and deletion.
- `TicketNotesSection` for adding notes and coordinating note callbacks.
- `TicketStatusConfigRow` for editable or system ticket-status configuration, including colors, drag handles, deletion, loading, and responsive column behavior.

### Navigation and Table Support

The module also contains reusable navigation and table controls that support the report and ticket surfaces:

- `TabNavigation` supports controlled or URL-synchronized tabs, deferred bodies, deep links, progress underlines, overflow shadows, and loading skeletons.
- `TabSelector` provides segmented selection with primary or secondary tones, compact sizing, and horizontal scrolling.
- `SortColumnItem` cycles through ascending, descending, and cleared sort states.
- `TablePagination` supports cursor pagination, first/previous/next controls, loading locks, and optional rows-per-page selection.
- `TableRowsPerPage` builds the rows-per-page menu from a caller-provided option list.
- `StickyActionBar` supplies a mobile-safe action area for workflows that need persistent confirmation controls.

## Loading and Accessibility Model

Loading behavior is a cross-cutting contract rather than an afterthought. Components use loading scopes and explicit loading props to determine whether read data should be replaced by a skeleton.

Common rules are:

- Static labels and written copy can remain visible while dynamic values load.
- Skeletons preserve the loaded component's padding, type scale, row count, and column shape.
- Interactive controls are disabled or made inert while their related operation is pending.
- Loading regions announce status such as “Loading results” or “Loading options.”
- Popover result containers avoid assigning `listbox` semantics while their contents are status or skeleton rows.
- Dialog close behavior is blocked during pending confirmations to prevent duplicate or contradictory operations.
- Truncated values use accessible tooltips where the full value is meaningful.

## Data and Event Flow

The module follows a unidirectional interaction model:

```mermaid
flowchart TD
    State["Consumer State"] --> Props["Component Props"]
    Props --> Render["Responsive Render"]
    Render --> User["User Interaction"]
    User --> Callback["Callback Payload"]
    Callback --> Mutation["Consumer Mutation or Navigation"]
    Mutation --> State
    Props --> LoadingState["Loading or Pending State"]
    LoadingState --> Skeleton["Geometry-Preserving Skeleton"]
```

A component generally owns only transient presentation state such as an open popover, highlighted result, local input text, selected dialog fields, or a revealed secret. Durable state and side effects remain with the consumer.

## Integration Guidance

### Query Reports

1. Normalize backend query output into `QueryResultRow[]`.
2. Provide `columnOrder` when the backend's object-key order is not the desired display order.
3. Set `loadingRegion` to `false` when the report is nested inside a page-level loading region.
4. Choose `layout="grid"` for wide, one-line tabular results and `layout="cards"` when each row needs a more adaptive presentation.
5. Keep export handling in the consumer and use `onExport` for notifications or analytics.

### Reopen Dialogs

1. Use `ReopenTicketModal` for technician/admin actions requiring status and assignment.
2. Use `ReopenTicketRequestModal` for end-user requests where the backend determines the target state.
3. Pass `isPending` during the mutation and clear it only after the consumer has handled success or failure.
4. Debounce server search in the consumer before passing `onAssigneeSearchChange`.
5. Supply `initialAssigneeOption` when the selected assignee may not be present in the first server response.
6. Treat `reason: null` as intentionally blank; the components trim whitespace and cap the value at 1,000 characters.

### Search Controls

1. Use local filtering for small, stable option sets.
2. Use server search for large or permission-scoped sets and treat the options prop as the server response.
3. Preserve selected option metadata when server pages can omit the current selection.
4. Keep result IDs stable so keyboard highlighting and selection remain predictable.
5. Use loading row counts that reflect the host query's expected page size.

## Source Components

The module's core contracts are implemented in the following OpenFrame frontend source files:

- `openframe-frontend-core/src/components/ui/query-report-table/query-report-table-grid.tsx`
- `openframe-frontend-core/src/components/ui/query-report-table/types.ts`
- `openframe-frontend-core/src/components/ui/reopen-ticket-modal.tsx`
- `openframe-frontend-core/src/components/ui/reopen-ticket-request-modal.tsx`
- `openframe-frontend-core/src/components/ui/responsive-icons-block-stub.tsx`
- `openframe-frontend-core/src/components/ui/scroll-fade.tsx`
- Search and selection controls in `openframe-frontend-core/src/components/ui/search-input.tsx`, `searchable-select.tsx`, `tag-search-input.tsx`, `tag-select-dropdown.tsx`, `tag-key-value-filter.tsx`, and `tags-manager.tsx`.
- Presentation and ticket surfaces in `service-card.tsx`, `stacked-rows-panel.tsx`, `status-badge.tsx`, `status-indicator.tsx`, `status-line.tsx`, `ticket-info-section.tsx`, `ticket-attachments-list.tsx`, `ticket-note-card.tsx`, and `ticket-notes-section.tsx`.

The package containing these components is published as `@flamingo-stack/openframe-frontend-core` version `0.0.108` by the OpenFrame OSS Library.
