# Ui Timeline Timezone Title Tooltip

## Overview

The Ui Timeline Timezone Title Tooltip module is a focused set of reusable React and TypeScript UI primitives from the OpenFrame frontend core library. It covers four presentation concerns that commonly appear together in operational interfaces:

- Rendering chronological activity on a shared vertical rail.
- Selecting an IANA timezone from a searchable, runtime-aware list.
- Pairing a label with a prominent value or content block.
- Showing tooltip content consistently on pointer, keyboard, and touch interactions.

The module is presentational. It does not fetch data, persist preferences, or define a domain-specific event model beyond the props required to render the supplied content. Consumers provide event records, selected timezone values, content, and callback behavior.

The implementation is contained in these frontend-core source files:

- `openframe-frontend-core/src/components/ui/timeline.tsx`
- `openframe-frontend-core/src/components/ui/timezone-select.tsx`
- `openframe-frontend-core/src/components/ui/title-content-block.tsx`
- `openframe-frontend-core/src/components/ui/touch-friendly-tooltip.tsx`

## Package Context

The module belongs to the `@flamingo-stack/openframe-frontend-core` npm artifact. The repository ecosystem records the published artifact at version `0.0.108`, with the OpenFrame OSS Frontend consuming a preview build of the same package. The components are designed to be embedded in larger frontend pages rather than used as a standalone application.

## Architecture Overview

The module has four independent public entry points. Their shared behavior comes from existing frontend-core primitives such as `Autocomplete`, `Tooltip`, `SquareAvatar`, `StatusBadge`, loading scopes, hydration detection, class-name composition, and relative-time formatting.

```mermaid
flowchart LR
    Consumer["Page or Feature Consumer"] --> Timeline["Timeline"]
    Consumer --> TimezoneSelect["Timezone Select"]
    Consumer --> TitleContentBlock["Title Content Block"]
    Consumer --> TouchFriendlyTooltip["Touch Friendly Tooltip"]

    Timeline --> TimelineSupport["Hydration, Loading Scope, Avatar, Badge, Formatting"]
    TimezoneSelect --> Autocomplete["Autocomplete"]
    TimezoneSelect --> Intl["Runtime Intl Timezone Data"]
    TouchFriendlyTooltip --> TooltipPrimitives["Tooltip Provider, Trigger, Content"]
```

The components do not depend on one another directly. They are grouped because they provide common UI building blocks for timelines, forms, summaries, and accessible contextual help.

## Public Components and Types

| Component or type | Source | Responsibility |
| --- | --- | --- |
| `TimelineEvent` | `timeline.tsx` | Describes one timeline item, including actor, marker, title, status, timestamp, and child content. |
| `Timeline` | `timeline.tsx` | Renders event rows, the marker rail, relative timestamps, loading states, and reserved rows. |
| `TimezoneSelectProps` | `timezone-select.tsx` | Defines controlled timezone selection, clearing, disabled, placeholder, class, and loading behavior. |
| `timezoneLabel` | `timezone-select.tsx` | Converts an IANA zone into a readable name with its current short GMT offset. |
| `timezoneOptions` | `timezone-select.tsx` | Builds searchable options from runtime-supported IANA zones and preserves an unusual current value. |
| `TimezoneSelect` | `timezone-select.tsx` | Provides the timezone picker by adapting timezone options to `Autocomplete`. |
| `TitleContentBlockProps` | `title-content-block.tsx` | Defines title, content, semantic element, class, color, and spacing customization. |
| `TitleContentBlock` | `title-content-block.tsx` | Renders a styled title and content pair with configurable semantic elements. |
| `TouchFriendlyTooltipProps` | `touch-friendly-tooltip.tsx` | Defines tooltip content, placement, styling, and the required trigger element. |
| `TouchFriendlyTooltip` | `touch-friendly-tooltip.tsx` | Wraps tooltip primitives with touch tap-to-toggle behavior and global single-open coordination. |

## Timeline

### Purpose

`Timeline` is the module's chronological history renderer. It standardizes the vertical rail used for activity histories, queue histories, merge histories, and security-story histories. A caller supplies an ordered, readonly array of `TimelineEvent` values; the component controls the rail, markers, text layout, timestamp presentation, and skeleton geometry.

### Event Model

`TimelineEvent` has the following behavior:

- `id` is the stable React key for the event row.
- `at` is an optional ISO timestamp. It is placed in the `dateTime` attribute and displayed as relative time after hydration.
- `actor` optionally supplies a name, avatar URL, and caller-owned link node. An actor uses a round extra-small avatar as the marker.
- `marker` supplies a custom marker when no actor exists. If neither actor nor marker is present, the component renders a small dot.
- `title` describes what happened after the actor name.
- `badge` adds a `StatusBadge` with caller-selected text and color scheme.
- `attention` changes the title to the accent color, which is suitable for events requiring action.
- `children` adds arbitrary detail beneath the event line, such as a card or reason.

The title color is context-sensitive: attention titles use the accent color, actor-associated titles use secondary text, and standalone titles use primary text. The actor name always uses primary text.

### Time Rendering and Hydration

The component uses `useIsHydrated` to avoid server and browser disagreement over relative time. Before hydration, the time element reserves its space with a non-breaking space and has no exact-time tooltip. After hydration:

1. `formatRelativeTime(event.at)` supplies the visible relative value.
2. `exactTime(event.at)` converts the timestamp with `Date` and `toLocaleString()` for the browser's visitor timezone.
3. The exact value is exposed through the native `title` attribute.

Invalid dates are not discarded. If parsing fails, `exactTime` returns the original string, while the relative formatter still receives the original value.

### Loading and Reserved Rows

`Timeline` has two ways to enter loading mode:

- The explicit `loading` prop.
- An active `useLoadingScope()` context.

In either case, it renders `TimelineSkeleton` and uses the larger of `loadingRows` and `reserveRows` as its row count. Each skeleton row preserves the marker, text, rail, and vertical spacing of a real event.

When not globally loading, `reserveRows` still stabilizes a paged history. If fewer events have arrived than the reserved count, invisible `SkeletonEvent` rows occupy the remaining space. This prevents content below a short page from jumping while more history is fetched. Reserved rows are marked `aria-hidden` because they are layout placeholders, not content.

```mermaid
flowchart TD
    Start["Receive Timeline Props"] --> Scope{"Loading Scope or Loading Prop?"}
    Scope -->|"Yes"| FullSkeleton["Render Full Timeline Skeleton"]
    Scope -->|"No"| Hydration["Check Hydration State"]
    Hydration --> Rows["Render Event Rows"]
    Rows --> Time{"Timestamp Present?"}
    Time -->|"Yes"| Relative["Show Relative Time After Hydration"]
    Time -->|"No"| Details["Render Event Details"]
    Relative --> Details
    Details --> Reserve{"Reserved Rows Remaining?"}
    Reserve -->|"Yes"| Placeholder["Append Invisible Placeholder Rows"]
    Reserve -->|"No"| End["Finish Timeline"]
    Placeholder --> End
```

### Accessibility and Layout

The event collection is an ordered list. The rail is decorative and uses `aria-hidden`, while reserved rows are hidden from assistive technology. The timestamp uses a semantic `time` element and preserves the original ISO value in `dateTime`.

The implementation uses a shared list class, item class, marker column, rail, body, line, and time class. The last event hides its rail segment, so the line ends cleanly at the final marker. The marker can be an avatar, custom React node, or fallback dot.

## Timezone Select

### Purpose

`TimezoneSelect` is a controlled searchable picker for IANA timezone identifiers. It prevents free-form timezone entry by exposing runtime-supported zones as `Autocomplete` options. Each option retains the machine-readable IANA identifier as `value` and displays a readable label containing the current short GMT offset.

### Option Construction

`timezoneOptions(current)` attempts to call `Intl.supportedValuesOf('timeZone')`. The implementation is runtime-guarded because older JavaScript library targets may not type or expose `supportedValuesOf`.

The function is resilient in three cases:

- If the API is unavailable, it returns an empty list.
- If runtime enumeration throws, it falls back to an empty list.
- If `current` is set but is absent from the runtime list, it prepends that value so a previously stored zone remains visible.

Each zone is mapped to `{ value, label }` for `Autocomplete`.

`timezoneLabel(tz)` replaces underscores in the zone name with spaces, then asks `Intl.DateTimeFormat` for the current short offset in the requested timezone. A normal label resembles `Europe/Rome (GMT+2)`. If the timezone is invalid or formatting fails, the readable name without an offset is returned.

### Controlled Behavior

`TimezoneSelect` accepts `value` and calls `onChange` when the selection changes. Empty values are normalized to `null` for the underlying autocomplete. Clearing is intentionally constrained:

- With the default `clearable: false`, an empty selection is ignored.
- With `clearable: true`, clearing calls `onChange(null)` and displays the clear control.

The options are memoized by `value`, so the current zone is retained in the option list without rebuilding the list on unrelated renders.

### Loading Behavior

The component combines its `loading` prop with `useLoadingScope()`. When either is active, it passes `fieldLoading` to `Autocomplete`, allowing the picker field to render its own skeleton. Disabled state, placeholder, class name, and no-results text are forwarded as part of the normal field contract.

```mermaid
sequenceDiagram
    participant Consumer
    participant Select as "Timezone Select"
    participant Runtime as "Intl Runtime"
    participant Auto as "Autocomplete"

    Consumer->>Select: Provide value and onChange
    Select->>Runtime: Enumerate supported IANA zones
    Runtime-->>Select: Return zone identifiers or fallback
    Select->>Runtime: Format current short GMT offsets
    Runtime-->>Select: Return readable labels
    Select->>Auto: Pass options and controlled value
    Auto-->>Consumer: Return selected zone or clear action
```

## Title Content Block

### Purpose

`TitleContentBlock` is a small semantic and visual composition for a label followed by a prominent value or content node. It is useful for metric summaries, detail panels, and compact descriptive sections where the title and content need consistent spacing.

### Customization

The component accepts:

- `title` as the label string.
- `content` as arbitrary React content.
- `titleColor`, `titleClassName`, and `contentClassName` for visual overrides.
- `containerClassName` for additional wrapper classes.
- `titleAs` and `contentAs` for semantic element selection.
- `spacing` with `sm`, `md`, or `lg` values mapped to `space-y-1`, `space-y-2`, or `space-y-4`.

Defaults favor a secondary-text title and a larger primary-text content style. The title defaults to a `div`; content defaults to an `h4`. Callers should choose heading levels that fit the surrounding document outline when using the semantic element overrides.

## Touch Friendly Tooltip

### Purpose

`TouchFriendlyTooltip` adapts the existing tooltip primitives for interfaces where hover is unavailable. On pointer devices it preserves the normal tooltip trigger behavior. On touch devices, a tap toggles the tooltip, and opening one tooltip closes any other instance managed by the module.

### Interaction Model

The component requires a single `ReactElement` child so it can pass that element to `TooltipTrigger` with `asChild`. If `content` is absent, it returns the child directly and does not add provider, trigger, or tooltip wiring.

When content is present:

- A local `open` state controls the tooltip.
- A `pointerdown` with `pointerType === 'touch'` prevents the default action and toggles the tooltip.
- Touch focus and click are prevented from duplicating the pointer interaction.
- A module-level `dismissOpenTooltip` callback closes the previous instance when a new instance opens.
- `side` defaults to `left` and is passed to `TooltipContent`.
- `contentClassName` is merged with the default `max-w-xs` class.
- The wrapper creates its own `TooltipProvider` with a 150 millisecond delay, so it can be placed without a provider higher in the tree.

The module-level coordination is deliberate: tooltip instances can live in unrelated React subtrees, but touch interaction still needs one active tooltip at a time. Closing through the callback only changes the previous instance's state; the callback is replaced whenever a new tooltip opens.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Open: Touch tap
    Open --> Closed: Touch tap
    Open --> Closed: Another tooltip opens
    Closed --> Open: Pointer hover or focus
    Open --> Closed: Tooltip primitive closes
```

## Shared Design and Dependency Boundaries

The module follows a consistent boundary between caller-owned data and library-owned presentation:

- Callers own event ordering, event content, timezone persistence, and tooltip content.
- The module owns layout, loading placeholders, marker selection, timezone labeling, touch toggling, and semantic wrappers.
- Existing frontend-core primitives own lower-level concerns such as autocomplete interaction, avatar presentation, status badge styling, tooltip positioning, relative-time formatting, and loading-scope propagation.

No component in this module performs network requests or writes to storage. This makes the components suitable for server-rendered pages with client hydration, forms backed by any data source, and reusable feature surfaces across the OpenFrame frontend.

## Integration Guidance

### Rendering a Timeline

Provide stable event identifiers and an ordered event array. Use `actor` for user-driven events, `marker` for system events, and `children` for details that should remain below the event line. Set `reserveRows` when the surrounding page has a known history size and should not shift while a short page is being completed.

### Persisting a Timezone

Treat the selected value as an IANA identifier rather than the display label. Store the value received by `onChange`, and use `clearable` only when the surrounding form has a meaningful empty state. The displayed offset is computed at render time and should not be persisted as the canonical timezone value.

### Adding Contextual Help

Wrap a single interactive or informative element with `TouchFriendlyTooltip`. Supply content only when there is something meaningful to explain. Keep the child element available to keyboard users, since the tooltip primitive still participates in focus behavior for non-touch input.

## Operational Considerations

- Relative timestamps intentionally become visible only after hydration to avoid server and browser timezone differences.
- Timezone offsets are live formatting results and can vary with daylight-saving rules and the current date.
- Runtime support for `Intl.supportedValuesOf` varies, so an empty option list is a supported fallback rather than an exception path.
- A malformed event timestamp is retained for inspection instead of being silently replaced.
- Reserved timeline rows are invisible layout placeholders and should not be counted as real events by consumers.
- Touch tooltip coordination is module-local and applies to all mounted instances that use this implementation.

## Source Map

| Concern | Implementation file |
| --- | --- |
| Event contract, rail rendering, hydration, and skeleton rows | `openframe-frontend-core/src/components/ui/timeline.tsx` |
| IANA zone discovery and controlled picker | `openframe-frontend-core/src/components/ui/timezone-select.tsx` |
| Label and content composition | `openframe-frontend-core/src/components/ui/title-content-block.tsx` |
| Touch-aware tooltip interaction | `openframe-frontend-core/src/components/ui/touch-friendly-tooltip.tsx` |
