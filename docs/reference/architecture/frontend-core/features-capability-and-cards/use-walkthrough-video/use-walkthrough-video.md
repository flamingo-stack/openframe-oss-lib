# Use Walkthrough Video

The Use Walkthrough Video module provides the client-side read hook for retrieving and preparing a platform-specific walkthrough video. It is the single client-side data boundary for client-only embedders: it fetches the public endpoint, caches the raw walkthrough record with React Query, converts missing resources into a deliberate `null` value, and resolves caption URLs for the current host.

The module is intentionally separate from server-rendered consumers. SSR hosts such as the hub resolve the video on the server and pass it directly to the walkthrough-video widget. Client-only embedders use `useWalkthroughVideo` instead.

## Responsibilities

The hook coordinates four concerns:

- **Remote retrieval:** Fetches the configured public GET endpoint and unwraps its raw `{ walkthroughVideo }` response.
- **Query lifecycle:** Uses TanStack React Query for keyed caching, loading state, stale-time behavior, retries, and error propagation.
- **Loading-scope coordination:** Suppresses fetching while the surrounding loading scope is active.
- **Caption URL adaptation:** Rewrites relative caption URLs per observer, either with an explicit transform or through the runtime caption base supplied by `useCaptions`.

It does not render UI, persist dismissal state, select a platform, or mutate the cached video record.

## Architecture Overview

```mermaid
flowchart LR
    Embedder["Client-only embedder"] --> Hook["useWalkthroughVideo"]
    Hook --> Scope["Loading scope"]
    Hook --> Query["TanStack React Query"]
    Query --> Endpoint["Public walkthrough endpoint"]
    Hook --> Captions["useCaptions"]
    Captions --> Runtime["Chat runtime caption base"]
    Query --> Select["Per-observer URL selection"]
    Select --> Result["UseWalkthroughVideoResult"]
    Result --> Widget["Walkthrough video widget"]
```

The endpoint and the endpoint string together define the React Query cache identity. Caption URL rewriting happens after retrieval in the observer's `select` function, so a consumer-specific proxy URL never replaces the raw URL in shared cache data.

## Public API

### UseWalkthroughVideoOptions

`UseWalkthroughVideoOptions` configures one hook instance.

| Property | Type | Purpose |
| --- | --- | --- |
| `endpoint` | `string` | Absolute or proxied URL for the public GET route. It is required and forms part of the query key. |
| `initialData` | `WalkthroughVideoData \| null` | Optional SSR or preloaded seed used to avoid a loading flash. A `null` value is treated as no seed. |
| `enabled` | `boolean \| undefined` | Optional caller-controlled fetch switch. It defaults to `true` and is additionally disabled inside a loading scope. |
| `transformCaptionsUrl` | `(relativeUrl: string) => string \| undefined` | Optional explicit rewrite for relative `/api/captions/...` paths, useful when an embedder has a content proxy outside a runtime provider. |

### UseWalkthroughVideoResult

The hook returns `UseWalkthroughVideoResult`:

| Property | Type | Meaning |
| --- | --- | --- |
| `video` | `WalkthroughVideoData \| null` | The selected walkthrough record, or `null` when no video is available. |
| `isLoading` | `boolean` | The React Query loading state for this observer. |

The returned `video` is normalized at the result boundary. Internally, React Query may hold `undefined` before data is available, but consumers receive `null` instead.

## Walkthrough Video Data

The hook consumes `WalkthroughVideoData` from the walkthrough-video feature. Its fields describe both playback sources and presentation metadata:

| Field | Type | Description |
| --- | --- | --- |
| `id` | `string \| number \| undefined` | Video row identifier. The walkthrough widget can use it to distinguish a newly published video from a previously dismissed one. |
| `mainVideoUrl` | `string \| null \| undefined` | Primary hosted video URL. |
| `youtubeUrl` | `string \| null \| undefined` | Optional YouTube playback URL. |
| `posterUrl` | `string \| null \| undefined` | Optional poster image URL. |
| `captionsUrl` | `string \| null \| undefined` | Caption track URL, normally a relative `/api/captions/...` path. |
| `title` | `string \| null \| undefined` | Display title for the walkthrough. |
| `presenterAvatarUrl` | `string \| null \| undefined` | Optional presenter avatar URL. |
| `position` | `'left' \| 'right' \| null \| undefined` | Collapsed-card placement. The widget treats only `right` as right-aligned; absent or other values mean left-aligned. |

The hook does not validate, fill, or otherwise reshape these fields beyond the caption URL transformation.

## Request And Cache Flow

```mermaid
sequenceDiagram
    participant Consumer as Client embedder
    participant Hook as useWalkthroughVideo
    participant Scope as Loading scope
    participant Query as React Query
    participant API as Public endpoint
    participant Captions as Caption runtime

    Consumer->>Hook: Provide endpoint and options
    Hook->>Scope: Read current scope state
    Hook->>Query: Build key and enabled state
    alt Scope is active or caller disabled the hook
        Query-->>Hook: Do not fetch
    else Fetch is enabled
        Query->>API: GET endpoint
        alt Endpoint returns 404
            API-->>Query: Missing resource
            Query-->>Hook: Cache null
        else Endpoint returns another failure
            API-->>Query: Non-OK response
            Query-->>Hook: Throw request error and allow retry
        else Endpoint returns success
            API-->>Query: Raw walkthroughVideo body
            Query->>Captions: Rebase relative captions URL
            Captions-->>Query: Observer-specific URL
            Query-->>Hook: Selected video
        end
    end
    Hook-->>Consumer: video and isLoading
```

### Query Key

Each query uses:

```text
['walkthrough-video', endpoint]
```

This means two endpoint strings create separate cache entries, while observers using the same endpoint can share the fetched raw record. The configured stale time is five minutes.

### Initial Data

`initialData` is passed to React Query after converting `null` to `undefined`. This distinction is important because React Query considers `null` a successful cached value. Treating `null` as absent prevents an embedder that uses `initialData={null}` to mean “no seed” from suppressing a network request for the entire stale-time window.

When a real `WalkthroughVideoData` seed is supplied, the `select` transform also applies to it. This keeps server-provided data consistent with data fetched in the browser.

## Response And Error Semantics

The public route returns the raw response shape:

```json
{
  "walkthroughVideo": {
    "id": "video-42",
    "mainVideoUrl": "https://media.example.test/walkthrough.mp4",
    "captionsUrl": "/api/captions/video-42.vtt",
    "title": "Getting Started"
  }
}
```

The hook applies these rules:

1. A `404` becomes `null`. This supports embedders whose proxy represents a missing walkthrough as not found.
2. Any other non-OK response throws an error containing the HTTP status. It is not converted into “no video,” allowing React Query retry and error handling to work correctly.
3. A successful response reads `body.walkthroughVideo`. Missing or falsy `walkthroughVideo` becomes `null`.
4. The endpoint is expected to return the raw body, not a `{ success, data }` wrapper.

The hub route convention is `200` with `walkthroughVideo: null` when a platform has no walkthrough. The retained `404` branch makes the hook tolerant of client proxies with a different missing-resource convention.

## Caption URL Resolution

Caption URLs are designed to be relative so the same video record can be consumed by different hosts. The hook resolves them only when a video has a truthy `captionsUrl`.

```mermaid
flowchart TD
    Start["Video returned"] --> HasCaption{{"Has captions URL?"}}
    HasCaption -->|"No"| Keep["Return video unchanged"]
    HasCaption -->|"Yes"| Relative{{"URL starts with slash?"}}
    Relative -->|"No"| RuntimeBase["Rebase with useCaptions runtime"]
    Relative -->|"Yes"| Override{{"Explicit transform supplied?"}}
    Override -->|"Yes"| Transform["Apply transformCaptionsUrl"]
    Override -->|"No"| RuntimeBase
    RuntimeBase --> SameOrigin{{"URL changed?"}}
    SameOrigin -->|"No"| Keep
    SameOrigin -->|"Yes"| Rebased["Return copied video with rebased URL"]
    Transform --> Rewritten["Return copied video with transformed URL"]
```

The precedence is:

1. If `captionsUrl` is absent, null, or empty, return the video unchanged.
2. If an explicit `transformCaptionsUrl` exists and the URL is relative, use that transform.
3. Otherwise call `captions.rebase` from `useCaptions`.
4. If rebasing produces the same URL, return the existing video value. If it changes the URL, return a shallow copy with only `captionsUrl` replaced.

Same-origin hosts normally leave the runtime caption prefix unset, so rebasing is a no-op. Hosts outside a runtime provider can provide `transformCaptionsUrl`, for example to add a `/content` proxy prefix.

## Immutability And Observer Isolation

The query function stores the raw video in the shared cache. Caption rewriting is deliberately implemented in `select`, not in `queryFn`:

- The cached record remains independent of a particular host or observer.
- One embedder cannot cause another observer of the same endpoint to inherit its proxy-specific caption URL.
- `initialData` receives the same presentation-level transformation as fetched data.
- The original object is not mutated. A shallow copy is created only when the caption URL changes.

This separation is especially important when the same endpoint is rendered in multiple embedding environments.

## Loading Scope Behavior

The hook reads `useLoadingScope`. Its effective query setting is:

```text
enabled = callerEnabled && !inLoadingScope
```

The default caller setting is enabled. When a loading scope is active, the hook performs no fetch even if the caller did not explicitly disable it. This prevents the walkthrough request from competing with a larger coordinated loading experience.

The loading scope affects query execution, not the shape of the returned result. Consumers should use `isLoading` together with their normal empty, error, and widget rendering decisions.

## Integration Boundary

The module sits between host-specific runtime wiring and the reusable walkthrough UI:

```mermaid
flowchart LR
    Host["Client host"] --> Options["Endpoint and hook options"]
    Options --> UseHook["useWalkthroughVideo"]
    Runtime["ChatRuntime endpoints"] --> UseCaptions["useCaptions"]
    UseCaptions --> UseHook
    UseHook --> Data["Video data with host-ready captions URL"]
    Data --> Walkthrough["Walkthrough video feature"]
    Walkthrough --> Playback["Video playback and caption tracks"]
```

The hook expects the host to supply the endpoint. It does not construct platform routes, authenticate the request, or infer a proxy base. Runtime caption configuration is obtained through the existing caption API, keeping host wiring in the runtime layer rather than duplicating it in each consumer.

## Usage Pattern

A client component can use the hook as follows:

```tsx
'use client';

import { useWalkthroughVideo } from './use-walkthrough-video';

export function WalkthroughVideoContainer() {
  const { video, isLoading } = useWalkthroughVideo({
    endpoint: '/api/platform/walkthrough-video',
  });

  if (isLoading) return null;
  if (!video) return null;

  return <WalkthroughVideoWidget video={video} />;
}
```

The endpoint shown is illustrative: the hook accepts a caller-provided URL and does not prescribe a route name. Consumers should use the route exposed by their host or proxy.

## Operational Considerations

### Cache Freshness

The five-minute stale time reduces repeated requests while allowing a newly published or replaced walkthrough to appear without a page reload after the cache becomes stale. The cache key includes the complete endpoint string, so query parameters or proxy variations intentionally create distinct entries.

### Missing Video

A missing video is a normal state, not an exception. The route may communicate it as a successful response containing `null`, while a proxy may communicate it as `404`; both result in `video: null`.

### Network Failures

Transport failures and non-404 HTTP failures remain errors. They are not silently converted to an empty state. This preserves retry behavior and lets a host display an appropriate failure treatment if it observes the underlying query error through its surrounding query infrastructure.

### Server-Rendered Hosts

SSR hosts should resolve the video on the server and pass the record directly to the walkthrough widget. They do not need this hook merely to reuse the walkthrough presentation. The hook is intended for client-only embedders and for cases where the browser owns the read lifecycle.

## Source Components

- `UseWalkthroughVideoOptions` defines the endpoint, seed, enablement, and caption transformation inputs.
- `UseWalkthroughVideoResult` defines the stable `{ video, isLoading }` output.
- `useWalkthroughVideo` implements fetching, caching, response handling, loading-scope gating, and observer-level selection.
- `CaptionsApi` supplies the `rebase` operation used for runtime caption URL resolution.
- `WalkthroughVideoData` defines the video record consumed and returned by the hook.

The implementation is in [`use-walkthrough-video.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/use-walkthrough-video.ts).
