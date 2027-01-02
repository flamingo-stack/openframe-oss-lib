# Ui Entity Fade Feature

The Ui Entity Fade Feature module provides three reusable frontend primitives for entity imagery, progressive disclosure, and feature-card layouts. Together, these components support polished content surfaces that remain stable while data loads, handle authenticated image URLs safely, and reveal long content without introducing nested scrolling.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. Its implementation is located under `openframe-frontend-core/src/components/ui/` in the OpenFrame OSS Library repository.

## Purpose

The module addresses three related presentation needs:

- **Entity imagery:** Render an authenticated image, initials fallback, or loading skeleton using one consistent size and corner treatment.
- **Progressive disclosure:** Clamp long content, fade the clipped edge, and provide an accessible Show More or Show Less action.
- **Feature presentation:** Render responsive feature cards with optional icons, media, badges, subtitles, footers, custom backgrounds, borders, and loading placeholders.

These primitives are intentionally compositional. `EntityImage` can be supplied as the media of a `FeatureCardItem`, while `FadePreview` can wrap card or list content when only a preview should be visible initially.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature Surface Consumer"] --> EntityImage["EntityImage"]
    Consumer --> FadePreview["FadePreview"]
    Consumer --> FeatureCardGrid["FeatureCardGrid"]
    FeatureCardGrid --> FeatureCardItem["FeatureCardItem Data"]
    FeatureCardGrid --> LoadingScope["Loading Scope"]
    EntityImage --> AuthImage["Authenticated Image Source"]
    EntityImage --> ImageFallback["Image Fallback"]
    EntityImage --> Skeleton["Unified Skeleton"]
    FadePreview --> FadeMask["Edge Fade Mask"]
    FadePreview --> Toggle["Shared Button Toggle"]
    FeatureCardGrid --> StatusBadge["Status Badge"]
    FeatureCardGrid --> Card["Card Surface"]
    FeatureCardGrid --> TextSkeleton["Text Line Skeletons"]
```

## Component Responsibilities

| Component | Responsibility | Core Type |
| --- | --- | --- |
| `EntityImage` | Displays an entity image, initials fallback, or loading state. | `EntityImageProps` |
| `FadePreview` | Clamps and fades content, then expands it on demand. | `FadePreviewProps` |
| `FeatureCardGrid` | Builds a responsive, bordered grid of feature cards. | `FeatureCardGridProps` |
| `FeatureCardItem` | Describes one card's visual and content fields. | `FeatureCardItem` |
| `FeatureCardGridSkeletonShape` | Describes the shape of a loading grid. | `FeatureCardGridSkeletonShape` |

## Entity Image

`EntityImage` is the module's entity-media primitive. It accepts an optional source and chooses among three rendering modes:

1. **Loading mode:** When the surrounding loading scope is active, it renders a `UnifiedSkeleton` with the same size and radius as the final image.
2. **Fallback mode:** When no usable source is available, it renders a bordered surface containing initials derived from `fallbackText` or `alt`. If no initials can be derived, it displays `?`.
3. **Image mode:** When a source resolves, it renders the repository's image shim with authenticated URL handling and an error fallback.

The component uses `useAuthedImageSrc` to resolve protected image sources and `useImageFallback` to provide error handling. Resolved authenticated URLs may be `blob:` URLs, so the image is explicitly marked `unoptimized`; an image optimizer cannot fetch a bearer-token-protected blob URL.

### Entity Image Properties

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `src` | `string \| null` | — | Optional image source. |
| `alt` | `string` | — | Accessible image label and default initials source. |
| `fallbackText` | `string` | `alt` | Text from which fallback initials are derived. |
| `sizeClassName` | `string` | `ENTITY_IMAGE_SIZE` | Replaces the responsive default size for the image, fallback, and skeleton. |
| `className` | `string` | — | Additional classes applied to the rendered state. |

`sizeClassName` is a replacement, not a merge. Callers should use it when a different image box is required because the default responsive `size-*` classes can conflict with width and height utilities.

### Entity Image State Flow

```mermaid
flowchart TD
    Start["Render EntityImage"] --> Loading{{"Loading Scope Active?"}}
    Loading -->|"Yes"| ImageSkeleton["Render Same-Size Skeleton"]
    Loading -->|"No"| Resolve["Resolve Authenticated Source"]
    Resolve --> Source{{"Source Available?"}}
    Source -->|"No"| Initials["Render Initials or Question Mark"]
    Source -->|"Yes"| RenderImage["Render Unoptimized Image"]
    RenderImage --> Error{{"Image Load Error?"}}
    Error -->|"Yes"| Fallback["Use Image Fallback Handler"]
    Error -->|"No"| Complete["Display Entity Image"]
```

## Fade Preview

`FadePreview` is the shared progressive-disclosure primitive for long lists and sections. It renders children in an overflow-hidden wrapper and applies a bottom edge mask while collapsed. A shared link-style `Button` below the wrapper controls expansion.

When `hiddenCount` is zero or negative in normal counted mode, the component returns the children without a wrapper. This avoids unnecessary clamping and prevents tall content from being clipped before client measurement.

### Fade Preview Modes

#### Counted Height Mode

The default mode uses `collapsedHeight`, which accepts a pixel number or any CSS length. The initial collapsed height is 120 pixels when no value is supplied. `hiddenCount` controls the default Show N more label. On expansion, the component measures `scrollHeight` and transitions to the measured height rather than relying on a fixed maximum.

#### Fixed Height Mode

`fixedHeight` holds the collapsed height even when the content is shorter. Overflow is measured against the live rendered width. The toggle row remains reserved, but is hidden and removed from the tab order when there is nothing to disclose. This mode is useful for content that changes while being populated, such as command lists or live text.

#### Visible Items Mode

`visibleItems` changes the primitive from a height-based preview to an item-based preview. The component measures the bottom of the Nth child, including the list's bottom border and padding. Items beyond the visible limit become `inert` while collapsed so they are excluded from keyboard navigation and the accessibility tree.

The first paint has special handling for up to 12 visible items. CSS hides items beyond that initial limit until measurement completes, reducing layout movement during hydration.

#### Fill Mode

`fill` lets the preview occupy the height of its parent cell. The content is positioned absolutely at the configured breakpoint and clipped within the cell. At `md` or `lg`, the fade applies only from that breakpoint upward; `true` applies it at every width. This is intended for columns beside a taller card where the grid row height should not be increased by the preview.

#### Fade-Only Mode

Set `toggle` to `false` when another link or navigation control leads to the remaining content. The edge fade remains, but the Show More or Show Less action is omitted.

### Fade Preview Properties

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `hiddenCount` | `number` | `0` | Number used by the Show N more label in counted mode. |
| `collapsedHeight` | `number \| string` | `120` or `auto` in item mode | Collapsed box height. Numbers are converted to pixels. |
| `resetKey` | `unknown` | — | Resets expansion when the supplied value changes. |
| `fixedHeight` | `boolean` | `false` | Holds the collapsed height and measures overflow. |
| `labels` | `{ more: string; less: string }` | — | Overrides toggle wording. |
| `toggleClassName` | `string` | — | Adds classes to the toggle button. |
| `visibleItems` | `number` | — | Shows the first N list items before measuring the preview. |
| `fill` | `boolean \| 'md' \| 'lg'` | `false` | Makes the preview fill its containing cell. |
| `toggle` | `boolean` | `true` | Controls whether the disclosure button is rendered. |
| `children` | `React.ReactNode` | — | Content to preview. |

### Fade Preview Measurement Flow

```mermaid
sequenceDiagram
    participant Parent as "Parent Surface"
    participant Preview as "FadePreview"
    participant DOM as "Measured Content"
    participant Observer as "Resize Observer"

    Parent->>Preview: Render children and preview options
    Preview->>DOM: Apply collapsed height or item limit
    Preview->>DOM: Measure overflow before paint
    DOM-->>Preview: Return scroll height and client height
    Preview->>Preview: Decide fade and toggle visibility
    Parent->>Preview: Reader clicks Show More
    Preview->>DOM: Measure expanded scroll height
    DOM-->>Preview: Return current content height
    Preview->>DOM: Animate to measured height
    Observer->>Preview: Report width or wrapping change
    Preview->>DOM: Re-measure collapsed content
```

### State Reset And Responsive Behavior

`resetKey` is compared during rendering. When it changes, the component collapses immediately so refreshed data cannot briefly display an expanded stale layout. A layout effect applies the corresponding height before paint.

A `ResizeObserver` re-measures fixed and item modes after width changes. This matters because text wrapping, row height, and item boundaries can change without a React render. Expanded content is re-measured on every layout-effect pass so late-loading images or lazily rendered rows do not remain clipped at an old height.

## Feature Card Grid

`FeatureCardGrid` renders a responsive collection of feature items inside a transparent card surface by default. It organizes items into explicit rows and applies responsive hairline borders between neighboring items and beneath non-final rows.

The default layout uses three columns from the medium content breakpoint onward. The `columns` option supports one through four columns. Four-column layouts use two columns at the medium breakpoint and four at the large breakpoint, with border logic calculated separately for each breakpoint.

### Feature Card Item Properties

| Property | Type | Description |
| --- | --- | --- |
| `icon` | `React.ComponentType` | Optional large icon rendered above the card content. |
| `iconColor` | `string` | Color passed to the icon. |
| `title` | `string` | Card heading. |
| `eyebrow` | `React.ReactNode` | Small label above the title. |
| `subtitle` | `string` | Accent line below the title. |
| `media` | `React.ReactNode` | Image, avatar, or other media beside the title block. |
| `badge` | object | Optional text badge with variant and color scheme. |
| `content` | `React.ReactNode` | Main card content. |
| `footer` | `React.ReactNode` | Content pinned to the bottom of the card cell. |
| `removeAllBorders` | `boolean` | Removes borders for this item. |
| `noBackground` | `boolean` | Makes this item transparent. |
| `customBackground` | `string` | Applies a custom background class or inline color. |

When `footer` is provided, the card body becomes a full-height column and places the footer at the bottom. This keeps footer rows aligned when cards in the same grid row have different amounts of copy.

### Feature Card Grid Properties

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `items` | `FeatureCardItem[]` | required | Cards to render. |
| `columns` | `1 \| 2 \| 3 \| 4` | `3` | Number of columns at the widest breakpoint. |
| `className` | `string` | `''` | Classes for the outer card surface. |
| `cardClassName` | `string` | transparent borderless surface | Classes for the outer `Card`. |
| `itemClassName` | `string` | padded transparent item | Classes for each grid item. |
| `showBorders` | `boolean` | `true` | Enables responsive hairlines. |
| `roundedCorners` | `boolean` | `false` | Adds rounded corners to individual items. |
| `cardGap` | `string` | `''` | Grid gap classes. |
| `loading` | `boolean` | `false` | Replaces item text with line skeletons while retaining the grid. |
| `titleClassName` | `string` | — | Classes merged into every title and title skeleton. |
| `subtitleClassName` | `string` | — | Classes applied to subtitles and subtitle skeletons. |
| `accentClassName` | `string` | `text-ods-accent` | Subtitle color classes. |
| `skeleton` | `FeatureCardGridSkeletonShape` | — | Shape used when loading scope is active and items are empty. |

### Loading Behavior

`FeatureCardGrid` has two loading paths:

- If `loading` is true while items exist, the existing grid remains in place and each eyebrow, title, and subtitle becomes a line skeleton. The provided content remains responsible for its own loading representation.
- If the loading scope is active and `items` is empty, the component creates placeholder items from `FeatureCardGridSkeletonShape`. It can draw a configured number of cards, eyebrow bars or real indices, subtitle bars, media boxes, and one to three content lines.

This design preserves the final grid's columns, padding, and border geometry during loading, which limits layout shift when data arrives.

### Feature Card Rendering Flow

```mermaid
flowchart TD
    GridStart["FeatureCardGrid Receives Props"] --> LoadingScopeCheck{{"Loading Scope Active and Items Empty?"}}
    LoadingScopeCheck -->|"Yes"| Shape["Build Skeleton Items from Shape"]
    LoadingScopeCheck -->|"No"| Existing["Render Supplied Items"]
    Shape --> GridView["Render Responsive Grid View"]
    Existing --> GridView
    GridView --> CardSurface["Create Card Surface"]
    CardSurface --> Rows["Split Items into Rows"]
    Rows --> Borders["Calculate Responsive Hairlines"]
    Borders --> Content["Render Icon, Media, Text, Content, and Footer"]
    Content --> Complete["Return Feature Card Grid"]
```

## Composition Patterns

### Entity Image Inside A Feature Card

Use `EntityImage` as the `media` field when a feature card represents a person, organization, device, or other entity. The image's loading state can be coordinated by the same loading scope used by the card grid.

```tsx
<FeatureCardGrid
  columns={3}
  items={people.map((person) => ({
    title: person.name,
    subtitle: person.role,
    media: <EntityImage src={person.avatarUrl} alt={person.name} />,
    content: person.summary,
  }))}
/>
```

### Fade Preview Around Card Content

Wrap a long card body or list with `FadePreview` when the surface should show a stable excerpt and disclose the rest on demand.

```tsx
<FadePreview
  hiddenCount={remainingItems}
  resetKey={items.length}
  collapsedHeight="12rem"
>
  <FeatureCardGrid items={items} columns={3} />
</FadePreview>
```

### Item-Based Preview

Use `visibleItems` when the preview boundary must align to a complete row or list item rather than an arbitrary pixel height.

```tsx
<FadePreview visibleItems={3} hiddenCount={items.length - 3}>
  <ul>{items.map((item) => <li key={item.id}>{item.label}</li>)}</ul>
</FadePreview>
```

## Accessibility And Interaction

- `EntityImage` forwards meaningful `alt` text to the image and exposes that label on the initials fallback.
- The fallback is still presented when an image source is absent or fails, so the entity does not disappear from the layout.
- `FadePreview` uses a real button with `aria-expanded` for disclosure state.
- Hidden item-mode rows receive the `inert` attribute while collapsed, preventing focus from entering clipped content.
- When a toggle is not applicable, it is invisible and removed from the tab order with `tabIndex={-1}` and `aria-hidden`.
- The preview never creates an internal scrolling surface. Its overflow is clipped while the page remains the scrolling surface.
- `FeatureCardGrid` uses semantic heading elements for item titles and keeps loading geometry aligned with the eventual content.

## Layout And Styling Constraints

- Tailwind class maps are deliberately spelled out for grid columns, breakpoints, and unmeasured item limits. Dynamic class construction would prevent the required classes from being emitted reliably.
- `EntityImage` uses a shared rounded corner class for the image, initials fallback, and skeleton so all states have identical geometry.
- Feature-card borders are calculated per breakpoint because a four-column grid becomes two columns at the medium breakpoint.
- The default feature-card surface is transparent and borderless; the grid items provide the hairlines and inherit the surrounding page band.
- `FadePreview` uses a CSS edge mask reaching through the lower 70 percent of the preview box, beginning the fade near the lower portion of the content.

## Source Files

- [`entity-image.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/entity-image.tsx)
- [`fade-preview.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/fade-preview.tsx)
- [`feature-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/feature-card.tsx)

## Operational Summary

Ui Entity Fade Feature is a presentation-layer module rather than a data or transport module. It consumes resolved image sources, loading-scope state, and caller-provided content, then coordinates geometry, fallback behavior, responsive borders, and disclosure measurements. Its primary system contribution is consistency: the same image states, fade behavior, skeleton geometry, and card layout can be reused across OpenFrame frontend surfaces without reimplementing edge cases in each page.
