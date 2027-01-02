# Push Button Selector

The Push Button Selector is a reusable React and TypeScript control for choosing one or more options from a visually prominent list of bordered option rows. It supports controlled selection, numeric or string identifiers, optional grouping, server-side search, lazy paging, loading and error states, disabled-option explanations, empty states, and selection summaries.

The module lives in the frontend feature layer at `openframe-frontend-core/src/components/features/push-button-selector.tsx`. Its design is intentionally controlled: the host owns the available options and selected identifiers, while the selector owns presentation, interaction details, and viewport observation.

## Purpose And Responsibilities

The Push Button Selector provides a consistent selection experience for platform choices, database-backed rows, and similar option sets that need more context than a native select control can provide.

Its responsibilities are to:

- Render an option as a clickable, accessible-looking card with an optional icon, display name, description, and selection indicator.
- Support both multi-select and single-select behavior.
- Return selection changes through `onSelectionChange` rather than maintaining the selected value internally.
- Preserve selected identifiers while options are still loading.
- Remove identifiers that no longer exist once a loaded option list is available.
- Group rows under supplied section definitions while retaining ungrouped rows.
- Render stable loading shells so surrounding content does not jump during asynchronous work.
- Integrate server-side search without filtering a stale client-side copy of the option list.
- Integrate infinite paging using an `IntersectionObserver` inside a fixed-height viewport.
- Explain disabled options through a tooltip when the consumer supplies a reason.

The selector does not fetch data, debounce search text, determine page boundaries, or persist selection. Those concerns remain with the parent component or its data-fetching layer.

## Architecture Overview

The component is a controlled presentation boundary. Data enters through props, user actions leave through callbacks, and asynchronous state is represented by props supplied by the host.

```mermaid
flowchart LR
    Host["Parent Data And Form State"] -->|"options, selectedIds, status"| Selector["Push Button Selector"]
    Selector -->|"onSelectionChange"| Host
    Selector -->|"search.onChange"| SearchOwner["Server Search Owner"]
    SearchOwner -->|"new options"| Host
    Selector -->|"lazyLoad.onLoadMore"| PagingOwner["Paging Owner"]
    PagingOwner -->|"appended options"| Host
    Selector --> UI["Option Rows, Sections, States"]
```

The implementation composes shared frontend primitives rather than implementing its own visual system:

- `Input` renders the optional search field.
- `Badge` renders selected-item summaries.
- `LoadingRegion`, `LoadingItems`, `UnifiedSkeleton`, and `TextLineSkeleton` provide loading semantics and placeholders.
- `TooltipProvider`, `Tooltip`, `TooltipTrigger`, and `TooltipContent` explain disabled options.
- `cn` combines conditional class names.
- `CONTROL_SIZE` and `TILE_SIZE` keep selection controls and icon boxes aligned with the design system.
- `Check` from `lucide-react` is the selected-state glyph.

## Public Data Model

### Selectable Option

`SelectableOption<Id>` describes one row. `Id` extends `string | number`, allowing UUIDs, enum values, and numeric database identifiers in the same component API.

| Field | Type | Purpose |
| --- | --- | --- |
| `id` | `Id` | Stable selection identifier. |
| `name` | `string` | Required primary name. |
| `displayName` | `string` | Optional visible name; takes precedence over `name`. |
| `description` | `string` | Optional secondary text, limited to two visual lines. |
| `isActive` | `boolean` | Optional domain status supplied by the host. The selector does not interpret it. |
| `createdAt` | `string` | Optional domain metadata. |
| `updatedAt` | `string` | Optional domain metadata. |
| `icon` | `React.ReactNode` | Optional leading visual. |
| `color` | `string` | Optional domain styling metadata. The selector does not apply it directly. |
| `disabled` | `boolean` | Prevents new selection while keeping the row visible. |
| `disabledReason` | `string` | Tooltip text explaining why a disabled row is unavailable. |
| `section` | `string` | Section identifier matching `SectionDefinition.id`. |

A disabled option that is already selected remains removable. This handles the common case where an existing selection becomes unavailable after a refresh.

### Section Definition

`SectionDefinition` supplies the visible grouping metadata:

- `id` matches an option's `section` value.
- `label` is the section heading.
- `icon` optionally appears beside the heading.
- `description` optionally appears below the heading.

Only sections containing at least one matching option render in the loaded list. Options without a section are rendered after the declared sections.

### Search Configuration

`PushButtonSelectorSearch` enables a built-in input while leaving query ownership with the parent:

- `value` is the current query.
- `onChange` receives the new query string.
- `placeholder` customizes the input hint.
- `ariaLabel` overrides the accessible label; otherwise the placeholder or `Search` is used.

The component deliberately does not call `.filter()` on `options`. A search change is an event for the parent to use when requesting a new server-side result set.

### Lazy-Load Configuration

`PushButtonSelectorLazyLoad` enables a scroll viewport and sentinel observation:

- `hasMore` indicates whether another page exists.
- `isFetchingMore` prevents duplicate page requests and controls the trailing skeleton.
- `onLoadMore` requests the next page.
- `maxHeight` sets the viewport height and defaults to `336px`.

The parent appends the next page to `options`; the selector does not merge or deduplicate pages.

## Selection Semantics

Selection is derived from `selectedIds`, validated against loaded options, and emitted as a new array.

1. If `options` is empty, all supplied `selectedIds` are preserved because the selector cannot yet determine which identifiers are valid.
2. If `options` is non-empty, identifiers not represented in the current options are filtered out.
3. In development builds, filtered identifiers produce a console warning to help diagnose stale selections.
4. In multi-select mode, clicking a selected row removes its identifier; clicking an unselected row appends its identifier.
5. In single-select mode, clicking the selected row clears selection; clicking another row replaces the selection with that row's identifier.
6. A disabled row cannot be newly selected, but an already-selected disabled row can be clicked to remove it.

The selected summary is optional. When enabled, it shows the number of selected items and badges for loaded selected options. Since it derives names from the currently loaded options, identifiers retained during an unloaded state do not create summary badges until their rows are available.

```mermaid
flowchart TD
    Start["User Clicks Option"] --> Disabled["Option Disabled?"]
    Disabled -->|"Yes"| Existing["Already Selected?"]
    Existing -->|"No"| Ignore["Ignore Click"]
    Existing -->|"Yes"| Toggle["Toggle Selection"]
    Disabled -->|"No"| Mode["Multi-Select?"]
    Mode -->|"Yes"| Toggle
    Mode -->|"No"| Replace["Clear Or Replace With One ID"]
    Toggle --> Emit["Call onSelectionChange"]
    Replace --> Emit
```

## Rendering And State Model

The selector calculates `loading` from either the explicit `isLoading` prop or the surrounding loading scope. It then chooses one of two rendering modes.

### Unframed Mode

When neither `search` nor `lazyLoad` is supplied, loading and error states preserve the historical whole-component swap:

- Loading renders `PushButtonSelectorSkeleton` with the title, option skeletons, section headers, and help text.
- An error renders `PushButtonSelectorError` with an optional title and ODS error colors.
- Loaded content renders directly without a fixed viewport.

When a loading scope already surrounds the selector, the skeleton can use the known options and their actual row shapes. This prevents a row with an icon or description from being replaced by a differently sized generic placeholder.

### Framed Mode

When search or lazy loading is enabled, the outer frame remains mounted across loading, error, empty, and loaded states. Only the viewport content changes. This keeps the search field, bordered scroll area, footer, and overall height stable while a query is refreshed or a page is fetched.

The content order is:

1. Title, when supplied.
2. Search input, when configured.
3. Fixed-height lazy viewport, or the normal list container.
4. Loading, error, empty, or option content.
5. Footer, when supplied.
6. Selection summary, when enabled and non-empty.
7. Help text, when supplied.
8. Required-selection warning when no selection exists and the selector is not optional.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Loading: "isLoading or loading scope"
    Ready --> Error: "error"
    Ready --> Empty: "no options and emptyMessage"
    Ready --> Ready: "options loaded"
    Loading --> Ready: "request completes"
    Loading --> Error: "request fails"
    Error --> Loading: "request starts"
    Error --> Ready: "request succeeds"
    Ready --> Loading: "next page fetches"
    Loading --> Ready: "next page appended"
```

The state diagram describes visual content rather than data ownership. The parent still controls the transitions by changing props.

## Server-Side Search Flow

Search is intentionally transport-agnostic. The selector renders the input and calls `search.onChange`; a parent can debounce that value, update a query key, call an API, or use another data source.

```mermaid
sequenceDiagram
    participant User
    participant Selector as "Push Button Selector"
    participant Parent as "Parent Search Owner"
    participant Source as "Options Source"
    User->>Selector: "Type query"
    Selector->>Parent: "search.onChange(query)"
    Parent->>Source: "Request matching options"
    Source-->>Parent: "Options and status"
    Parent-->>Selector: "options, isLoading, error"
    Selector-->>User: "Stable frame with updated content"
```

Because the input remains mounted during framed loading, a query refresh does not replace the input with a skeleton and does not unnecessarily lose focus.

## Lazy Paging Flow

Lazy paging uses two refs:

- `scrollRef` identifies the fixed-height scroll root.
- `sentinelRef` identifies the element after the current list.

An effect creates an `IntersectionObserver` only when a sentinel, root, callback, and remaining page are available. The observer uses the scroll root and an `80px` root margin, allowing the next request to begin before the user reaches the exact bottom. The effect disconnects the observer during cleanup.

The effect depends on the page-availability flag, fetching flag, callback, and option count. Re-running when the option count changes accounts for the sentinel moving as rows are appended. Consumers should pass a stable `onLoadMore` callback where possible; an inline callback can re-arm the observer more often than necessary.

```mermaid
flowchart TD
    Viewport["Fixed Height Scroll Viewport"] --> Sentinel["Bottom Sentinel"]
    Sentinel --> Observe["IntersectionObserver"]
    Observe --> More["hasMore and Not Fetching?"]
    More -->|"No"| Wait["Wait"]
    More -->|"Yes"| Request["Call onLoadMore"]
    Request --> Parent["Parent Fetches Next Page"]
    Parent --> Append["Parent Appends Options"]
    Append --> Viewport
```

While `isFetchingMore` is true, a single option-row skeleton is rendered after the existing list. This gives the user feedback without replacing already loaded rows.

## Loading And Skeleton Behavior

The loading implementation aims to preserve layout, not merely indicate activity.

- `PushButtonSelectorSkeleton` announces `Loading options` through `LoadingRegion`.
- Generic loading uses three rows by default through `PUSH_BUTTON_SELECTOR_SKELETON_OPTIONS`.
- Lazy-loaded framed mode uses at least four skeleton rows to fill the default viewport more naturally.
- If options are already known inside a loading scope, each known row receives a skeleton matching its icon and description shape.
- If options are not known, `optionIcons` and `optionDescriptions` determine the anticipated skeleton shape.
- Declared section headers are rendered as real content while rows beneath them are skeletons.
- The selection box, icon box, row frame, and text-line dimensions reuse the same layout classes as loaded rows.

This distinction matters for search and paging: the selector avoids collapsing the surrounding page while a result set changes.

## Sections And Empty Results

Without `sections`, options are rendered in their supplied order. With sections, the selector performs a grouping pass for each declared section, skips empty sections, and then renders ungrouped options at the end.

If `options` is empty and `emptyMessage` is defined, that message replaces the option list. If no empty message is supplied, the normal list container is rendered without rows. The required-selection warning is separate from the empty state: it appears whenever loading and error are inactive, no valid selection exists, a title is present, and `optional` is false.

## Visual And Interaction Details

Each row uses a bordered rounded frame and a two-part layout:

- The lead contains the optional icon and a text block.
- The text block displays `displayName` or `name`, followed by an optional description limited to two lines.
- The trailing selection box is empty for unselected rows and contains a bold check mark for selected rows.
- Selected rows use accent border and surface styling.
- Unselected rows use hover border and surface styling.
- Disabled rows are dimmed and use a not-allowed cursor unless they are already selected.
- Selected icons and selection boxes receive a small scale transition.

Disabled reasons are wrapped in the shared tooltip primitives. Tooltips are enabled through one provider around the complete selector, with a `150ms` delay.

The component uses ODS token classes for primary, secondary, tertiary, accent, success, error, border, card, and hover surfaces. Consumers should provide content and identifiers rather than overriding the component's internal selection logic.

## Integration Contract

A minimal multi-select integration supplies options, selected identifiers, and a change handler:

```typescript
const [selectedIds, setSelectedIds] = useState<string[]>([]);

<PushButtonSelector
  title="Platforms"
  options={platformOptions}
  selectedIds={selectedIds}
  onSelectionChange={setSelectedIds}
/>
```

A server-search integration keeps query state outside the selector:

```typescript
<PushButtonSelector
  options={options}
  selectedIds={selectedIds}
  onSelectionChange={setSelectedIds}
  search={{
    value: query,
    onChange: setQuery,
    placeholder: 'Search platforms',
  }}
  isLoading={isSearching}
  error={searchError}
/>
```

A paged integration supplies a stable page callback and appends results in the parent:

```typescript
<PushButtonSelector
  options={options}
  selectedIds={selectedIds}
  onSelectionChange={setSelectedIds}
  lazyLoad={{
    hasMore,
    isFetchingMore,
    onLoadMore: fetchNextPage,
    maxHeight: '336px',
  }}
/>
```

These examples show the component contract; data fetching, debouncing, page merging, and error recovery remain application concerns.

## Failure Modes And Edge Cases

- **Stale selected identifiers:** They remain during an unloaded state and are filtered after options arrive. Development builds log the removed identifiers.
- **Selected option becomes disabled:** It stays removable, preventing a user from being trapped with an unavailable selection.
- **Empty sections:** They are omitted rather than displayed as headings with no rows.
- **Unknown section identifier:** An option whose section does not match a declared definition is treated as ungrouped and appears after declared sections.
- **No `emptyMessage`:** The selector shows an empty list area without inventing a message.
- **Error with search or lazy loading:** The framed viewport remains in place and only its content becomes the error state.
- **Error without framing:** The whole selector becomes the error presentation, preserving the legacy behavior.
- **Unstable `onLoadMore`:** The observer may be recreated more frequently. This is harmless but less efficient than a stable callback.
- **Changing option shape:** Skeleton shape is inferred from loaded options, so mixed rows use an icon skeleton if any option has an icon and a description skeleton if any option has a description.

## Maintenance Guidance

When changing this module, preserve the separation between host-owned data and selector-owned presentation. In particular:

- Keep selection controlled through `selectedIds` and `onSelectionChange`.
- Do not add client-side filtering to the server-search path.
- Keep hooks before early returns so loading and error transitions obey the Rules of Hooks.
- Disconnect observers in effect cleanup.
- Preserve the framed layout across loading, error, empty, and loaded states.
- Keep disabled selections removable.
- Update skeleton geometry together with row geometry so loading does not introduce layout shifts.
- Maintain the generic identifier constraint so both string and numeric row IDs remain supported.

The module is therefore best understood as a layout-stable, data-source-independent selection surface: parents supply the domain model and asynchronous lifecycle, while Push Button Selector standardizes how users inspect, select, search, and progressively load those options.
