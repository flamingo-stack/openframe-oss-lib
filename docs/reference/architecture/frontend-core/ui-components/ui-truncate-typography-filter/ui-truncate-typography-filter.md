# Ui Truncate Typography Filter

## Overview

The Ui Truncate Typography Filter module is a focused group of reusable React and TypeScript primitives in `openframe-frontend-core`. It provides three related capabilities:

- `TruncateTextProps` describes and implements constrained text that ellipsizes or line-clamps and reveals the complete value through a tooltip only when content overflows.
- `TypographyProps` and `ParagraphProps` define the shared ODS typography contract for paragraphs and inline text runs, including size, tone, semantic element, and loading behavior.
- `OpenChangeGroup` supports filter-panel lifecycle coordination by describing groups that should be notified when a filter sheet opens or closes.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its components are presentation-layer building blocks: they do not fetch data or own application-level filter results. Instead, they provide consistent visual semantics, layout behavior, loading placeholders, and lifecycle notifications to feature components.

## Module Scope

The module combines UI concerns that commonly appear in dense application surfaces such as tables, cards, drawers, filter sheets, and record details.

| Area | Primary responsibility | Core declarations |
| --- | --- | --- |
| Truncated text | Fit text into one or more lines and expose the full value when needed | `TruncateTextProps`, `TruncateText` |
| ODS typography | Apply approved type steps and text tones to semantic elements | `TypographyProps`, `ParagraphProps`, `typographyClass`, `P`, `Span` |
| Filter lifecycle | Reset filter queries and notify filter groups at the open and close edges | `OpenChangeGroup`, `useFilterQueries`, `useOpenChangeCallback`, `useGroupsOpenChange` |

## Architecture Overview

The module is organized around a small set of presentation contracts and shared infrastructure. Typography determines the visual token classes. Truncation builds on measurement and tooltip infrastructure while reusing loading skeletons. Filter lifecycle hooks use an isomorphic layout effect so stateful filter hosts can prepare their first visible frame before the browser paints.

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> Typography["ODS Typography"]
    Consumer --> Truncation["Truncated Text"]
    Consumer --> FilterLifecycle["Filter Lifecycle"]
    Typography --> Tokens["Size and Tone Tokens"]
    Typography --> Skeletons["Unified Skeletons"]
    Truncation --> Measurement["Overflow Measurement"]
    Truncation --> Tooltip["Floating Tooltip"]
    Truncation --> Skeletons
    FilterLifecycle --> LayoutEffect["Isomorphic Layout Effect"]
    Truncation --> Typography
```

## Text Truncation

### Purpose

`TruncateText` renders a string in an ODS typography variant and limits its visible area. Single-line content uses the `truncate block` utility, while multi-line content uses a corresponding `line-clamp-N` utility. The full value is available through `FloatingTooltip` only when `useIsTruncated` reports that the rendered text overflows.

This conditional tooltip behavior avoids adding redundant hover behavior to text that is already fully visible. The tooltip content defaults to the original string, but callers can provide richer `ReactNode` content through the `tooltip` prop.

### Props Contract

`TruncateTextProps` exposes the following behavior:

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `children` | `string` | Required | Text to render and measure. |
| `tooltip` | `ReactNode` | `children` | Content shown when the text is truncated. |
| `className` | `string` | None | Classes applied to the inner text element after built-in classes. |
| `side` | `top`, `right`, `bottom`, `left` | `top` | Preferred tooltip placement. |
| `lines` | `1` through `6` | `1` | One line uses ellipsis; larger values use line clamping. |
| `variant` | `h1` through `h6` | `h4` | ODS typography size step. |
| `tone` | `primary`, `secondary` | `primary` | ODS text color token. |
| `mono` | `boolean` | `false` | Adds the monospace font family without changing the size step. |
| `triggerClassName` | `string` | None | Classes applied to the tooltip trigger wrapper. |
| `as` | `div`, `span` | `div` | Wrapper element used to preserve valid HTML in nested contexts. |
| `loading` | `boolean` | `false` | Forces a type-aware loading bar instead of text. |

### Rendering Behavior

The component follows this sequence:

```mermaid
flowchart TD
    Start["Receive Text and Options"] --> Scope["Read Loading Scope"]
    Scope --> LoadingDecision{{"Loading Requested?"}}
    LoadingDecision -->|"Yes"| Skeleton["Render Type-Aware Text Skeleton"]
    LoadingDecision -->|"No"| Measure["Measure Rendered Text"]
    Measure --> OverflowDecision{{"Content Overflows?"}}
    OverflowDecision -->|"Yes"| EnabledTooltip["Enable Floating Tooltip"]
    OverflowDecision -->|"No"| DisabledTooltip["Keep Tooltip Disabled"]
    EnabledTooltip --> Clamp["Apply Ellipsis or Line Clamp"]
    DisabledTooltip --> Clamp
    Clamp --> Result["Render ODS Text"]
```

The trigger wrapper uses `min-w-0 max-w-full`. This is important in flex and grid layouts because an item with a content-based automatic minimum width can refuse to shrink. Without the minimum-width override, the text may clip rather than ellipsize, and overflow measurement may not represent the intended layout.

When `as="span"`, the trigger is additionally `inline-block align-bottom`. This supports valid nesting inside paragraphs, headings, and other inline elements while preserving a measurable box for truncation.

### Loading Behavior

Loading is true when either `loading` is explicitly set or the component is inside a loading scope with an empty `children` value. The loading branch returns `TextLineSkeleton` with the selected variant, line count, wrapper element, and a default width of `w-3/4`.

The loading branch is intentionally separate from overflow measurement. A placeholder is not treated as user content and does not receive a tooltip. For multi-line loading states, the requested line count is preserved so the skeleton matches the eventual text shape.

## ODS Typography

### Purpose

The typography primitives centralize the relationship between semantic text elements and the ODS design tokens. They prevent feature code from scattering raw combinations such as a size utility and a color utility across the application.

`P` renders a paragraph or one of the supported heading elements. `Span` renders an inline text run. Both use the same `size`, `tone`, `className`, `loading`, and `lines` contract, so a sentence can move between block and inline contexts without changing its visual vocabulary.

### Token Maps

`TYPOGRAPHY_SIZE_CLASS` maps the supported size steps to CSS utilities:

- `h1` through `h6` map to `text-h1` through `text-h6`.
- `code` maps to `text-code`.
- `badge` maps to `text-badge`.
- `inherit` contributes no size class and preserves the surrounding type step.

`TYPOGRAPHY_TONE_CLASS` maps the supported tones to text color utilities:

- `primary`, `secondary`, `tertiary`, and `muted` represent standard hierarchy levels.
- `accent`, `error`, `warning`, and `success` represent semantic emphasis.
- `inherit` contributes no color class and preserves the surrounding color.

The `typographyClass` helper combines these maps with `cn`, making the same class calculation available to elements that must retain a different HTML tag, such as a definition term, link, or custom semantic element.

### Props Contract

`TypographyProps` extends standard HTML attributes while replacing the children type with `ReactNode`. Its principal props are:

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `children` | `ReactNode` | None | Text or nested content. |
| `tone` | `TypographyTone` | `primary` | ODS text tone. |
| `size` | `TypographySize` | `h6` | ODS type step. |
| `loading` | `boolean` | `false` | Replaces content with a matching skeleton. |
| `lines` | `number` or breakpoint map | None | Controls the loading skeleton shape. |

`ParagraphProps` adds `as`, restricted to `p`, `h1`, `h2`, or `h3`. The default is `p`. A record-owned title can therefore remain a heading while still using the same typography token contract.

### Loading Skeleton Selection

The private `lineSkeleton` helper selects the placeholder form:

1. A breakpoint map produces `TextLinesByBreakpointSkeleton`.
2. A numeric line count produces `TextLineSkeleton` with a full-width class.
3. No line configuration produces a shorter default skeleton. The default width is `w-2/3`, except for `inherit`, which uses `w-24`.
4. The `badge` size uses the `h6` skeleton type because the loading primitive does not expose a separate badge type.
5. Skeletons render as `span` elements to avoid placing a block element inside a paragraph and causing invalid HTML or hydration warnings.

## Filter Open-State Coordination

### Query Resetting

`useFilterQueries` stores search text by list identifier in a `Record<string, string>`. It starts from the frozen `NO_QUERIES` object, representing a closed or freshly opened panel with no typed queries.

When `isOpen` changes from false to true, the hook resets the query record to `NO_QUERIES`. The reset happens on the opening edge rather than the closing edge. As a result, a panel that is fading out retains the queries used during its final visible frame, while the next opening starts with complete lists.

`setQuery(id, query)` updates only the selected list identifier and preserves other list queries through a functional state update.

### Open and Close Notifications

`useOpenChangeCallback` reports an opening callback when an open panel becomes active and reports a closing callback during cleanup. The cleanup also covers unmounting while open, which is important when the header or parent that owns the panel disappears.

The latest callback is stored in a ref. This lets a host recreate its callback on every render without causing duplicate lifecycle notifications. The effect is an isomorphic layout effect so the opening notification occurs before the first browser paint. Hosts can therefore begin loading options and render loading rows in the initial opened frame.

### Group Coordination

`OpenChangeGroup` describes one filter group:

| Field | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable identity used to match the group during cleanup. |
| `loadOnOpen` | `boolean` | Opts the group into opening notifications. |
| `onOpenChange` | `(open: boolean) => void` | Receives the opening and closing lifecycle events. |

`useGroupsOpenChange` filters to groups with both `loadOnOpen` and `onOpenChange`, then notifies all selected groups in one synchronous pass. This allows a host that batches state updates to issue one coordinated request instead of one request per group.

The groups selected on opening are retained by the effect. On cleanup, each original group is matched by `id` against the latest group list. If it still exists, its current callback receives `false`; otherwise, the callback captured during opening is used. This handles hosts that rebuild group objects during rendering while ensuring that every group told `true` is eventually told `false`.

### Filter Lifecycle Flow

```mermaid
sequenceDiagram
    participant Host as "Filter Host"
    participant Groups as "Group Lifecycle Hook"
    participant Queries as "Query State"
    participant View as "Filter View"

    Host->>Groups: Set isOpen to true
    Groups->>Groups: Select loadOnOpen groups
    Groups-->>Host: Notify selected groups with true
    Host->>Queries: Begin loading options
    Queries-->>View: Render loading rows
    View-->>Host: First opened frame is ready
    Host->>Groups: Set isOpen to false or unmount
    Groups-->>Host: Notify previously opened groups with false
    Host->>Queries: Preserve closing frame queries
    Host->>Groups: Open again
    Groups->>Queries: Reset queries to empty state
```

## Component Interaction Details

### Shared Infrastructure

The module delegates cross-cutting behavior rather than duplicating it:

- `cn` combines conditional and caller-provided class names.
- `useIsTruncated` measures the text and reports overflow for single-line or multi-line content.
- `FloatingTooltip` owns trigger rendering, placement, and tooltip visibility.
- `TextLineSkeleton` and `TextLinesByBreakpointSkeleton` provide type-aware loading placeholders.
- `useLoadingScope` allows a parent surface to establish loading behavior without requiring every child to receive an explicit flag.
- `useIsomorphicLayoutEffect` makes lifecycle notifications safe for server-rendered and browser-rendered environments.

### Relationship Between Typography and Truncation

`TruncateText` has its own narrower `h1` through `h6` variant and `primary` or `secondary` tone contract because it is optimized for constrained single-value display. It applies those classes directly to the measured inner span. The broader `P` and `Span` primitives support additional semantic tones, code and badge sizes, arbitrary HTML attributes, and rich `ReactNode` children.

Use `TruncateText` when overflow detection and a conditional full-value tooltip are part of the interaction. Use `P` or `Span` when the content should remain unconstrained or when the caller needs the complete ODS typography vocabulary.

## Accessibility and Markup Considerations

- The complete text remains available through the tooltip when visual truncation occurs.
- `as="span"` exists to keep nested markup valid in paragraphs, headings, and other inline contexts.
- Typography loading skeletons render as spans to avoid invalid block nesting.
- Tooltip content is separate from the visible text, allowing callers to provide a more descriptive or formatted explanation when needed.
- Truncation is based on actual rendered overflow, so a tooltip is not shown merely because a `lines` limit was configured.

## Operational Guidance

### Choosing a Primitive

| Requirement | Recommended primitive |
| --- | --- |
| A normal paragraph or heading with ODS tokens | `P` |
| A text run inside another line | `Span` |
| A value that must ellipsize and reveal its full value on overflow | `TruncateText` |
| A filter sheet with independently searchable groups | `useFilterQueries` and `useGroupsOpenChange` |
| A single panel open and close callback | `useOpenChangeCallback` |

### Layout Guidance for Truncated Values

Place `TruncateText` in a layout that permits shrinking. The component supplies `min-w-0` on its tooltip trigger, but the surrounding flex or grid item may also need an appropriate basis or growth class supplied through `triggerClassName`, such as a caller-specific flex sizing utility. Prefer `as="span"` when the component is nested in phrasing content.

### Loading Guidance

Use explicit `loading` when the caller knows that a particular value is still being read. Use a loading scope when a surface owns a consistent loading phase for multiple descendants. Do not use an empty string as a general-purpose placeholder unless the component is deliberately inside a loading scope, because empty text outside that scope is valid content and should not automatically become a skeleton.

For filter groups, notify loading-capable groups at the opening edge. The layout-effect timing is part of the contract: changing the notification to a normal effect can cause an opened panel to paint one frame of empty options before loading rows appear.

## Failure Modes and Invariants

- A `TruncateText` tooltip must be disabled when `useIsTruncated` reports no overflow.
- The `lines` value must remain within `1` through `6`; values above one require an entry in the line-clamp map.
- The trigger must retain `min-w-0` behavior in shrinkable layouts or truncation can degrade into clipping.
- Filter queries reset on opening, not closing, so an outgoing panel can finish its transition with its existing query state.
- Every group notified with `true` must receive a matching `false` notification on close or unmount.
- Callback refs must remain current without making lifecycle effects rerun for every render.
- Typography skeletons must preserve valid HTML nesting by rendering as spans.

## Source Organization

The module's implementation is distributed across three UI files:

- `openframe-frontend-core/src/components/ui/truncate-text.tsx` contains truncation props, token maps, loading behavior, overflow measurement, and tooltip integration.
- `openframe-frontend-core/src/components/ui/typography.tsx` contains typography token maps, shared props, class generation, paragraph rendering, inline rendering, and skeleton selection.
- `openframe-frontend-core/src/components/ui/use-filter-open-state.ts` contains query state management, single-panel lifecycle callbacks, group lifecycle coordination, and the `OpenChangeGroup` contract.

Together, these files form a compact UI foundation for consistent text presentation and predictable filter-panel transitions across the frontend package.
