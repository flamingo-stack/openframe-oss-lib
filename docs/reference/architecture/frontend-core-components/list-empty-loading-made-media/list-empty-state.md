# List Empty State

The List Empty State module provides the shared empty-state decision and presentation logic for searchable and filterable lists. It distinguishes a genuinely empty collection from a collection whose contents are hidden by the active search or filters, then delegates the visual rendering to the shared `EmptyState` component.

This keeps list behavior consistent across the frontend: filtered misses use search-oriented messaging and a secondary reset action, while genuinely empty lists use generic messaging and may offer a primary creation or setup action.

## Module Location

The module is part of the frontend component library and is implemented in `openframe-frontend-core/src/components/list-empty-state.tsx`. It contains two exported TypeScript interfaces and one exported React component:

- `ListEmptyStateCopy` describes the title and description for one state.
- `ListEmptyStateProps` defines the state inputs and actions.
- `ListEmptyState` selects the appropriate `EmptyState` configuration.

## Responsibilities

The module has a deliberately narrow responsibility:

1. Receive the list's filtering state and copy.
2. Render the filtered-miss state when `isFiltered` is true.
3. Render the genuine-empty state otherwise.
4. Make the filtered reset action mandatory.
5. Render an empty-list CTA only when both its label and an action target are available.
6. Normalize the default filtered reset label to `Clear filters`.
7. Delegate icons, layout, button rendering, and interaction styling to `EmptyState`.

It does not own search fields, filter state, collection fetching, pagination, or the implementation of the reset and CTA handlers.

## Architecture Overview

`ListEmptyState` is an adapter around `EmptyState`. The parent list owns state and actions; this module translates that state into the shared visual contract.

```mermaid
flowchart LR
    ListView["Searchable or filterable list"] --> Props["ListEmptyState props"]
    Props --> Decision{{"isFiltered?"}}
    Decision -->|"yes"| FilteredConfig["Search EmptyState configuration"]
    Decision -->|"no"| EmptyConfig["Generic EmptyState configuration"]
    FilteredConfig --> EmptyState["Shared EmptyState component"]
    EmptyConfig --> EmptyState
    EmptyState --> UserAction["User action"]
    UserAction --> Clear["onClearFilters"]
    UserAction --> EmptyAction["onCtaClick or ctaHref"]
```

The module belongs to the `list-empty-loading-made-media` area of the frontend component library. The supplied implementation only depends directly on the sibling `EmptyState` component imported from `./empty-state`; the other list-area components are not required to render this module.

## Public API

### `ListEmptyStateCopy`

`ListEmptyStateCopy` is the common copy shape used by both branches:

| Property | Type | Purpose |
| --- | --- | --- |
| `title` | `string` | Heading displayed for the state. |
| `description` | `string` | Supporting explanation displayed below the heading. |

The type is reused through intersections so filtered and genuine-empty states can add only the controls relevant to their branch.

### `ListEmptyStateProps`

| Property | Type | Required | Purpose |
| --- | --- | --- | --- |
| `isFiltered` | `boolean` | Yes | Selects filtered-miss behavior when true. |
| `filtered` | `ListEmptyStateCopy & { clearText?: string }` | Yes | Copy and optional reset-button label for a filtered miss. |
| `onClearFilters` | `() => void` | Yes | Resets every search and filter owned by the list. |
| `empty` | `ListEmptyStateCopy & { ctaText?: string; onCtaClick?: () => void; ctaHref?: string }` | Yes | Copy and optional action for a genuinely empty list. |

The API intentionally requires both state descriptions even though only one is rendered at a time. This ensures a list has complete copy for either runtime condition and avoids a partially configured fallback.

## State Selection

The component uses a single branch on `isFiltered`:

```mermaid
flowchart TD
    Start["List has no visible rows"] --> FilterFlag{{"isFiltered?"}}
    FilterFlag -->|"true"| SearchState["Use filtered copy"]
    SearchState --> SearchIcon["type: search"]
    SearchIcon --> ClearButton["Secondary Clear filters button"]
    ClearButton --> Reset["Invoke onClearFilters"]
    FilterFlag -->|"false"| GenericState["Use empty copy"]
    GenericState --> GenericIcon["type: generic"]
    GenericIcon --> CtaCheck{{"CTA label and target present?"}}
    CtaCheck -->|"yes"| ShowCta["Show primary CTA"]
    CtaCheck -->|"no"| NoCta["Show no CTA"]
```

### Filtered Miss

When `isFiltered` is true, the component renders `EmptyState` with:

- `type="search"`.
- `filtered.title` and `filtered.description`.
- `filtered.clearText`, or `Clear filters` when no custom label is supplied.
- `onClearFilters` as the CTA handler.
- `ctaVariant="secondary"`.

This branch treats the absence of visible rows as a reversible view condition rather than as an absence of data. The reset callback is always supplied by the caller and is therefore always available to the rendered filtered state.

### Genuine Empty List

When `isFiltered` is false, the component renders `EmptyState` with:

- `type="generic"`.
- `empty.title` and `empty.description`.
- `showCTA` equal to the computed `hasCta` value.
- The optional `empty.ctaText`.
- The optional `empty.onCtaClick`.
- The optional `empty.ctaHref`.

A genuine empty list can therefore communicate that there is no data yet and optionally guide the user toward an operation such as creating the first item or starting setup.

## CTA Availability Rule

The empty-list CTA is enabled only when all of the following are true:

```typescript
const hasCta = Boolean(empty.ctaText && (empty.onCtaClick || empty.ctaHref));
```

This rule has two important effects:

- A label without a click handler or link is not rendered as an unusable CTA.
- A handler or link without a label is not rendered because the button would have no accessible text.

The filtered branch is different: `onClearFilters` is required by `ListEmptyStateProps`, and the component supplies a default button label when `clearText` is absent.

## Interaction And Data Flow

The list container owns the state transition. `ListEmptyState` only forwards the relevant callback to `EmptyState`.

```mermaid
sequenceDiagram
    participant List as List View
    participant State as List State
    participant Empty as List Empty State
    participant Base as Empty State
    participant User as User

    List->>State: Apply search or filters
    State-->>List: No visible rows and isFiltered = true
    List->>Empty: Render filtered copy and onClearFilters
    Empty->>Base: Configure search icon and secondary reset CTA
    Base-->>User: Show filtered-miss state
    User->>Base: Select reset CTA
    Base->>Empty: Invoke onClearFilters
    Empty->>State: Forward reset request
    State-->>List: Restore unfiltered list
```

For a genuinely empty collection, the same component remains present, but the state is `isFiltered = false` and the optional empty-list action is passed through as either a callback or a link.

## Usage Pattern

A list should derive `isFiltered` from its own search and filter state, not from the number of rows alone. A zero-row result can represent either a filtered miss or an empty collection.

```tsx
<ListEmptyState
  isFiltered={hasSearch || selectedFilters.length > 0}
  filtered={{
    title: 'No matching devices',
    description: 'Try changing your search or clearing the active filters.',
    clearText: 'Clear search and filters',
  }}
  onClearFilters={resetSearchAndFilters}
  empty={{
    title: 'No devices yet',
    description: 'Add a device to begin managing this organization.',
    ctaText: 'Add device',
    onCtaClick: openAddDevice,
  }}
/>
```

A link-based empty action can be supplied instead of a callback:

```tsx
<ListEmptyState
  isFiltered={isFiltered}
  filtered={{
    title: 'No results',
    description: 'Adjust the search or filters and try again.',
  }}
  onClearFilters={clearAllFilters}
  empty={{
    title: 'Nothing has been created',
    description: 'Create the first record to populate this list.',
    ctaText: 'Create record',
    ctaHref: '/records/new',
  }}
/>
```

The route in the second example is illustrative application input, not a route owned or declared by this module. Callers should provide only routes that exist in their application.

## Rendering Contract

The module relies on the following `EmptyState` capabilities as observed from its usage:

| Configuration | Filtered branch | Empty branch |
| --- | --- | --- |
| State type | `search` | `generic` |
| Title and description | From `filtered` | From `empty` |
| CTA label | Custom `clearText` or `Clear filters` | Optional `ctaText` |
| CTA action | Required `onClearFilters` | Optional `onCtaClick` or `ctaHref` |
| CTA variant | `secondary` | Default `EmptyState` variant |
| CTA visibility | Implicitly enabled by supplied reset action | Explicitly controlled by `showCTA={hasCta}` |

The component does not inspect or transform the copy beyond selecting fields and applying the filtered-label default.

## Design Invariants

The implementation establishes several consistency guarantees:

- Every filtered miss uses the search visual type.
- Every genuine empty list uses the generic visual type.
- Filter reset is always represented by a secondary CTA.
- Empty-list actions cannot render without both usable text and a destination or callback.
- The two states cannot accidentally fall through to one another because selection is explicit and mutually exclusive.
- The shared `EmptyState` component remains the single rendering surface for both cases.

## Integration Guidance

### Choosing `isFiltered`

Set `isFiltered` to true when the current query or active filters can be removed to reveal items. Typical inputs include a non-empty search query, one or more selected filter values, or a filter configuration that changes the server-side result set.

Set it to false when the list is genuinely empty under its normal, unfiltered view. Loading and error states should be resolved by the surrounding list before rendering this component.

### Implementing `onClearFilters`

The callback should reset every search and filter that contributes to the list. It should not merely clear one visible control if other active constraints remain. The callback may update local state, URL parameters, query variables, or another list-state store according to the owning feature.

### Providing an Empty CTA

Use `onCtaClick` for an in-place action such as opening a creation dialog. Use `ctaHref` for navigation to an existing route. Do not provide a CTA label until the corresponding action target is available; the component intentionally suppresses incomplete actions.

### Writing State Copy

Filtered copy should explain that the current constraints produced no matches and suggest changing or clearing them. Genuine-empty copy should explain that the collection has no records and, when appropriate, describe the first action a user can take.

## Accessibility And UX Considerations

The component supplies visible title and description text to the shared `EmptyState`, and it ensures that any empty-list CTA has a label before enabling it. Callers should preserve these guarantees by providing concise, meaningful copy and by ensuring callback actions are keyboard-accessible through the shared component.

A filtered miss should not be described as if data were deleted or unavailable. Conversely, a genuinely empty list should not offer a filter reset that cannot change the result. Keeping `isFiltered` aligned with the actual list state is therefore both a UX and correctness requirement.

## Testing Scenarios

Consumers or component tests should cover at least these cases:

1. `isFiltered` true renders filtered title and description.
2. A custom `filtered.clearText` is used.
3. Missing `filtered.clearText` produces the default `Clear filters` label.
4. Selecting the filtered CTA invokes `onClearFilters`.
5. `isFiltered` false renders empty title and description.
6. An empty CTA with both `ctaText` and `onCtaClick` is shown.
7. An empty CTA with both `ctaText` and `ctaHref` is shown.
8. A CTA label without a callback or link is hidden.
9. A callback or link without a CTA label is hidden.
10. Switching `isFiltered` changes the rendered branch without requiring two separately managed `EmptyState` instances.

## Failure Modes And Boundaries

- If `isFiltered` is incorrectly false for a filtered query, users receive generic empty-list messaging and may see an inappropriate creation CTA.
- If `isFiltered` is incorrectly true for a genuinely empty list, users are offered a reset action that cannot reveal data.
- If `onClearFilters` does not reset all relevant constraints, the filtered miss remains after the CTA is selected.
- If an empty CTA target is conditionally unavailable, `hasCta` becomes false and no action is shown; callers should treat this as intentional behavior.
- The module does not distinguish loading, permission denial, request failure, or an unavailable backend from an empty result. Those conditions must be handled by the surrounding feature.

## Summary

List Empty State centralizes the UI decision for two different zero-result conditions. It maps filtered misses to a searchable, resettable secondary action and maps genuine empty collections to generic messaging with an optional action. By requiring the parent list to provide both state descriptions and owning all state transitions, the module keeps presentation consistent while remaining independent of data fetching, routing, and filter implementation.
