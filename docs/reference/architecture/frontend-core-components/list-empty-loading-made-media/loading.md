# Loading

The Loading module provides accessible, layout-preserving loading states for the OpenFrame frontend. It combines an announcing container with decorative skeleton surfaces so users of assistive technology hear a loading message once, while visual users see placeholders that match the eventual content.

The module is implemented in two source files:

- [`loading-region.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/loading/loading-region.tsx) defines the loading container and its announcement policy.
- [`unified-skeleton.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/loading/unified-skeleton.tsx) defines the base skeleton, text-preserving skeletons, and reusable visual presets.

Loading is a child of the `list-empty-loading-made-media` area in the frontend component library. It is intentionally presentation-focused: data fetching, request state, and content replacement remain responsibilities of the consuming feature.

## Module Responsibilities

The Loading module has four primary responsibilities:

1. **Announce loading accessibly.** `LoadingRegion` marks the relevant container as busy and renders one polite `LoadingStatus` message when it owns the announcement.
2. **Render decorative placeholders.** `UnifiedSkeleton` and its presets represent text, controls, media, and other surfaces without exposing every bar to assistive technology.
3. **Preserve layout.** Text skeletons use the loaded text's type scale and line count so content replacement does not introduce avoidable vertical movement.
4. **Support responsive and reduced-motion behavior.** Text line counts can vary by content width, and animation can be disabled explicitly or by the shared skeleton styling behavior.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature or page"] --> Region["LoadingRegion"]
    Region --> Scope["Loading scope state"]
    Region --> Status["LoadingStatus announcement"]
    Region --> SurfaceTree["Skeleton surface tree"]
    SurfaceTree --> Unified["UnifiedSkeleton"]
    Unified --> Text["Text skeletons"]
    Unified --> Interactive["Interactive presets"]
    Unified --> Media["Media presets"]
    Unified --> Styles["Shared ODS and component styles"]
    Scope --> Policy["Suppress nested announcements"]
```

`LoadingRegion` is the semantic boundary. Skeleton components are descendants of that boundary in the normal usage pattern. A region may contain one skeleton or a large collection of skeletons, but the region—not each decorative bar—owns the loading announcement.

## Component Relationships

```mermaid
classDiagram
    class LoadingRegionProps {
        +string label
        +ElementType as
        +boolean announce
        +boolean status
        +ReactNode children
    }
    class TextLineSkeletonProps {
        +TextLineType type
        +number lines
        +ElementType as
        +string_or_number width
        +string className
    }
    class LoadingRegion {
        +renders semantic container
        +sets aria-busy when announcing
        +renders LoadingStatus when enabled
    }
    class UnifiedSkeleton {
        +variant
        +width
        +height
        +animate
        +aria-label
        +as
    }
    class TextLineSkeleton {
        +preserves line-height
        +renders one bar per line
    }
    class TextLinesByBreakpointSkeleton {
        +phone
        +md
        +lg
        +xl
    }
    class InteractiveSkeleton {
        +Button
        +Input
        +Chip
    }
    class MediaSkeleton {
        +Avatar
        +CardImage
        +Icon
    }
    LoadingRegion --> UnifiedSkeleton : contains
    LoadingRegion --> LoadingRegionProps : configured by
    TextLineSkeleton --> TextLineSkeletonProps : configured by
    TextLineSkeleton --> UnifiedSkeleton : composes
    TextLinesByBreakpointSkeleton --> TextLineSkeleton : selects by width
    InteractiveSkeleton --> UnifiedSkeleton : presets
    MediaSkeleton --> UnifiedSkeleton : presets
```

The two core component identities exposed in the supplied component inventory are `LoadingRegionProps` and `TextLineSkeletonProps`. The source also exports the corresponding rendering functions and the skeleton preset objects described below.

## Loading Region

`LoadingRegion` accepts all standard HTML attributes for its selected element through `LoadingRegionProps`. Its default element is a `div`, but the `as` prop allows the consumer to retain the layout element being replaced, such as a section, list item, or inline element.

### Announcement Policy

The component reads `useLoadingScope()` from the shared loading-scope utility. When a region is already inside a loading scope, it suppresses its own announcement even if `announce` was not explicitly disabled. This prevents nested cards, rows, or streamed fallbacks from repeatedly announcing the same state.

The effective behavior is:

| Condition | `aria-busy` | Local status |
| --- | --- | --- |
| Top-level region with default props | `true` | Rendered with the default `Loading` label |
| Top-level region with `announce={false}` | Omitted | Omitted |
| Region inside a loading scope | Omitted | Omitted |
| Announcing region with `status={false}` | `true` | Omitted |
| Announcing region with a custom `label` | `true` | Rendered with the custom label |

The status is rendered after `children`. This preserves the children slot in both announcing and non-announcing states, avoiding a remount when announcement behavior changes at runtime. It also avoids changing spacing in layouts where the first child receives stack-specific margins.

### Recommended Boundary

Place one `LoadingRegion` around the complete loading state that should be announced:

```tsx
<LoadingRegion label="Loading devices">
  <MediaSkeleton.CardImage />
  <TextLineSkeleton type="h3" lines={2} />
</LoadingRegion>
```

For nested loading content, let the outer region announce and disable the inner region's announcement when the inner component owns a region of its own:

```tsx
<LoadingRegion label="Loading results">
  <LoadingRegion announce={false}>
    <TextSkeleton.Body />
  </LoadingRegion>
</LoadingRegion>
```

The examples show the component contract only; the module does not determine when the request begins or when real content replaces the placeholders.

## Unified Skeleton

`UnifiedSkeleton` is the base visual primitive. It accepts no children because a skeleton is a shape, not a frame. This prevents accidentally nesting one loading surface inside another and keeps surface ownership predictable.

### Variants And Sizing

The `variant` prop supports four shapes:

- `default`: rounded rectangular surface.
- `text`: small rounded text-like surface.
- `circular`: fully rounded surface, suitable for avatars and icons.
- `rectangular`: unrounded surface.

`width` and `height` can be CSS strings or numbers. Explicit props override style values for those dimensions. When no dimensions are provided, the component applies variant-specific defaults. A class containing an aspect-ratio utility prevents the default height from collapsing the intended ratio.

The `as` prop supports `div` and `span`. Use `span` when the placeholder appears inside phrasing content such as a paragraph, heading, label, or inline card. An unstyled span receives an inline-block display and alignment treatment so it has a visible box; callers that provide their own base display keep control of that display.

### Accessibility And Motion

By default, a skeleton is decorative and receives `aria-hidden="true"`. This is important when a region contains many bars: the region announces loading once instead of exposing every bar as a separate message.

A standalone bar may receive an `aria-label`. In that case it becomes a `role="status"` element and is named by that label. This is an exception for a bar that truly stands alone; the preferred pattern for a group remains an announcing `LoadingRegion`.

The `animate` prop controls whether the shared animated skeleton surface is applied. Passing `animate={false}` selects the non-animated ODS skeleton background. The component contract also documents reduced-motion support, so consumers should not create a second animation or a separate loading color for a local variant.

## Text-Preserving Skeletons

### TextLineSkeleton

`TextLineSkeleton` models a run of text rather than a generic rectangle. Its `type` selects an ODS text step: `h1` through `h6`, `code`, or `inherit`. Its `lines` value defaults to one and determines the exact block height. Each line contains a shorter visual bar on the final line when there is more than one line, approximating a naturally wrapped paragraph.

This shape is preferable to a generic fixed-height skeleton when the loaded content is text. It uses the surrounding typography's line height and therefore keeps the loaded text and loading state aligned at each breakpoint.

For more than six lines, the component falls back to an inline `lh` height calculation because the static height map only covers the common shorter runs. A supplied `width` is applied inline when needed; otherwise, a class-based width is suitable.

### TextLinesByBreakpointSkeleton

`TextLinesByBreakpointSkeleton` renders breakpoint-specific `TextLineSkeleton` instances. The `lines` object requires `phone`, `md`, and `lg` counts and optionally accepts `xl`. Responsive visibility classes ensure that exactly one line-count version is displayed for the current content width.

```tsx
<TextLinesByBreakpointSkeleton
  type="h2"
  lines={{ phone: 3, md: 2, lg: 1, xl: 1 }}
/>
```

This is intended for headings and paragraphs whose wrapping changes as the content area grows. It prevents a loading state designed for one viewport from producing a different height from the loaded text at another viewport.

### TextSkeleton Presets

`TextSkeleton` provides fixed-height convenience components:

- `Heading` for larger headings, with responsive height steps.
- `Subheading` for medium headings.
- `Body` for body copy.
- `Caption` for metadata and small supporting text.

These presets are useful when exact line-count preservation is unnecessary or when the consumer is representing a single known text row. Use `TextLineSkeleton` when the placeholder must occupy the exact height of multiple lines.

## Interactive And Media Presets

`InteractiveSkeleton` and `MediaSkeleton` keep common loading shapes aligned with the components they replace.

### InteractiveSkeleton

- `Button` uses the shared button size map and a short-label width. Icon button sizes do not receive the label-width class.
- `Input` uses the shared input height and radius styles and fills the available width.
- `Chip` represents a compact rounded filter or tag surface.

The presets accept the base skeleton props, so callers can override dimensions, classes, animation, or accessibility behavior without reimplementing the shared surface.

### MediaSkeleton

- `Avatar` supports `sm`, `md`, and `lg` circular sizes.
- `CardImage` uses a `1200/630` aspect ratio to match the default entity-card image shape and avoid a height shift when the image arrives.
- `Icon` supports `sm`, `md`, and `lg` square sizes.

## Loading Flow

```mermaid
sequenceDiagram
    participant Feature as Feature
    participant Region as LoadingRegion
    participant Scope as Loading scope
    participant ScreenReader as Screen reader
    participant Content as Loaded content
    Feature->>Region: Render loading state
    Region->>Scope: Check current scope
    alt Region owns announcement
        Region->>ScreenReader: Set aria-busy and announce label
    else Nested or silent region
        Region-->>ScreenReader: Draw container without duplicate status
    end
    Region->>Region: Render decorative skeletons
    Feature->>Content: Receive or derive data
    Content->>Region: Replace loading children
    Region-->>ScreenReader: Remove loading status with loading region
```

The key transition is replacement of the loading region's children. The module does not retain request data, coordinate retries, or decide whether a request is successful.

## Data And Styling Flow

```mermaid
flowchart LR
    Props["Component props"] --> Dimensions["Width, height, variant"]
    Props --> Semantics["Label and announcement options"]
    Props --> Responsive["Text type and line counts"]
    Dimensions --> Classes["Shared class composition"]
    Classes --> Surface["ODS skeleton surface"]
    Semantics --> A11y["aria-busy, status, aria-hidden"]
    Responsive --> TextShape["Line-height-preserving shape"]
    Surface --> Visual["Rendered placeholder"]
    A11y --> Assistive["Assistive technology output"]
    TextShape --> Visual
```

Styling is assembled from shared primitives imported by the implementation, including the class composer, component size maps, input styles, skeleton surface token, and text-line height map. The Loading module should extend those primitives rather than introduce an independent animation, background color, or spacing convention.

## Usage Guidance

### Choose The Correct Boundary

- Use one announcing `LoadingRegion` for a page, card grid, table, or client read.
- Do not wrap every skeleton card in an announcing region.
- Use `announce={false}` for a nested container when an ancestor already announces the state.
- Use `status={false}` when `aria-busy` is useful but the loading message is supplied by another status, such as a table footer.

### Match The Replaced Content

- Use `TextLineSkeleton` for text whose line height and wrapping matter.
- Use `TextLinesByBreakpointSkeleton` when line count changes with content width.
- Use `InteractiveSkeleton` for controls so loading dimensions follow the real control size.
- Use `MediaSkeleton.CardImage` for the standard card image ratio.
- Use `span` skeletons inside phrasing content to keep the generated markup valid.

### Avoid Common Mistakes

- Do not give every bar an `aria-label`; that creates repetitive announcements.
- Do not place a `div` text skeleton inside a paragraph, heading, or label; use `as="span"`.
- Do not nest skeleton children inside `UnifiedSkeleton`; it intentionally has no children.
- Do not replace the shared skeleton surface with a feature-specific pulse or color.
- Do not use a fixed generic height for text that wraps across responsive widths.

## Dependency Summary

The supplied implementation depends on shared frontend primitives rather than backend services:

- `LoadingRegion` consumes loading-scope state and the `LoadingStatus` announcement primitive.
- `UnifiedSkeleton` consumes shared class composition, component-size constants, button sizing, input sizing, and the ODS skeleton surface token.
- Text variants consume the shared text-line height map.
- Presets are compositions of `UnifiedSkeleton`; they do not fetch data or publish events.

Consequently, the module is reusable across frontend features and can be adopted independently of the API, data, event, or transport modules elsewhere in the repository.

## Operational Considerations

Loading behavior should be reviewed along three dimensions:

1. **Announcement ownership:** exactly one suitable region should describe the loading state to assistive technology.
2. **Layout fidelity:** the placeholder should occupy the same semantic and responsive shape as the eventual content.
3. **Motion and surface consistency:** all loading surfaces should use the shared token and respect the component's animation contract.

When a feature adds a new loading pattern, prefer composing the existing primitives and presets. A new preset is justified when a repeated product shape cannot be expressed through the existing size, text, interactive, or media options.
