# Content Loader

The Content Loader module provides a single client-side loading placeholder for common OpenFrame interface layouts. It replaces repeated loading markup with four consistent skeleton variants: card, form, detail, and list. The component combines `LoadingRegion`, `UnifiedSkeleton`, `LoadingItems`, and the `cn` class utility so loading states share accessibility behavior, responsive layout rules, and ODS design tokens.

The implementation is defined in [`content-loader.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/content-loader.tsx).

## Purpose

Content Loader is intended for screens that must reserve the shape of content while data is being retrieved. It provides:

- A consistent skeleton layout for several common content shapes.
- Configurable item counts for repeated fields or rows.
- Optional title placeholders.
- Custom classes for the outer loading region and the rendered skeleton.
- A screen-reader label and controllable loading-region announcements.
- Specialized exports for callers that want a fixed layout variant.

It is a presentation component. It does not fetch data, manage request state, or decide when loading is complete. The host screen renders it while its own loading condition is active and replaces it with real content afterward.

## Architecture Overview

Content Loader is a thin composition layer around shared loading primitives. The outer `LoadingRegion` establishes the loading boundary and announcement behavior. The selected renderer creates the layout, while `UnifiedSkeleton` draws individual placeholder blocks and `LoadingItems` repeats item-level structures.

```mermaid
flowchart TD
    HostScreen["Host Screen"] --> ContentLoader["Content Loader"]
    ContentLoader --> LoadingRegion["Loading Region"]
    ContentLoader --> VariantRenderer["Selected Variant Renderer"]
    VariantRenderer --> UnifiedSkeleton["Unified Skeleton"]
    VariantRenderer --> LoadingItems["Loading Items"]
    ContentLoader --> ClassUtility["cn Class Utility"]
    LoadingRegion --> ScreenReader["Screen Reader Announcement"]
```

The module belongs to the frontend UI component layer. Its only documented source file is the Content Loader implementation, and its direct collaborators are imported from adjacent loading and utility modules in the frontend library.

## Component Contract

### Content Loader Props

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `variant` | `'card' \| 'form' \| 'detail' \| 'list'` | `'card'` | Selects the skeleton layout. Unknown runtime values fall back to the card renderer through the switch default. |
| `items` | `number` | `4` | Controls repeated items in card, form, detail-sidebar, and list layouts. |
| `showTitle` | `boolean` | `true` | Adds a title-sized skeleton above the main content. |
| `className` | `string` | Not set | Classes applied to the inner wrapper around the selected skeleton. |
| `containerClassName` | `string` | Not set | Classes merged with the outer region's default `p-6` padding. |
| `label` | `string` | `'Loading'` | Accessible description passed to `LoadingRegion`. |
| `region` | `boolean` | `true` | Controls whether this instance announces itself as a loading region. Set to `false` when nested inside another loading region. |

The props are declared by `ContentLoaderProps`, which is exported for consumers and for the specialized loader exports.

## Rendering Flow

The component uses defaults during parameter destructuring, chooses one renderer from `variant`, and then wraps the result in a single loading boundary.

```mermaid
sequenceDiagram
    participant Screen as Host Screen
    participant Loader as Content Loader
    participant Region as Loading Region
    participant Renderer as Variant Renderer
    participant Skeleton as Unified Skeleton
    Screen->>Loader: Render with loading props
    Loader->>Loader: Apply defaults and select variant
    Loader->>Region: Pass label, region, and container classes
    Region->>Renderer: Render loading boundary content
    Renderer->>Skeleton: Draw placeholder blocks
    Renderer-->>Region: Return selected skeleton layout
    Region-->>Screen: Display accessible loading state
```

The component does not maintain internal state. A prop change causes React to render the corresponding layout again, including changes to `variant`, `items`, `showTitle`, `label`, and class names.

## Skeleton Variants

### Card Variant

The card variant models a summary or metadata card:

- Optionally renders a title placeholder.
- Uses a bordered ODS card surface.
- Repeats label-and-value pairs in a responsive grid.
- Uses four columns at the `content-md` breakpoint.
- Adds a bottom divider and supporting placeholder text.

Each repeated metadata pair is marked with `data-loading-item`, making the repeated unit identifiable to styling or inspection tools.

### Form Variant

The form variant models a form with repeated fields:

- Optionally renders a title placeholder.
- Uses an ODS card surface without a border declaration in this component.
- Stacks fields with consistent vertical spacing.
- Draws a label placeholder followed by a full-width input placeholder for each item.

The input-shaped skeleton is ten height units tall, while the label-shaped skeleton is shorter and narrower.

### Detail Variant

The detail variant models a content detail page:

- Optionally renders a title placeholder.
- Uses a bordered ODS card surface.
- Places a large primary content placeholder beside a supporting sidebar.
- Uses three columns at the `content-lg` breakpoint, with the primary content spanning two columns.
- Draws three paragraph-like lines in the primary section.
- Repeats sidebar metadata using the configured `items` count.

The paragraph line count is intentionally fixed at three through the internal `CONTENT_LOADER_SKELETON_LINES` constant. It is separate from the configurable sidebar item count.

### List Variant

The list variant models repeated rows:

- Optionally renders a title placeholder.
- Separates rows with vertical spacing.
- Gives each row a bordered ODS card surface.
- Includes an avatar or icon placeholder, primary and secondary text placeholders, and an action-shaped placeholder.
- Repeats complete rows using `items`.

Each row is marked with `data-loading-item`.

## Variant Selection

```mermaid
flowchart TD
    Start["Receive Content Loader Props"] --> Select["Read variant"]
    Select --> IsForm{{"variant is form?"}}
    IsForm -->|"Yes"| Form["Render Form Skeleton"]
    IsForm -->|"No"| IsDetail{{"variant is detail?"}}
    IsDetail -->|"Yes"| Detail["Render Detail Skeleton"]
    IsDetail -->|"No"| IsList{{"variant is list?"}}
    IsList -->|"Yes"| List["Render List Skeleton"]
    IsList -->|"No"| Card["Render Card Skeleton"]
    Form --> Wrap["Wrap in Loading Region"]
    Detail --> Wrap
    List --> Wrap
    Card --> Wrap
    Wrap --> Display["Display Loading Placeholder"]
```

The switch handles `form`, `detail`, and `list` explicitly. The `card` case and the default branch both render the card layout, so card is the safe fallback.

## Layout And Theming

The component uses utility classes and ODS semantic tokens rather than hard-coded surface colors:

- `bg-ods-card` supplies card backgrounds.
- `border-ods-border` supplies borders and separators.
- `content-md` and `content-lg` control responsive transitions.
- `rounded`, `rounded-lg`, spacing, grid, and flex utilities define placeholder geometry.
- `cn` merges optional caller classes with the component's base class list.

The outer region always receives `p-6`, then merges `containerClassName`. The inner wrapper receives `className`. This separation lets a caller alter page-level loading spacing independently from the skeleton's internal wrapper.

## Accessibility Behavior

`LoadingRegion` receives `label` and `announce={region}`. Consequently:

- The default accessible loading label is `Loading`.
- A screen can provide a more specific label, such as a resource name, through `label`.
- The default instance announces itself as a loading region.
- Nested uses can set `region` to `false` to avoid duplicate announcements when an ancestor already owns the loading boundary.

Skeleton blocks are visual placeholders and do not expose content values. The host screen remains responsible for replacing the loading state with accessible, interactive content once data is available.

## Specialized Exports

The module exports four convenience components in addition to `ContentLoader`:

| Export | Fixed variant | Use |
| --- | --- | --- |
| `CardLoader` | `card` | Card or summary loading states. |
| `FormLoader` | `form` | Form field loading states. |
| `DetailLoader` | `detail` | Detail pages with primary content and metadata. |
| `ListLoader` | `list` | Repeated row loading states. |

Each convenience component accepts `Omit<ContentLoaderProps, 'variant'>`, so callers can still configure item counts, titles, classes, and accessibility labels without passing a variant that the wrapper controls.

```typescript
import { DetailLoader, ListLoader } from './content-loader';

export function DeviceDetailsLoading() {
  return <DetailLoader items={5} label="Loading device details" />;
}

export function DevicesLoading() {
  return <ListLoader items={8} showTitle={false} />;
}
```

## Usage Patterns

### Selecting A Variant Dynamically

Use the base component when a screen chooses its placeholder shape from configuration or screen state.

```typescript
import { ContentLoader } from './content-loader';

export function ResourceLoading({ mode }: { mode: 'card' | 'form' | 'detail' | 'list' }) {
  return <ContentLoader variant={mode} items={4} label="Loading resource" />;
}
```

### Nesting Loading Regions

When a loader is rendered inside an existing loading boundary, disable the nested announcement while keeping the visual placeholder.

```typescript
import { ContentLoader } from './content-loader';

export function NestedLoadingState() {
  return <ContentLoader variant="card" region={false} label="Loading card" />;
}
```

## Data And Control Flow

Content Loader has no data source or persistence boundary. The host owns the request lifecycle and controls whether the loader is mounted. The loader only transforms props into a static skeleton tree.

```mermaid
flowchart LR
    Request["Host Request"] --> Pending{{"Request Pending?"}}
    Pending -->|"Yes"| Loader["Content Loader"]
    Loader --> Placeholder["Variant Skeleton"]
    Pending -->|"No"| Content["Loaded Content"]
    Placeholder --> Pending
```

The diagram represents host-controlled rendering rather than an internal state machine: Content Loader does not initiate or observe the request.

## Implementation Notes

- The file is marked `'use client'`, so it is intended for client-side React rendering.
- The default repeated-item count is defined by `CONTENT_LOADER_SKELETON_ITEMS` and is four.
- Detail body lines use the separate constant `CONTENT_LOADER_SKELETON_LINES`, which is three.
- `LoadingItems` is used for repeated structures instead of manually duplicating markup.
- The card renderer is the fallback for omitted or unsupported variants.
- The component returns one `LoadingRegion` containing the selected skeleton, preserving a consistent loading boundary regardless of variant.

## Operational Considerations

When integrating Content Loader into a screen:

1. Choose the variant whose geometry most closely matches the eventual content.
2. Set `items` to approximate the number of visible fields or rows to reduce layout shift.
3. Use `showTitle={false}` when the surrounding page already renders its own stable heading.
4. Provide a specific `label` when the loading context is not clear from the page.
5. Set `region={false}` for nested loaders under an existing loading region.
6. Pass `containerClassName` for outer spacing and `className` for the inner wrapper so layout overrides remain targeted.

## Scope And Boundaries

Content Loader standardizes the visual and accessible representation of loading content. It does not provide:

- Data fetching or caching.
- Error, empty, or retry states.
- Suspense boundaries.
- Progress reporting.
- A custom skeleton shape API beyond the four supported variants.

Those concerns remain with the consuming screen and its surrounding application architecture.
