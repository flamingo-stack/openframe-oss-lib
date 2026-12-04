# Utils Media Carousel Utils Stub

The Utils Media Carousel Utils Stub module defines the shared media-item contract and the minimal accessors used by media-carousel consumers. It provides a consistent representation for images, videos, and YouTube media without performing rendering, validation, URL transformation, or media loading.

The module is part of the frontend utility and type surface published through `@flamingo-stack/openframe-frontend-core`. Its implementation is intentionally small: one TypeScript interface and three property accessors.

## Module Scope

The Utils Media Carousel Utils Stub module is responsible for:

- Describing supported media kinds through the `MediaItem` interface.
- Carrying optional presentation metadata such as alternative text, title, caption, poster, thumbnail, dimensions, and video duration.
- Exposing stable accessor functions for media type, source, and video poster values.
- Preserving the original values supplied by callers.

The module does not:

- Render a carousel or individual slides.
- Select the active slide or manage navigation.
- Fetch, preload, resize, or transform media.
- Validate URLs, dimensions, durations, or accessibility metadata.
- Infer a media type from a URL or file extension.

## Source Location

The implementation is located at:

`openframe-frontend-core/src/utils/media-carousel-utils-stub.ts`

The module exports the following public definitions:

| Definition | Kind | Purpose |
| --- | --- | --- |
| `MediaItem` | Interface | Describes one image, video, or YouTube item. |
| `getMediaType` | Function | Returns the item’s declared media type. |
| `getMediaSrc` | Function | Returns the item’s media source. |
| `getMediaPoster` | Function | Returns the optional video poster. |

## Architecture Overview

The module sits at the boundary between media-producing features and carousel presentation code. Producers create `MediaItem` values, while a consuming carousel or card component decides how to render them. The accessor functions keep consumer code independent of the object’s field layout while retaining the declared values unchanged.

```mermaid
flowchart LR
    Producers["Media Producers"] --> Contract["MediaItem Contract"]
    Contract --> Accessors["Media Accessors"]
    Accessors --> Presentation["Carousel Presentation"]
    Presentation --> Browser["Browser Media Output"]
```

The module itself has no internal dependency graph beyond the `MediaItem` type used by its three accessors:

```mermaid
flowchart TD
    MediaItem["MediaItem Interface"] --> GetType["getMediaType"]
    MediaItem --> GetSrc["getMediaSrc"]
    MediaItem --> GetPoster["getMediaPoster"]
```

## Media Item Contract

`MediaItem` represents one item in a media collection. The required fields are `type` and `src`; all other fields are optional.

| Field | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `string` | No | Optional stable identifier. The implementation comment notes that carousel keys are based on index, so converters may omit this field. |
| `type` | `'image' \| 'video' \| 'youtube'` | Yes | Declares how the consumer should interpret the item. |
| `src` | `string` | Yes | Media source value supplied to the consumer. |
| `alt` | `string` | No | Alternative text for accessible image presentation. |
| `title` | `string` | No | Optional display title. |
| `caption` | `string` | No | Optional explanatory or descriptive caption. |
| `poster` | `string` | No | Optional poster image, primarily for videos. |
| `thumbnail` | `string` | No | Optional thumbnail source for previews or navigation. |
| `width` | `number` | No | Optional media width. |
| `height` | `number` | No | Optional media height. |
| `duration` | `number` | No | Optional video duration. The unit is not defined by this module. |

The union on `type` is the only media classification performed by the contract. A caller must explicitly choose one of the three supported values.

## Accessor Behavior

### `getMediaType`

Signature:

```typescript
function getMediaType(item: MediaItem): 'image' | 'video' | 'youtube'
```

Returns `item.type` without conversion or inference. The result is therefore exactly one of `image`, `video`, or `youtube` for a correctly typed item.

### `getMediaSrc`

Signature:

```typescript
function getMediaSrc(item: MediaItem): string
```

Returns `item.src` unchanged. The function does not normalize relative paths, expand URLs, or distinguish between image, video, and YouTube source formats.

### `getMediaPoster`

Signature:

```typescript
function getMediaPoster(item: MediaItem): string | undefined
```

Returns `item.poster`. When no poster is supplied, the result is `undefined`. Although the field is documented for videos, the accessor does not enforce that restriction and simply exposes the optional property for any `MediaItem`.

## Data Flow

A typical consumer flow is a direct pass-through from a producer-created item to a presentation layer:

```mermaid
flowchart TD
    Create["Create MediaItem"] --> Declare["Declare Type and Source"]
    Declare --> ReadType["Read Media Type"]
    Declare --> ReadSrc["Read Media Source"]
    Declare --> ReadPoster["Read Optional Poster"]
    ReadType --> Render["Choose Presentation Path"]
    ReadSrc --> Render
    ReadPoster --> Render
    Render --> Display["Display Media"]
```

The module does not determine the final rendering path. A consumer can use the type to choose image, video, or YouTube handling, then use the source and optional poster values as appropriate.

## Component Interaction

The accessors are deliberately independent. A consumer may call only the accessor required for its current operation, or call all three before rendering a slide.

```mermaid
sequenceDiagram
    participant Producer as Media Producer
    participant Contract as MediaItem Contract
    participant Consumer as Carousel Consumer
    Producer->>Contract: Provide typed item
    Consumer->>Contract: Request media type
    Contract-->>Consumer: Return declared type
    Consumer->>Contract: Request media source
    Contract-->>Consumer: Return source
    Consumer->>Contract: Request optional poster
    Contract-->>Consumer: Return poster or undefined
    Consumer->>Consumer: Select rendering behavior
```

## Usage Example

The following example shows how a consumer can preserve the contract while handling each supported media type. Rendering details remain the responsibility of the consumer.

```typescript
import {
  getMediaPoster,
  getMediaSrc,
  getMediaType,
  type MediaItem,
} from './media-carousel-utils-stub'

const item: MediaItem = {
  type: 'video',
  src: '/media/device-demo.mp4',
  poster: '/media/device-demo-poster.jpg',
  title: 'Device Demo',
  caption: 'A short device demonstration.',
}

const type = getMediaType(item)
const src = getMediaSrc(item)
const poster = getMediaPoster(item)

if (type === 'video') {
  // Pass src and poster to the consuming video presentation component.
  console.log({ src, poster })
}
```

## Supported Media Paths

The declared media type guides presentation but does not impose an implementation. Consumers commonly interpret the values as follows:

| Type | Expected Consumer Responsibility |
| --- | --- |
| `image` | Present `src` as an image and use `alt`, dimensions, title, or caption when supported. |
| `video` | Present `src` as video and optionally use `poster`, dimensions, duration, title, or caption. |
| `youtube` | Pass `src` to a YouTube-capable presentation component and apply the available descriptive metadata. |

These are integration expectations derived from the contract fields. The module does not itself create image, video, or YouTube elements.

## Process Flow

```mermaid
flowchart TD
    Start["Consumer Receives Item"] --> TypeCheck{"Supported Type?"}
    TypeCheck -->|"image"| ImagePath["Use Image Presentation"]
    TypeCheck -->|"video"| VideoPath["Use Video Presentation"]
    TypeCheck -->|"youtube"| YoutubePath["Use YouTube Presentation"]
    ImagePath --> Source["Read Source and Metadata"]
    VideoPath --> Source
    YoutubePath --> Source
    Source --> Complete["Return Presentation Data"]
```

The decision in this flow is performed by the consumer. `getMediaType` only returns the already-declared value and does not reject unsupported runtime input.

## Integration Considerations

### Accessibility

`alt` is optional in the type, so consumers should decide whether an item requires alternative text and how to handle missing values. `title` and `caption` are descriptive metadata, not substitutes for accessible labeling in every presentation context.

### Video Posters

`poster` is optional and is intended primarily for videos. Consumers should account for `undefined` and provide their own fallback behavior when a poster is required.

### Stable Identity

`id` can carry a stable key, but the source comment states that the carousel keys slides by index and that several converters may omit `id`. Consumers should not assume that every item has an identifier.

### Dimensions and Duration

`width`, `height`, and `duration` are optional numeric metadata. This module does not define units, validate ranges, or calculate missing values. Any unit or validation policy must be established by the consuming component or its upstream data source.

### Source Handling

`src` is opaque to this module. It may represent a path, URL, or another source format accepted by the consumer. No normalization, safety checking, or provider-specific parsing occurs here.

## Error And Edge-Case Behavior

The functions are pure property accessors:

- A valid `MediaItem` returns its declared `type` from `getMediaType`.
- A valid `MediaItem` returns its `src` from `getMediaSrc`.
- A missing `poster` produces `undefined` from `getMediaPoster`.
- No accessor throws for an ordinary, correctly typed item.
- Runtime objects that bypass TypeScript can still contain unsupported or missing values; this module does not perform runtime validation.

## Testing Guidance

Tests for consumers of this module should focus on integration behavior rather than re-testing property access. Useful cases include:

- One item for each supported type.
- A video with and without a poster.
- Optional descriptive metadata present and absent.
- Items with and without `id`.
- Optional dimensions and duration omitted or supplied.
- Consumer behavior when an accessor returns `undefined` for the poster.

The module’s direct unit expectations are straightforward: each accessor should return the corresponding property without mutation or transformation.

## Maintenance Notes

Changes to `MediaItem` are contract changes for frontend consumers that create or render carousel items. In particular:

- Adding a new `type` changes every consumer’s presentation decision logic.
- Renaming required fields such as `type` or `src` is breaking for producers and consumers.
- Changing the meaning or units of numeric metadata requires coordination with consumers.
- Making optional metadata required can break existing converters that intentionally omit it.
- Changing accessor behavior from pass-through semantics would alter the module’s current integration contract.

The current implementation is intentionally a compatibility stub: it centralizes the shared shape and access patterns while leaving rendering and policy decisions to higher-level frontend components.
