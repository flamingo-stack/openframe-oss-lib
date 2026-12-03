# Software Package Rows

The Software Package Rows module provides the typed model and presentation fields for one or more software-installation or software-update entries. Each row combines a supported package manager, an optional catalog package, package metadata, and a guarded remove action. The module keeps package-catalog querying in the host application while supplying the reusable layout and row-editing behavior.

The module is part of the frontend software feature set in the OpenFrame OSS Library. It is consumed by a parent form that owns the collection of rows and the persistence or scheduling workflow.

## Responsibilities

The Software Package Rows module is responsible for:

- Defining the selected catalog package shape through `SelectedPackage`.
- Defining the editable row shape through `SoftwareRow`.
- Creating a new row with a stable caller-provided key and the default `BREW` package manager.
- Rendering package-manager selection through the shared package-manager registry.
- Rendering a host-provided package search field through a render slot.
- Displaying the selected package description and current version.
- Reporting edits through immutable `onChange` callbacks.
- Reporting removal through `onRemove`, while preventing removal when the host marks the row as non-removable.

It does not own package searching, catalog fetching, row-list state, installation, update execution, or backend persistence.

## Module Structure

The module has two source files:

| Source file | Main responsibility |
| --- | --- |
| `software-row.ts` | Domain types and the `newSoftwareRow` factory. |
| `software-row-fields.tsx` | React field composition, display formatting, package-manager selection, and remove control. |

The implementation also consumes the local `package-managers` module for the `SupportedPackageManager` type, manager registry, labels, and icons. Shared UI primitives provide the select, button, truncation, and icon behavior.

## Architecture Overview

```mermaid
flowchart LR
    HostForm["Software Feature Form"] --> RowState["Software Row State"]
    RowState --> RowFields["Software Row Fields"]
    RowFields --> ManagerRegistry["Package Manager Registry"]
    RowFields --> SearchSlot["Package Search Slot"]
    RowFields --> SharedUI["Shared UI Components"]
    SearchSlot --> Catalog["Host Package Catalog"]
    RowFields --> Callbacks["onChange and onRemove"]
    Callbacks --> RowState
```

The host form owns state and supplies a search implementation. `SoftwareRowFields` is deliberately controlled: it receives the current row and emits the next row instead of maintaining a second copy of the row state.

## Core Data Model

### Selected Package

`SelectedPackage` represents the catalog item selected for a row:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Catalog identity for the selected package. |
| `name` | `string` | Human-readable package name. |
| `description` | `string \| null` | Catalog description, when available. |
| `version` | `string \| null` | Catalog-reported version, when available. |
| `packageType` | `'FORMULA' \| 'CASK' \| null` | Homebrew-specific distinction between a formula and a cask. |

The package is retained as one object rather than reduced to an identifier. This allows the row to display the description and version immediately after selection and preserves the Homebrew package-type distinction for callers.

### Software Row

`SoftwareRow` represents one editable `Package Manager + Software Name` entry:

| Field | Type | Meaning |
| --- | --- | --- |
| `key` | `string` | Stable identity for rendering and host-side collection updates. |
| `packageManager` | `SupportedPackageManager` | Manager used to interpret and install the package. |
| `pkg` | `SelectedPackage \| null` | Selected catalog package, or `null` while no package is selected. |

A row may exist before a package is chosen. This is why `pkg` is nullable and why the view renders empty metadata cells instead of assuming a selection is present.

### Default Row Creation

`newSoftwareRow(key)` returns:

- The supplied `key` unchanged.
- `packageManager: 'BREW'`.
- `pkg: null`.

The factory centralizes the initial state and avoids duplicating defaults in row-list callers. Changing the package manager later intentionally clears `pkg`, because a package selected for one manager should not silently remain selected after the manager changes.

## Component API

### `PackageSearchSlotProps`

The `PackageSearchSlotProps` contract is the integration boundary for package search:

- `packageManager` identifies the manager for which results should be queried.
- `value` is the current selected package or `null`.
- `onChange` accepts a selected package or `null`.

The slot is manager-aware, so a host can query the appropriate catalog without the row component knowing how data is fetched, filtered, debounced, or cached.

### `SoftwareRowFieldsProps`

`SoftwareRowFields` accepts:

| Prop | Purpose |
| --- | --- |
| `row` | Current controlled row value. |
| `removable` | Whether the remove button is enabled. |
| `onChange` | Receives the complete next `SoftwareRow`. |
| `onRemove` | Requests removal of this row. |
| `renderPackageSearch` | Renders the host-owned package-search field. |

`renderPackageSearch` returns a `ReactNode`, allowing the product application to provide a data-bound picker while tests or fixtures can provide a static implementation.

## Rendering Layout

The component renders four conceptual areas:

1. **Package Manager** — a select populated from `PACKAGE_MANAGERS`.
2. **Software Name** — the host-provided package-search slot.
3. **Description** — a read-only `InfoCell` based on the selected package.
4. **Current Version and Remove** — a read-only version cell plus a guarded remove button.

The outer container uses a vertical layout by default and switches to a horizontal, bottom-aligned layout at the `content-lg` breakpoint. Each content area is allowed to shrink so long values do not force the row beyond its container.

```mermaid
flowchart TD
    Row["Software Row Fields"] --> Manager["Package Manager Select"]
    Row --> Search["Software Name Search Slot"]
    Row --> Description["Description Info Cell"]
    Row --> Version["Current Version Info Cell"]
    Row --> Remove["Remove Button"]
    Manager -->|"Manager changes"| Reset["Clear Selected Package"]
    Search -->|"Package changes"| Updated["Emit Updated Row"]
    Remove -->|"Enabled only when removable"| RemoveRequest["Emit Remove Request"]
```

## Interaction Flows

### Selecting A Package Manager

When the select changes, the component creates a new row by spreading the existing row and replacing:

- `packageManager` with the selected supported value.
- `pkg` with `null`.

The reset prevents a package selected under the previous manager from being displayed or submitted under an incompatible manager.

### Selecting Or Clearing A Package

The search slot receives the current manager and selected package. When its writer invokes `onChange`, the component spreads the row and replaces only `pkg`. Passing `null` is supported, so the host can clear a previous selection without reconstructing the row.

### Removing A Row

The remove button always has `type="button"` so it does not submit an enclosing form. It uses the `removable` prop as its disabled state and calls `onRemove` only through the button interaction. A non-removable row remains visible but cannot be removed through this control.

```mermaid
sequenceDiagram
    participant Form as Host Form
    participant Fields as Software Row Fields
    participant Search as Package Search Slot
    participant Catalog as Package Catalog

    Form->>Fields: Pass row and callbacks
    Fields->>Search: Pass manager, value, and onChange
    Search->>Catalog: Query packages for manager
    Catalog-->>Search: Return catalog results
    Search-->>Fields: Return selected package
    Fields-->>Form: Emit updated row
    Form->>Fields: Change package manager
    Fields-->>Form: Emit manager change with package cleared
    Form->>Fields: Set removable state
    Fields-->>Form: Emit remove request when enabled
```

## State And Invariants

The host should preserve these invariants when managing a row collection:

- `key` remains stable for the lifetime of a row. It should not be regenerated on every render.
- `packageManager` is always a value accepted by `SupportedPackageManager`.
- `pkg` is either `null` or a complete `SelectedPackage` object.
- A package selected under a manager is cleared when the manager changes.
- Row changes replace the affected row rather than mutating the existing object.
- A row marked non-removable remains in the collection until the host changes that policy.

The component itself enforces the manager-change reset and emits immutable object updates. Collection-level uniqueness, ordering, validation, and submission rules remain the responsibility of the parent form.

## Empty And Long Values

`InfoCell` handles absent metadata consistently:

- A non-empty value is rendered through `TruncateText`.
- A missing or empty value is represented by an em dash.
- The field label remains visible below the value.

This behavior applies to both description and current version. It lets partially populated catalog records render safely without conditional layout logic in the parent form.

## Dependency Boundaries

### Package Manager Registry

The component imports the package-manager type and registry from `package-managers`. The registry supplies:

- The set of selectable managers.
- Display labels.
- Manager-specific icons.

`SoftwareRowFields` does not hard-code the option list, so adding a supported manager can be centralized in that registry.

### Shared UI Layer

The component uses shared `Button`, `Select`, `SelectContent`, `SelectItem`, `SelectTrigger`, `SelectValue`, and `TruncateText` primitives. It also uses the generated `TrashIcon`. These dependencies provide visual consistency and keep accessibility and styling concerns out of the row model.

### Host-Owned Search

The package-search implementation is intentionally external. This prevents the reusable row from coupling to a specific API, query library, catalog schema, or asynchronous state model. The host can provide a production picker, a test double, or a static selector through the same slot.

## Data Flow And Ownership

```mermaid
flowchart LR
    CatalogData["Catalog Data"] --> HostSearch["Host Package Search"]
    HostSearch -->|"SelectedPackage or null"| SearchSlot["Package Search Slot"]
    SearchSlot --> RowUpdate["onChange row"]
    ManagerSelect["Manager Select"] --> ManagerUpdate["onChange row with pkg null"]
    RowUpdate --> FormState["Parent Form State"]
    ManagerUpdate --> FormState
    FormState --> RowView["Software Row Fields"]
    RemoveControl["Remove Control"] -->|"onRemove"| FormState
```

The single source of truth is the parent form state. The row fields component is a projection of that state plus an event surface for edits.

## Usage Pattern

A parent form typically follows this sequence:

1. Create a row with `newSoftwareRow` and a stable key.
2. Store rows in the parent form state.
3. Render `SoftwareRowFields` for each row.
4. Replace the matching row when `onChange` fires.
5. Remove the matching row when `onRemove` fires and removal is allowed.
6. Supply a `renderPackageSearch` implementation that uses the row's package manager.
7. Submit or schedule the resulting rows through the surrounding software-action workflow.

The row module does not prescribe how rows are added, how many rows are allowed, or how the final values are sent to the server.

## Testing Considerations

Tests for this module should verify behavior rather than implementation details:

- `newSoftwareRow` preserves its key and applies the expected defaults.
- The package-manager select renders all entries supplied by the registry.
- Changing the manager emits the new manager and clears the selected package.
- The search slot receives the current manager and selected package.
- A package selected through the slot is emitted in the next row.
- Description and version render their values when present and an em dash when absent.
- Long metadata is passed through the truncation primitive.
- The remove button is disabled when `removable` is false.
- The remove callback is available for removable rows.
- The remove control does not submit an enclosing form.

## Extension Guidance

When extending the module:

- Add package-manager options to the package-manager registry rather than duplicating them in the row fields component.
- Preserve `SelectedPackage` as the catalog-facing value object unless all consumers can migrate together.
- Keep manager changes destructive to the current package selection unless cross-manager compatibility is explicitly established.
- Add new read-only metadata through the existing `InfoCell` pattern to preserve empty-state and truncation behavior.
- Keep asynchronous catalog behavior in the host-provided search slot.
- Preserve controlled-component semantics and immutable callback updates.

## Summary

Software Package Rows is a focused frontend boundary between software-form state and package-catalog UI. `software-row.ts` defines stable, nullable row data and its default factory. `software-row-fields.tsx` renders the manager selector, host-owned package search, catalog metadata, and guarded removal action. Together, the files provide a reusable row without taking ownership of catalog access, collection state, or software execution.
