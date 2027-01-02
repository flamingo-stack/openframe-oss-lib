# Filter Section List

The Filter Section List module is a presentational coordinator for the sectioned filter panel used by the frontend filter experience. It renders the supplied sections in order, maps state stored by section identifier to each section, and adapts section-level events so callers receive the identifier of the section that changed.

The module contains one public type, `FilterSectionListProps`, and one component, `FilterSectionList`. The component delegates the visual and option-level behavior to `FilterSectionBlock`; it does not own filter state, perform filtering, load options, or apply filters.

## Purpose and Scope

`FilterSectionList` sits between a filter-panel container and the individual section renderer. Its responsibilities are deliberately narrow:

- Render one `FilterSectionBlock` for every item in `sections`.
- Preserve the order supplied by the parent.
- Select the current picks and search query for each section by `section.id`.
- Normalize a missing selection to an empty array.
- Normalize a missing query to an empty string.
- Disable query forwarding for sections that do not define search configuration.
- Bind section-local callbacks to the corresponding section identifier.
- Pass the selection updater as a function so a parent can derive the next selection from the latest current value.

The component does not decide which options are visible. Section metadata such as `type`, `options`, `loading`, `loadOnOpen`, `allowSelectAll`, and `search` remains in the `FilterSection` model and is consumed by the delegated section block.

## Position in the Filter Experience

The surrounding filter dropdown owns the panel lifecycle and applied-filter behavior. The list is the repeated middle layer that connects panel state to section renderers.

```mermaid
flowchart TD
    Dropdown["Filters Dropdown"] --> State["Panel Selection and Query State"]
    State --> List["Filter Section List"]
    List --> Block["Filter Section Block"]
    Block --> Controls["Header, Search, Select All, and Options"]
    Controls --> Events["Section Query and Pick Events"]
    Events --> State
    State --> Apply["Apply or Reset"]
```

The `FiltersDropdown` contract describes the outer lifecycle: it receives section definitions, reports applied filters through `onApply`, can restore `currentFilters`, and can notify the host when the panel opens or closes. `FilterSectionList` is concerned only with the repeated section content inside that lifecycle.

## Public API

### FilterSectionListProps

`FilterSectionListProps` contains the section definitions, per-section state, and two event adapters.

| Property | Type | Meaning |
| --- | --- | --- |
| `sections` | `FilterSection[]` | Sections to render, in display order. |
| `selected` | `Record<string, string[]>` | Current picks keyed by section identifier. |
| `queries` | `Record<string, string>` | Search queries keyed by section identifier. |
| `onQueryChange` | `(sectionId: string, query: string) => void` | Receives a changed query and its section identifier. |
| `onPick` | `(sectionId: string, change: (current: string[]) => string[]) => void` | Receives a section identifier and a functional selection update. |

### Section Model Used by the List

Each item in `sections` follows the `FilterSection` contract:

- `id` uniquely identifies the section and is used for state lookup and React reconciliation.
- `title` supplies the section heading.
- `type` identifies checkbox, radio, or select behavior.
- `options` supplies the available filter values.
- `allowSelectAll` controls whether bulk selection is available.
- `defaultSelected` can describe initial section picks.
- `loadOnOpen` and `loading` describe option availability while data is being read.
- `search` enables the section search field and its matching behavior.

A section may be rendered even when it currently has no options. The delegated renderer can represent loading rows or an empty state according to the section metadata.

## Rendering Algorithm

For each section, `FilterSectionList` performs the following mapping:

1. Read the section at the current array index.
2. Use `section.id` as the React key.
3. Read `selected[section.id]`; use `[]` when no entry exists.
4. Read `queries[section.id]` only when `section.search` is configured; use `''` when the entry is missing.
5. Pass the section and its index to `FilterSectionBlock`.
6. Wrap `onQueryChange` so the parent receives `section.id` automatically.
7. Wrap `onPick` so the parent receives `section.id` while retaining the functional updater.

```mermaid
flowchart TD
    Start["Receive Props"] --> Iterate["Iterate Through Sections"]
    Iterate --> Identity["Read Section Identifier"]
    Identity --> Picks["Resolve Selected Picks"]
    Picks --> QueryCheck{{"Search Configured?"}}
    QueryCheck -->|"Yes"| Query["Resolve Query or Empty String"]
    QueryCheck -->|"No"| NoQuery["Use Empty Query"]
    Query --> Render["Render Filter Section Block"]
    NoQuery --> Render
    Render --> More{{"More Sections?"}}
    More -->|"Yes"| Iterate
    More -->|"No"| Complete["Return Fragment"]
```

The return value is a fragment containing the mapped section blocks. No wrapper element is introduced, so the parent controls layout and spacing.

## State and Event Flow

The list treats `selected` and `queries` as controlled inputs. A parent owns their storage and supplies updated values on the next render.

```mermaid
sequenceDiagram
    participant Host as Filter Panel Host
    participant List as Filter Section List
    participant Block as Filter Section Block
    Host->>List: sections, selected, queries
    List->>Block: section metadata and resolved state
    Block->>List: query change or functional pick change
    List->>Host: section identifier and change payload
    Host->>Host: update controlled state
    Host->>List: render with updated state
```

### Query Changes

A section block invokes its local query callback with a string. The list adds the section identifier and calls `onQueryChange(sectionId, query)`. Query state therefore remains normalized at the parent level rather than being duplicated inside the list.

For sections without `search`, the list passes an empty query and still provides the callback adapter. The section renderer can therefore use a uniform prop shape while the section metadata determines whether the search control is displayed.

### Selection Changes

Selection changes use a functional updater:

```typescript
onPick: (sectionId, change) => void
```

The `change` function accepts the latest array for that section and returns the next array. This avoids relying on a stale selection captured when the event handler was created and allows the parent to apply the update atomically in its own state-management strategy.

Conceptually, a parent can handle the callback as follows:

```typescript
const handlePick = (
  sectionId: string,
  change: (current: string[]) => string[],
) => {
  setSelected(current => ({
    ...current,
    [sectionId]: change(current[sectionId] ?? []),
  }));
};
```

The list does not mutate `selected` directly and does not assume whether the parent uses React state, a store, or another controlled-state mechanism.

## Component Interaction

```mermaid
classDiagram
    class FilterSectionList {
        +sections: FilterSection[]
        +selected: Record~string, string[]~
        +queries: Record~string, string~
        +onQueryChange(sectionId, query)
        +onPick(sectionId, change)
        +render()
    }
    class FilterSectionBlock {
        +section: FilterSection
        +index: number
        +picks: string[]
        +query: string
        +onQueryChange(query)
        +onPick(change)
    }
    class FilterSection {
        +id: string
        +title: string
        +type: checkbox | radio | select
        +options: FilterOption[]
        +allowSelectAll: boolean
        +loading: boolean
        +search: FilterSearch
    }
    FilterSectionList --> "1..*" FilterSectionBlock : renders
    FilterSectionBlock --> "1" FilterSection : consumes
```

`FilterSectionBlock` is an internal implementation dependency imported from the neighboring feature file. The list supplies it with already-resolved state and section-scoped handlers, while the block remains responsible for the section UI.

## Data Defaults and Invariants

The implementation establishes several useful invariants for downstream rendering:

- Every rendered block receives a `picks` array, never `undefined`.
- Every rendered block receives a string `query`.
- A non-searchable section always receives an empty query, even if `queries` contains a value for that identifier.
- The index passed to a block matches the section's position in `sections`.
- The React key is the stable section identifier rather than the array index.
- The list emits no section blocks when `sections` is empty.
- The list does not reorder, filter, or clone the `sections` array.

These invariants make the list safe to use with partially initialized state while a filter panel is opening or while options are loading.

## Loading and Empty Sections

Loading and empty behavior belongs to the section metadata and the delegated block. The list still renders the block for every supplied section, including sections whose `options` array is empty. This is important for sections configured to load options when the panel opens:

```mermaid
stateDiagram-v2
    [*] --> Initial
    Initial --> Loading: section loading
    Loading --> Ready: options received
    Loading --> Empty: no options received
    Ready --> Filtered: query or picks change
    Empty --> [*]: block shows empty message
    Filtered --> Ready: state changes
```

Because the list does not remove empty or loading sections, the panel can preserve its configured section order while data is in flight.

## Usage Pattern

A parent supplies stable section definitions and controlled state, then delegates section events to its own handlers:

```tsx
<FilterSectionList
  sections={sections}
  selected={selected}
  queries={queries}
  onQueryChange={handleQueryChange}
  onPick={handlePick}
/>
```

The parent should ensure that section identifiers remain stable while the panel is open. Changing an identifier changes both the React key and the state-map address, which can make the section appear to start with empty picks or query state.

## Performance Considerations

The component is a small mapping layer and has no asynchronous work. Its main runtime cost is proportional to the number of sections, `O(n)`, excluding the rendering work performed by each `FilterSectionBlock`.

The inline callback adapters are recreated during each render. This is normally appropriate because they bind the current section identifier and keep the component simple. If a parent introduces aggressive memoization around section blocks, it should first verify that the additional memoization provides value and that section definitions and state maps are also referentially stable.

## Testing Guidance

Tests for this module should focus on the mapping contract rather than duplicating the option-control behavior owned by the section block.

Recommended cases include:

1. Renders one block per supplied section and preserves order.
2. Uses the section identifier as the block key.
3. Supplies an empty picks array when a section has no selected entry.
4. Supplies the configured query for a searchable section.
5. Supplies an empty query for a searchable section with no query entry.
6. Ignores a stored query for a section without search configuration.
7. Adds the correct section identifier to query-change events.
8. Adds the correct section identifier to pick-change events.
9. Preserves the functional pick updater rather than evaluating it in the list.
10. Renders an empty fragment when no sections are supplied.

A useful event assertion invokes the captured pick updater with a known current array and verifies that the parent receives the same updater function and section identifier.

## Boundaries and Non-Responsibilities

`FilterSectionList` does not:

- Apply filters to a table or query.
- Persist filters between panel openings.
- Fetch options or manage loading state.
- Implement search matching.
- Render individual option controls directly.
- Decide whether a section uses checkbox, radio, or select semantics.
- Handle Apply, Reset, Escape, outside-click, or dropdown placement behavior.

Those concerns belong to the surrounding filter panel, the section block, or the option-control implementation. Keeping these responsibilities outside the list makes it reusable as the ordered section renderer for different filter-panel hosts.

## Source Reference

The implementation is available in the repository source:

[Filter Section List source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/filter-section-list.tsx)
