# Changelog And Roadmap

The Changelog And Roadmap module provides client-side editing primitives for product-release content in OpenFrame's frontend component library. It covers two related workflows:

- Managing structured changelog entries grouped by release category.
- Linking roadmap work items by ClickUp task ID.

The module is located under `openframe-frontend-core` in the `features-capability-cards-changelog` feature area. It is presentation and state-management code: callers own the source of truth and receive updated arrays through `onChange` callbacks.

## Scope And Responsibilities

The module contains three UI components and three public TypeScript contracts:

| Component or contract | Responsibility |
| --- | --- |
| `ChangelogManager` | Edits one collection of `ChangelogEntry` values with expandable rows, creation, deletion, field updates, optional tags, and optional visibility controls. |
| `ChangelogSectionsManager` | Composes four `ChangelogManager` instances for Features Added, Bugs Fixed, Improvements, and Breaking Changes. |
| `ClickUpTasksManager` | Adapts `ArrayEntryManager` for adding and removing ClickUp task links. |
| `ChangelogTagOption` | Defines the value and display label for optional entry tags. |
| `ChangelogSectionsManagerProps` | Defines the four changelog collections and their change handlers. |
| `ClickUpTaskLink` | Stores a ClickUp task identifier and optional display order. |
| `ClickUpTasksManagerProps` | Defines task data, updates, presentation, and row-label customization. |

The module does not fetch release data, persist changes, call ClickUp, or perform validation beyond the UI behavior shown in the supplied components. Those responsibilities remain with the host feature.

## Architecture Overview

```mermaid
flowchart TD
    Host["Release Editor or Host Feature"] --> Sections["ChangelogSectionsManager"]
    Host --> Tasks["ClickUpTasksManager"]
    Sections --> Features["ChangelogManager: Features Added"]
    Sections --> Bugs["ChangelogManager: Bugs Fixed"]
    Sections --> Improvements["ChangelogManager: Improvements"]
    Sections --> Breaking["ChangelogManager: Breaking Changes"]
    Tasks --> ArrayManager["ArrayEntryManager"]
    Features --> EntryType["ChangelogEntry"]
    Bugs --> EntryType
    Improvements --> EntryType
    Breaking --> EntryType
    Host --> ProductRelease["Product Release Types"]
    ProductRelease --> EntryType
```

`ChangelogSectionsManager` is the higher-level composition component. `ChangelogManager` is the reusable editor for a single array. `ClickUpTasksManager` is intentionally narrower and delegates generic array-row behavior to `ArrayEntryManager`.

## Component Relationships

### Changelog Manager

`ChangelogManager` accepts a title, an array of `ChangelogEntry` objects, and an `onChange` callback. It renders one expandable card per entry and exposes the following behavior:

- Adds a blank entry with an empty title and description.
- Expands a newly added entry immediately.
- Displays the title in the collapsed header, or a new-entry prompt when the title is blank.
- Updates the title, description, and optional tag through immutable array replacements.
- Removes an entry and reindexes the expanded-row state that follows it.
- Optionally expands all entries when `expandAll` is enabled.
- Optionally adds a public or internal visibility toggle.
- Optionally adds a tag selector and displays the selected tag as a badge.
- Allows host features to customize field labels and placeholders.

The component uses controlled data. It does not mutate the incoming `entries` array; each edit creates a new array and sends it to `onChange`.

### Changelog Sections Manager

`ChangelogSectionsManager` provides a fixed product-release taxonomy. It renders four independent `ChangelogManager` instances inside one bordered container:

1. Features Added
2. Bugs Fixed
3. Improvements
4. Breaking Changes

Each section has its own array and callback. This keeps updates localized and allows the host to store each category in its corresponding release model field. The shared `expandAll` flag is passed to every section, which is useful when content has just been populated by an enrichment process.

### ClickUp Tasks Manager

`ClickUpTasksManager` specializes `ArrayEntryManager` for roadmap tasks. Its data model contains only the ClickUp task ID and an optional display order:

```typescript
interface ClickUpTaskLink {
  clickup_task_id: string;
  display_order?: number;
}
```

The component supplies task-specific defaults:

- Title: `ClickUp Roadmap Tasks`
- Add action: `Add Task`
- Placeholder: `Task ID (e.g., 86cq2uabk)`
- Empty state: no ClickUp tasks linked
- Icon: a lightbulb
- Field key: `clickup_task_id`

A host can provide `renderLabel` to replace the plain task ID row label with hydrated information such as a mirrored task title or status. The component still stores only the task ID in its controlled value.

## Changelog Data Flow

The changelog editor follows a unidirectional controlled-component pattern. User actions produce a new array, and the host decides how that array is stored or persisted.

```mermaid
sequenceDiagram
    participant Host as Host Feature
    participant Sections as Changelog Sections Manager
    participant Manager as Changelog Manager
    participant User as Editor User
    User->>Manager: Add, edit, toggle, or remove entry
    Manager->>Manager: Create updated entry array
    Manager-->>Host: onChange(updated entries)
    Host->>Sections: Render new section props
    Sections->>Manager: Pass current entries and callback
    Manager-->>User: Render current controlled state
```

For a single section, `ChangelogSectionsManager` does not merge or transform the arrays. Each section callback is passed directly to its corresponding `ChangelogManager`.

## Entry Lifecycle

```mermaid
flowchart TD
    Start["Section rendered"] --> Add["User selects Add Entry"]
    Add --> Create["Create blank ChangelogEntry"]
    Create --> Expand["Mark new row as expanded"]
    Expand --> Edit["Edit title, description, or tag"]
    Edit --> Emit["Emit updated entries"]
    Emit --> Review["Review collapsed or expanded row"]
    Review --> Visibility{"Visibility toggle enabled?"}
    Visibility -->|"Yes"| Toggle["Switch public or internal"]
    Visibility -->|"No"| Remove{"Remove entry?"}
    Toggle --> Emit
    Review --> Remove
    Remove -->|"Yes"| Delete["Filter entry and reindex expanded rows"]
    Remove -->|"No"| Edit
    Delete --> Emit
```

### Adding Entries

When a user adds an entry, the manager creates a `ChangelogEntry` with empty `title` and `description` fields. If configured, it also initializes:

- `visibility` to `public` when visibility controls are enabled.
- `tag` to the first configured tag option when tag options are non-empty.

The new row index is added to the local expanded-index set, so the editor is immediately visible.

### Editing Entries

The title and description inputs are controlled by the current entry values. Each change copies the entries array, replaces only the selected entry, and calls `onChange`. The title field prevents the Enter key from submitting or introducing an unintended interaction; descriptions support multiline text through a textarea.

### Removing Entries

Removal filters the selected index from the controlled array. The component separately updates its local expanded-index set:

- Indices before the removed row remain unchanged.
- Indices after the removed row decrement by one.
- The removed index is discarded.

This prevents expansion state from referring to the wrong row after deletion.

### Visibility

Visibility controls are opt-in through `showVisibilityToggle`. When enabled, the header displays an eye icon for public content and an eye-off icon for internal content. Existing entries without a visibility value are treated as public for display and toggling. Product-release usage can leave the option disabled, while investor-update usage can enable it.

### Tags

Tags are opt-in through `tagOptions`. Each option has a machine-oriented `value` and display-oriented `label`. The selected label appears in the collapsed header as a status badge, and the expanded row provides a select control. The selected value is stored on the entry as `tag`.

## Expand-All Behavior

`expandAll` has two responsibilities:

1. It supplies the initial expanded state when the component mounts with entries.
2. It expands every row when the flag changes to true or when the number of entries changes while the flag is already true.

This supports asynchronous enrichment flows in which entries are inserted after the editor has mounted. The component tracks the previous `expandAll` value and entry count to synchronize its local expansion state with those prop changes.

When `expandAll` is false, the component does not automatically collapse existing rows. It only stops applying expansion to later prop changes. This preserves a user's current interaction state.

## Roadmap Task Flow

```mermaid
flowchart LR
    Host["Roadmap Host"] --> TaskManager["ClickUpTasksManager"]
    TaskManager --> ArrayManager["ArrayEntryManager"]
    ArrayManager --> AddTask["Add task ID"]
    ArrayManager --> EditTask["Edit or remove task row"]
    AddTask --> Change["onChange(updated task links)"]
    EditTask --> Change
    Change --> Host
    Host --> Hydrate["Optional task metadata hydration"]
    Hydrate --> Label["renderLabel(item, index)"]
    Label --> ArrayManager
```

`ClickUpTasksManager` does not resolve task IDs itself. A host can hydrate task metadata and pass a `renderLabel` function, allowing the generic row manager to display richer task context without changing the persisted `ClickUpTaskLink` shape.

## Public Contracts

### `ChangelogTagOption`

```typescript
interface ChangelogTagOption {
  value: string;
  label: string;
}
```

Use stable values for persistence and human-readable labels for the select menu and header badge.

### `ChangelogSectionsManagerProps`

The contract requires four arrays of `ChangelogEntry` values and four independent callbacks:

```typescript
interface ChangelogSectionsManagerProps {
  featuresAdded: ChangelogEntry[];
  bugsFixed: ChangelogEntry[];
  improvements: ChangelogEntry[];
  breakingChanges: ChangelogEntry[];
  onFeaturesAddedChange: (entries: ChangelogEntry[]) => void;
  onBugsFixedChange: (entries: ChangelogEntry[]) => void;
  onImprovementsChange: (entries: ChangelogEntry[]) => void;
  onBreakingChangesChange: (entries: ChangelogEntry[]) => void;
  className?: string;
  expandAll?: boolean;
}
```

The supplied source imports `ChangelogEntry` from the shared product-release types. Its complete shape is owned by that shared type module rather than redefined here.

### `ClickUpTasksManagerProps`

The task manager accepts controlled task links and optional presentation hooks:

```typescript
interface ClickUpTasksManagerProps {
  tasks: ClickUpTaskLink[];
  onChange: (tasks: ClickUpTaskLink[]) => void;
  title?: ReactNode;
  className?: string;
  renderLabel?: (item: ClickUpTaskLink, index: number) => ReactNode;
}
```

The `ReactNode` title supports plain text as well as host-provided badges or other inline presentation. `renderLabel` is the integration point for task metadata that is not part of the stored link.

## UI States And Interaction Details

| State | Behavior |
| --- | --- |
| No changelog entries | Shows an empty message inviting the user to add an entry. |
| Blank changelog title | Shows `New entry (click to edit)` in the row header. |
| Collapsed entry | Shows the title, optional tag badge, optional visibility control, and delete action. |
| Expanded entry | Shows title, description, and optional tag fields. |
| No tag selected | Omits the tag badge and presents the configured tag placeholder. |
| Public visibility | Shows the accent-colored eye icon and an investor-visible tooltip. |
| Internal visibility | Shows the muted eye-off icon and an internal-only tooltip. |
| No linked roadmap tasks | Shows the task-specific empty message supplied to `ArrayEntryManager`. |
| Hydrated task labels | Uses the host's `renderLabel` output while retaining the task ID model. |

The components use client-side rendering and local React state for expansion only. Changelog and task content remains controlled by the parent through props.

## Dependencies And Integration Boundaries

The provided implementation depends on the following boundaries:

- Shared `ChangelogEntry` product-release types for changelog data.
- Shared UI primitives including buttons, inputs, labels, selects, status badges, and textareas.
- `ArrayEntryManager` for generic task-array editing.
- Lucide icons for add, delete, expansion, visibility, and roadmap affordances.
- React state and `ReactNode` types.

The module's direct integration surface is intentionally small. Persistence, authorization, ClickUp synchronization, enrichment, release publication, and server-side validation are outside these components.

## Error Prevention And Maintenance Notes

- Keep `onChange` callbacks stable and treat their arrays as immutable values.
- Keep task identifiers in `clickup_task_id`; display metadata belongs in `renderLabel` or the host's hydration layer.
- If a new changelog category is required, add a new controlled prop and callback to `ChangelogSectionsManagerProps` and compose another `ChangelogManager` instance.
- If tags are used, ensure the configured option values are compatible with the persistence model and that a first option exists before relying on default tag initialization.
- Treat missing visibility as public for backward compatibility, matching the manager's current behavior.
- Preserve the expansion-index adjustment logic when changing deletion or list-reordering behavior.
- Keep labels and placeholders configurable when reusing `ChangelogManager` for content types other than product releases.

## Source References

The documented implementation is available in the following verified source files:

- [`changelog-manager.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/changelog-manager.tsx)
- [`changelog-sections-manager.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/changelog-sections-manager.tsx)
- [`clickup-tasks-manager.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/clickup-tasks-manager.tsx)

These source references describe the current component behavior; host-level persistence and the complete shared `ChangelogEntry` definition should be consulted in the owning feature and type modules.
