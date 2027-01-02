# Ui Layout Lazy Leader Live

The Ui Layout Lazy Leader Live module groups small, composable React and TypeScript UI primitives for stable loading states, deferred rendering, leader-line summaries, and live-data attribution. It belongs to the `@flamingo-stack/openframe-frontend-core` package and is designed for pages that must preserve layout while data, media, or source metadata is still being resolved.

The module contains five public component contracts across four implementation files:

- `LayoutHoldProps` and `TextHoldProps` describe layout-preserving text placeholders.
- `LazyMountProps` describes a sized, near-viewport mount boundary.
- `LeaderRowProps` describes a label, leader line, value, and optional status marker.
- `LiveDataAttributionProps` describes a live-source caption and optional delivery-channel links.

## Purpose And Design Goals

The module addresses four related UI concerns:

1. **Prevent layout shift while content loads.** `TextHold` uses the actual text so wrapping follows the final content at the current width. `LayoutHold` remains as a deprecated compatibility component.
2. **Defer expensive content without collapsing space.** `LazyMount` keeps a host-controlled box in the document flow and mounts its children once the box approaches the viewport.
3. **Keep summary rows structurally stable.** `LeaderRow` switches only the data-bearing portions of a row to skeletons, preserving the label, leader line, value position, and status slot.
4. **Explain where live data originates.** `LiveDataAttribution` renders a quiet source caption, links to the source directory, and optionally exposes alternate channels such as API or RSS.

## Architecture Overview

The components are intentionally independent. They share presentation and loading conventions from the surrounding frontend core, but no component in this module owns remote data fetching or application state.

```mermaid
flowchart TD
    Consumer["Page Or Feature"] --> Layout["TextHold Or LayoutHold"]
    Consumer --> Lazy["LazyMount"]
    Consumer --> Summary["LeaderRow"]
    Consumer --> Attribution["LiveDataAttribution"]
    Layout --> Skeleton["Skeleton Surface Styles"]
    Lazy --> Viewport["useNearViewport"]
    Summary --> Scope["Loading Scope"]
    Summary --> SkeletonRows["TextLineSkeleton And UnifiedSkeleton"]
    Attribution --> DataTypes["Data Sync Types"]
    Attribution --> Sources["SourcesRow And LiveDot"]
```

### Shared Runtime Boundaries

- **React rendering:** All components render ordinary React nodes. `LazyMount` and `LiveDataAttribution` are client components because they depend on browser-side viewport or interactive link behavior.
- **Loading state:** Loading is explicit through props or inherited from `useLoadingScope` where supported. The module does not fetch data itself.
- **Layout ownership:** The caller owns the final dimensions for lazy content. The loading components preserve the structure of the content they represent rather than guessing universal widths and heights.
- **Accessibility:** Placeholder content is hidden from assistive technology. Interactive and meaningful loaded content remains available when the component leaves its loading state.

## Component Inventory

| Component | Primary responsibility | Loading or visibility behavior |
| --- | --- | --- |
| `TextHold` | Preserve the width and wrapping of text during loading | Renders a hidden text-shaped bar or invisible space; always `aria-hidden` and inert to pointer and selection events |
| `LayoutHold` | Preserve the height of an existing layout | Deprecated invisible compatibility wrapper; does not render a skeleton |
| `LazyMount` | Defer child mounting near the viewport | Shows `placeholder` until `useNearViewport` reports proximity; never unmounts after activation |
| `LeaderRow` | Render label/value summaries with a leader line | Displays skeletons for unresolved label, value, and status slots while retaining row geometry |
| `LiveDataAttribution` | Attribute a page to live sources and channels | Suppresses itself when no live sources exist; can render source placeholders while loading |

## Text Layout Holds

Source: [`layout-hold.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/layout-hold.tsx)

### TextHold

`TextHold` accepts the page's real static words as `children`. In its default `bar` variant, those words remain in the inline formatting context but become transparent, while a masked skeleton surface paints one rounded bar for each wrapped line. This makes the placeholder respond to the same font, letter spacing, and available width as the final text.

The `blank` variant keeps the text's space without painting bars. Both variants are removed from the accessibility tree with `aria-hidden`. The component also applies `pointer-events-none` and `select-none`, so a placeholder cannot be clicked or selected.

```mermaid
flowchart LR
    Words["Actual Static Words"] --> Wrap["Browser Inline Wrapping"]
    Wrap --> Variant{"Variant"}
    Variant -->|"bar"| Mask["Masked Skeleton Per Line"]
    Variant -->|"blank"| Space["Invisible Reserved Space"]
    Mask --> Stable["Stable Loading Geometry"]
    Space --> Stable
```

#### Props

- `children`: The real words whose width and wrapping should be preserved.
- `variant`: `bar` by default, or `blank` for reserved space without a visible skeleton.
- `className`: Additional classes merged with the component's loading classes.

#### Implementation Notes

- The bar mask is plain CSS and can be painted in server-rendered HTML before hydration.
- The component deliberately avoids measuring text in JavaScript.
- The implementation uses `SKELETON_SURFACE_CLASS` and the shared `cn` utility.
- `TextHold` is appropriate for known copy, not invented placeholder strings whose dimensions may differ from the final content.

### LayoutHold

`LayoutHold` is a deprecated compatibility wrapper. It renders its children inside an invisible, inert block so older hosts can continue compiling while retaining the layout height. The component is not used by the library's current implementation; newer code should render the real layout inside a `LoadingScope` and let individual parts draw their own skeletons.

`LayoutHold` accepts `children` and an optional `className`. It applies `aria-hidden` and `inert`, making the held content unavailable to assistive technology and interaction.

## Lazy Mounting

Source: [`lazy-mount.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/lazy-mount.tsx)

`LazyMount` renders a wrapper box immediately but mounts its `children` only after the box enters a shared near-viewport threshold. Until then, it renders `placeholder`, which defaults to `null`.

The wrapper owns layout. Callers should provide a final `aspect-ratio`, `min-height`, or equivalent dimensions through `className` or `style`. This prevents lazy mounting from causing cumulative layout shift and is especially useful for grids of video players, large images, or other expensive previews.

```mermaid
stateDiagram-v2
    [*] --> Reserved
    Reserved --> Reserved: "Outside root margin"
    Reserved --> Mounted: "Intersection observer reports near viewport"
    Mounted --> Mounted: "Children remain mounted"
```

### Props And Lifecycle

- `children`: Content mounted on first activation.
- `placeholder`: Content displayed before activation.
- `className` and `style`: Applied to the wrapper that owns the reserved space.
- `rootMargin`: IntersectionObserver lookahead, defaulting to `NEAR_VIEWPORT_ROOT_MARGIN`.

`LazyMount` uses `useNearViewport<HTMLDivElement>`. The hook supplies a ref and an `isNear` flag. Once `isNear` becomes true, the component renders the children and does not intentionally unmount them later.

### Usage Guidance

Use a placeholder with the same visual footprint as the reserved box when the user should see loading chrome. Do not use `LazyMount` as a substitute for data fetching or cancellation: it controls mounting, not the lifecycle of requests started by the mounted child.

## Leader Rows

Source: [`leader-row.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/leader-row.tsx)

`LeaderRow` presents a compact summary as a single line:

```text
label ---------------- value status
```

The row uses a flex layout with a minimum width of zero. The label can remain intact or become shrinkable, the leader line consumes free space, and the value truncates rather than wrapping. A status marker occupies a fixed, non-shrinking slot at the end.

### Loading Resolution

The component combines its own `loading` prop with the surrounding `useLoadingScope` context:

1. If `loading` is true, the row enters loading mode.
2. Otherwise, if a loading scope is active and `value` is empty, the row enters loading mode.
3. Otherwise, the row renders its supplied label, value, and status normally.

In loading mode, missing labels use `TextLineSkeleton`, values use a fixed-width `TextLineSkeleton`, and a supplied status slot becomes a `UnifiedSkeleton`. The row receives `aria-hidden` while loading, and `loadingItemProps` forwards `data-*` markers for page height-gate behavior.

```mermaid
flowchart TD
    Start["Render LeaderRow"] --> Explicit{"loading Prop True?"}
    Explicit -->|"Yes"| Loading["Render Structural Skeletons"]
    Explicit -->|"No"| Scope{"Loading Scope Active And Value Empty?"}
    Scope -->|"Yes"| Loading
    Scope -->|"No"| Loaded["Render Label Value And Status"]
    Loading --> Preserve["Keep Row Geometry And Data Markers"]
    Loaded --> Preserve
```

### Props

- `label` and `value`: The primary row content.
- `status`: Optional trailing content, commonly a check or warning icon.
- `as`: `div` by default, or `li` for list contexts.
- `labelTone`: `secondary` by default or `primary` for stronger labels.
- `labelShrink`: Allows the label to use at most half the row and truncate with an ellipsis.
- `valueTone`: `primary`, `secondary`, `warning`, `success`, or `error`.
- `loading`: Forces the row into loading mode.
- `className` and `data-*` markers: Extend styling and integrate with loading-page orchestration.

### Layout And Truncation Rules

The default label is non-shrinking and keeps its whole width while the value clips. With `labelShrink`, the label is capped at half the row and truncates. The leader line has a minimum width, flexes into remaining space, and is hidden from assistive technology because it is decorative.

## Live Data Attribution

Source: [`live-data-attribution.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/live-data-attribution.tsx)

`LiveDataAttribution` adds a quiet caption to a data surface. The primary line starts with a live indicator and `Live from`, followed by a linked `SourcesRow`. When `channels` are supplied, a second phrase lists alternate delivery mechanisms with links.

The component accepts `DataLiveSources` and `DataChannel` contracts from the frontend core data-sync types. A `null` live value means the sources could not be read; in that case, the component has no source line once loading ends. It returns nothing when it is not loading and `live.total` is absent or zero.

```mermaid
flowchart LR
    Live["DataLiveSources"] --> Attribution["LiveDataAttribution"]
    Attribution --> Indicator["Live Dot And Live From"]
    Attribution --> SourceRow["SourcesRow Linked To sourcesHref"]
    Channels["DataChannel List"] --> ChannelLinks["Optional API RSS Or Other Links"]
    SourceRow --> Caption["Responsive Attribution Caption"]
    ChannelLinks --> Caption
```

### Props And Rendering Rules

- `live`: Source metadata, or `null` when it cannot be read.
- `sourcesHref`: Destination for the complete source listing.
- `channels`: Ordered channel descriptors. The component inserts commas and `and` between links.
- `loading`: Explicit loading state, combined with the surrounding loading scope.

The layout is column-oriented on narrow screens and becomes a horizontally distributed row at the `content-sm` breakpoint. Links are visually quiet until hover, which keeps the attribution from competing with the page's main action.

## Integration Patterns

### Stable Loading For A Summary Card

Use `TextHold` when the final copy is known and should determine the placeholder's wrapping. Use `LeaderRow` when a value is fetched independently from its label.

```tsx
<LeaderRow label="Device status" value={deviceStatus} loading={!deviceStatus} />
```

### Deferred Media Or Preview Content

Reserve the final dimensions on the `LazyMount` wrapper and provide lightweight chrome as the placeholder.

```tsx
<LazyMount
  className="aspect-video"
  placeholder={<PreviewFrameSkeleton />}
>
  <VideoPreview source={source} />
</LazyMount>
```

### Live Source Disclosure

Pass the source directory route owned by the host application and keep channel order meaningful to the product surface.

```tsx
<LiveDataAttribution
  live={liveSources}
  sourcesHref="/sources"
  channels={availableChannels}
/>
```

## Dependency And Package Context

The module is part of the published npm artifact `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in the repository ecosystem snapshot. Its implementation composes nearby frontend-core utilities and components rather than importing backend services directly:

- `layout-hold.tsx` uses the shared class combiner and skeleton surface style.
- `lazy-mount.tsx` uses the shared near-viewport hook and root-margin constant.
- `leader-row.tsx` uses loading-scope state, loading markers, and shared skeleton components.
- `live-data-attribution.tsx` uses data-sync types, link shims, source rendering, live status decoration, typography, and loading scope.

The library is consumed by OpenFrame frontend applications. Because these components are public package exports, changes to prop names, loading semantics, accessibility behavior, or layout contracts should be treated as cross-package API changes.

## Accessibility And Performance Considerations

- Loading placeholders use `aria-hidden` where the visual content is not meaningful to a screen reader.
- `LayoutHold` is inert, and `TextHold` cannot receive pointer or selection interaction.
- Decorative leader lines are hidden from assistive technology.
- `LazyMount` avoids mounting expensive children until they are likely to be viewed, while requiring the caller to reserve space first.
- `LiveDataAttribution` keeps source links available as real links and does not expose an empty attribution line when no live source is present.

## Maintenance Notes

When extending the module, preserve these invariants:

1. Loading states should use the final layout or final words rather than arbitrary placeholder dimensions.
2. Lazy content must have a caller-owned reserved size before activation.
3. Summary rows should not wrap or shift when values transition from skeletons to real content.
4. Attribution should remain secondary to the page's primary action and should disappear when there is no source information to communicate.
5. Public prop contracts are consumed outside this repository; coordinate breaking changes with downstream frontend users.
