# Changelog Management

The Changelog Management module provides a reusable client-side editor for collections of product or investor-update changes. It presents entries as collapsible cards, supports controlled updates through a parent callback, and optionally adds per-entry visibility and classification controls.

The module is implemented by `ChangelogManager` in the frontend core package. Its public supporting type, `ChangelogTagOption`, describes the options used by an optional tag selector. Each edited item follows the `ChangelogEntry` shape from the product-release types.

## Purpose And Scope

Changelog Management is a presentation and interaction component rather than a persistence layer. It is responsible for:

- Rendering the current entry collection.
- Creating blank entries with the appropriate optional defaults.
- Updating entry fields and reporting the new collection to the parent.
- Expanding and collapsing individual entries.
- Removing entries while keeping expansion state aligned with the remaining list.
- Optionally managing public or internal visibility.
- Optionally assigning a tag from a supplied list of tag options.
- Supporting product-release wording by default while allowing callers to customize labels and placeholders.

It does not save data, validate server-side policies, fetch tag options, or determine how entries are eventually published. Those responsibilities remain with the consuming form or feature.

## Architectural Position

The component sits between a feature form and the shared UI primitives. The parent owns the canonical entry array and receives every mutation through `onChange`. The component owns only transient presentation state, specifically which cards are expanded and the synchronization needed for the `expandAll` behavior.

```mermaid
flowchart TD
    ParentForm["Parent Form"] -->|"entries and configuration"| ChangelogManager["ChangelogManager"]
    ChangelogManager -->|"onChange(updated entries)"| ParentForm
    ChangelogManager -->|"renders"| SharedUI["Shared UI Controls"]
    ChangelogManager -->|"reads and writes"| EntryModel["ChangelogEntry"]
    TagConfig["ChangelogTagOption list"] --> ChangelogManager
```

The component is part of the frontend core package and is grouped with feature-level UI components. The module tree also contains related release and content types, but the supplied implementation directly depends on the product-release entry type and the shared UI exports only.

## Public Contract

### Changelog Manager Inputs

`ChangelogManager` accepts the following props:

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `title` | `string` | Required | Heading shown above the entry list and used in the empty-state message. |
| `entries` | `ChangelogEntry[]` | Required | Current controlled collection of entries. |
| `onChange` | `(entries: ChangelogEntry[]) => void` | Required | Callback invoked with a new array after an add, edit, visibility change, tag change, or removal. |
| `className` | `string` | `''` | Additional styling classes for the outer container. |
| `expandAll` | `boolean` | `false` | Expands all entries initially and when enabled for a changed entry count. |
| `showVisibilityToggle` | `boolean` | `false` | Adds a public or internal visibility toggle to every entry header. |
| `tagOptions` | `readonly ChangelogTagOption[]` | `undefined` | Enables the tag selector and header badge when options are supplied. |
| `tagLabel` | `string` | `Tag` | Label and empty selector text for the tag field. |
| `titleLabel` | `string` | `Title` | Label for an entry title. |
| `titlePlaceholder` | `string` | `e.g., New dark mode theme support` | Placeholder for an entry title. |
| `descriptionLabel` | `string` | `Description` | Label for an entry description. |
| `descriptionPlaceholder` | `string` | `Detailed explanation of the change...` | Placeholder for an entry description. |

### Changelog Tag Option

`ChangelogTagOption` is intentionally small:

```typescript
interface ChangelogTagOption {
  value: string;
  label: string;
}
```

`value` is stored on the entry as `tag`; `label` is displayed in the selector and in the header badge. The component selects the first option when a new entry is created, provided the option list is non-empty.

### Changelog Entry

The edited data model is:

```typescript
interface ChangelogEntry {
  title: string;
  description?: string;
  visibility?: 'public' | 'internal';
  tag?: string;
}
```

The title is required by the component's interface and is marked with an asterisk in the expanded form. The implementation does not reject an empty title; a new entry is created with an empty title and remains the caller's responsibility to validate before submission.

`description`, `visibility`, and `tag` are optional so existing product-release data can continue to work without adding fields. Visibility and tags are written only when their corresponding features are enabled.

## Component Structure

Each rendered entry is a bordered card with two regions:

1. **Header** — always visible. It contains the expand or collapse button, a title preview, an optional tag badge, an optional visibility button, and a remove button.
2. **Expanded content** — conditionally visible. It contains the title input, description textarea, and optional tag selector.

When there are no entries, the component renders an empty state with an action-oriented message that includes the supplied title.

```mermaid
flowchart TD
    Manager["ChangelogManager"] --> Header["List Header"]
    Header --> Add["Add Entry Button"]
    Manager --> Cards["Entry Cards"]
    Cards --> CardHeader["Entry Header"]
    CardHeader --> Expand["Expand or Collapse"]
    CardHeader --> Preview["Title Preview"]
    CardHeader --> TagBadge["Optional Tag Badge"]
    CardHeader --> Visibility["Optional Visibility Toggle"]
    CardHeader --> Remove["Remove Entry"]
    Cards --> Expanded["Expanded Fields"]
    Expanded --> TitleInput["Title Input"]
    Expanded --> DescriptionInput["Description Textarea"]
    Expanded --> TagSelect["Optional Tag Select"]
    Manager --> Empty["Empty State"]
```

## State Management

The entry array is controlled. The component never replaces the caller's source of truth; instead, it creates a shallow copy, applies a change, and calls `onChange`.

The component keeps two pieces of local state:

- `expandedIndices`: a `Set<number>` containing the positions of currently expanded cards.
- `expandSync`: the previous `expandAll` value and entry count, used to detect prop or collection changes that should trigger expansion synchronization.

The initial expanded set is created lazily. If `expandAll` is true and at least one entry exists on mount, every entry starts expanded. When `expandAll` changes or the entry count changes while `expandAll` is true, the component expands the current collection during rendering so newly appended entries do not briefly appear collapsed.

```mermaid
stateDiagram-v2
    [*] --> CollapsedList
    CollapsedList --> ExpandedCard: User expands an entry
    ExpandedCard --> CollapsedList: User collapses the entry
    CollapsedList --> AllExpanded: expandAll enabled
    ExpandedCard --> AllExpanded: expandAll enabled
    AllExpanded --> ExpandedCard: expandAll disabled
    CollapsedList --> ExpandedCard: New entry added
    ExpandedCard --> ExpandedCard: Field updated
    ExpandedCard --> CollapsedList: Entry removed
    AllExpanded --> AllExpanded: Entry count changes while enabled
```

## Interaction Flows

### Adding An Entry

1. The user selects **Add Entry**.
2. The component creates an entry with empty `title` and `description` values.
3. If visibility controls are enabled, it assigns `visibility: 'public'`.
4. If tag options are available, it assigns the first option's `value`.
5. The new entry is appended to the controlled collection through `onChange`.
6. Its index is added to `expandedIndices`, so the new fields are immediately visible.

```mermaid
sequenceDiagram
    participant User
    participant Manager as ChangelogManager
    participant Form as Parent Form
    User->>Manager: Select Add Entry
    Manager->>Manager: Create blank entry and optional defaults
    Manager->>Form: onChange(entries plus new entry)
    Manager->>Manager: Expand new entry index
    Form-->>Manager: Render updated entries
```

### Editing An Entry

1. The user changes the title, description, or tag control.
2. The component shallow-copies the entry array.
3. It replaces the selected entry with a copied object containing the changed field.
4. It invokes `onChange` with the updated array.

The title field prevents the Enter key from submitting or adding unintended line breaks. The description field accepts multiline text and uses an empty string when an optional description is absent.

### Toggling Visibility

Visibility controls are opt-in. When enabled, an entry with no visibility is treated as public. Selecting the eye button switches the entry between `public` and `internal`, then reports the updated array. The icon and accessible title communicate the resulting audience: investor-visible for public entries and internal-only for internal entries.

```mermaid
flowchart TD
    Click["Visibility Button Clicked"] --> Current["Read Current Visibility"]
    Current --> PublicCheck{{"Current value is public?"}}
    PublicCheck -->|"Yes"| Internal["Set visibility to internal"]
    PublicCheck -->|"No or missing"| Public["Set visibility to public"]
    Internal --> Notify["Call onChange"]
    Public --> Notify
```

### Removing An Entry

Removal filters the selected position out of the controlled array. The component also repairs local expansion state:

- Indices before the removed entry are kept.
- The removed index is discarded.
- Indices after the removed entry are decremented by one.

This prevents expansion state from drifting onto the wrong card after deletion.

### Expanding All Entries

`expandAll` is useful after an enrichment operation has populated or appended entries. It affects the initial render and later changes to the flag or entry count. It does not create a permanent lock: users can still toggle individual entries after the list has been expanded.

## Data And Dependency Flow

```mermaid
flowchart LR
    ReleaseData["Release or Update Data"] --> ParentState["Parent Controlled State"]
    ParentState --> Props["entries prop"]
    Props --> Manager["ChangelogManager"]
    Manager --> UserAction["User Interaction"]
    UserAction --> UpdatedArray["New Entry Array"]
    UpdatedArray --> OnChange["onChange callback"]
    OnChange --> ParentState
    Manager --> UI["Button, Input, Label, Select, Textarea, StatusBadge"]
    Manager --> Icons["Lucide Icons"]
```

The component uses these implementation dependencies:

- React `useState` for expansion state.
- Lucide icons for add, remove, expand, collapse, and visibility affordances.
- The shared UI layer for buttons, fields, labels, selects, textareas, and status badges.
- The product-release type module for `ChangelogEntry`.

No network client, storage adapter, router, or asynchronous operation appears in the supplied implementation.

## Rendering And UX Details

- The outer layout uses vertical spacing and accepts an additional `className`.
- Entry cards use stable positional keys based on the current array index. Consumers should avoid relying on card identity across reordering because the component does not receive an entry identifier.
- A title preview is shown in the header when the title contains non-whitespace content.
- Empty titles display `New entry (click to edit)` in italic secondary text.
- Long titles are truncated in the header while the full value remains available in the expanded input.
- The tag badge is rendered only when tag options exist and the current tag resolves to a known option.
- The tag selector itself is rendered whenever `tagOptions` is supplied, including when the supplied list is empty.
- The empty state is rendered only when the collection length is zero.

## Integration Guidance

A consuming form should:

1. Keep the entry array in its own state or form model.
2. Pass that array as `entries`.
3. Replace the stored array in `onChange`.
4. Perform required-field validation before persistence or publication.
5. Supply `showVisibilityToggle` only for workflows that support internal entries.
6. Supply `tagOptions` when classification is meaningful for the workflow.
7. Use `expandAll` after external enrichment when users should review all generated entries.

A minimal controlled integration looks like this:

```tsx
const [entries, setEntries] = useState<ChangelogEntry[]>(initialEntries);

<ChangelogManager
  title="Release Notes"
  entries={entries}
  onChange={setEntries}
/>
```

For an update workflow with optional classification and audience controls:

```tsx
<ChangelogManager
  title="Investor Update"
  entries={entries}
  onChange={setEntries}
  showVisibilityToggle
  tagOptions={[
    { value: 'product', label: 'Product' },
    { value: 'business', label: 'Business' },
  ]}
  tagLabel="Category"
  expandAll={isEnriched}
/>
```

## Behavioral Considerations

### Controlled State Responsibility

Because `entries` is controlled, `onChange` must update the parent's state for edits to remain visible. A callback that ignores the supplied array will make the controls appear non-functional after the next render.

### Optional Field Compatibility

Product releases can omit `visibility` and `tag`. When visibility is displayed, a missing value behaves as public. When tags are configured, new entries receive the first configured tag, but existing entries with unknown or missing tags do not receive a header badge until they are assigned a known option.

### Validation Boundary

The title field is visually required but not validated by `ChangelogManager`. Empty entries can therefore be created, edited, and retained. Submission code should define whether empty titles are allowed and should provide validation feedback at the form level.

### Index-Based Expansion State

Expansion follows array positions. The removal path explicitly reindexes the set, but external reordering or replacement of entries can change which card a stored index refers to. A parent that frequently reorders entries should consider resetting or remounting the component when semantic identity changes.

## Testing Focus

Tests for this module should cover:

- Initial empty-state rendering.
- Adding an entry and verifying its default expansion.
- Default public visibility for newly added entries when visibility controls are enabled.
- Default selection of the first tag option for newly added entries.
- Title, description, and tag updates through `onChange`.
- Visibility transitions from missing to public, public to internal, and internal to public.
- Removal of an entry before, between, and after expanded entries.
- `expandAll` on initial render, on a prop transition, and when entries are appended.
- Custom labels and placeholders.
- Rendering of known tag badges and suppression of badges for unknown tags.
- Prevention of Enter-key submission from the title field.

## Operational Summary

Changelog Management is a focused, reusable editor for structured release entries. Its design keeps business data in the parent, limits local state to card presentation, and exposes optional workflow features without changing the baseline product-release experience. This makes the component suitable for both public release-note editing and richer internal-update workflows while preserving a single entry editing model.
