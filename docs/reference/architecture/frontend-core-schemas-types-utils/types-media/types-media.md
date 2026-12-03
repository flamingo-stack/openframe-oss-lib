# Types Media

The Types Media module defines the shared `Media` TypeScript interface used to describe image and video assets in the OpenFrame frontend. It provides a small, transport-friendly contract for asset identity, source URLs, accessibility metadata, presentation metadata, and media-specific dimensions.

The module contains one core component:

- `Media` — a discriminated media asset shape supporting images and videos.

The implementation is located in `openframe-frontend-core/src/types/media.ts` within the OpenFrame OSS Library.

## Purpose and Scope

Types Media standardizes how frontend features exchange media metadata without coupling those features to a particular renderer, storage provider, or UI component. Consumers can use the same shape for cards, galleries, content records, video previews, and other asset-bearing experiences.

The interface is intentionally data-only. It does not load assets, validate URLs, render media, or define upload behavior. Those responsibilities remain with the consuming feature or utility.

## Architecture Overview

`Media` sits in the shared frontend type layer. Feature modules produce or receive media records, while presentation components interpret the fields needed for a particular display context.

```mermaid
flowchart LR
    Source["Content or API Source"] --> Contract["Media Interface"]
    Contract --> ImageView["Image Presentation"]
    Contract --> VideoView["Video Presentation"]
    Contract --> CardView["Card or Gallery Presentation"]
    Contract --> Accessibility["Alt Text and Metadata"]
```

The contract separates common asset information from video-only information:

- Common fields identify the asset and provide its source and optional presentation metadata.
- The `type` field distinguishes images from videos.
- `poster` and `duration` provide video-oriented metadata, but remain optional because the interface does not enforce conditional fields at the type level.

## Core Component

### Media

`Media` is an exported interface representing one image or video asset.

```typescript
export interface Media {
  id: string;
  type: 'image' | 'video';
  src: string;
  alt?: string;
  title?: string;
  caption?: string;
  poster?: string;
  thumbnail?: string;
  width?: number;
  height?: number;
  duration?: number;
}
```

#### Field Reference

| Field | Type | Required | Meaning |
|---|---|---:|---|
| `id` | `string` | Yes | Stable identifier for the media asset within the consuming domain. |
| `type` | `'image' \| 'video'` | Yes | Media discriminator used to select image or video behavior. |
| `src` | `string` | Yes | Primary source location for the asset. |
| `alt` | `string` | No | Alternative text for accessible image descriptions or equivalent UI metadata. |
| `title` | `string` | No | Human-readable title associated with the asset. |
| `caption` | `string` | No | Supporting text displayed with or near the asset. |
| `poster` | `string` | No | Poster image source for a video before or during playback. |
| `thumbnail` | `string` | No | Smaller preview source used for lists, cards, or galleries. |
| `width` | `number` | No | Asset width, typically expressed in pixels or source-specific units. |
| `height` | `number` | No | Asset height, typically expressed in pixels or source-specific units. |
| `duration` | `number` | No | Video duration. The interface does not specify the unit, so producers and consumers must agree on the convention used by their feature. |

## Media Classification

The `type` property is a string-literal union rather than an arbitrary string. This gives consumers a finite set of supported media categories and allows TypeScript control-flow narrowing.

```typescript
function getMediaKindLabel(media: Media): string {
  if (media.type === 'video') {
    return 'Video';
  }

  return 'Image';
}
```

The classification flow is straightforward:

```mermaid
flowchart TD
    Input["Media Record"] --> Kind{"Media Type?"}
    Kind -->|"image"| Image["Use Image Rendering"]
    Kind -->|"video"| Video["Use Video Rendering"]
    Image --> Optional["Apply Available Metadata"]
    Video --> Optional
```

Because `poster` and `duration` are optional properties on the base interface, consumers should check their presence before using them. A video record may have a poster, a duration, both, or neither.

## Data Flow

Types Media participates in a data flow that begins with an asset-producing source and ends with a feature-specific presentation. The interface does not prescribe how a source is queried or how a renderer works; it provides the boundary shape shared by those layers.

```mermaid
sequenceDiagram
    participant Producer as "Asset Producer"
    participant Contract as "Media Contract"
    participant Consumer as "Frontend Consumer"
    participant Renderer as "Media Renderer"
    Producer->>Contract: "Provide id, type, and src"
    Contract-->>Consumer: "Expose typed media metadata"
    Consumer->>Consumer: "Select image or video behavior"
    Consumer->>Renderer: "Pass source and optional metadata"
    Renderer-->>Consumer: "Display asset"
```

Typical flow responsibilities are:

1. A producer supplies the required identity, type, and source fields.
2. A consumer narrows behavior using `type`.
3. The consumer applies optional fields such as `thumbnail`, `poster`, dimensions, and text metadata when available.
4. A renderer displays the asset according to the feature's layout and accessibility requirements.

## Rendering Considerations

### Images

For an image, `src` is the primary display source. `thumbnail` may be used for a lower-cost preview, while `width` and `height` can help a layout reserve space before the image loads. `alt`, `title`, and `caption` support accessible and contextual presentation.

```typescript
const imageMedia: Media = {
  id: 'asset-image-1',
  type: 'image',
  src: 'https://cdn.example.test/image.webp',
  alt: 'A network operations dashboard',
  width: 1600,
  height: 900,
};
```

The example illustrates the shape only. The interface does not verify that a source URL is reachable or that the dimensions match the actual asset.

### Videos

For a video, `src` identifies the primary video source. `poster` can provide a preview frame, `thumbnail` can support list views, and `duration` can support labels or progress displays.

```typescript
const videoMedia: Media = {
  id: 'asset-video-1',
  type: 'video',
  src: 'https://cdn.example.test/demo.mp4',
  poster: 'https://cdn.example.test/demo-poster.webp',
  thumbnail: 'https://cdn.example.test/demo-thumb.webp',
  duration: 90,
};
```

When constructing real values, `duration` must be a number. The symbolic value in the example is illustrative of the field's purpose and should be replaced with a numeric duration by an implementation.

## Optional Metadata and Validation

The interface requires only `id`, `type`, and `src`. All other properties are optional, which allows the same contract to represent records from sources with different metadata completeness.

Consumers should apply the following safeguards:

- Treat `alt`, `title`, and `caption` as absent when they are not provided.
- Do not assume every video has a `poster`, `thumbnail`, or `duration`.
- Do not use `width` or `height` as proof that an asset is safe to render or that its dimensions are accurate.
- Define and document the unit for `duration` at the feature boundary that produces or consumes it.
- Keep image and video rendering paths explicit through the `type` discriminator.

The interface itself does not perform runtime validation. If data comes from an untyped boundary, the consuming feature should validate required fields and accepted values before treating the data as a `Media` object.

## Component Interaction

The following diagram shows how the fields commonly support different presentation concerns without introducing dependencies between those concerns.

```mermaid
flowchart TD
    Media["Media"] --> Identity["id"]
    Media --> Classification["type"]
    Media --> Source["src"]
    Media --> Text["alt, title, caption"]
    Media --> Preview["thumbnail or poster"]
    Media --> Geometry["width and height"]
    Media --> Timing["duration"]
    Identity --> Tracking["Asset Tracking"]
    Classification --> Branching["Rendering Branch"]
    Source --> Loading["Asset Loading"]
    Text --> Accessibility["Accessible Context"]
    Preview --> PreviewUI["Preview UI"]
    Geometry --> Layout["Layout Reservation"]
    Timing --> VideoControls["Video Metadata UI"]
```

## Design Characteristics

### Stable Identity

`id` provides a stable handle for list keys, selection state, analytics, caching, or application-specific references. The interface does not define the identifier's format or global uniqueness scope.

### Explicit Media Type

The literal union on `type` prevents unsupported categories from being silently introduced through this contract. Adding a new media category would be a source-compatible design change for consumers that exhaustively branch on the current values.

### Renderer-Agnostic Sources

`src`, `poster`, and `thumbnail` are strings rather than provider-specific objects. This keeps the type portable across APIs, content records, and UI components, while leaving URL construction and security policy to the surrounding system.

### Optional Presentation Data

Optional fields allow lightweight records and richly annotated records to use the same interface. Consumers should progressively enhance presentation when metadata is present instead of requiring every producer to populate every field.

## Usage Guidance

Use `Media` when a feature needs to pass a single image-or-video asset with shared metadata. Keep feature-specific behavior outside the interface unless it is broadly reusable across media consumers.

When extending the contract, consider whether a field is:

- Applicable to both images and videos, or only one media type.
- Required for correct rendering, or merely an optimization.
- A source-level property, or a presentation concern belonging to a component.
- Stable enough to be shared across frontend features.

If stronger compile-time guarantees are required, a feature may define a local discriminated union that refines `Media`, for example by requiring video metadata in its own boundary. The shared interface remains intentionally permissive.

## Relationship to the Frontend Type Layer

Types Media is one of the focused type modules in the OpenFrame frontend core package. It complements, rather than replaces, feature-specific types for video processing, media carousels, vendor media, announcements, blog content, and other domains. Those consumers may carry richer domain data while using the `Media` shape for the common asset representation.

No endpoint, persistence model, or runtime service is defined by this module. Integration behavior is owned by the feature that creates or renders each `Media` record.

## Summary

Types Media provides a compact shared contract for image and video assets:

- `id`, `type`, and `src` form the required minimum.
- Text, preview, geometry, and timing metadata are optional.
- `type` enables explicit image-versus-video rendering decisions.
- The interface is renderer-agnostic and performs no runtime validation.
- Consumers remain responsible for accessibility handling, URL validation, duration units, and feature-specific rendering behavior.
