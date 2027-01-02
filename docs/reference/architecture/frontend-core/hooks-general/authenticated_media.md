# Authenticated Media

Authenticated Media is the frontend media-access layer for protected images, generic browser assets, and AI-agent identity icons. It converts authenticated responses into browser-safe object URLs, shares work between consumers, retries only when the failure can plausibly be resolved, and exposes deterministic fallbacks for media that cannot be loaded.

The module is part of `frontend-core`, under the `hooks-general` area. Its core components are implemented in four hook files:

- [`use-authed-asset-src.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-authed-asset-src.ts) provides the current generic authenticated-asset store and hooks.
- [`use-agent-identities.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-agent-identities.ts) retrieves and caches server-defined AI-agent identities.
- [`use-authenticated-image.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-authenticated-image.ts) provides the single-image compatibility path.
- [`use-batch-images.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-batch-images.ts) provides batch image retrieval with shared configuration.
- [`use-image-fallback.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-image-fallback.ts) provides URL-keyed fallback selection.

## Purpose And Scope

Authenticated Media solves the browser boundary between protected media endpoints and native media elements. An image element, track element, font loader, or poster request cannot reliably add a bearer `Authorization` header. The module therefore chooses between two loading strategies:

1. **Native loading** for URLs that can be requested directly, such as cookie-authenticated web assets.
2. **Authenticated fetching** for bearer-mode assets. The response is converted to a blob object URL, which can then be assigned to a media element without exposing the credential to the element itself.

The module also supports embedded hosts and native shells. A host can resolve a backend-relative URL to its gateway URL, register an authentication adapter, report credential changes, and clear cached blobs at session end.

## Architecture Overview

The module contains two generations of image functionality that share the same goal but have different operating models. `useAuthedAsset` is the general-purpose path and is suitable for any native asset URL. `useAuthenticatedImage` and `useBatchImages` are configuration-driven image helpers retained for consumers that explicitly construct tenant API URLs and optionally read a development bearer token from local storage.

```mermaid
flowchart LR
    Consumer["React Consumer"] --> Decision["Resolve Asset And Select Load Mode"]
    Decision --> Native["Native Browser Request"]
    Decision --> Store["Authenticated Asset Store"]
    Store --> Fetch["Authenticated Fetch"]
    Fetch --> Blob["Blob Object URL"]
    Blob --> Consumer
    Native --> Consumer
    Identities["AI Agent Identity Query"] --> Fetch
    Fallback["Image Fallback Hook"] --> Consumer
    Host["Embedded Host Adapter"] --> Decision
    Host --> Store
```

### Main Responsibilities

| Responsibility | Primary API | Behavior |
| --- | --- | --- |
| Resolve and load protected assets | `useAuthedAsset`, `useAuthedAssetSrc` | Resolves host URLs, selects native or bearer mode, deduplicates requests, and returns status. |
| Invalidate session-bound media | `clearAuthedAssetCache` | Revokes cached object URLs, fences in-flight work, and returns mounted consumers to `pending`. |
| Load AI-agent identity icons | `useAgentIdentities` | Fetches `/api/ai-agents`, normalizes icons by slug, and shares the result through React Query. |
| Load one image with tenant configuration | `useAuthenticatedImage` | Builds an API URL, sends cookies and optional development bearer credentials, and caches the resulting blob. |
| Load many images | `batchFetchAuthenticatedImages`, `useBatchImages` | Deduplicates input URLs and fetches them concurrently. |
| Select a fallback image | `useImageFallback` | Chooses the first candidate that has not failed and records failures by URL. |

## Generic Authenticated Asset Flow

`useAuthedAsset` is backed by one module-level `Map` keyed by the resolved URL. All mounted consumers of the same URL observe the same entry, including consumers that are memoized or rendered at different times. A `useSyncExternalStore` snapshot makes state changes visible to React without reading a mutable map directly during render.

```mermaid
flowchart TD
    Input["Source URL"] --> Resolve["resolveAssetUrl"]
    Resolve --> Mode{{"Bearer Mode?"}}
    Mode -->|"No"| Native["Return Native URL"]
    Mode -->|"Yes"| Lookup["Look Up URL Entry"]
    Lookup --> State{{"Entry State"}}
    State -->|"Idle"| Wait["Pending And Acquire Reference"]
    State -->|"Loading"| Loading["Pending Or Failed During Retry"]
    State -->|"Ready"| Ready["Return Blob URL"]
    State -->|"Failed"| Failed["Return Failed Status"]
    Wait --> Credential["Credential Or Consumer Trigger"]
    Credential --> Request["embedAuthedFetch"]
    Request --> Response{{"Valid Non-HTML Response?"}}
    Response -->|"Yes"| ReadyState["Create Object URL And Cache"]
    Response -->|"No"| Failure["Classify Failure"]
    ReadyState --> Ready
    Failure --> Failed
```

### `AuthedAsset` Contract

`useAuthedAsset(src, accept)` returns an `AuthedAsset` object:

- `src` is the value to draw. It is the resolved source for native mode, a blob URL for ready bearer-mode media, and `undefined` while pending or failed.
- `url` is the resolved URL used as the cache key. It is useful for diagnostics and for associating fallback behavior with a request.
- `status` is `native`, `pending`, `ready`, or `failed`.

`useAuthedAssetSrc` is the convenience wrapper that returns only the drawable `src`.

The `accept` argument defaults to `*/*`. Consumers should narrow it to the expected resource, such as `image/*` for an image or `text/vtt` for a caption track. The value is passed to the authenticated GET request.

### URL Resolution And Load Modes

`resolveAssetUrl` determines where an asset lives. The host can route a path to a gateway or another backend rather than assuming that the page origin serves it. `assetLoadMode` then determines whether the resolved URL is native or bearer mode:

- Native mode returns the URL unchanged and lets the browser perform the request.
- Bearer mode uses `embedAuthedFetch`, which supplies authentication, applies the host's cross-origin guard, and handles the fetch adapter's refresh behavior.

A successful bearer response must not be an HTML document. A `2xx` HTML response commonly indicates that a shell returned its single-page application entry point for an unknown asset path, so the implementation classifies it as a failed asset response rather than creating a misleading image blob.

### Reference Counting And Object-URL Lifetime

Each bearer-mode entry tracks mounted consumers. The first consumer starts or retries work; additional consumers join the existing entry. When the last consumer releases the entry, a ready blob remains available for `60` seconds. A remount during that window reuses it. After the delay, the object URL is revoked and the entry is removed.

This combines request deduplication with bounded memory use:

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Loading: "consumer joins"
    Loading --> Ready: "valid response"
    Loading --> Failed: "request fails"
    Failed --> Loading: "eligible trigger"
    Ready --> Ready: "consumer joins"
    Ready --> Idle: "session cache cleared"
    Ready --> Released: "last consumer leaves"
    Released --> Ready: "consumer remounts before expiry"
    Released --> [*]: "release delay expires"
    Idle --> [*]: "no consumers and cleanup"
```

### Retry Classification

Retries are deliberately tied to causes rather than applied to every error:

- A network failure, offline request, or refused redirect is retryable when the browser comes online or a credential becomes available.
- A `401` that was not resolved by the fetch adapter can retry when the host reports a new credential.
- A `401` received after the adapter already refreshed and retried is not repeatedly retried on every credential rotation. Doing so could rotate a session indefinitely.
- Other HTTP failures are retried only when a new consumer mounts after all previous consumers have released the entry.

The entry remains `failed` while an eligible retry is running. This lets a caller render its fallback immediately instead of treating every retry as a fresh loading state.

### Session Invalidation

`clearAuthedAssetCache()` is intended for logout, forced re-login, or another session boundary. It:

1. Increments a cache generation so results from older in-flight requests cannot be cached.
2. Revokes every ready blob URL.
3. Removes entries without mounted consumers.
4. Resets mounted entries to `idle`, which is exposed as `pending`.
5. Does not immediately start a request, allowing the host to drop the old credential before the next fetch.

If an old request completes after the clear, its blob URL is revoked instead of being installed in the new session's cache.

## AI-Agent Identity Retrieval

`useAgentIdentities(endpoint, enabled)` reads the server's agent identity endpoint, which defaults to `/api/ai-agents`. The expected response contains an `agents` array. Entries with both a slug and an icon are normalized into a read-only map keyed by slug. If the server supplies an agent name, it is copied onto the icon as `agentName`.

An `AgentIdentityIcon` may contain:

- `name`, a library glyph name.
- `url`, an uploaded image URL.
- `props`, glyph or rendering properties.
- `accent`, the server-provided accent color.
- `agentName`, the identity's display name.

React Query provides one request per endpoint and retains a successful response for the page lifetime with infinite stale and garbage-collection times. The hook is enabled by default but can be held until an embedded host has established its session.

```mermaid
sequenceDiagram
    participant View as "React View"
    participant Query as "React Query"
    participant Hook as "useAgentIdentities"
    participant Host as "Embedded Host"
    participant API as "Identity API"

    View->>Query: "Subscribe with endpoint and enabled"
    Query->>Hook: "Run query function"
    Hook->>Host: "Observe credential source"
    Hook->>API: "GET /api/ai-agents"
    API-->>Hook: "Agents and icons"
    Hook-->>Query: "Map icons by slug"
    Query-->>View: "Shared identity map"
    Host-->>Hook: "Report credential change"
    Hook->>Query: "Refetch when failure is credential-related"
```

Identity failures are classified as transient, stale, unauthorized, or final:

- Transient failures include network errors and retryable server statuses. They receive three timed retries with delays of `2` seconds, `6` seconds, and `18` seconds.
- Stale means the request was sent before the host registered an adapter or reported a newer credential. It receives a timed retry so the newer credential can be used.
- Unauthorized waits for a new credential report and is not retried on a timer.
- Final failures include unsupported responses, host refusal, and a `401` that already followed refresh. They are not retried merely because another credential event occurred.

Window-focus and reconnect refetches are allowed only for transient failures. A later caller can cause a failed, not-yet-cached query to be requested again according to React Query's normal observer behavior. Failures are logged because an agent without a loaded identity is rendered as an empty mark.

## Configuration-Driven Image Helpers

### Single Image Retrieval

`useAuthenticatedImage` accepts an image URL, an optional `refreshKey`, and an optional `AuthenticatedImageConfig`. Relative URLs are normalized using `tenantHostUrl`:

- `/api/...` is appended directly to the tenant host.
- Other root-relative paths receive an `/api` prefix.
- Bare paths receive `/api/`.
- Absolute HTTP and HTTPS URLs are used unchanged.

The request includes cookies through `credentials: 'include'` and sends an `Accept: image/*` header. In development mode, it reads the configured local-storage key, defaulting to `of_access_token`, and adds a bearer header when a token is present.

The hook returns `imageUrl`, `isLoading`, and `error`. Its global cache is keyed by the full URL plus an optional version query parameter. Identical requests are deduplicated through `pendingRequests`, while completed blobs are reference-counted and periodically cleaned up. A normal request receives a timestamp cache buster; a supplied `refreshKey` is used as the stable version key instead.

The hook derives loading and error state from the current cache key. Consequently, a stale result from an earlier URL or refresh key does not become the result for the newly requested image. A previously resolved image can remain visible while a new refresh key is loading.

### Batch Image Retrieval

`batchFetchAuthenticatedImages` applies the same URL construction, cookie credentials, optional development bearer token, image `Accept` header, and blob conversion as the single-image helper. It launches one promise per unique input and returns a map from each original URL to its blob URL or `undefined` on failure.

`useBatchImages` adds React integration:

- It removes null, undefined, and duplicate URLs.
- It remembers URLs already requested during the hook's lifetime.
- It merges newly fetched results into the existing map.
- It revokes the latest set of blob URLs on unmount.
- It does not wipe the map merely because the current input list is temporarily empty.

These helpers are appropriate when a consumer already uses tenant-host configuration. New code that must support arbitrary authenticated assets, embedded host URL resolution, credential events, or session fencing should use `useAuthedAsset` instead.

## Image Fallback Selection

`useImageFallback(...candidates)` is independent of fetching. It receives an ordered list of candidate URLs and returns:

- `src`, the first truthy candidate that has not failed, or `null` when no candidate remains.
- `onError`, a callback for the rendered image's error event.

Failures are stored as a set of URL strings. A changed candidate is therefore naturally eligible without a reset effect, while a failed URL is not immediately retried in an error loop. The caller decides what to render when `src` is null, such as initials, a placeholder, or no image.

```mermaid
flowchart TD
    Candidates["Ordered Image Candidates"] --> Select["Find First Candidate Not In Failed Set"]
    Select --> Picture["Render Selected Picture"]
    Picture --> Error{{"Load Error?"}}
    Error -->|"No"| Keep["Keep Current Candidate"]
    Error -->|"Yes"| Record["Add URL To Failed Set"]
    Record --> Select
    Select --> Empty{{"Candidate Available?"}}
    Empty -->|"No"| Placeholder["Render Caller Fallback"]
```

## Security And Lifecycle Considerations

- Bearer credentials are used by the authenticated fetch layer, not placed in native media element URLs.
- Object URLs are revoked when entries expire, when the session cache is cleared, or when an obsolete in-flight result loses its generation race.
- `clearAuthedAssetCache` should be part of the host's logout sequence so a later identity cannot reuse blobs fetched under the previous identity.
- The generic path treats the host adapter and origin guard as authoritative. A refused request is surfaced as a failed asset rather than bypassing the guard.
- Development bearer-token support in the configuration-driven helpers reads from local storage only when development mode is explicitly enabled.
- The identity hook avoids repeatedly retrying a credential-refreshed `401`; this prevents a failed identity request from causing an authentication rotation loop.

## Component Interaction Summary

```mermaid
flowchart TD
    App["Frontend Application"] --> Generic["useAuthedAsset"]
    App --> Identity["useAgentIdentities"]
    App --> Single["useAuthenticatedImage"]
    App --> Batch["useBatchImages"]
    App --> Fallback["useImageFallback"]
    Generic --> Adapter["embed-authed-fetch Adapter"]
    Identity --> Adapter
    Single --> Cookies["Cookie Credentials"]
    Single --> DevToken["Optional Development Bearer Token"]
    Batch --> Cookies
    Batch --> DevToken
    Generic --> ObjectUrls["Blob Object URLs"]
    Single --> ObjectUrls
    Batch --> ObjectUrls
    Fallback --> Media["Image Or Avatar Surface"]
    ObjectUrls --> Media
```

## Operational Guidance

1. Configure the embedded authentication adapter before enabling identity or asset reads.
2. Pass a specific `Accept` value when using `useAuthedAsset` for a known media type.
3. Render a fallback for both `pending` and `failed` states; `src` is intentionally absent in both cases.
4. Use a content version or `refreshKey` when a backend reuses the same image path for new content.
5. Call `clearAuthedAssetCache` when ending a session.
6. Avoid creating a new configuration object as a reason to refetch; the configuration-driven hooks derive their effect dependencies from the primitive request values.
7. Keep the fallback candidate list ordered from most specific to least specific, and attach `onError` to the rendered image.

## Source Components

- [`use-agent-identities.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-agent-identities.ts)
- [`use-authed-asset-src.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-authed-asset-src.ts)
- [`use-authenticated-image.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-authenticated-image.ts)
- [`use-batch-images.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-batch-images.ts)
- [`use-image-fallback.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-image-fallback.ts)
