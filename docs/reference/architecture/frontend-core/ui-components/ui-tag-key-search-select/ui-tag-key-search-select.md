# Ui Tag Key Search Select

The Ui Tag Key Search Select module provides reusable React and TypeScript primitives for displaying, searching, selecting, filtering, creating, editing, and removing tags. It belongs to the `frontend-core` library's UI component collection and groups five related components around a shared tag interaction model:

- `Tag`: a presentational chip with variants, sizing, optional icons, truncation handling, loading support, and removal.
- `TagSearchInput`: a controlled, inline search field that renders selected tags and manages overflow.
- `TagKeyValueFilter`: a hierarchical filter for `key:value` tags.
- `TagSelectDropdown`: a compact multi-select popover with search and optional creation or deletion.
- `TagsManager`: a full tag-management field supporting selection, creation, renaming, and deletion.

The module is UI-only. It receives tag data and mutation callbacks from its caller, then emits controlled state changes. It does not own persistence, API requests, or server-side validation.

## Module Location

The implementation is part of the OpenFrame OSS Library's published frontend package, `@flamingo-stack/openframe-frontend-core`. The source files are:

- [`tag.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/tag.tsx)
- [`tag-search-input.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/tag-search-input.tsx)
- [`tag-key-value-filter.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/tag-key-value-filter.tsx)
- [`tag-select-dropdown.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/tag-select-dropdown.tsx)
- [`tags-manager.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/tags-manager.tsx)

## Purpose and Scope

The module standardizes tag interactions across OpenFrame screens while keeping data ownership with the consuming feature. Its responsibilities are:

1. Define stable TypeScript contracts for tag options, tag keys, selected values, and callbacks.
2. Render consistent tag chips using the OpenFrame design tokens and shared button, input, field, and popover primitives.
3. Support keyboard-accessible selection through `role="option"`, `aria-selected`, Enter, and Space handling.
4. Keep search, selection, and management operations controlled by the parent component.
5. Handle responsive and mobile constraints such as viewport collision padding, popover repositioning, chip overflow, and keyboard focus.

The module deliberately leaves persistence and error presentation to callers. As a result, the same UI can be connected to local state, a form library, or asynchronous mutations.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature or Form"] --> TagSearch["TagSearchInput"]
    Consumer --> KeyFilter["TagKeyValueFilter"]
    Consumer --> SelectDropdown["TagSelectDropdown"]
    Consumer --> TagsManager["TagsManager"]
    TagSearch --> Tag["Tag"]
    TagsManager --> Tag
    KeyFilter --> FilterItem["FilterCheckboxItem"]
    SelectDropdown --> Popover["Radix Popover"]
    TagsManager --> Popover
    TagSearch --> Overflow["Auto Tag Limit and Hidden Tags Popup"]
    SelectDropdown --> Input["Shared Input and Button"]
    TagsManager --> Input
    TagsManager --> Field["Field Wrapper and Label"]
    Tag --> Design["OpenFrame Design Tokens"]
    Popover --> Design
    Input --> Design
```

### Component Responsibilities

| Component | Primary Role | State Owned Internally | State Emitted To Caller |
| --- | --- | --- | --- |
| `Tag` | Render one tag or chip | Loading and truncation presentation | Optional close event |
| `TagSearchInput` | Search with inline selected tags | Overflow visibility and hidden-tag popup state | Search text, removed tag, clear-all, submit |
| `TagKeyValueFilter` | Select tag keys and values | Parsed lookup of selected keys and values | Complete `key:value` tag array |
| `TagSelectDropdown` | Select tags from a trigger popover | Open state and search query | Complete selected ID array, create, delete |
| `TagsManager` | Manage a tag vocabulary and selection | Open state, query, edit mode, edit text | Selection and asynchronous create, rename, delete callbacks |

## Shared Data Model

The module uses two related representations of tags:

- **Tag identity by ID**: `TagSelectDropdown` and `TagsManager` use `string` IDs. Labels and optional colors are supplied separately.
- **Tag identity by key and value**: `TagKeyValueFilter` uses strings in `key:value` format. A key-only marker such as `site:` represents an active key with no selected value.
- **Generic search values**: `TagSearchInput` uses `TagSearchOption<T>`, allowing callers to associate a displayed label with any value type.

The visual `Tag` component is intentionally independent of these representations. It accepts a React node as its label and can therefore display either a plain string or a caller-rendered label.

## Tag

`Tag` is the common visual primitive for selected values and badges.

### Public Contract

`TagProps` extends standard HTML attributes for the chosen root element and adds:

- `label`: required React content.
- `variant`: visual tone such as `primary`, `outline`, `success`, `warning`, `error`, `critical`, `grey`, `selected`, `selectedCyan`, or `badge`.
- `size`: `default`, `compact`, `stamp`, `large`, or `sentence`.
- `icon`: optional leading content.
- `onClose`: optional removal callback that adds an accessible close button.
- `disabled`: prevents close interaction and applies disabled styling.
- `as`: renders either a `div` or an inline-safe `span`.
- `wrap`: permits multi-line labels instead of truncation.
- `loading`: renders a tag-shaped skeleton.

### Rendering Behavior

The component uses class-variance-authority to combine a shared inline-flex frame, size classes, and semantic variants. String labels are measured with `useIsTruncated`; a `FloatingTooltip` is enabled only when the label is actually clipped. Non-string labels are rendered without an automatically generated tooltip, leaving custom content behavior to the caller.

When `onClose` is present, the close control stops propagation before invoking the callback. Its accessible name is derived from the string label, for example `Remove Chicago`.

Loading has two paths:

1. Explicit `loading` renders `TagSkeleton`.
2. When the component is inside a loading scope and the label is empty, it also renders `TagSkeleton`.

`tagVariantForBadgeColor` maps the semantic badge colors `success`, `warning`, and `error` to matching tag variants. Other colors fall back to `grey`.

## Tag Search Input

`TagSearchInput` is a controlled search field that places selected tags and a text input in one responsive row.

### Public Contract

`TagSearchInputProps<T>` includes:

- `tags`: visible tag options with generic values.
- `searchValue`: controlled input text.
- `onSearchChange`: receives every input change.
- `onTagRemove`: removes one selected value.
- `onClearAll`: optional clear-all callback.
- `placeholder` and `addMorePlaceholder`: text for empty and populated states.
- `onSubmit`: optional callback invoked when Enter is pressed.
- `onKeyDown`: optional pass-through keyboard callback.
- `renderTag`: optional custom tag-label renderer.
- `limitTags`: fixed visible count or `auto`, which is the default.
- `getLimitTagsText`: custom renderer for the overflow badge.
- `disabled`, `showClearAll`, `className`, and the relevant ARIA attributes.

### Interaction Flow

```mermaid
sequenceDiagram
    participant User
    participant Field as "TagSearchInput"
    participant Parent as "Parent State"
    participant Popup as "Hidden Tags Popup"

    User->>Field: Type search text
    Field->>Parent: onSearchChange(value)
    User->>Field: Press Enter
    Field->>Parent: onSubmit(searchValue)
    User->>Field: Remove visible tag
    Field->>Parent: onTagRemove(value)
    User->>Field: Open overflow badge
    Field->>Popup: Show hidden tags
    User->>Popup: Remove hidden tag
    Popup->>Parent: onTagRemove(value)
```

`useAutoLimitTags` calculates how many tags fit beside the search input. The component renders the remaining tags as a `+N` button. The hidden popup is outside the row's overflow boundary, and a layout effect positions it below the overflow badge after each commit. This allows the popup to follow the badge when tags are removed.

The clear-all button appears only when there is either selected tag content or search text, and it returns focus to the input after invoking `onClearAll`. Disabled fields retain their border and layout while dimming the input and icon states rather than applying blanket opacity to the entire control.

## Tag Key Value Filter

`TagKeyValueFilter` presents a two-level selection model: first select a tag key, then select values belonging to that key.

### Public Contract

- `TagValueOption`: `{ id, label, count? }`.
- `TagKeyConfig`: `{ key, label, values }`.
- `TagKeyValueFilterProps`: `keys`, `selectedTags`, `onTagsChange`, optional `keysTitle`, and optional `className`.

### Selection Semantics

The component parses each selected tag at the first colon into a `Map<string, Set<string>>`. Malformed entries without a colon are ignored for display. A key is active whenever its key exists in the parsed map.

Key toggling has deliberately different semantics from value toggling:

- Checking a key appends `${key}:`, an empty marker that makes the value section visible.
- Unchecking a key removes every selected tag beginning with `${key}:`.
- Checking a value removes the empty marker and appends the concrete `${key}:${valueId}` tag.
- Unchecking the final value restores the empty marker so the key's value section remains visible.

This means the parent receives the complete selection after every interaction and can persist the same representation without maintaining a second active-key state.

```mermaid
flowchart TD
    Start["Selected key:value tags"] --> Parse["Parse into key to value sets"]
    Parse --> Keys["Mark keys with entries as active"]
    Keys --> ToggleKey{{"Key checked?"}}
    ToggleKey -->|"Yes"| Marker["Add key marker"]
    ToggleKey -->|"No"| RemoveKey["Remove all values for key"]
    Keys --> ToggleValue{{"Value checked?"}}
    ToggleValue -->|"Yes"| AddValue["Remove marker and add value"]
    ToggleValue -->|"No"| KeepSection["Remove value and keep marker if empty"]
    Marker --> Parent["onTagsChange(full tag array)"]
    RemoveKey --> Parent
    AddValue --> Parent
    KeepSection --> Parent
```

## Tag Select Dropdown

`TagSelectDropdown` is a button-triggered multi-select picker. It is suited to compact forms where selected chips are rendered elsewhere by the caller.

### Public Contract

- `TagSelectOption`: `{ id, label }`.
- `options`: all selectable tags.
- `selectedIds`: currently selected IDs.
- `onChange`: receives the next complete ID array.
- `onCreate`: optional callback for creating a tag from the search query.
- `maxCreateLength`: optional limit for newly created names.
- `onDelete`: optional callback for deleting unselected options.
- `isCreating` and `isDeleting`: mutation states.
- `triggerLabel`, `searchPlaceholder`, `disabled`, `align`, and `className`.

The popover uses Radix UI and a portal container. It applies viewport collision padding and updates its position continuously so the list follows the trigger while a mobile keyboard changes the available viewport.

### Filtering and Ordering

The search query is trimmed and compared case-insensitively against option labels. Selected options are moved to the top of the filtered list without changing the original option objects. When the query does not exactly match an existing label, an inline Create row is shown if `onCreate` is provided. Creation is blocked when `maxCreateLength` is exceeded.

Rows are keyboard reachable and expose `role="option"` with `aria-selected`. Enter and Space toggle a row. A delete button is shown only for unselected rows when `onDelete` exists, preventing accidental deletion of an active selection through the row's secondary action.

## Tags Manager

`TagsManager` combines inline search, selected chips, a popover list, and asynchronous vocabulary management in a field-shaped control.

### Public Contract

- `TagItem`: `{ id, name, color? }`.
- `TagsManagerProps`: tag collection, selected IDs, selection callback, optional asynchronous create, update, and delete callbacks, mutation flags, labels, placeholder, disabled state, and class name.

### Selection And Management Behavior

Selection is controlled through `selectedIds`. The component derives selected tag objects from `tags`, filters available tags by a case-insensitive search, and exposes a Create row when the query is non-empty and does not match an existing tag.

- Clicking or keyboard-activating a row toggles its ID.
- Backspace with an empty query removes the last selected ID.
- The clear-all control clears selection and search, then refocuses the input.
- Creating a tag awaits `onCreateTag`; a returned ID is appended to the selection.
- Renaming enters an inline edit row and exits edit mode only after `onUpdateTag` resolves.
- Deleting awaits `onDeleteTag`; a deleted selected ID is removed only after successful deletion.
- Failed create, update, or delete operations leave the relevant local input or selection intact so the caller can report the error and the user can retry.

The popover is anchored to the complete field, uses a scroll area, and prevents outside interaction from closing it when the interaction occurs inside the anchor container. It uses the same viewport collision strategy as `TagSelectDropdown`.

## State and Event Boundaries

```mermaid
flowchart LR
    Props["Controlled Props"] --> Derived["Derived Filtered and Selected Views"]
    Derived --> Render["Chips, Rows, and Popovers"]
    Render --> Event["User Events"]
    Event --> Callback["Parent Callbacks"]
    Callback --> Store["Form, Query, or Mutation State"]
    Store --> Props
    Internal["Ephemeral UI State"] --> Render
    Internal --> Event
```

The parent owns durable state:

- selected IDs or selected `key:value` strings,
- search values where the component exposes a controlled input,
- persistence and mutation results,
- server errors and user-facing notifications.

The components own only ephemeral presentation state:

- whether a popover or hidden-tag popup is open,
- the local query inside a dropdown,
- active edit row and draft edit name,
- responsive measurement results.

This boundary prevents stale server state from being hidden inside the reusable UI and makes the components suitable for both synchronous and asynchronous consumers.

## Accessibility And Responsive Behavior

The module includes several accessibility and responsive safeguards:

- Search inputs forward `aria-label`, `aria-describedby`, and `aria-invalid` where supported.
- Selection rows expose listbox option semantics and selected state.
- Enter and Space activate selectable rows.
- Close, clear, create, edit, and delete controls have explicit accessible names or visible text.
- Tags that contain close controls provide a label-specific removal name when possible.
- Popovers use collision padding and continuous position updates for narrow or changing viewports.
- Tag overflow is measured instead of relying on a fixed number of chips.
- Long tag labels are truncated with a conditional tooltip unless wrapping is requested.
- Disabled controls preserve layout and communicate unavailable interaction through disabled attributes and styling.

## Integration Guidance

Use `Tag` when the caller already owns selection behavior and only needs a consistent visual chip. Use `TagSearchInput` when search text and selected tags belong in one compact control. Use `TagKeyValueFilter` when tags have meaningful namespaces such as `site:chicago` or `env:production`. Use `TagSelectDropdown` for a lightweight multi-select trigger. Use `TagsManager` when the screen must manage the tag vocabulary itself.

A typical controlled integration keeps the callbacks close to the feature state:

```tsx
<TagSelectDropdown
  options={tagOptions}
  selectedIds={selectedTagIds}
  onChange={setSelectedTagIds}
  onCreate={createTag}
  onDelete={deleteTag}
/>
```

For asynchronous operations, set the relevant mutation flag from the caller and keep error reporting outside this module. The components intentionally do not invent notification routes or persistence behavior.

## Dependencies and Design Assumptions

The provided implementations depend on shared `frontend-core` primitives and hooks, including:

- Radix Popover and Scroll Area for layered menus and scrolling.
- Shared `Button`, `Input`, `Label`, and `FieldWrapper` components.
- Shared icons from the generated icon set.
- `cn` for class composition.
- Responsive hooks for tag measurement, viewport collision padding, truncation, focus, and hidden-tag positioning.
- `FilterCheckboxItem` for key and value checkbox rows.
- `FloatingTooltip` and `UnifiedSkeleton` for tag presentation states.

These dependencies are implementation details of the published frontend library. Consumers should use the exported component contracts rather than recreating the internal layout or callback sequencing.

## Published Artifact

The module is distributed as part of the npm artifact `@flamingo-stack/openframe-frontend-core`, published by the OpenFrame OSS Library at version `0.0.108`. The library is consumed by OpenFrame OSS Frontend through the frontend-core package. The repository graph is partial, so this documentation does not infer additional consumers beyond the recorded ecosystem facts.
