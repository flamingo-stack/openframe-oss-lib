# Captions Url And Media

The Captions Url And Media module centralizes caption-track URL construction for video entities in the OpenFrame frontend library. It converts subtitle source data or an entity identity into URLs consumed by native video players, including iOS fullscreen playback. The module also supports hosts that expose the captions endpoint through a proxy path rather than the default same-origin route.

The implementation is located in [`captions-url.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/captions-url.ts).

## Responsibilities

The module provides five closely related capabilities:

- Builds a URL for the primary video captions stored in `srt_content`.
- Builds a URL for highlight-reel captions stored in `highlight_srt_content`.
- Adds a content-derived cache-busting query value when subtitle content is available.
- Rebases the default relative route for proxied or embedded hosts.
- Supplies identity-only URLs for consumers that do not hydrate the large SRT fields, such as chat cards.

It also normalizes the difference between chat document types and captions-route entity types for podcast content.

## Module Architecture

The module is intentionally a pure URL-derivation layer. It does not fetch caption content, parse SRT data, manage player state, or determine whether a video is playable. A host supplies endpoint configuration and a caller supplies either subtitle fields or an entity identity.

```mermaid
flowchart TD
    Host["Host Runtime"] --> Endpoints["CaptionsEndpoints"]
    Entity["Video Entity"] --> EntityUrls["getEntityCaptionUrls"]
    Identity["Entity Type and ID"] --> IdentityUrls["getEntityCaptionUrlsById"]
    Endpoints --> Build["buildCaptionsUrl"]
    EntityUrls --> Build
    IdentityUrls --> Resolve["resolveCaptionsBase"]
    Build --> Get["getCaptionsUrl"]
    Get --> Rebase["rebaseCaptionsUrl"]
    Rebase --> Track["Video Track URL"]
    Resolve --> Track
```

### Core Types

#### CaptionsEndpoints

`CaptionsEndpoints` is the endpoint configuration slice required by this module:

- `captionsUrlPrefix?: string` is the plain path base for a captions route.
- An unset prefix selects the same-origin default `/api/captions`.
- A configured prefix is used by embedders or hosts that reverse-proxy the route, such as `/content/api/captions`.
- The prefix is expected to contain the path base only; callers should not include query parameters.

#### CaptionSrtFields

`CaptionSrtFields` describes the minimum entity shape needed to derive URLs from subtitle content:

- `id: string | number` identifies the video entity.
- `srt_content?: string | null` contains the main video subtitles.
- `highlight_srt_content?: string | null` contains highlight-reel subtitles.

The two subtitle fields are optional because many list or hydration responses intentionally omit the potentially large SRT values.

#### EntityCaptionUrls

`EntityCaptionUrls` is the partial result returned for a hydrated entity:

- `captionsUrl?: string` is present when main subtitle content exists.
- `highlightCaptionsUrl?: string` is present when highlight subtitle content exists.

`getEntityCaptionUrlsById` returns `Required<EntityCaptionUrls>` because identity-only callers always receive both route shapes, even when the server later responds with no captions.

## URL Construction

### Default Route

The default route is `/api/captions`. For an entity type of `webinar`, an ID of `42`, and non-empty SRT content, the main URL has this shape:

```text
/api/captions/webinar/42?v=<content-hash>
```

The content hash is not a cryptographic digest. It combines the SRT string length with its first eight characters after whitespace removal:

```text
<length>-<first-eight-non-whitespace-characters>
```

This value is sufficient for the module's cache-busting purpose: regenerated subtitles normally change either their size or their beginning, causing Safari to request a new `<track>` source URL.

### Highlight Variant

Highlight captions use the same route and add `variant=highlight`:

```text
/api/captions/webinar/42?v=<content-hash>&variant=highlight
```

The variant is only emitted when the caller passes `{ variant: 'highlight' }`. The module does not expose arbitrary variants, which keeps the public contract aligned with the two supported SRT columns.

### Empty Content

`getCaptionsUrl` returns `undefined` when `srtContent` is absent, `null`, or an empty string. Consequently, `getEntityCaptionUrls` omits URL properties for missing subtitle columns rather than creating URLs that are known not to contain content.

## Public Functions

### getCaptionsUrl

`getCaptionsUrl(entityType, entityId, srtContent?, options?)` constructs a relative URL using the default `/api/captions` base.

Use it when:

- The caller already operates in a same-origin host.
- Endpoint rebasing is not needed.
- The caller has the subtitle content used to generate a cache-busting value.

The entity type is deliberately a string rather than a closed enum. This allows reverse-proxied hosts to use the discriminator understood by their own captions route.

### rebaseCaptionsUrl

`rebaseCaptionsUrl(endpoints, url)` replaces only URLs beginning with `/api/captions/`.

Its behavior is:

1. Return nullish or unrelated URLs unchanged.
2. Return the original URL when no custom prefix is configured.
3. Replace the default route prefix with `captionsUrlPrefix` while preserving the entity path and query string.

This makes the function safe for server-generated URLs and prevents accidental rewriting of unrelated media URLs.

### buildCaptionsUrl

`buildCaptionsUrl(endpoints, entityType, entityId, srtContent?, options?)` combines `getCaptionsUrl` and `rebaseCaptionsUrl`.

It is the preferred function when a consumer has runtime endpoint configuration. Same-origin hosts get the default relative URL, while embedded hosts receive the proxied path.

### getEntityCaptionUrls

`getEntityCaptionUrls(endpoints, entityType, entity)` is the main convenience API for hydrated video entities. It derives both URLs in one operation:

- Main captions use `entity.srt_content`.
- Highlight captions use `entity.highlight_srt_content` and the highlight variant.
- A null or undefined entity produces an empty object.

Consumers should use this function instead of independently assembling the two track URLs. Centralizing derivation prevents differences in route bases, cache-busting, or variant handling between views.

### getEntityCaptionUrlsById

`getEntityCaptionUrlsById(endpoints, entityType, entityId)` supports lightweight surfaces that know identity but do not carry SRT columns.

It returns:

```text
<base>/<entityType>/<entityId>
<base>/<entityType>/<entityId>?variant=highlight
```

These URLs intentionally have no `v` query value because there is no local subtitle content from which to derive one. The captions route's own cache policy controls freshness. If an entity has no subtitles, the player may perform one silent 404 track request; this is an explicit trade-off for avoiding heavy SRT hydration.

### captionsEntityTypeForDocType

`captionsEntityTypeForDocType(docType)` maps a chat document type to the discriminator expected by the captions route.

All supported video-bearing document types pass through unchanged except `podcast`, which maps to `podcast_episode`. Keeping this alias in one module prevents individual chat cards from implementing inconsistent podcast handling.

## Request and Data Flow

The following flow shows the hydrated-entity path, including cache-busting and host rebasing.

```mermaid
sequenceDiagram
    participant View as "Video View"
    participant Deriver as "getEntityCaptionUrls"
    participant Builder as "buildCaptionsUrl"
    participant Relative as "getCaptionsUrl"
    participant Rebasing as "rebaseCaptionsUrl"
    participant Player as "Video Track"
    View->>Deriver: Provide endpoints, entity type, and entity row
    Deriver->>Builder: Derive main URL from srt_content
    Builder->>Relative: Build relative URL and content hash
    Relative-->>Builder: Return default captions route
    Builder->>Rebasing: Apply host captions prefix
    Rebasing-->>Builder: Return host-resolved URL
    Builder-->>Deriver: Return main track URL
    Deriver->>Builder: Derive highlight URL with variant
    Builder-->>Deriver: Return highlight track URL
    Deriver-->>View: Return EntityCaptionUrls
    View->>Player: Assign selected URL to the subtitle track
```

### Identity-Only Flow

Chat cards and similar lightweight surfaces use identity-only derivation:

```mermaid
flowchart LR
    ChatCard["Chat Card"] --> DocType["Chat Document Type"]
    DocType --> Alias["captionsEntityTypeForDocType"]
    Alias --> Identity["Entity Type and ID"]
    Identity --> ById["getEntityCaptionUrlsById"]
    ById --> MainTrack["Main Track URL"]
    ById --> HighlightTrack["Highlight Track URL"]
    MainTrack --> CaptionRoute["Captions Route"]
    HighlightTrack --> CaptionRoute
```

## Host Integration

### Same-Origin Host

A same-origin host can pass `undefined`, `null`, or an endpoint object without `captionsUrlPrefix`:

```typescript
const urls = getEntityCaptionUrls(runtime?.endpoints, 'webinar', entity)
```

The result uses `/api/captions/...` URLs.

### Proxied Embedder

An embedder should provide the path base used by its reverse proxy:

```typescript
const endpoints = {
  captionsUrlPrefix: '/content/api/captions',
}

const urls = getEntityCaptionUrls(endpoints, 'webinar', entity)
```

The resulting URL begins with `/content/api/captions/...`, while the entity path, cache-busting query, and highlight variant remain unchanged.

### Server-Generated URL Rebase

If a server response already contains a relative default URL, the host can rebase it without reconstructing the entity identity:

```typescript
const resolved = rebaseCaptionsUrl(
  runtime?.endpoints,
  '/api/captions/webinar/42?v=1200-00:00:00',
)
```

Only the known default captions prefix is rewritten. A URL for another media route passes through unchanged.

## Behavioral Invariants

The implementation maintains these invariants:

1. No subtitle content means no content-derived URL from `getCaptionsUrl` or `buildCaptionsUrl`.
2. Main and highlight URLs differ only by their source field and the `variant=highlight` query parameter.
3. A custom endpoint prefix never changes the entity type, entity ID, or existing query string.
4. Non-captions URLs are never rebased.
5. The default same-origin route remains `/api/captions`.
6. Identity-only URLs omit cache-busting because they have no content input.
7. Podcast chat documents use `podcast_episode` at the captions route.
8. Entity URL derivation is side-effect free and does not perform network requests.

## Error and Edge-Case Handling

- A null entity passed to `getEntityCaptionUrls` produces `{}`.
- Null, undefined, and empty subtitle strings are treated as unavailable.
- Numeric and string entity IDs are both supported and interpolated into the route.
- An empty custom prefix is treated as unset because endpoint resolution uses a fallback to the default route.
- A URL that does not start with `/api/captions/` is returned unchanged by `rebaseCaptionsUrl`.
- The content hash uses the source string as provided; callers should pass the exact subtitle content associated with the entity version they want to cache-bust.

## Usage Guidance

Use `getEntityCaptionUrls` for fully hydrated video entities such as releases, onboarding guides, webinars, or podcast episodes. Use `getEntityCaptionUrlsById` when the payload intentionally excludes SRT fields, especially in chat card hydration. Use `buildCaptionsUrl` for a single URL when endpoint-aware behavior is needed, and use `getCaptionsUrl` only when the default route is sufficient.

Do not manually concatenate the two caption URLs in view code. Manual construction can omit the highlight query, bypass a host's proxy prefix, or lose the cache-busting behavior required by iOS Safari.

## Scope and Dependencies

The module has no runtime dependency on a media player, HTTP client, storage layer, or backend SDK. Its dependencies are limited to:

- A host-provided `CaptionsEndpoints` object, when a custom route base is required.
- A video entity's identity and optional SRT fields.
- A captions server route that understands the generated entity path and optional highlight variant.
- A consumer that assigns the returned URL to a subtitle track or passes it to a media component.

The module therefore sits between entity data and frontend media presentation rather than owning either side.

## Maintenance Considerations

When changing this module, preserve compatibility for both same-origin and proxied hosts. In particular:

- Keep `/api/captions` as the default route unless the server contract changes everywhere.
- Treat changes to the cache-busting scheme as a browser-cache behavior change, especially for iOS Safari.
- Update the entity-type alias when a new document type differs from its captions-route discriminator.
- Keep `getEntityCaptionUrlsById` free of content hashing unless its callers begin supplying a reliable content version.
- Keep endpoint rebasing limited to the captions route so unrelated media URLs remain opaque.
