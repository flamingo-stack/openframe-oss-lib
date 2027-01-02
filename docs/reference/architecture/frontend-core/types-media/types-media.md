# Types Media

The Types Media module defines the shared TypeScript contract for media assets used by OpenFrame frontend features. It represents images and videos with a common source URL, optional presentation metadata, and media-specific fields such as a video poster or duration.

The module contains one public interface, `Media`, from `openframe-frontend-core/src/types/media.ts`. It is a data-only contract: it does not load files, validate URLs, render media, or manage playback state.

## Purpose And Scope

Types Media gives frontend components a stable shape for passing media through galleries, content cards, previews, uploads, and video-oriented interfaces. The contract separates required identity and delivery information from optional display and media-specific metadata.

The interface supports two media kinds:

- `image`, for still-image assets.
- `video`, for playable or previewable video assets.

The type is intentionally lightweight. Consumers decide how to interpret `src`, whether to use `thumbnail` or `poster`, how to format `duration`, and which dimensions to apply when rendering.

## Location And Ownership

- **Source file:** `openframe-frontend-core/src/types/media.ts`
- **Definition:** `Media`
- **Language:** TypeScript
- **Published package context:** `@flamingo-stack/openframe-frontend-core`
- **Source:** [Media interface](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/media.ts)

## Architecture Overview

Types Media sits at the boundary between media-producing application code and media-presenting UI code. Producers create objects that satisfy the interface, while presentation components consume the same shape without needing to know where the asset came from.

```mermaid
flowchart LR
    Producer["Content Or Upload Producer"] --> Contract["Media Interface"]
    Contract --> ImageUI["Image Presentation"]
    Contract --> VideoUI["Video Presentation"]
    Contract --> GalleryUI["Gallery Or Preview"]
    Contract --> MetadataUI["Caption And Metadata"]
```

The interface is part of the frontend core type layer rather than a service or persistence layer. It can therefore be shared by UI components, hooks, fixtures, and feature-specific adapters while keeping rendering decisions outside the type definition.

## Interface Definition

```typescript
export interface Media {
  id: string;
  type: 'image' | 'video';
  src: string;
  alt?: string;
  title?: string;
  caption?: string;
  poster?: string; // For videos
  thumbnail?: string;
  width?: number;
  height?: number;
  duration?: number; // For videos
}
```

### Required Fields

| Field | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable identifier for the media item. Consumers can use it for list keys, selection state, caching, or reconciliation. |
| `type` | `'image' \| 'video'` | Discriminator identifying whether the item is an image or video. |
| `src` | `string` | Source location used to retrieve or display the asset. |

Every valid `Media` value must provide these three fields. The `type` literal union enables TypeScript narrowing in consumers that need different behavior for images and videos.

### Optional Presentation Fields

| Field | Type | Description |
| --- | --- | --- |
| `alt` | `string` | Alternative text for accessible image presentation or equivalent descriptive content. |
| `title` | `string` | Human-readable title for labels, tooltips, or content headings. |
| `caption` | `string` | Supporting text displayed alongside the asset. |
| `thumbnail` | `string` | Preview image location, useful when the full asset should not be displayed immediately. |
| `width` | `number` | Intrinsic or preferred width in pixels, when known. |
| `height` | `number` | Intrinsic or preferred height in pixels, when known. |

These fields are optional because media may come from sources that do not provide descriptive metadata or dimensions. Consumers should provide sensible fallbacks rather than assuming they are present.

### Video-Oriented Fields

| Field | Type | Description |
| --- | --- | --- |
| `poster` | `string` | Poster-image location for a video before playback or while the video is unavailable. |
| `duration` | `number` | Video duration. The interface does not specify a unit, so the consuming feature must establish and preserve its expected convention. |

The comments identify `poster` and `duration` as video-oriented, but TypeScript does not enforce that they only appear when `type` is `video`. A consumer that needs stricter invariants should validate or normalize values at its boundary.

## Data Flow

A typical media value moves from an upstream content model or upload result into a normalized `Media` object. UI code then uses the discriminator and optional fields to choose the appropriate presentation.

```mermaid
flowchart TD
    Source["Content Or Upload Source"] --> Normalize["Create Media Value"]
    Normalize --> Identity["Read id And src"]
    Normalize --> Kind["Inspect type"]
    Normalize --> Presentation["Read Optional Metadata"]
    Kind --> ImagePath["Render Image Path"]
    Kind --> VideoPath["Render Video Path"]
    Presentation --> ImagePath
    Presentation --> VideoPath
    ImagePath --> Display["Display Media"]
    VideoPath --> Display
```

The contract does not prescribe the normalization step. For example, a feature may map a CMS record, an API response, or a local upload state into `Media`; the mapping belongs to that feature rather than to Types Media.

## Type-Driven Rendering

The `type` property acts as the primary branch point for consumers. A conventional consumer narrows the value before applying video-specific behavior.

```typescript
function describeMedia(media: Media): string {
  if (media.type === 'video') {
    const length = media.duration === undefined
      ? 'unknown duration'
      : `${media.duration} seconds`;
    return `Video: ${media.title ?? media.id}, ${length}`;
  }

  return `Image: ${media.alt ?? media.title ?? media.id}`;
}
```

This pattern keeps the shared contract simple while allowing image and video presentation code to diverge where necessary. Optional fields should be checked before use because they are not guaranteed by the interface.

## Component Interaction

Types Media is commonly useful at three interaction points:

1. **Collection management:** A gallery or carousel uses `id` to identify an item and `thumbnail` or `src` to populate previews.
2. **Presentation:** An image or video component uses `type`, `src`, dimensions, and video poster data to render the asset.
3. **Contextual metadata:** Cards and detail views use `title`, `caption`, and `alt` to explain the asset.

```mermaid
sequenceDiagram
    participant Producer as Content Producer
    participant Adapter as Feature Adapter
    participant View as Media View
    participant User as User
    Producer->>Adapter: Provide asset data
    Adapter->>Adapter: Map data to Media
    Adapter->>View: Pass Media value
    View->>View: Inspect type and optional fields
    View->>User: Render image or video presentation
    User->>View: Select or play media
```

The interface itself is passive during this interaction. Selection, playback, loading, error handling, and accessibility behavior remain responsibilities of the consuming feature.

## Validation And Invariants

TypeScript checks the field names and primitive types at compile time, but the interface does not enforce runtime guarantees. Consumers should consider the following boundary checks when values come from external or untyped data:

- Confirm that `id` is present and stable within the relevant collection.
- Confirm that `type` is exactly `image` or `video`.
- Confirm that `src` is a usable URL or source identifier for the rendering environment.
- Treat `alt`, `title`, and `caption` as optional and avoid displaying undefined values.
- Use `poster` and `duration` only when meaningful for a video.
- Confirm that dimensions are finite, non-negative numbers before using them for layout calculations.
- Establish the unit for `duration` at the integration boundary, because the interface does not document one.

A stricter application-specific type can be built on top of `Media` when a feature needs discriminated variants. Such a type should remain an adapter or feature concern unless the invariant is required across the entire frontend core package.

## Accessibility Considerations

`alt` is the primary accessibility-oriented field in the contract. Image-rendering consumers should use it to provide an equivalent text description, while decorative images should be handled according to the consuming component's accessibility policy.

For video, `poster` improves the pre-playback experience but does not replace captions, transcripts, keyboard controls, or other accessible playback support. Types Media carries asset metadata only; it does not model those interaction requirements.

## Layout And Performance Considerations

The optional `width` and `height` fields can help consumers reserve layout space before an asset loads, reducing layout shift. They should represent reliable dimensions and should not be treated as a substitute for responsive styling.

`thumbnail` allows a consumer to defer loading the full `src` until the asset is selected or becomes visible. The interface does not define a loading strategy, cache policy, or transformation service, so those choices belong to the gallery, preview, or media hook using the value.

## Error And Fallback Behavior

Because Types Media does not include loading or error state, consumers must model those states separately. A typical presentation flow is:

```mermaid
stateDiagram-v2
    [*] --> ReadyToLoad
    ReadyToLoad --> Loading: source requested
    Loading --> Displayed: source available
    Loading --> Failed: source unavailable
    Failed --> Fallback: fallback selected
    Displayed --> Playing: video starts
    Displayed --> [*]: image remains visible
    Playing --> Displayed: playback pauses
    Fallback --> [*]
```

A fallback may use `thumbnail`, `poster`, a placeholder, or an error message depending on the media type and product context. None of these policies are encoded in the interface.

## Usage Guidance

Use Types Media when a value needs to travel between independent frontend layers with a common representation for images and videos. Keep source-specific fields and transport responses outside the shared interface unless they are required by multiple consumers.

Prefer:

- Stable `id` values that are unique within the collection where the media appears.
- Explicit `type` values rather than inferring media type from a file extension.
- `alt`, `title`, and `caption` where the surrounding experience needs descriptive context.
- Known dimensions when they can improve layout stability.
- A documented duration convention at the boundary that creates video values.

Avoid:

- Treating every optional field as guaranteed.
- Using `poster` as a replacement for video accessibility features.
- Embedding upload state, playback state, or network errors into this data-only interface.
- Assuming `duration` has a unit that was not established by the producer and consumer.

## Testing Considerations

Tests for consumers of `Media` should cover at least:

- Image values with only required fields.
- Video values with `poster` and `duration`.
- Optional metadata omitted from either media type.
- Thumbnail or poster fallback behavior.
- Invalid or unavailable sources at the consumer boundary.
- Dimension handling when width and height are absent or incomplete.
- Accessible text behavior for values with and without `alt`.

Types Media itself contains no executable behavior, so most meaningful tests belong to the components, hooks, adapters, or utilities that consume it.

## Summary

Types Media is the shared, minimal media contract for OpenFrame frontend code. It standardizes identity, media kind, source location, descriptive metadata, dimensions, and video preview information while leaving rendering, validation, loading, playback, and fallback policy to consumers. Its discriminated `type` field provides a simple foundation for safely supporting both image and video workflows across the frontend core package.
