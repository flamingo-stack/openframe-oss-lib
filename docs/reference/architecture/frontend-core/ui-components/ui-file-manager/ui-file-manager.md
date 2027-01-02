# Ui File Manager

The Ui File Manager module defines the TypeScript contract for a reusable file-browser interface in OpenFrame Frontend Core. It models files and folders, navigation, selection, search, sorting, actions, context menus, icons, empty states, and loading behavior without coupling the component to a storage provider or transport.

The module is centered on data and callback props. A host supplies the current directory and state, while the rendered file manager reports user intent through typed callbacks such as navigation, selection, search, and file actions.

Source: [File Manager Type Definitions](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/file-manager/types.ts)

## Module Scope

The module contains the public contracts used by the file-manager UI:

- `FileItem` describes a file or folder displayed in the table.
- `BreadcrumbItem` describes one navigation segment.
- `FileManagerProps` is the aggregate contract for the complete file-manager surface.
- Specialized prop interfaces divide the surface into breadcrumb, action bar, search, table, row, context-menu, icon, and empty-state concerns.
- `FileType` and `FileAction` constrain file classification and supported commands.

The supplied core component is a type-definition file. It does not implement rendering, persistence, file-system access, upload transport, or authorization. Those responsibilities remain with the consuming application and the concrete UI components that consume these contracts.

## Architecture Overview

Ui File Manager is a presentation-layer boundary. State enters through props, visual subcomponents consume focused prop interfaces, and user gestures leave through callbacks. The host owns side effects and can connect those callbacks to an API, device agent, object store, or local file service.

```mermaid
flowchart LR
    HostApp["Host Application"] -->|"state and callbacks"| FileManager["File Manager Surface"]
    FileManager --> Breadcrumbs["Breadcrumb Navigation"]
    FileManager --> Actions["Action Bar"]
    FileManager --> Search["Search Bar"]
    FileManager --> Table["File Table"]
    Table --> Rows["File Rows"]
    Rows --> ContextMenu["Context Menu"]
    FileManager --> Empty["Empty State"]
    FileManager --> Icons["File Icons"]
    FileManager -->|"user intent"| HostApp
```

## Public Type Model

### File Classification

`FileType` is a closed union with two values:

- `file` identifies a regular file.
- `folder` identifies a navigable directory.

`FileAction` is the command vocabulary exposed by the UI:

- `download`
- `copy`
- `rename`
- `cut`
- `zip`
- `delete`
- `paste`
- `upload`
- `new-folder`

The host should interpret these values and perform the corresponding operation. The type layer does not prescribe how an operation is authorized, executed, retried, or reported to the user.

### File Items

A `FileItem` is the canonical row model:

| Property | Type | Meaning |
|---|---|---|
| `id` | `string` | Stable identifier used by selection and action callbacks. |
| `name` | `string` | Display name of the file or folder. |
| `type` | `FileType` | Whether the item is a file or folder. |
| `size` | `string` and optional | Display-ready size text; folders may omit it. |
| `modified` | `string` | Display-ready modification value. |
| `path` | `string` | Item path, useful for navigation, display, or host operations. |
| `icon` | `ReactNode` and optional | Caller-provided icon override. |
| `isSelected` | `boolean` and optional | Item-level selection hint. |

The model deliberately keeps `size` and `modified` as strings. Formatting, locale, time zone, and provider-specific metadata conversion happen before data reaches the UI.

### Breadcrumb Items

A `BreadcrumbItem` pairs a visible `label` with a navigable `path`. The breadcrumb component does not infer paths or mutate navigation state; it reports the selected path through `onItemClick`.

## Aggregate File Manager Contract

`FileManagerProps` coordinates the complete experience.

### Required State

- `files` is the current list of `FileItem` values.
- `currentPath` identifies the directory currently represented by the table.
- `selectedFiles` contains the IDs selected by the host.

These values make the main component controlled with respect to directory contents and selection. A consumer can update them after handling the callbacks.

### Optional Context and Feature Flags

- `deviceName` and `deviceInfo` provide optional device context.
- `searchQuery` supplies the current search text.
- `showCheckboxes`, `showSearch`, and `showActions` control major UI regions.
- `canPaste` controls whether paste is available.
- `disableSearch` prevents search interaction.
- `isSearching` distinguishes an active search operation from an ordinary directory read.
- `resultsCount` supplies a result total for search or table presentation.
- `className` allows host-level styling composition.

### Loading Behavior

`loading` indicates that the current folder is still being read. The documented behavior is a coordinated loading state: breadcrumb, actions, and search remain visually present but inert, the table header remains real, and rows render their loading form.

`region` controls whether the component announces the loading state through a loading region. It defaults to `true`; a nested file-manager loading surface can set it to `false` when an outer loading region already provides the announcement.

This distinction separates visual loading from accessibility announcement ownership and helps prevent duplicated status announcements.

### Event Callbacks

| Callback | Purpose |
|---|---|
| `onNavigate(path)` | Requests navigation to a path, typically after opening a folder or choosing a breadcrumb. |
| `onBreadcrumbClick(path)` | Reports a breadcrumb selection. |
| `onSearch(query)` | Reports a search query. |
| `onSelectFile(fileId, selected)` | Requests a single-item selection change. |
| `onSelectAll(selected)` | Requests selection or clearing of all visible items. |
| `onFileAction(action, fileId?)` | Reports a file command, optionally scoped to an item. |
| `onFileClick(file)` | Reports a single click on an item. |
| `onFolderOpen(file)` | Reports an explicit request to open a folder. |

All callbacks are optional. This permits read-only, partially interactive, or fully controlled integrations.

## Component Contracts

### Breadcrumb Navigation

`FileManagerBreadcrumbProps` accepts breadcrumb items, an optional item-click callback, and a styling hook. It is intentionally independent of the file list and can be rendered while the directory contents are loading.

### Action Bar

`FileManagerActionBarProps` exposes commands that operate on the current selection or directory:

- Create a folder with `onNewFolder`.
- Paste with `onPaste` when `canPaste` is true.
- Copy and cut the current selection.
- Upload a file.
- Select all visible items.

`hasSelection` allows the action bar to disable or hide commands that require a selection. The action bar does not receive file data directly, so command execution remains a host concern.

### Search Bar

`FileManagerSearchBarProps` supports both controlled input and a submitted search operation:

- `value` is the current query.
- `placeholder` provides input guidance.
- `onChange` reports each edit.
- `onSearch` reports an explicit search request.

This split supports live filtering, submit-based search, or a combination selected by the consumer.

### File Table

`FileManagerTableProps` owns the visible collection and table-level interactions. In addition to the common selection and item callbacks, it supports:

- `resultsCount` for result summaries.
- `showCheckboxes` for bulk selection controls.
- `loading` for row loading presentation.
- `isSearchResult` to distinguish search results from directory contents.
- Sorting by `name`, `size`, or `modified`.
- Sort direction of `asc` or `desc`.

The table reports a requested sort column through `onSort`; the contract does not state whether sorting is local or remote. The host can therefore implement either strategy and pass the resulting order back in `files`.

### Table Rows

`FileManagerTableRowProps` represents one row or one loading placeholder. `file` is optional and nullable because the row can be rendered without item data during a read. Row interactions include selection, click, double-click, context menu, and an action-specific click handler.

The row also accepts a `data-${string}` marker index signature. This permits loading and layout markers, including the documented `data-loading-item` marker, to pass through without adding a separate prop for every page-height or measurement concern.

### Context Menu

`FileManagerContextMenuProps` is a controlled menu contract:

- `open` is the current visibility state.
- `onOpenChange` reports visibility changes.
- `onAction` reports the selected `FileAction`.
- `fileType` can tailor commands for a file or folder.
- `hasSelection` can represent bulk-selection context.
- `trigger` optionally supplies custom trigger content.

The menu reports intent only. It does not execute the action or decide whether a command is permitted.

### File Icons

`FileIconProps` accepts a `FileType`, an optional extension, an optional class name, and a size of `sm`, `md`, or `lg`. This supports folder-specific icons and extension-aware file icons while keeping icon selection separate from row data assembly.

### Empty State

`FileManagerEmptyProps` provides an optional `message`, `description`, and one optional action containing a label and click handler. It can represent an empty directory, an empty search result, or an unavailable view depending on the host-provided copy.

## Interaction Flows

### Directory Navigation

```mermaid
sequenceDiagram
    participant User
    participant Surface as File Manager Surface
    participant Host as Host Application
    participant Provider as File Provider
    User->>Surface: Opens a folder or selects a breadcrumb
    Surface->>Host: onFolderOpen or onBreadcrumbClick with path
    Host->>Provider: Reads the requested path
    Provider-->>Host: Returns FileItem values
    Host-->>Surface: Updates currentPath and files
    Surface-->>User: Renders the directory contents
```

The contract allows the host to use either `onFolderOpen`, `onNavigate`, or a combination. A consumer should choose one consistent navigation policy to avoid duplicate reads.

### Selection and Bulk Actions

```mermaid
flowchart TD
    User["User Selects Items"] --> Row["Table Row"]
    Row -->|"onSelectFile"| Host["Host Selection State"]
    Host --> Table["Updated File Table"]
    Table --> ActionBar["Action Bar"]
    User -->|"Copy, Cut, or Delete"| ActionBar
    ActionBar -->|"onFileAction"| Operation["Host Operation"]
    Operation --> Refresh["Refresh or Update Files"]
    Refresh --> Host
```

`selectedFiles` is the single selection input for the aggregate surface. Consumers should treat callback payloads as requests, then send the authoritative selection back through props.

### Search and Sorting

```mermaid
flowchart LR
    Query["Search Input"] -->|"onChange or onSearch"| SearchState["Host Search State"]
    SearchState --> Request["Local Filter or Provider Request"]
    Request --> Results["FileItem Results"]
    Results --> Table["File Table"]
    Table -->|"onSort"| SortState["Host Sort State"]
    SortState --> Request
```

`isSearching` and `resultsCount` provide presentation context, while `searchQuery` and `files` carry the controlled state. The contracts do not require a particular debounce, pagination, or search backend.

## Loading and Accessibility Model

The loading contracts are designed for stable layout and clear status communication:

1. The aggregate surface can expose navigation and controls in an inert loading form.
2. The table can keep its header while replacing rows with loading forms.
3. A row can render without a `FileItem` while loading.
4. `region` determines whether the surface owns the loading announcement.
5. `data-${string}` markers allow page-level measurement and loading-item identification.

A consumer should keep the loading state synchronized with the read operation and should avoid enabling actions that cannot safely run against incomplete directory contents.

## Data And Control Flow

```mermaid
flowchart TD
    Provider["File Provider"] --> Normalize["Normalize Provider Data"]
    Normalize --> Items["FileItem Collection"]
    Items --> Props["FileManagerProps"]
    Props --> Render["Rendered File Manager"]
    Render --> Intent["Typed Callback Intent"]
    Intent --> HostLogic["Host Logic"]
    HostLogic --> Provider
    HostLogic --> Selection["Selected File IDs"]
    Selection --> Props
```

The normalization step is important because the UI expects display-oriented strings for size and modification time, a stable string ID, and a path suitable for navigation. Provider-specific records should be converted before entering the component boundary.

## Integration Guidance

### Controlled State

Keep `files`, `currentPath`, and `selectedFiles` in the host that performs reads and mutations. Update them in response to callbacks rather than relying on implicit internal mutations.

### Action Dispatch

Use `onFileAction` as a single dispatch boundary when an application wants one command pipeline. Use the specialized action-bar callbacks when the host needs direct handlers for folder creation, upload, or clipboard operations.

### File And Folder Behavior

Use `type` to distinguish navigation from file operations. A folder can be opened through `onFolderOpen`; a regular file can be handled through `onFileClick` or an action such as `download`. The type contract does not force a particular double-click convention.

### Search Results

Set `isSearchResult` on the table when results are not tied to one directory listing. Provide `path` on every result if the UI needs to show location or the host needs to resolve an action against the original directory.

### Empty And Loading States

Prefer an empty state when the read completed successfully and returned no items. Prefer loading when the read is still in progress. Keep the two states distinct so users do not mistake a transient read for an empty directory.

## Dependencies And Boundaries

The file defines only two external type dependencies:

- React's `MouseEvent` type for context-menu row events.
- React's `ReactNode` type for custom icons and menu triggers.

It has no declared data, network, storage, routing, or authentication dependency. The broader published package is `@flamingo-stack/openframe-frontend-core`; this module is one UI contract within that package. Runtime behavior depends on the consuming implementation and the host application's integrations.

## Testing Considerations

The code graph identifies the file-manager table-height test and the `FileManager` story as local references for `FileItem`. Tests and stories should cover at least:

- File and folder rows with and without optional size and icon values.
- Controlled selection, select-all, and selection clearing.
- Breadcrumb navigation and folder opening.
- File actions with and without a selected ID.
- Search input changes and explicit search submission.
- Sorting by each supported column and both directions.
- Loading rows with no `file` value.
- Loading-region ownership when `region` is true or false.
- Empty states with and without an action.
- Context-menu behavior for file, folder, and bulk-selection contexts.

## Design Summary

Ui File Manager is a deliberately provider-neutral contract layer. Its key design choices are controlled state, typed command vocabulary, focused subcomponent props, explicit loading semantics, and callback-based side-effect boundaries. These choices let the same visual surface represent local directories, remote device storage, search results, or another file provider without changing the public UI model.
