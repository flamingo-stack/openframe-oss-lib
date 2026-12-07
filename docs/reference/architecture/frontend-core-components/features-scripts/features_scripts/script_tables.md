# Script Tables

The Features Scripts/Script Tables module provides reusable, presentational tables for the script library, script schedules, and script execution history. It converts host-provided view models into the shared `DataTable` experience, including card and grid layouts, responsive columns, loading skeletons, empty states, row navigation, optional actions, and open-in-new-tab controls.

The module belongs to the frontend components library and does not fetch data or own filtering, sorting, pagination, polling, or URL state. A host page supplies rows and presentation-ready values, then composes the tables with its own data-loading and page-level controls.

## Responsibilities

The module has five closely related responsibilities:

- Render script-library rows with name, description, shell type, supported operating systems, author, actions, and navigation.
- Render schedule rows with the script name, supported operating systems, start trigger or date, repeat interval, device count, actions, and navigation.
- Render execution-history rows with execution identity, status, device, initiator, source, result, and navigation.
- Keep card and grid presentations aligned through one column-layout model and separate cell renderers where the layouts need different density.
- Present known execution statuses consistently, including whether an execution remains in flight.

## Architecture Overview

The tables are thin view layers. Their inputs are intentionally shaped for display, while shared UI primitives provide layout, loading, row interaction, and responsive behavior.

```mermaid
flowchart LR
    HostPage["Host page"] --> ViewModel["Display view models"]
    ViewModel --> ScriptTable["ScriptsTable"]
    ViewModel --> ScheduleTable["ScriptSchedulesTable"]
    ViewModel --> ExecutionTable["ScriptExecutionsTable"]
    ScriptTable --> TablePrimitive["Shared DataTable"]
    ScheduleTable --> TablePrimitive
    ExecutionTable --> TablePrimitive
    TablePrimitive --> CardLayout["Card layout"]
    TablePrimitive --> GridLayout["Grid layout"]
    ScriptTable --> ColumnLayouts["ScriptsTableColumnLayout"]
    ScheduleTable --> ColumnLayouts
    ExecutionTable --> ColumnLayouts
    ExecutionTable --> StatusPresentation["ScriptExecutionStatusPresentation"]
```

### Component Boundaries

| Component | Primary Purpose | Data Ownership |
| --- | --- | --- |
| `ScriptsTable` | Displays the reusable script library table. | Host owns script retrieval and row mapping. |
| `ScriptSchedulesTable` | Displays schedules and their timing and device scope. | Host owns schedule retrieval and formatting. |
| `ScriptExecutionsTable` | Displays execution history for a script or schedule. | Host owns execution retrieval, filtering, and polling. |
| `ScriptShellBadge` | Maps a shell identifier to an icon and human label. | The component owns shell presentation lookup; the host supplies the identifier. |
| `ScriptsTableColumnLayout` | Defines widths, visibility, labels, and grid behavior. | The module owns standard layouts; hosts may provide execution layouts or hide columns. |
| `ScriptExecutionStatusPresentation` | Maps execution statuses to labels, colors, and in-flight behavior. | The module owns the canonical presentation contract. |

## Supported Table Types

### Script Library Table

`ScriptsTable` accepts `ScriptTableRow` values. Each row contains:

- `id`: Stable table row identity.
- `name`: Script name.
- `description`: Optional description displayed below the name where space permits.
- `shellType`: Lowercase shell identifier, such as `powershell`.
- `supportedPlatforms`: Operating-system identifiers, such as `windows`, `darwin`, or `linux`.
- `author`: Optional author information with name, initials, and optional image.
- `href`: Optional detail-page destination used for row navigation and the open-in-new-tab action.

The table renders shell identity with `ScriptShellBadge` in card rows and `ScriptShellGridCell` in grid rows. Operating systems use `OSTypeBadgeGroup`. Author information uses an avatar in both layouts, with truncation in the card layout and a `DataTableCell` representation in the grid layout.

### Schedule Table

`ScriptSchedulesTable` accepts `ScriptScheduleTableRow` values. Each row contains:

- `id`: Stable table row identity.
- `name` and optional `description`: The scheduled script identity.
- `supportedPlatforms`: Operating-system identifiers.
- `startsAt`: Optional formatted date and time.
- `trigger`: Optional trigger text used when there is no calendar date, such as a device-online trigger.
- `repeat`: Optional formatted repeat description, such as `Every day`.
- `deviceCount`: Number of target devices.
- `href`: Optional schedule detail-page destination.

The date-time cell gives precedence to `startsAt`. When `startsAt` is absent, the table displays `trigger`. A missing value renders no date-time content. The table can also add a host-supplied row menu through `renderActions`.

### Execution History Table

`ScriptExecutionsTable` accepts `ScriptExecutionTableRow` values. Each row contains:

- `id`: Stable table row identity.
- `executionId`: Display identifier for the execution.
- `timestamp`: Already formatted dispatch time.
- `status`: Execution status identifier.
- `machineName` and optional `organization`: Target-device information.
- `initiator`: Display name, initials, and optional image for the initiating user or actor.
- `source`: Optional dispatch source, such as `MANUAL`, `SCHEDULED`, or `AI_ASSISTANT`.
- `scriptName`: Optional script name for views that combine executions from multiple scripts.
- `result`: Optional execution output.
- `href`: Optional execution detail-page destination.

The execution table supports `renderSubRow`, allowing a host to place additional content under a row, such as the complete execution output. Its default column arrangement omits a row-menu implementation because the product's execution action is represented by the execution identifier and destination controls.

## Column Layout Model

`ScriptsTableColumnLayout` is a data-only contract shared by the three tables. Keeping the layout independent from React components allows the loaded table, skeleton rows, and page picture to use the same widths.

Important fields include:

- `id` and optional `header`: Stable column identity and visible header.
- `width`: Utility-class width used by card rows.
- `size`: Grid width in pixels.
- `minSize`: Minimum grid width for content that combines text with an icon or avatar.
- `label`: Sentence-case name shown in grid settings.
- `gridSecondLine`: Indicates that grid cells have a second line and that loading cells need two bars.
- `gridKind`: Marks fixed action columns.
- `hideAt`: Responsive breakpoint at which a card column is hidden.
- `align`: Right alignment for action-oriented columns.
- `sortable`, `filterable`, and `dateFilterable`: Metadata for the host page's controls and header presentation.

The standard layouts are:

- `SCRIPTS_TABLE_COLUMNS`: Name, shell type, operating system, author, actions, and open.
- `SCHEDULES_TABLE_COLUMNS`: Script, operating system, date and time, repeat, devices, actions, and open.
- `EXECUTIONS_TABLE_COLUMNS`: Execution, status, device, initiator, result, actions, and open.

The tables themselves disable TanStack table sorting because sorting and filtering belong to the live page. Column metadata can still describe the controls that a host page displays.

```mermaid
flowchart TD
    Layout["ScriptsTableColumnLayout"] --> CardWidth["Card row width"]
    Layout --> GridWidth["Grid size and minimum size"]
    Layout --> Visibility["Responsive visibility"]
    Layout --> Metadata["Filter, date, and sort metadata"]
    CardWidth --> CardTable["Card table"]
    GridWidth --> GridTable["Grid table"]
    Visibility --> ResponsiveTable["Responsive table"]
    Metadata --> HostControls["Host page controls"]
```

## Rendering And Data Flow

The host maps API or application data into one of the row interfaces. The table then builds column definitions, selects the correct card or grid renderer, creates a table instance, and passes it to the shared table body.

```mermaid
sequenceDiagram
    participant Host as Host page
    participant Table as Script table
    participant Scope as Loading scope
    participant Data as DataTable
    participant User as User
    Host->>Table: Pass rows and table options
    Table->>Scope: Read loading state
    Scope-->>Table: Loading or ready
    Table->>Table: Build column definitions
    Table->>Data: Create table with stable row IDs
    Data-->>User: Render header and rows
    User->>Data: Select row or open destination
    Data-->>Host: Navigate through row href
```

### Row Identity And Navigation

All three tables configure `useDataTable` with a row-ID function based on `row.id`. This keeps row identity stable when data is refreshed and allows the shared table to coordinate row rendering.

When `href` is present, the table provides it to the shared body through `rowHref`. An empty or missing `href` produces no row destination. The open-in-new-tab cell is also rendered only when `href` is defined.

### Card And Grid Rendering

Each table defines card-oriented cells and, where needed, grid-oriented cells:

- Card cells can show multiple lines, avatars, badges, truncated text, or expanded content.
- Grid cells use `DataTableCell` or dedicated grid components to keep content on one line.
- The same column ID and layout metadata are used in both forms.
- The grid layout can place the results slot in `DataTable.Meta`, while the card layout places it in the header's right slot.

## Loading, Empty, And Ready States

Loading has one effective switch: the explicit `isLoading` prop or the surrounding `useLoadingScope()` value. If either is active, the table supplies generated placeholder rows through `dataTableLoadingRows`.

Each table uses a loading-row factory with the same stable ID shape as a real row:

- `loadingScript` clears script fields and preserves the row key.
- `loadingSchedule` clears schedule fields and preserves the row key.
- `loadingExecution` clears execution fields and preserves the row key.

The real cell components receive these empty values and draw their own loading forms. This keeps skeleton geometry aligned with loaded content instead of creating a separate approximate skeleton layout.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Loading: isLoading or loading scope
    Loading --> Ready: rows available
    Ready --> Empty: rows empty
    Empty --> Loading: request starts
    Empty --> Ready: nonempty result
    Loading --> Empty: request completes empty
```

Behavior shared by the tables:

- The header is shown while loading so the table reserves its column structure.
- The header is shown when rows exist.
- An empty message is shown when loading has finished and there are no rows.
- `skeletonRows` overrides the shared default skeleton count.
- `loadingCells` tells the shared body to use the cells' loading presentations.

Default empty messages are `No scripts found.`, `No schedules found.`, and `No executions found.` respectively.

## Responsive Layout And Customization

The table components extend `FeatureTableLayoutProps`, so hosts can select the layout and pass table sizing and settings through the shared layout adapter. The default layout is `cards`; the grid layout is available when the host needs a denser, column-oriented presentation.

Supported customization includes:

- `hideColumns`: Remove columns by ID without changing row data.
- `renderActions`: Add a host-owned row menu to scripts or schedules.
- `rightSlot`: Add page-level content, commonly a result count, to the header.
- `stickyHeader` and `stickyHeaderOffset`: Configure schedule and script header stickiness.
- `tableMaxHeight` and `tableSettings`: Forward shared table layout configuration.
- `compact`: Reduce execution-row density.
- `renderSubRow`: Add execution-specific content beneath a row.
- `columns`: Replace the execution table's standard arrangement with a narrower or otherwise host-specific layout.

Column hiding happens after the table's column definitions are assembled. This means cell renderers and loading behavior remain consistent even when a host removes optional columns.

## Shell Presentation

`ScriptShellBadge` accepts a lowercase shell ID and resolves it through `scriptShellType`. A recognized shell renders its icon and human-readable label. An unrecognized shell still renders the raw value, which preserves information while allowing the shell registry to grow independently.

When a loading scope is active and the value is empty, the badge renders an icon-sized skeleton and a text skeleton. `ScriptShellGridCell` mirrors this behavior through a grid-specific `DataTableCell`.

## Execution Status Presentation

`ScriptExecutionStatusPresentation` is a framework-independent status contract. The canonical map is exhaustive for the known statuses:

| Status | Label | Variant | In Flight |
| --- | --- | --- | --- |
| `QUEUED` | Queued | `grey` | Yes |
| `RUNNING` | Running | `warning` | Yes |
| `SUCCESS` | Completed | `success` | No |
| `FAILED` | Failed | `error` | No |

`scriptExecutionStatus` returns the presentation for a known nonempty status and `undefined` for an unknown or empty value. The exhaustive `satisfies Record<...>` declaration makes additions to the product status type visible to TypeScript consumers that update the contract.

The `inFlight` flag is useful to a host page that polls execution state. The table itself remains presentational; polling and refresh scheduling are outside this module.

## Integration Flow

A typical host integration follows this sequence:

1. Fetch scripts, schedules, or executions in the host page.
2. Format timestamps, dates, repeat descriptions, names, and organization labels for display.
3. Map the result into the relevant row interface.
4. Pass the rows and `isLoading` state to the table.
5. Supply `href` values for row navigation and optional action renderers where needed.
6. Use `scriptExecutionStatus` to drive status badges and polling decisions in execution-specific host UI.
7. Handle filtering, sorting, pagination, and refetching outside the table.

```mermaid
flowchart TD
    Fetch["Fetch feature data"] --> Map["Map to table row view model"]
    Map --> LoadingCheck{{"Data ready?"}}
    LoadingCheck -->|"No"| Skeleton["Render loading rows"]
    LoadingCheck -->|"Yes"| RowsCheck{{"Rows present?"}}
    RowsCheck -->|"No"| Empty["Render empty message"]
    RowsCheck -->|"Yes"| Render["Render table rows"]
    Render --> Navigate["Navigate using href"]
    Render --> Actions["Render host actions"]
    Render --> Refresh["Host filters, pages, or refreshes"]
    Refresh --> Fetch
```

## Invariants And Extension Guidance

- Keep `id` stable and unique within the supplied row collection.
- Provide display-ready values; the tables do not parse dates, statuses, shell IDs, or operating-system identifiers.
- Preserve the known execution status keys when adding a new execution state, and update the status presentation map deliberately.
- Add a column to the appropriate standard layout before relying on it in a table. Keep the card width, grid size, label, and loading-line metadata synchronized.
- Use `hideColumns` for contextual views rather than mutating row models.
- Keep page-level data operations outside the presentational table so the same table works for live pages, loading pictures, and compact embedded views.
- When adding a cell that combines an icon or avatar with text, set an appropriate `minSize` so the grid does not collapse the content.

## Module Fit

Features Scripts/Script Tables is a frontend library module published as part of `@flamingo-stack/openframe-frontend-core`. It consumes shared frontend primitives such as `DataTable`, loading-scope hooks, skeleton components, avatars, operating-system badges, and feature-table layout helpers. It does not directly depend on the backend service modules represented elsewhere in the broader module tree; backend data is integrated by the host application through the row view models described above.
