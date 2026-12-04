# Media Carousel

The Media Carousel module provides a reusable, client-side viewer for image, video, and YouTube media. It presents one media item at a time in a stable aspect-ratio frame, with optional hover navigation arrows, keyboard navigation, touch swiping, and dot pagination.

The implementation is located in [`media-carousel.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/media-carousel.tsx). It is part of the frontend component library and is designed to be embedded by higher-level product surfaces rather than to fetch or manage media itself.

## Purpose and Scope

Media Carousel standardizes media presentation across surfaces such as vendor screenshots, profile media, category showcases, and embedded video content. Its responsibilities are narrowly focused:

- Select and display the current item from a supplied `media` array.
- Route video and YouTube items through the shared `Video` component.
- Render images through the shared `Image` shim with loading and failure states.
- Provide accessible controls for selecting and navigating slides.
- Keep the media frame dimensionally stable through configurable aspect ratios.
- Allow callers to rewrite image and poster URLs without rewriting video URLs.

The component does not own media retrieval, URL classification, persistence, autoplay policy, or slide metadata presentation. The caller supplies the media collection and presentation options.

## Architecture Overview

```mermaid
flowchart LR
    Caller["Feature or Page"] --> Props["MediaCarouselProps"]
    Props --> Carousel["MediaCarousel"]
    Carousel --> State["Index, Touch, Load, Error State"]
    Carousel --> Router["Media Type Router"]
    Router --> ImagePath["Image Rendering Path"]
    Router --> VideoPath["Video Rendering Path"]
    ImagePath --> ImageShim["Image Shim"]
    ImagePath --> Skeleton["Unified Skeleton"]
    ImagePath --> Failure["Unavailable Image State"]
    VideoPath --> Video["Shared Video Component"]
    Carousel --> Controls["Arrows, Dots, Keyboard, Swipe"]
```

### Component Boundaries

| Area | Responsibility | Implementation |
| --- | --- | --- |
| Input contract | Describes media items and visual behavior | `MediaCarouselProps` and `MediaItem` |
| Selection state | Tracks requested and effective slide indexes | React state plus render-time clamping |
| Media rendering | Chooses image or playable-media output | `renderMainMedia` |
| Image loading | Prevents broken-image flashes and exposes failures | `UnifiedSkeleton`, `Image`, and error state |
| Video rendering | Delegates YouTube versus file handling | Shared `Video` component |
| Navigation | Changes the selected item | Buttons, dots, keyboard, and touch handlers |
| Layout | Defines frame size and visual styling | Tailwind classes and design-system tokens |

## Data Model

`MediaCarousel` accepts an array of `MediaItem` values. The relevant fields are:

| Field | Type | Use in Media Carousel |
| --- | --- | --- |
| `type` | `'image' \| 'video' \| 'youtube'` | Selects the rendering path |
| `src` | `string` | Image URL or raw playable-media URL |
| `alt` | `string` | Image alternative text and video title fallback |
| `poster` | `string` | Optional video poster URL |
| `id` | `string` | Optional upstream identity; not used for React slide keys here |
| `title` | `string` | Available in the model but not rendered by this component |
| `caption` | `string` | Available in the model but not rendered by this component |
| `thumbnail` | `string` | Available in the model but not rendered by this component |
| `width`, `height` | `number` | Available metadata; layout uses the configured aspect ratio |
| `duration` | `number` | Available video metadata; not rendered by this component |

The component keys rendered video slides by their array index and source URL, and keys pagination controls by index. Callers should therefore provide a stable, correctly ordered array and avoid changing the meaning of an index without also updating the media collection.

## Public Configuration

### Required Properties

- `media`: The ordered collection of slides. An empty or missing collection renders nothing.

### Optional Properties

| Property | Default | Description |
| --- | --- | --- |
| `className` | None | Additional classes on the outer layout container |
| `aspectRatio` | `'16/9'` | Frame ratio: `16/9`, `4/3`, `3/2`, or `1/1` |
| `showArrows` | `true` | Shows hover-revealed previous and next buttons when there are multiple items |
| `objectFit` | `'contain'` | Controls image fitting inside the frame: `contain` or `cover` |
| `posterPriority` | `false` | Gives the first image or video poster eager or priority loading |
| `transformImageSrc` | None | Rewrites image and poster URLs; video URLs are passed to `Video` unchanged |
| `reserveDotRow` | `false` | Preserves the 24-pixel pagination row even for a single item |

## Rendering Flow

```mermaid
flowchart TD
    Start["Render with Media Items"] --> HasMedia{{"Media Provided?"}}
    HasMedia -->|"No"| Empty["Render Nothing"]
    HasMedia -->|"Yes"| Clamp["Clamp Effective Index"]
    Clamp --> Current["Resolve Current Item"]
    Current --> Type{{"Item Type?"}}
    Type -->|"Image"| ImageInput["Trim Image URL"]
    Type -->|"Video or YouTube"| VideoRender["Render Shared Video Component"]
    ImageInput --> URL{{"URL Available?"}}
    URL -->|"No"| Missing["Show Missing URL State"]
    URL -->|"Yes"| Failed{{"URL Previously Failed?"}}
    Failed -->|"Yes"| Unavailable["Show Unavailable Image State"]
    Failed -->|"No"| Loading["Show Skeleton Until Image Loads"]
    Loading --> Image["Render Image"]
    Image --> Loaded["Reveal Image After onLoad"]
    VideoRender --> Controls["Render Navigation Controls"]
    Loaded --> Controls
    Missing --> Controls
    Unavailable --> Controls
    Controls --> End["Render Dots When Needed"]
```

### Image Slides

Image slides are normalized by trimming `item.src`. The rendering behavior is:

1. A missing or blank source displays a dedicated “No image URL for this slide” state.
2. A source previously reported by `onError` displays an unavailable-image state with a link to the original URL.
3. Otherwise, a full-frame skeleton is displayed until the image's `onLoad` callback records that exact raw source as loaded.
4. The image is then revealed with a short opacity transition.
5. `IMAGE_SLOT.full` supplies responsive sizing metadata, while fixed dimensions are supplied to the image shim.

The loaded state is keyed by URL rather than by a shared boolean. This prevents a late load event from an earlier slide from revealing the currently selected image before it has loaded.

`transformImageSrc` is applied to the image URL before it is passed to `Image`. If the transformed request fails, the failure is tracked using the trimmed original URL, and the fallback link points to that original URL.

### Video and YouTube Slides

Both `video` and `youtube` values use the same shared `Video` component. Media Carousel intentionally does not inspect or classify the URL itself. The shared component owns the distinction between file playback and YouTube presentation.

The carousel passes:

- The raw `src` as `url`.
- A transformed poster, when present.
- `alt` or a generated `Video N` title.
- Muted playback.
- A fill layout and full-frame styling.
- Priority only for the first item when `posterPriority` is enabled.

This keeps URL routing and playback lifecycle in one implementation rather than duplicating it in the carousel.

## Navigation and Interaction

```mermaid
sequenceDiagram
    participant User
    participant Carousel
    participant State
    participant Media
    User->>Carousel: Selects arrow, dot, key, or swipe
    Carousel->>State: Requests a new index
    State->>State: Clamps against current media length
    State-->>Carousel: Provides effective current index
    Carousel->>Media: Renders selected item
    Media-->>Carousel: Reports image load or failure when applicable
    Carousel-->>User: Updates frame and active dot
```

### Arrow Buttons

When `showArrows` is enabled and more than one item exists, previous and next buttons are rendered over the media frame. They are transparent design-system buttons with circular dark overlays and become visible when the frame is hovered.

Navigation wraps around:

- Next from the last item selects the first item.
- Previous from the first item selects the last item.

Navigation is calculated from the clamped position. If the media array shrinks while the user is viewing it, the next or previous operation starts from the item actually visible rather than from an obsolete out-of-range request.

### Dot Pagination

For multiple items, each dot is a 24-pixel button containing an 8-pixel visual dot. The active dot uses the platform accent token and exposes `aria-current="true"`. Dots are grouped under the accessible label “Choose slide”.

The pagination row is omitted for a single item unless `reserveDotRow` is enabled. With that option, an empty 24-pixel row remains so replacing one media set with another does not shift surrounding content.

### Keyboard Navigation

The media frame becomes focusable and receives the carousel region label only when multiple items exist. While the frame is focused:

- `ArrowLeft` selects the previous item.
- `ArrowRight` selects the next item.

The handlers prevent the browser's default horizontal navigation behavior. Other keys are ignored.

### Touch Navigation

The component records the horizontal coordinate at touch start and the latest coordinate during movement. On touch end, a horizontal distance greater than 50 pixels selects the corresponding neighboring slide. Explicit null checks ensure a coordinate of zero is treated as a valid touch position.

Vertical movement is not used to change slides, and short horizontal movements are ignored.

## Layout and Accessibility

The outer container is a centered vertical flex layout with the library spacing token. The media frame:

- Occupies the available width.
- Uses one of four supported aspect ratios.
- Clips overflow.
- Uses a rounded border, semantic background colors, and the media-frame shadow token.

For multiple items, the frame uses `role="region"` and announces “Media carousel, use arrow keys to navigate”. Navigation buttons and dots receive descriptive labels. For a single item, the carousel-specific region semantics and keyboard tab stop are not added because no navigation is available.

The image `alt` value uses the supplied `alt` text or a generated `Media N` fallback. Failed-image states preserve access to the original source through a separately labeled external link.

## State Management and Edge Cases

Media Carousel keeps four local state values:

| State | Purpose |
| --- | --- |
| `requestedIndex` | Stores the index selected by user interaction |
| `touchStart` | Stores the initial horizontal touch position |
| `touchEnd` | Stores the latest horizontal touch position |
| `brokenResourceUrls` | Records image URLs that failed to load |
| `loadedImageSrc` | Identifies the raw image URL that finished loading |

The effective `currentIndex` is derived during render. When a caller removes items and the requested index is now outside the array, the effective index becomes the final valid index immediately. The requested state is not written during render, avoiding an effect-driven intermediate frame.

Additional behavior includes:

- Empty media returns `null` before attempting to render controls.
- A defensive missing-current-item check also returns `null`.
- Image failures are recorded idempotently, avoiding unnecessary state replacement for a URL already known to be broken.
- Video playback lifecycle is delegated to `Video`; changing slides does not require the carousel to manage playback directly.
- The component is wrapped in `memo`, reducing rerenders when its props retain their identities.

## Integration Example

```tsx
import { MediaCarousel } from './media-carousel';

const media = [
  {
    type: 'image' as const,
    src: 'https://cdn.example.com/device.png',
    alt: 'Device overview',
  },
  {
    type: 'youtube' as const,
    src: 'https://www.youtube.com/watch?v=example',
    alt: 'Product demonstration',
    poster: 'https://cdn.example.com/demo-poster.jpg',
  },
];

export function ProductMedia() {
  return (
    <MediaCarousel
      media={media}
      aspectRatio="16/9"
      objectFit="contain"
      posterPriority
      showArrows
    />
  );
}
```

The example demonstrates the input contract only. A production caller should provide real media URLs and should apply any required host-specific image transformation through `transformImageSrc`.

## Operational Guidance

- Keep `media` ordering stable while the carousel is displayed so the selected index continues to refer to the expected item.
- Supply meaningful `alt` text for images and videos because it is used for both accessibility and the video title fallback.
- Use `posterPriority` only when the first frame is important to the initial viewport, such as a detail-page largest-content image.
- Use `objectFit="cover"` when a uniform crop is preferable to letterboxing, and `contain` when the complete image must remain visible.
- Enable `reserveDotRow` when media collections are swapped in place and layout stability is more important than collapsing unused pagination space.
- Treat `transformImageSrc` as an image-only rewrite hook. Do not use it to rewrite video URLs; those are intentionally passed raw to the shared video implementation.

## Source Reference

- [`MediaCarouselProps` and `MediaCarousel`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/media-carousel.tsx)

The component also consumes the frontend library's shared `Image`, `Link`, `Video`, `Button`, `UnifiedSkeleton`, icon, styling, and media-type utilities. Their implementation details remain owned by those components; Media Carousel integrates them through the interfaces shown above.
