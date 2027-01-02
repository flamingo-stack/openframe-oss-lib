# Os Type Badge Group

The Os Type Badge Group module provides a compact React component for displaying the operating systems associated with a script or another multi-platform item. It renders one icon-only `OSTypeBadge` per visible operating-system value, optionally limits the number of visible badges, and reports additional values with a `+N more` indicator.

The component is part of the OpenFrame frontend component library and is implemented in [`os-type-badge-group.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/os-type-badge-group.tsx).

## Purpose and Scope

`OSTypeBadgeGroup` is a presentation component for a collection of operating-system identifiers. Its responsibilities are deliberately narrow:

- Accept an array of operating-system strings.
- Render each visible value through the shared `OSTypeBadge` component.
- Render badges in a wrapping horizontal flex layout.
- Provide a configurable icon size and an optional class-name override.
- Limit the displayed badges and summarize hidden values with a count.
- Render a single icon skeleton while the component or its loading scope is loading.
- Render nothing when the supplied list is empty.

The module does not determine operating-system identity itself. Normalization, alias handling, and the visual representation of an individual operating system belong to `OSTypeBadge`.

## Module Context

The module lives under the frontend feature components and depends on three local concerns:

- `OSTypeBadge` renders an individual operating-system icon.
- `useLoadingScope` exposes the surrounding loading state.
- `MediaSkeleton.Icon` supplies the loading placeholder.
- `cn` combines the component's layout classes with caller-provided classes.

```mermaid
flowchart LR
    Consumer["Feature consumer"] --> Group["OSTypeBadgeGroup"]
    Group --> Badge["OSTypeBadge"]
    Group --> LoadingScope["useLoadingScope"]
    Group --> Skeleton["MediaSkeleton.Icon"]
    Group --> ClassMerge["cn class merger"]
```

The module is a leaf-level presentation component: it coordinates child rendering and display policy but does not perform data fetching, persistence, mutation, or navigation.

## Public API

### `OSTypeBadgeGroupProps`

| Property | Type | Required | Default | Description |
|---|---|---:|---|---|
| `osTypes` | `string[]` | Yes | — | Operating-system type strings. The child badge supports case-insensitive values and aliases. |
| `className` | `string` | No | `''` | Additional CSS classes applied to the outer group container. |
| `iconSize` | `string` | No | `'w-5 h-5'` | CSS class or classes passed to each badge and to the loading icon skeleton. |
| `maxDisplay` | `number` | No | — | Maximum number of badges to show before displaying a summary count. |
| `loading` | `boolean` | No | — | Explicitly requests the loading representation. |

The group always passes `iconOnly` to `OSTypeBadge`, so this component displays icons rather than operating-system labels. The `iconSize` default here is `w-5 h-5`, while the individual badge's own documented default is smaller; the group explicitly controls the size it passes down.

## Rendering Behavior

Rendering is evaluated in the following order:

1. **Loading state:** If `useLoadingScope()` is truthy or `loading` is true, render the loading layout and stop. The component renders one `MediaSkeleton.Icon`, using the requested `iconSize`.
2. **Empty input:** If `osTypes` is missing at runtime or has no entries, return `null`.
3. **Display selection:** If `maxDisplay` is truthy and the list is longer than that value, slice the list to the first `maxDisplay` values. Otherwise, use the complete list.
4. **Badge rendering:** Map each displayed value to an icon-only `OSTypeBadge`.
5. **Overflow summary:** When values were omitted because of `maxDisplay`, render `+N more`, where `N` is the number of omitted values.

```mermaid
flowchart TD
    Start["Receive props"] --> LoadingCheck{"Loading scope or loading prop?"}
    LoadingCheck -->|"Yes"| LoadingView["Render one icon skeleton"]
    LoadingCheck -->|"No"| EmptyCheck{"No OS types?"}
    EmptyCheck -->|"Yes"| EmptyView["Render nothing"]
    EmptyCheck -->|"No"| LimitCheck{"maxDisplay limits the list?"}
    LimitCheck -->|"Yes"| Slice["Select first maxDisplay values"]
    LimitCheck -->|"No"| AllValues["Select all values"]
    Slice --> BadgeList["Render icon-only badges"]
    AllValues --> BadgeList
    BadgeList --> MoreCheck{"Values omitted?"}
    MoreCheck -->|"Yes"| Summary["Render +N more"]
    MoreCheck -->|"No"| Complete["Return badge group"]
    Summary --> Complete
```

### Loading State

The loading state uses the same outer layout as the loaded state:

- `flex` arranges the content horizontally.
- `flex-wrap` allows the group to wrap when space is constrained.
- `items-center` vertically aligns the icon or badges.
- `gap-2` separates items.

Only one skeleton icon is rendered, regardless of the number of expected operating systems. This is intentional in the implementation: the loading placeholder represents the group while read-only platform data is unavailable.

A surrounding `LoadingScope` can activate this state through `useLoadingScope()`, and a caller can independently activate it with `loading={true}`.

### Empty State

An empty or runtime-missing `osTypes` value produces `null`, so the component contributes no DOM content. The loading check runs first; therefore, a loading state still displays its skeleton even if the list is empty.

### Normal State

Each selected value is passed to `OSTypeBadge` with these fixed and configurable properties:

```tsx
<OSTypeBadge
  osType={osType}
  iconOnly
  iconSize={iconSize}
/>
```

The group key combines the original value and its array index. This permits repeated values to be rendered as separate entries while providing React with a stable key for the current list ordering.

### Display Limit and Overflow Count

When `maxDisplay` is set to a truthy value smaller than `osTypes.length`, the component displays the first `maxDisplay` entries and computes the omitted count as:

```text
osTypes.length - maxDisplay
```

The summary is a secondary-text span with the classes `text-ods-text-secondary text-h6`. No summary is rendered when the complete list is displayed.

Because the implementation checks `maxDisplay` for truthiness, a value of `0` does not activate slicing or an overflow summary. Consumers should provide a positive limit when they want to constrain the list.

## Component Interaction

```mermaid
sequenceDiagram
    participant Consumer as Consumer
    participant Group as OSTypeBadgeGroup
    participant Scope as LoadingScope
    participant Badge as OSTypeBadge
    participant Skeleton as MediaSkeleton

    Consumer->>Group: Render with osTypes and options
    Group->>Scope: Read loading scope
    alt Loading is active
        Group->>Skeleton: Render one icon skeleton
        Skeleton-->>Group: Placeholder element
    else Loading is inactive
        Group->>Group: Check for empty input
        alt Input is empty
            Group-->>Consumer: Render nothing
        else Input has values
            Group->>Group: Apply maxDisplay policy
            loop For each visible OS type
                Group->>Badge: Render icon-only badge
                Badge-->>Group: OS icon
            end
            opt Values were hidden
                Group->>Group: Render +N more summary
            end
            Group-->>Consumer: Render flex-wrapped group
        end
    end
```

## Layout and Styling

The outer container is created with:

```text
flex flex-wrap items-center gap-2
```

The caller's `className` is merged into this class list through `cn`, which delegates class composition to `clsx` and Tailwind class merging. This allows consumers to add contextual styling while retaining the component's baseline layout behavior.

The `iconSize` value is treated as a CSS class string rather than as a numeric dimension. It is applied consistently to the individual badges and to the loading skeleton, keeping the loading and loaded states visually aligned.

## Data and Boundary Assumptions

The group accepts arbitrary strings at its boundary and delegates interpretation to `OSTypeBadge`. The child badge's public contract documents case-insensitive operating-system strings and aliases, so callers do not need to normalize casing before passing values to the group.

The component does not filter, deduplicate, sort, or otherwise transform values beyond the optional prefix slice. Consequently:

- Duplicate operating-system strings remain separate rendered entries.
- Input order determines display order.
- Values after the display limit are counted, not rendered.
- Invalid or unsupported identifiers are handled by the child badge's behavior rather than by this group.

## Usage Examples

### Display All Platforms

```tsx
<OSTypeBadgeGroup osTypes={['windows', 'darwin', 'linux']} />
```

This renders three icon-only badges in the order supplied.

### Limit the Number of Badges

```tsx
<OSTypeBadgeGroup osTypes={['windows', 'darwin', 'linux']} maxDisplay={2} />
```

This renders the first two badges followed by `+1 more`.

### Customize Icon Size and Container Classes

```tsx
<OSTypeBadgeGroup
  osTypes={['macos', 'linux']}
  iconSize="w-4 h-4"
  className="justify-end"
/>
```

The same size class is used for both badge icons and the loading skeleton.

### Render the Loading Representation

```tsx
<OSTypeBadgeGroup osTypes={['windows', 'linux']} loading />
```

The component renders one icon skeleton instead of the supplied badges.

## Integration Guidance

Use `OSTypeBadgeGroup` when a UI element needs a compact visual summary of multiple supported operating systems, such as a script card or a multi-platform capability indicator. Use `OSTypeBadge` directly when a single operating system needs a label, a custom icon color, a right-side icon, or label-only rendering; those options belong to the individual badge API and are not exposed by the group.

When choosing `maxDisplay`, account for the available width of the surrounding card or row. The group can wrap, but the overflow summary is only generated when a positive, truthy limit truncates the source list.

## Operational Characteristics

- **Rendering model:** Client-side React component, marked with `'use client'`.
- **State management:** No local state.
- **Side effects:** None in the component implementation.
- **Data access:** No network, storage, or event access.
- **Mutation:** No mutation of the supplied `osTypes` array; slicing creates a selected view for rendering.
- **Responsiveness:** Uses flex wrapping rather than fixed-width positioning.
- **Loading behavior:** Supports both ambient loading scope state and an explicit prop.

## Maintenance Notes

Changes to the individual operating-system icon mapping should be made in `OSTypeBadge`, not in this group. Changes to loading placeholder conventions should remain consistent with `MediaSkeleton.Icon` and `useLoadingScope`. If the display policy changes, update the limit calculation and the `+N more` summary together so the visible slice and reported count remain consistent.

The source of truth for this module is [`openframe-frontend-core/src/components/features/os-type-badge-group.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/os-type-badge-group.tsx).
