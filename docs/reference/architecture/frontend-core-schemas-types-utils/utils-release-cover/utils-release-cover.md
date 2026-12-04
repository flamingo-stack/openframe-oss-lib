# Utils Release Cover

## Overview

The Utils Release Cover module centralizes cover-image selection for Product Release Card surfaces. It provides one deterministic fallback policy for catalog rows, chat-inline dispatchers, and chat wrappers so every surface displays the same release image and makes the same decision about whether a play overlay is appropriate.

The module contains two public interfaces and one resolver function:

- `ReleaseCoverSource` describes the image fields that may be supplied by a product release.
- `ReleaseCoverResult` describes the selected image and whether it represents a video cover.
- `resolveReleaseCover` applies the shared priority and returns a normalized result.

The implementation lives in `openframe-frontend-core/src/utils/release-cover.ts` and is part of the frontend utility layer of the OpenFrame OSS Library.

## Purpose and Scope

The Utils Release Cover module solves a small but cross-cutting presentation problem: several Product Release Card renderers need to choose one cover image from multiple optional release fields.

Its responsibilities are deliberately narrow:

1. Apply the editor- and product-defined fallback order.
2. Treat empty strings as unavailable values.
3. Report whether the selected cover is a video thumbnail.
4. Return `null` when no usable cover source exists, allowing the caller to render its entity placeholder.

The module does not fetch images, validate URLs, render cards, display overlays, or decide how a placeholder looks. Those concerns remain with the calling surface.

## Architecture Overview

The resolver is a pure utility. Callers provide a release-shaped object, and the utility returns a compact rendering decision without mutating the input or depending on application state.

```mermaid
flowchart LR
    CatalogRow["Catalog Row"] --> Resolver["resolveReleaseCover"]
    ChatDispatcher["Chat Inline Dispatcher"] --> Resolver
    ChatWrapper["Chat Wrapper"] --> Resolver
    Source["ReleaseCoverSource"] --> Resolver
    Resolver --> Result["ReleaseCoverResult"]
    Result --> Card["Product Release Card"]
    Card --> Placeholder["Entity Placeholder"]
    Card --> PlayOverlay["Play Overlay"]
```

The utility is lifted into the shared frontend library so rich Product Release Card property construction can use the same decision in the library and in embedders, rather than requiring the hub-specific implementation.

## Cover Selection Policy

`resolveReleaseCover` evaluates fields from highest to lowest priority:

| Priority | Source field | Meaning | Video cover? |
| --- | --- | --- | --- |
| 1 | `featured_image` | Editor-curated still or cover image | No |
| 2 | `highlight_video_thumbnail` | Thumbnail for an AI-generated highlight reel | Yes |
| 3 | `main_video_thumbnail` | Thumbnail for the full-release video | Yes |
| 4 | `og_image_url` | SEO or Open Graph fallback image | No |
| 5 | None | No usable image is available | No |

The first truthy value wins. This ordering is intentional: an explicitly curated featured image takes precedence over generated or video-derived imagery, while the Open Graph image is retained as a final still-image fallback.

## Public API

### `ReleaseCoverSource`

`ReleaseCoverSource` is an input shape with four optional, nullable string fields:

| Field | Type | Description |
| --- | --- | --- |
| `featured_image` | `string \| null \| undefined` | Curated image selected by an editor. | 
| `highlight_video_thumbnail` | `string \| null \| undefined` | Thumbnail for a highlight video. |
| `main_video_thumbnail` | `string \| null \| undefined` | Thumbnail for the primary release video. |
| `og_image_url` | `string \| null \| undefined` | Open Graph image used as the final fallback. |

The optional and nullable shape accommodates incomplete API responses, omitted fields, and database values represented as `null`.

### `ReleaseCoverResult`

`ReleaseCoverResult` contains the normalized decision returned to a card renderer:

| Field | Type | Description |
| --- | --- | --- |
| `cover` | `string \| null` | The selected image URL, or `null` when all candidates are unavailable. |
| `hasVideoCover` | `boolean` | `true` only when a video thumbnail is the active cover. |

A caller can use `cover` for image rendering and `hasVideoCover` to conditionally render a play affordance.

### `resolveReleaseCover`

```typescript
resolveReleaseCover(source: ReleaseCoverSource): ReleaseCoverResult
```

The function is deterministic for a given input. It does not perform I/O and has no observable side effects.

## Resolution Algorithm

The implementation uses logical OR fallback semantics rather than nullish coalescing. As a result, `null`, `undefined`, and empty strings all fall through to the next candidate. This prevents an empty database value from becoming an invalid image source such as an empty `src`.

```mermaid
flowchart TD
    Start["Start with ReleaseCoverSource"] --> Featured{"featured_image is truthy?"}
    Featured -->|"Yes"| FeaturedCover["Use featured_image"]
    Featured -->|"No"| Highlight{"highlight_video_thumbnail is truthy?"}
    Highlight -->|"Yes"| HighlightCover["Use highlight_video_thumbnail"]
    Highlight -->|"No"| MainVideo{"main_video_thumbnail is truthy?"}
    MainVideo -->|"Yes"| MainVideoCover["Use main_video_thumbnail"]
    MainVideo -->|"No"| OgImage{"og_image_url is truthy?"}
    OgImage -->|"Yes"| OgCover["Use og_image_url"]
    OgImage -->|"No"| Empty["Return cover null"]
    FeaturedCover --> StillResult["hasVideoCover false"]
    HighlightCover --> VideoResult["hasVideoCover true"]
    MainVideoCover --> VideoResult
    OgCover --> StillResult
    StillResult --> Return["Return ReleaseCoverResult"]
    VideoResult --> Return
    Empty --> Return
```

The video flag is calculated independently from the selected `cover` but follows the same precedence rule:

- A configured `featured_image` suppresses the video flag, even when video thumbnails are also present.
- A highlight or main-video thumbnail sets the flag only when no featured image is configured.
- An Open Graph image never sets the flag.
- No cover results in `hasVideoCover: false`.

## Data Flow

```mermaid
sequenceDiagram
    participant Surface as Card Surface
    participant Resolver as Cover Resolver
    participant Card as Product Release Card
    Surface->>Resolver: Pass release image fields
    Resolver->>Resolver: Evaluate fallback priority
    Resolver-->>Surface: Return cover and video flag
    Surface->>Card: Provide selected cover
    Card->>Card: Render image or placeholder
    alt Active cover is a video thumbnail
        Card->>Card: Render play overlay
    else Active cover is a still image or null
        Card->>Card: Suppress play overlay
    end
```

## Component Interaction

The module sits between release data and presentation components:

1. A catalog, chat dispatcher, or chat wrapper obtains release data.
2. The caller passes the relevant image fields as a `ReleaseCoverSource`.
3. `resolveReleaseCover` selects the first truthy candidate.
4. The caller maps `cover` into the Product Release Card image property.
5. The caller uses `hasVideoCover` to decide whether a play overlay communicates the correct media type.
6. If `cover` is `null`, the caller renders the entity placeholder.

```mermaid
flowchart TD
    ReleaseData["Product Release Data"] --> Input["ReleaseCoverSource"]
    Input --> Resolve["resolveReleaseCover"]
    Resolve --> Cover["cover"]
    Resolve --> VideoFlag["hasVideoCover"]
    Cover --> Image["Card Image"]
    Cover --> Fallback["Entity Placeholder when null"]
    VideoFlag --> Overlay["Play Overlay when true"]
```

The resolver does not require callers to know which source won. They only need to consume the stable result shape.

## Behavioral Examples

### Curated Featured Image Wins

When a featured image and video thumbnails are all available, the featured image is returned and the video flag is disabled. This avoids suggesting that a still image is itself playable.

```typescript
const result = resolveReleaseCover({
  featured_image: "https://cdn.example.test/featured.png",
  highlight_video_thumbnail: "https://cdn.example.test/highlight.png",
  main_video_thumbnail: "https://cdn.example.test/main.png",
  og_image_url: "https://cdn.example.test/og.png",
});

// {
//   cover: "https://cdn.example.test/featured.png",
//   hasVideoCover: false,
// }
```

### Video Thumbnail Is Selected

When no featured image exists, the highlight thumbnail takes precedence over the main-video thumbnail and enables the video flag.

```typescript
const result = resolveReleaseCover({
  featured_image: null,
  highlight_video_thumbnail: "https://cdn.example.test/highlight.png",
  main_video_thumbnail: "https://cdn.example.test/main.png",
});

// {
//   cover: "https://cdn.example.test/highlight.png",
//   hasVideoCover: true,
// }
```

### Empty Values Fall Through

An empty string is treated as unavailable. In this example, resolution continues to the Open Graph image.

```typescript
const result = resolveReleaseCover({
  featured_image: "",
  highlight_video_thumbnail: "",
  main_video_thumbnail: null,
  og_image_url: "https://cdn.example.test/og.png",
});

// {
//   cover: "https://cdn.example.test/og.png",
//   hasVideoCover: false,
// }
```

### No Image Is Available

When every candidate is absent or empty, the function returns a null cover and leaves placeholder rendering to the caller.

```typescript
const result = resolveReleaseCover({
  featured_image: null,
  highlight_video_thumbnail: undefined,
  main_video_thumbnail: "",
  og_image_url: null,
});

// {
//   cover: null,
//   hasVideoCover: false,
// }
```

## Integration Guidance

Callers should pass the release fields directly into the resolver and use both result properties when constructing Product Release Card props.

```typescript
const { cover, hasVideoCover } = resolveReleaseCover(release);

const cardProps = {
  cover,
  hasVideoCover,
};
```

Recommended integration behavior:

- Keep fallback policy decisions inside `resolveReleaseCover`.
- Do not duplicate the four-field priority chain in individual card surfaces.
- Treat `null` as an intentional placeholder state, not as an error.
- Render a play overlay only when `hasVideoCover` is `true`.
- Preserve the distinction between a curated still image and a video thumbnail.
- Pass only the fields represented by `ReleaseCoverSource`; fetching, URL validation, and image loading belong elsewhere.

## Edge Cases and Invariants

The following invariants define the module contract:

- `cover` is always either a string or `null`.
- A truthy `featured_image` always wins over every other source.
- `hasVideoCover` cannot be `true` when `featured_image` is truthy.
- `og_image_url` can be selected but can never make `hasVideoCover` true.
- Empty strings do not stop fallback resolution.
- The input object is not modified.
- The function does not inspect image contents or confirm that a URL is reachable.

The resolver intentionally uses truthiness rather than URL validation. A non-empty but malformed string is still considered a candidate; validating or safely loading that URL is the responsibility of the rendering and media layers.

## Testing Considerations

Tests for this module should focus on the complete priority matrix and the video-overlay contract:

1. Return `featured_image` when all four values exist.
2. Return `highlight_video_thumbnail` when the featured image is absent.
3. Prefer the highlight thumbnail over the main-video thumbnail.
4. Return `main_video_thumbnail` when higher-priority values are absent.
5. Return `og_image_url` when only the SEO fallback exists.
6. Return `{ cover: null, hasVideoCover: false }` when no candidate exists.
7. Treat empty strings like missing values.
8. Keep `hasVideoCover` false when a featured image is present alongside video thumbnails.
9. Set `hasVideoCover` true for either selected video thumbnail.
10. Keep the result independent of unrelated properties on the input object.

A useful test table is:

| Featured | Highlight | Main video | Open Graph | Expected cover | Video flag |
| --- | --- | --- | --- | --- | --- |
| Present | Present | Present | Present | Featured | `false` |
| Missing | Present | Present | Present | Highlight | `true` |
| Missing | Missing | Present | Present | Main video | `true` |
| Missing | Missing | Missing | Present | Open Graph | `false` |
| Missing | Missing | Missing | Missing | `null` | `false` |

## Maintenance Notes

The fallback order is a shared product behavior. Adding a new source or changing precedence should be done in this resolver rather than in individual Product Release Card surfaces. After such a change, update the priority table, flow diagrams, behavioral examples, and the corresponding test matrix together.

The most important compatibility consideration is the `hasVideoCover` rule. A new still-image source should normally suppress the video flag when it wins; a new video source should be added both to cover selection and to the video-cover condition.

## Source Location

The implementation is available at [`openframe-frontend-core/src/utils/release-cover.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/release-cover.ts).
