# Utils Media Carousel

The Utils Media Carousel module defines the shared media-item contract and small accessors used by carousel and gallery features in the OpenFrame frontend library. It provides a normalized description for images, hosted videos, and YouTube media without owning rendering, playback, navigation, or application state.

The module is intentionally lightweight. A consumer supplies an array of `MediaItem` values to a presentation component, while the module exposes the media type, source URL, and optional video poster through stable helper functions.

## Purpose and Scope

The Utils Media Carousel module solves the boundary between media-producing features and media-rendering components:

- It standardizes the fields required to describe a media slide.
- It distinguishes `image`, `video`, and `youtube` media.
- It carries optional accessibility and presentation metadata such as alternative text, titles, captions, thumbnails, dimensions, and duration.
- It provides accessors that let consumers read core media properties without depending on object layout.
- It remains independent of a UI framework, browser APIs, network requests, playback state, and carousel navigation.

The module does not create DOM elements, load media, validate URLs, derive YouTube identifiers, control playback, or choose which slide is active.

## Module Location

The implementation is in `openframe-frontend-core/src/utils/media-carousel-utils-stub.ts` in the OpenFrame OSS Library repository.

[View the source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/media-carousel-utils-stub.ts)

## Architecture Overview

Utils Media Carousel is a leaf utility inside the frontend library. Media converters and feature modules construct `MediaItem` values, and carousel or gallery components consume them. The utility itself only exposes the shared contract and read-only accessors.

```mermaid
flowchart LR
    Producers["Media Producers and Converters"] -->|"MediaItem values"| Contract["Utils Media Carousel Contract"]
    Contract -->|"type and source"| Renderers["Carousel or Gallery Renderers"]
    Contract -->|"poster metadata"| Playback["Video Playback Surface"]
    Renderers -->|"visual output"| User["User Interface"]
    Playback -->|"video output"| User
```

### Architectural Responsibilities

| Layer | Responsibility | Owned by Utils Media Carousel |
| --- | --- | --- |
| Media normalization | Represent a media entry with a common shape | Yes |
| Type inspection | Return `image`, `video`, or `youtube` | Yes |
| Source inspection | Return the media source string | Yes |
| Poster inspection | Return an optional video poster | Yes |
| Slide ordering | Decide item order or active index | No |
| Rendering | Display images, videos, or embeds | No |
| Playback | Start, pause, seek, or track media | No |
| Validation | Verify URLs, dimensions, or duration values | No |
| Fetching | Download media or retrieve metadata | No |

## Core Data Model

### Media Item

`MediaItem` is a public TypeScript interface representing one media entry in a carousel-compatible collection.

| Property | Type | Required | Meaning |
| --- | --- | --- | --- |
| `id` | `string` | No | Optional stable identifier. The implementation comment notes that the carousel keys slides by index, so converters may omit this value. |
| `type` | `'image' \| 'video' \| 'youtube'` | Yes | Declares how a renderer should interpret the item. |
| `src` | `string` | Yes | Primary media source. For YouTube entries, the consuming renderer determines the accepted source format. |
| `alt` | `string` | No | Alternative text for accessible image presentation. |
| `title` | `string` | No | Display title or media label. |
| `caption` | `string` | No | Supporting text associated with the media item. |
| `poster` | `string` | No | Poster image source, primarily for video presentation. |
| `thumbnail` | `string` | No | Preview or thumbnail source used by a gallery or picker. |
| `width` | `number` | No | Optional intrinsic or preferred width. |
| `height` | `number` | No | Optional intrinsic or preferred height. |
| `duration` | `number` | No | Optional video duration. The unit is not enforced by the interface. |

The interface does not constrain URL schemes, numeric ranges, relationship between `width` and `height`, or whether fields are appropriate for a particular `type`. Those decisions belong to producers and renderers.

## Accessor Functions

### `getMediaType`

```typescript
function getMediaType(item: MediaItem): 'image' | 'video' | 'youtube'
```

Returns `item.type` unchanged. It provides a named access point for renderer logic and preserves the type union for TypeScript consumers.

Typical uses include selecting an image element, a hosted-video player, or a YouTube embed surface.

### `getMediaSrc`

```typescript
function getMediaSrc(item: MediaItem): string
```

Returns `item.src` unchanged. The function does not normalize, encode, resolve, fetch, or otherwise transform the source.

### `getMediaPoster`

```typescript
function getMediaPoster(item: MediaItem): string | undefined
```

Returns `item.poster`. When the item has no poster, the result is `undefined`. Renderers can pass that result to a video surface or use it to decide whether a preview should be shown.

## Media Type Semantics

The `type` field is a discriminant for presentation behavior:

- `image` identifies a still image source.
- `video` identifies a video source that may use `poster`, `thumbnail`, and `duration`.
- `youtube` identifies YouTube-backed media. The module stores the source but does not define embed URL construction or YouTube playback behavior.

The module does not use a class hierarchy or separate interfaces per media type. This keeps producers interoperable, but it also means consumers should apply type-specific rules when rendering optional fields.

```mermaid
flowchart TD
    Item["MediaItem"] --> TypeCheck{"Media type?"}
    TypeCheck -->|"image"| Image["Render image from src"]
    TypeCheck -->|"video"| Video["Render video from src"]
    TypeCheck -->|"youtube"| YouTube["Render YouTube surface from src"]
    Video --> PosterCheck{"Poster available?"}
    PosterCheck -->|"yes"| Poster["Use poster preview"]
    PosterCheck -->|"no"| NoPoster["Use renderer default preview"]
```

## Data Flow

A normal data flow begins with a feature-specific converter or producer. It creates a `MediaItem`, passes it through a carousel or gallery boundary, and the renderer reads only the fields relevant to the selected media type.

```mermaid
sequenceDiagram
    participant Producer as Media Producer
    participant Utility as Utils Media Carousel
    participant Carousel as Carousel Renderer
    participant Surface as Media Surface
    Producer->>Utility: Create MediaItem
    Carousel->>Utility: Read getMediaType(item)
    Utility-->>Carousel: Return media type
    Carousel->>Utility: Read getMediaSrc(item)
    Utility-->>Carousel: Return source string
    alt Video item
        Carousel->>Utility: Read getMediaPoster(item)
        Utility-->>Carousel: Return poster or undefined
    else Image or YouTube item
        Carousel->>Utility: Use type-specific rendering path
    end
    Carousel->>Surface: Render selected media
```

## Component Interaction

The module has three interaction points:

1. **Producers** construct objects that satisfy `MediaItem`. They may include optional metadata when it is available.
2. **The utility boundary** exposes the interface and direct accessors. It does not mutate the item or retain it.
3. **Renderers** interpret the values and own UI behavior such as active-slide state, navigation controls, lazy loading, autoplay, and fallback handling.

```mermaid
classDiagram
    class MediaItem {
        +string id
        +MediaType type
        +string src
        +string alt
        +string title
        +string caption
        +string poster
        +string thumbnail
        +number width
        +number height
        +number duration
    }
    class MediaCarouselUtils {
        +getMediaType(item) MediaType
        +getMediaSrc(item) string
        +getMediaPoster(item) string
    }
    class CarouselRenderer {
        +render(item)
        +select(index)
        +navigate(direction)
    }
    MediaCarouselUtils ..> MediaItem : reads
    CarouselRenderer ..> MediaItem : consumes
    CarouselRenderer ..> MediaCarouselUtils : calls
```

## Processing Flow

The accessors are deliberately transparent. There is no branching, state transition, or side effect in the utility functions.

```mermaid
flowchart TD
    Start["Receive MediaItem"] --> Accessor{"Accessor requested?"}
    Accessor -->|"getMediaType"| ReadType["Read item.type"]
    Accessor -->|"getMediaSrc"| ReadSrc["Read item.src"]
    Accessor -->|"getMediaPoster"| ReadPoster["Read item.poster"]
    ReadType --> Return["Return value unchanged"]
    ReadSrc --> Return
    ReadPoster --> Return
```

## Usage Pattern

A consumer can create a mixed collection and use the accessors when selecting a presentation path. The example leaves rendering to the host application.

```typescript
import {
  getMediaPoster,
  getMediaSrc,
  getMediaType,
  type MediaItem,
} from './media-carousel-utils-stub'

const items: MediaItem[] = [
  {
    type: 'image',
    src: '/assets/device-overview.png',
    alt: 'Device overview',
    width: 1280,
    height: 720,
  },
  {
    type: 'video',
    src: '/assets/device-walkthrough.mp4',
    poster: '/assets/device-walkthrough-poster.jpg',
    duration: 42,
  },
  {
    type: 'youtube',
    src: 'https://www.youtube.com/watch?v=example',
    title: 'Product walkthrough',
  },
]

for (const item of items) {
  const type = getMediaType(item)
  const src = getMediaSrc(item)
  const poster = getMediaPoster(item)

  // The host renderer chooses the appropriate surface using these values.
  console.log({ type, src, poster })
}
```

## Integration Guidance

### Creating Items

- Always provide `type` and `src`.
- Prefer `alt` for image content that conveys meaning.
- Provide `poster` for hosted video when a deliberate preview image is available.
- Use `thumbnail` when a gallery needs a lighter preview than the primary source.
- Supply `width` and `height` when known so a renderer can reserve layout space.
- Treat `duration` as optional metadata and establish its unit at the consuming boundary.
- Use `id` when the producer has a stable identity, but do not assume it controls slide keys because the implementation documents index-based carousel keys.

### Rendering Items

- Branch on `getMediaType` before applying type-specific behavior.
- Pass `getMediaSrc` through the renderer's normal URL and security policy.
- Treat an absent poster as a normal condition.
- Do not assume that an item with `type: 'youtube'` has a directly playable video URL.
- Keep active-slide state, keyboard navigation, autoplay, focus management, and error states in the renderer.

## Invariants and Limitations

The implementation guarantees only direct field access:

- `getMediaType` returns the declared discriminant.
- `getMediaSrc` returns the declared source string.
- `getMediaPoster` returns the declared poster or `undefined`.
- Accessors do not mutate `MediaItem` values.
- Accessors do not perform I/O or throw based on field content.

The implementation does not guarantee:

- That a source is reachable or safe to load.
- That a source matches its declared media type.
- That optional dimensions or duration are valid or use a particular unit.
- That `id` is present or unique.
- That a YouTube source is in a particular URL format.
- That a poster exists for every video.

## Testing Considerations

Tests for this module should emphasize its transparent contract:

- Construct an item for each supported type and verify `getMediaType` returns the same type.
- Verify `getMediaSrc` returns the exact source string, including query parameters.
- Verify `getMediaPoster` returns a poster when provided and `undefined` when omitted.
- Confirm that optional metadata does not affect accessor behavior.
- Confirm that accessors do not mutate the input object.

Renderer tests should be separate and cover carousel navigation, media loading failures, accessibility behavior, playback, and YouTube integration because those concerns are outside this utility.

## Extension Guidance

When adding a new media type, update the `MediaItem.type` union and review every renderer that switches on the discriminant. Add the type's source and presentation semantics at the consuming boundary rather than adding hidden behavior to the accessors. If a new field is introduced, document whether it is required, which media types use it, and whether its units or format are constrained.

Keep the accessors direct unless a repository-wide contract requires normalization. Introducing URL transformation, asynchronous loading, caching, or UI state here would change the module from a shared data contract into a feature service and would make it harder for independent media producers and renderers to interoperate.

## Summary

Utils Media Carousel is a small, stable contract layer for frontend media collections. `MediaItem` describes the media and its optional metadata, while `getMediaType`, `getMediaSrc`, and `getMediaPoster` provide predictable access to the fields most commonly needed by renderers. Carousel behavior, playback, validation, and network concerns remain with the consuming feature.