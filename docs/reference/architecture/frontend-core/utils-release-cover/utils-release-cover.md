# Utils Release Cover

The Utils Release Cover module provides the shared cover-image selection policy for product release cards in `openframe-frontend-core`. It turns the available release media fields into one display-ready cover URL and a flag that tells the caller whether the selected cover came from a video thumbnail.

The module keeps cover behavior consistent across the release catalog, inline chat rendering, and chat wrapper surfaces. Its central policy is deliberately small: editor-curated imagery takes precedence, video thumbnails are used as ordered fallbacks, the Open Graph image is the final URL fallback, and the caller receives `null` when no usable image is available.

## Purpose and Scope

The Utils Release Cover module is responsible for:

- Defining the input shape for supported release image sources.
- Selecting the first non-empty cover source according to the product-release priority order.
- Identifying whether the selected cover is a video thumbnail.
- Preserving presentation decisions for callers, such as whether to show a Play overlay.
- Providing one implementation that can be used by every `ProductReleaseCard` surface, including library and embedded consumers.

It does not fetch images, validate URLs, render cards, or provide a placeholder image. When no source is usable, the caller owns placeholder rendering.

## Module Position

The module is a utility within the published frontend library. It supports release-oriented UI without owning the release entity model or card components themselves.

```mermaid
flowchart LR
    ReleaseData["Product release data"] --> Resolver["resolveReleaseCover"]
    Resolver --> CardProps["Product release card properties"]
    CardProps --> Catalog["Release catalog row"]
    CardProps --> ChatInline["Inline chat dispatcher"]
    CardProps --> ChatWrapper["Chat wrapper"]
    Resolver --> Placeholder["Entity placeholder when cover is null"]
```

The module is part of the `@flamingo-stack/openframe-frontend-core` frontend artifact. The repository ecosystem records that artifact as a published npm package at version `0.0.108`; the source module is designed to be usable by the library itself and by embedders.

## Core Components

### Release Cover Source

`ReleaseCoverSource` is the input interface. Every property is optional and accepts either a string or `null`:

| Property | Meaning | Priority |
| --- | --- | ---: |
| `featured_image` | Editor-curated still image for the release | 1 |
| `highlight_video_thumbnail` | Thumbnail for an AI-generated highlight reel | 2 |
| `main_video_thumbnail` | Thumbnail for the full-release video | 3 |
| `og_image_url` | Open Graph image used as an SEO-oriented fallback | 4 |

Optional properties allow callers to pass partial release data. Nullable properties represent database values that may be explicitly absent.

### Release Cover Result

`ReleaseCoverResult` is the normalized output interface:

| Property | Type | Meaning |
| --- | --- | --- |
| `cover` | `string \| null` | The selected image URL, or `null` if all sources are empty or absent |
| `hasVideoCover` | `boolean` | `true` only when the active cover is a video thumbnail |

The result intentionally separates the image URL from its presentation classification. A card can use `cover` for the image and `hasVideoCover` to decide whether a Play affordance is appropriate.

### Resolve Release Cover

`resolveReleaseCover` accepts one `ReleaseCoverSource` value and returns one `ReleaseCoverResult` value.

```typescript
export function resolveReleaseCover(r: ReleaseCoverSource): ReleaseCoverResult
```

The function uses JavaScript truthiness, rather than nullish coalescing, to select the cover. Consequently, an empty string is treated as unavailable and falls through to the next source. This prevents an empty database value from becoming an image source.

## Cover Selection Policy

The selection order is intentional and should be treated as part of the UI contract:

1. Select `featured_image` when it is non-empty.
2. Otherwise select `highlight_video_thumbnail` when it is non-empty.
3. Otherwise select `main_video_thumbnail` when it is non-empty.
4. Otherwise select `og_image_url` when it is non-empty.
5. Otherwise return `cover: null`.

The first source wins. Lower-priority sources are not merged or inspected for additional metadata once a higher-priority source is selected.

```mermaid
flowchart TD
    Start["Receive release cover sources"] --> Featured{"featured_image available?"}
    Featured -->|"Yes"| Still["Use featured_image"]
    Featured -->|"No"| Highlight{"highlight_video_thumbnail available?"}
    Highlight -->|"Yes"| HighlightCover["Use highlight video thumbnail"]
    Highlight -->|"No"| Main{"main_video_thumbnail available?"}
    Main -->|"Yes"| MainCover["Use main video thumbnail"]
    Main -->|"No"| OpenGraph{"og_image_url available?"}
    OpenGraph -->|"Yes"| OpenGraphCover["Use Open Graph image"]
    OpenGraph -->|"No"| Empty["Return null cover"]
    Still --> Result["Return normalized result"]
    HighlightCover --> Result
    MainCover --> Result
    OpenGraphCover --> Result
    Empty --> Result
```

## Video-Cover Classification

`hasVideoCover` is true only when both of these conditions hold:

- `featured_image` is empty or absent.
- At least one video thumbnail is non-empty.

This means the flag describes the active cover, not merely the presence of video metadata. In particular, a configured `featured_image` suppresses the video flag even if video thumbnails are also available. Showing a Play overlay over an editor-selected still image would misrepresent the card's primary media.

The classification follows the same effective priority order:

| Active cover | `hasVideoCover` |
| --- | ---: |
| `featured_image` | `false` |
| `highlight_video_thumbnail` | `true` |
| `main_video_thumbnail` | `true` |
| `og_image_url` | `false` |
| No cover | `false` |

If `highlight_video_thumbnail` is empty and `main_video_thumbnail` is present, the main-video thumbnail is selected and the flag remains true. If both video thumbnails are present, the highlight thumbnail wins.

## Component Interaction

The resolver is a policy boundary between release data and visual components. Card builders or renderers provide source fields, then use the normalized result to configure image and video affordances.

```mermaid
sequenceDiagram
    participant Surface as "Release surface"
    participant Resolver as "resolveReleaseCover"
    participant Card as "Product release card"
    Surface->>Resolver: "Pass release image sources"
    Resolver-->>Surface: "Return cover and hasVideoCover"
    Surface->>Card: "Build card props"
    Card->>Card: "Render image or placeholder"
    Card->>Card: "Render Play overlay only for video cover"
```

The utility does not require a network client, framework runtime, storage adapter, or component instance. It is a deterministic, side-effect-free transformation and can therefore be reused in server-rendered, client-rendered, and embedded contexts.

## Behavioral Examples

### Editor-Curated Image Wins

```typescript
const result = resolveReleaseCover({
  featured_image: "/media/release-cover.png",
  highlight_video_thumbnail: "/media/highlight.png",
  main_video_thumbnail: "/media/main-video.png",
  og_image_url: "/media/og.png",
});

// result.cover === "/media/release-cover.png"
// result.hasVideoCover === false
```

The still image wins and the video indicator is suppressed.

### Video Thumbnail Fallback

```typescript
const result = resolveReleaseCover({
  featured_image: "",
  highlight_video_thumbnail: "/media/highlight.png",
  main_video_thumbnail: "/media/main-video.png",
  og_image_url: "/media/og.png",
});

// result.cover === "/media/highlight.png"
// result.hasVideoCover === true
```

The empty featured-image value falls through because the implementation uses truthiness.

### Open Graph Fallback

```typescript
const result = resolveReleaseCover({
  featured_image: null,
  highlight_video_thumbnail: null,
  main_video_thumbnail: null,
  og_image_url: "/media/og.png",
});

// result.cover === "/media/og.png"
// result.hasVideoCover === false
```

The Open Graph image is a still-image fallback, so it does not activate video presentation.

### No Usable Cover

```typescript
const result = resolveReleaseCover({
  featured_image: "",
  highlight_video_thumbnail: null,
  main_video_thumbnail: undefined,
  og_image_url: "",
});

// result.cover === null
// result.hasVideoCover === false
```

The caller should render the product-release entity placeholder in this case.

## Data Flow and Invariants

The module maintains these invariants:

- `cover` is either the first truthy source value or `null`.
- `hasVideoCover` is never true for `featured_image` or `og_image_url`.
- `hasVideoCover` cannot be true when `cover` is `null`.
- An empty string never becomes the returned cover.
- The resolver does not mutate the input object.
- The resolver does not perform URL validation or image loading.

```mermaid
flowchart LR
    Sources["Optional release image fields"] --> Truthiness["Empty values fall through"]
    Truthiness --> Priority["Apply fixed priority"]
    Priority --> Cover["Selected cover or null"]
    Priority --> MediaKind["Still or video classification"]
    Cover --> Presentation["Card image presentation"]
    MediaKind --> Presentation
```

## Integration Guidance

Callers should pass the release image fields directly to `resolveReleaseCover`, then use both result properties when constructing card props:

```typescript
const { cover, hasVideoCover } = resolveReleaseCover(release);

const cardProps = {
  cover,
  hasVideoCover,
};
```

Recommended caller behavior:

- Render the returned `cover` when it is non-null.
- Render the entity placeholder when `cover` is null.
- Show a Play overlay only when `hasVideoCover` is true.
- Do not independently reimplement the fallback chain in another surface.
- Preserve the source field names when adapting release data so the shared policy remains easy to audit.

When adding another fallback source or changing priority, update the resolver and its tests together. The module comment identifies this function as the single source of truth for the cover-image fallback policy.

## Edge Cases and Operational Notes

### Empty Strings

Empty strings are intentionally treated as missing values. This behavior protects image components from receiving an empty source and allows fallback selection to continue.

### Null and Undefined

Both `null` and `undefined` are treated as unavailable because all source expressions are evaluated through truthiness. Callers may therefore pass incomplete objects without pre-normalizing every property.

### Conflicting Media

When a release has both a featured image and video thumbnails, the featured image wins and `hasVideoCover` is false. This is an explicit editorial override.

### Invalid Non-Empty Values

The resolver considers any non-empty string usable. It does not verify URL syntax, media existence, MIME type, or HTTP status. URL and asset validation belong to the data or rendering layer.

### Placeholder Rendering

A null result is not an error. It is the contract that tells the caller to render the release entity placeholder instead of an image.

## Testing Considerations

Tests for this module should cover the policy rather than implementation details. At minimum, verify:

- Each source is selected when all higher-priority sources are absent.
- `featured_image` wins over every fallback.
- `highlight_video_thumbnail` wins over `main_video_thumbnail`.
- Empty strings fall through to the next source.
- `null` and `undefined` values are skipped.
- `og_image_url` produces a non-video result.
- Video thumbnails set `hasVideoCover` to true only when no featured image is active.
- No available source produces `{ cover: null, hasVideoCover: false }`.

Because the function is pure, these cases can be tested with table-driven unit tests and do not require rendering, network access, or browser APIs.

## Maintenance Boundaries

The module owns fallback ordering and active-cover classification. The following responsibilities remain outside it:

- Product release persistence and API retrieval.
- Image optimization, loading, caching, and authentication.
- Card layout, accessibility labels, and placeholder visuals.
- Video playback and navigation behavior.
- URL validation and content-security policy enforcement.

Keeping these boundaries intact allows the same cover decision to be consumed by catalog and chat surfaces without coupling the utility to a particular UI framework or rendering path.
