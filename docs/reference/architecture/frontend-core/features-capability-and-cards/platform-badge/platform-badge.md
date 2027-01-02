# Platform Badge

The Platform Badge module provides a compact, reusable React presentation component for identifying a platform. It renders a platform mark, an optional display label, platform-specific soft accent colors, and a size-matched loading skeleton. The component is client-side because it consumes the loading-scope hook and renders React nodes supplied by callers.

The implementation is located in [`platform-badge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/platform-badge.tsx).

## Purpose and Responsibilities

Platform Badge has one primary responsibility: translate a platform record and a small set of visual options into a consistent badge-shaped view.

It is responsible for:

- Selecting one of three supported visual sizes: `xs`, `sm`, or `md`.
- Resolving platform accent classes through `getPlatformBrandClasses`.
- Rendering the standard `PlatformMark`, unless a caller supplies a custom `mark` renderer.
- Showing `display_name` when available, with `name` as the label fallback.
- Rendering a size-aware skeleton while the platform record is loading.
- Returning no view when no platform is available and no loading state applies.
- Merging caller-provided classes with the component's standard frame and color classes.

It does not fetch platform data, decide platform identity, or mutate application state. A parent or container supplies the platform record and loading state.

## Architecture Overview

Platform Badge is a thin view component surrounded by focused shared utilities and presentational primitives.

```mermaid
flowchart LR
    Parent["Parent Or Container"] --> Badge["PlatformBadge"]
    Scope["Loading Scope"] --> Badge
    Badge --> Brand["getPlatformBrandClasses"]
    Badge --> Mark["PlatformMark"]
    Badge --> Skeleton["PlatformBadgeSkeleton"]
    Skeleton --> Unified["UnifiedSkeleton"]
    Badge --> Output["Badge View"]
    Brand --> Output
    Mark --> Output
    Unified --> Output
```

### Component Boundaries

| Part | Role | Input or Dependency |
|---|---|---|
| `PlatformBadge` | Public view component and state-priority coordinator | `PlatformBadgeProps`, `useLoadingScope` |
| `PlatformBadgeSkeleton` | Private loading presentation | `size`, `showLabel`, and `className` |
| `sizeClasses` | Static visual tokens for the live badge | Badge size |
| `PLATFORM_BADGE_FRAME_CLASS` | Shared frame styling for the live badge | No runtime input |
| `PLATFORM_BADGE_SKELETON_SIZE` | Static geometry tokens for skeleton sizing | Badge size and label visibility |
| `getPlatformBrandClasses` | Platform-to-brand styling resolution | `platform.name` |
| `PlatformMark` | Default platform icon or mark | Platform name and icon class |
| `UnifiedSkeleton` | Standard skeleton primitive | Render element and skeleton classes |
| `useLoadingScope` | Page or subtree loading context | No explicit arguments |

The source file exports `PlatformBadge` and keeps the skeleton as a private render-only helper. This keeps the loading shape close to the live badge while preserving a single public component contract.

## Public API

### `PlatformBadgeProps`

`PlatformBadgeProps` is the public prop contract for the component.

| Property | Type | Default | Description |
|---|---|---:|---|
| `platform` | `{ id: string; name: string; display_name: string } \| null` | `undefined` | Platform identity and display data. A missing or `null` value can produce a skeleton or no output, depending on loading state. |
| `size` | `'xs' \| 'sm' \| 'md'` | `'sm'` | Controls padding, icon dimensions, text styling, and skeleton geometry. |
| `showLabel` | `boolean` | `true` | Controls whether the platform name is rendered and whether the skeleton reserves label width. |
| `className` | `string` | `undefined` | Additional classes merged onto the live badge or skeleton. |
| `loading` | `boolean` | `undefined` | Explicitly indicates that the platform record is still being read. |
| `mark` | `(className: string) => ReactNode` | `undefined` | Optional custom mark renderer. The component supplies the icon-size class for the selected size. |

The platform record uses both an internal name and a display name. `name` is used for brand-class and default-mark lookup. `display_name` is preferred for visible text, with `name` used if the display name is empty.

## Size System

The live badge uses one size map for its frame, icon, and label:

| Size | Container spacing | Icon | Label |
|---|---|---|---|
| `xs` | `gap-1 px-1.5 py-0.5` | `h-3 w-3` | `text-h6` |
| `sm` | `gap-1.5 px-2 py-1` | `h-4 w-4` | `text-h6` |
| `md` | `gap-2 px-2.5 py-1.5` | `h-5 w-5` | `text-h6` |

Every live badge also receives the following frame behavior:

- `inline-flex` keeps the badge sized to its contents.
- `items-center` vertically aligns the mark and label.
- `rounded-full` creates the chip shape.
- `border` supplies the outline.
- `font-body font-medium` establishes the badge typography.

The skeleton has separate geometry tokens because it must reserve a stable width even before the platform label is known. Label-bearing skeletons use fixed widths of `w-20`, `w-24`, and `w-28` for `xs`, `sm`, and `md`. Icon-only skeletons use width calculations based on the corresponding icon size and horizontal padding.

## Rendering Decision Flow

The component resolves loading and empty states in a deliberate order. Explicit loading takes precedence, followed by loading supplied by the surrounding scope.

```mermaid
flowchart TD
    Start["Receive PlatformBadge Props"] --> Explicit{{"Explicit Loading?"}}
    Explicit -->|"Yes"| Skeleton["Render PlatformBadgeSkeleton"]
    Explicit -->|"No"| Scoped{{"Loading Scope Active And No Platform?"}}
    Scoped -->|"Yes"| Skeleton
    Scoped -->|"No"| Present{{"Platform Provided?"}}
    Present -->|"No"| Empty["Return Null"]
    Present -->|"Yes"| Resolve["Resolve Size And Brand Classes"]
    Resolve --> Custom{{"Custom Mark Provided?"}}
    Custom -->|"Yes"| CustomMark["Render Caller Mark"]
    Custom -->|"No"| DefaultMark["Render PlatformMark"]
    CustomMark --> Label{{"Show Label?"}}
    DefaultMark --> Label
    Label -->|"Yes"| Text["Render Display Name Or Platform Name"]
    Label -->|"No"| Frame["Render Badge Frame"]
    Text --> Frame
```

### State Precedence

The effective behavior is:

1. If `loading` is truthy, render a skeleton regardless of whether `platform` is present.
2. Otherwise, if `useLoadingScope()` reports an active scope and `platform` is absent, render a skeleton.
3. Otherwise, if `platform` is absent, return `null`.
4. Otherwise, render the live badge.

This allows a page-level loading scope to reserve badge space while a platform record is unavailable, while still allowing a known platform to render inside that scope.

## Live Badge Rendering

When a platform is available, the component performs the following work:

1. Reads the selected entry from `sizeClasses`.
2. Calls `getPlatformBrandClasses(platform.name)` to obtain soft background, soft border, and full-strength text classes.
3. Builds the chip frame with `PLATFORM_BADGE_FRAME_CLASS` and the selected container classes.
4. Renders the caller's `mark` function when supplied, passing the selected icon class.
5. Otherwise renders `PlatformMark` with `platform.name` and the selected icon class.
6. Renders a `text-h6` label when `showLabel` is true.
7. Uses `platform.display_name || platform.name` for the label.

The color treatment is intentionally derived from the platform identity rather than from a local hexadecimal map. The badge uses a soft-tinted background and border while retaining full-strength accent text.

```mermaid
sequenceDiagram
    participant Host as "Parent"
    participant Badge as "PlatformBadge"
    participant Identity as "Platform Identity Utility"
    participant Icon as "PlatformMark Or Custom Mark"
    Host->>Badge: "Pass platform and visual props"
    Badge->>Identity: "Resolve classes from platform.name"
    Identity-->>Badge: "Return accent classes"
    Badge->>Icon: "Render mark with size icon class"
    Icon-->>Badge: "Return React node"
    Badge-->>Host: "Return styled badge"
```

## Loading Presentation

`PlatformBadgeSkeleton` is used for both explicit loading and loading-scope loading. It renders `UnifiedSkeleton` as a `span` with:

- `inline-block` display so the skeleton participates like a compact badge.
- `rounded-full` to match the live chip silhouette.
- `align-middle` for inline layouts.
- `text-h6` so the `1lh` calculation reflects the badge label line height.
- A size-specific height and either a label width or icon-only width.

The skeleton geometry is designed to keep the badge's height stable across loading and loaded states. When `showLabel` is false, the skeleton reserves only the icon-sized box. When `showLabel` is true, it reserves a fixed representative label width.

```mermaid
flowchart TD
    Loading["Loading State"] --> SelectSize["Select Skeleton Geometry By Size"]
    SelectSize --> LabelMode{{"Show Label?"}}
    LabelMode -->|"Yes"| LabelWidth["Use Representative Label Width"]
    LabelMode -->|"No"| IconWidth["Use Icon-Only Width"]
    LabelWidth --> Unified["Render UnifiedSkeleton As Span"]
    IconWidth --> Unified
    Unified --> Stable["Preserve Badge Shape And Height"]
```

## Custom Mark Contract

The `mark` prop is a render callback rather than a raw node. This gives the caller control over the mark's implementation while letting Platform Badge remain the source of truth for icon sizing.

The callback receives exactly one value: the size-specific icon class.

```tsx
<PlatformBadge
  platform={platform}
  mark={(className) => <CustomPlatformMark className={className} />}
/>
```

A custom mark should preserve the supplied dimensions. The callback can return any `ReactNode`, so it can support a custom icon, an agent-specific mark, or another platform-aware visual without requiring Platform Badge to know its implementation.

## Integration Patterns

### Known Platform

Pass a platform record when the record is already available. The default behavior is a small badge with a label.

```tsx
<PlatformBadge platform={platform} />
```

### Compact Icon-Only Badge

Use `showLabel={false}` when the surrounding UI provides context or space is constrained.

```tsx
<PlatformBadge platform={platform} size="xs" showLabel={false} />
```

### Explicit Record Loading

Use `loading` when the parent owns the data-read state and the platform record is not ready.

```tsx
<PlatformBadge loading size="md" />
```

### Loading Scope

When a loading scope is active, omitting the platform produces a skeleton automatically. Supplying a known platform allows the live badge to render even inside that scope.

```tsx
<PlatformBadge platform={platform} />
```

This behavior is useful for page-level or section-level loading coordination, where individual badges should reserve their shape without each parent having to calculate skeleton dimensions.

## Data and Styling Dependencies

Platform Badge depends on local frontend primitives and utilities:

- `cn` combines static classes with the optional caller class.
- `getPlatformBrandClasses` maps a platform name to accent background, border, and text classes.
- `PlatformMark` renders the standard mark for the platform name.
- `UnifiedSkeleton` supplies the shared loading visual.
- `useLoadingScope` exposes the surrounding loading context.

These dependencies are intentionally kept outside the component's business logic. Platform Badge consumes their contracts and focuses on composition and state presentation.

## Accessibility and Semantics

The component uses a `div` for the live badge and a `span` for the skeleton. No interactive behavior is introduced, so the badge should be treated as a visual status or identification element by its parent.

The visible label is the primary textual identification when `showLabel` is enabled. Icon-only usage does not add an accessible label in this component; callers that need a meaningful accessible name should provide surrounding context or wrap the badge in an appropriately labeled element according to the consuming UI's semantics.

The skeleton is a visual loading placeholder and does not expose platform identity until the record is available.

## Extension Guidelines

When extending Platform Badge:

- Keep platform data acquisition in a parent or container.
- Add visual sizes only by updating both live size tokens and skeleton geometry.
- Preserve the loading precedence so explicit loading remains authoritative.
- Keep platform color decisions in the platform identity utility rather than adding a local color map.
- Preserve the custom mark callback's size-class contract.
- Use `cn` for class composition so consumer classes continue to work.
- Avoid adding mode props that change the component into a separate layout; use a render callback or a dedicated component when the structure is substantially different.

## Operational Summary

Platform Badge is a presentational boundary between platform identity data and compact UI. It provides predictable dimensions, consistent platform branding, and a loading experience that matches the loaded chip. Its only runtime decisions concern loading precedence, platform presence, size selection, mark selection, and label visibility, making it suitable for reuse across platform lists, device views, filters, and other frontend surfaces.
