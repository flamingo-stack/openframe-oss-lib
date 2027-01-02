# Use Video Warmup

The Use Video Warmup module provides React hooks for reducing the delay between a user selecting a video and seeing its first frame. It preconnects to the origins used by video playback on every render and, when a video container approaches the viewport, optionally preloads Supabase-hosted video bytes at low priority.

The module is part of the Frontend Core library. It is intentionally focused on network preparation rather than playback: Mux HLS and YouTube playback continue to be initialized by their respective players, while Supabase-hosted MP4 files can benefit from an explicit preload hint.

## Purpose and Scope

Use Video Warmup solves two related problems:

- Establishing TCP and TLS connections to known video origins before playback begins.
- Fetching a Supabase-hosted video before the user clicks, but only when the video is close to the viewport and the browser is not using Save-Data.

The module does not render a player, inspect playback state, or control media controls. Its main consumer-facing result is a callback ref and an `isNear` visibility signal.

## Architecture Overview

The module has three layers:

1. **Origin resolution** obtains the Supabase Storage origin from an explicit option or from the chat runtime.
2. **Origin preconnection** invokes React DOM resource hints for Supabase Storage, Mux Stream, and Mux Image.
3. **Viewport-gated preloading** observes the consumer's container and injects a low-priority video preload link only for an eligible Supabase URL.

```mermaid
flowchart TD
    Consumer["Video-aware consumer"] --> Warmup["useVideoWarmup"]
    Consumer --> OriginOnly["useVideoOriginPreconnect"]
    Warmup --> Runtime["Chat runtime endpoints"]
    Warmup --> Viewport["Near-viewport observer"]
    Warmup --> Preconnect["React DOM preconnect"]
    Warmup --> Gate["Preload eligibility gate"]
    OriginOnly --> Runtime
    OriginOnly --> Preconnect
    Runtime --> Origin["Supabase Storage origin"]
    Preconnect --> MuxStream["Mux Stream origin"]
    Preconnect --> MuxImage["Mux Image origin"]
    Preconnect --> Origin
    Gate -->|"eligible Supabase MP4"| Link["Low-priority video preload link"]
    Gate -->|"Mux, YouTube, Save-Data, or invalid input"| Skip["No preload"]
```

## Public API

### `useVideoWarmup`

```typescript
function useVideoWarmup<T extends Element = HTMLDivElement>(
  options?: UseVideoWarmupOptions,
): UseVideoWarmupResult<T>
```

The full hook combines origin preconnection, near-viewport observation, and conditional preload injection. The generic element type allows the callback ref to be attached to a container other than a `HTMLDivElement`.

### `UseVideoWarmupOptions`

```typescript
interface UseVideoWarmupOptions {
  videoUrl?: string | null
  supabaseStorageOrigin?: string
  nearMargin?: string
}
```

| Option | Default | Description |
| --- | --- | --- |
| `videoUrl` | `undefined` | The effective video URL rendered by the page. A missing value disables the preload step while leaving preconnect behavior active. |
| `supabaseStorageOrigin` | Runtime value | The deployment-specific Supabase Storage origin. If omitted, the hook reads `ChatRuntime.endpoints.supabaseStorageOrigin`. |
| `nearMargin` | `1000px` | The root margin used by the near-viewport observer. A larger margin starts preparation farther before the element enters the viewport. |

### `UseVideoWarmupResult`

```typescript
interface UseVideoWarmupResult<T extends Element = HTMLDivElement> {
  ref: (node: T | null) => void
  isNear: boolean
}
```

- `ref` is the callback ref to attach to the video container or another element representing the video section.
- `isNear` reports whether the observed element is within the configured viewport margin. The hook uses this value as the first preload gate.

### `useVideoOriginPreconnect`

```typescript
function useVideoOriginPreconnect(options?: {
  supabaseStorageOrigin?: string
}): void
```

This preconnect-only variant is intended for consumers that cannot attach a ref to the element that eventually renders the player. It avoids setting up an unused viewport observer and preload effect while retaining origin warmup.

The explicit `supabaseStorageOrigin` option takes precedence over the runtime value. If neither exists, the hook still preconnects to the two hardcoded Mux origins.

### `saveDataEnabled`

```typescript
function saveDataEnabled(): boolean
```

This helper returns `true` only when `navigator.connection.saveData` is explicitly `true`. It returns `false` during server-side rendering and when the browser does not expose the Network Information API.

## Origin Resolution

Mux origins are stable public CDN hostnames and are imported from the module's Mux origin constants. Supabase Storage is deployment-specific, so the module does not hardcode it. Resolution follows this precedence order:

```mermaid
flowchart TD
    Explicit["Explicit supabaseStorageOrigin"] --> Decision{{"Explicit origin set?"}}
    Runtime["Chat runtime endpoint"] --> Decision
    Missing["No Supabase origin"]
    Decision -->|"Yes"| Resolved["Resolved Supabase origin"]
    Decision -->|"No"| RuntimeValue["Runtime endpoint value"]
    RuntimeValue -->|"Present"| Resolved
    RuntimeValue -->|"Absent"| Missing
```

The resolved origin is used for both the Supabase preconnect and the preload origin comparison. Without a resolved Supabase origin, the module cannot safely determine whether a URL belongs to the deployment's storage service, so it skips the preload step.

## Preconnect Behavior

Both hooks call `ReactDOM.preconnect` during rendering:

- Mux Stream is preconnected with `crossOrigin: 'anonymous'`.
- Mux Image is preconnected with `crossOrigin: 'anonymous'`.
- Supabase Storage is preconnected with the same option when an origin is available.

React 19 deduplicates identical preconnect hints, so repeated calls across renders are intentional. The implementation catches preconnect failures. In non-production environments it logs a warning with the `[useVideoOriginPreconnect]` prefix; production suppresses that diagnostic.

The preconnect-only hook is useful when a page delegates player rendering to another component. The full hook should be used when the consumer owns a stable container ref and wants viewport-gated preloading as well.

## Preload Eligibility

The preload effect runs only when all of the following conditions are true:

1. The observed element is near the viewport.
2. `videoUrl` is present.
3. A Supabase Storage origin has been resolved.
4. Save-Data is not enabled.
5. The URL parses successfully.
6. The URL origin exactly matches the resolved Supabase Storage origin.

The origin check intentionally excludes Mux HLS and YouTube URLs. Mux warms through its manifest request when the Mux player mounts, and YouTube has its own origin and player initialization behavior. Preloading those URLs here would add work without providing the intended benefit.

```mermaid
flowchart TD
    Start["Effect evaluates"] --> Near{{"Near viewport?"}}
    Near -->|"No"| Stop["Skip preload"]
    Near -->|"Yes"| HasUrl{{"Video URL and origin configured?"}}
    HasUrl -->|"No"| Stop
    HasUrl -->|"Yes"| SaveData{{"Save-Data enabled?"}}
    SaveData -->|"Yes"| Stop
    SaveData -->|"No"| Parse["Parse video URL"]
    Parse --> Valid{{"URL valid?"}}
    Valid -->|"No"| Stop
    Valid -->|"Yes"| Match{{"URL origin matches Supabase origin?"}}
    Match -->|"No"| Stop
    Match -->|"Yes"| Inject["Append low-priority video preload"]
    Inject --> Cleanup["Remove link on cleanup"]
```

When eligible, the hook creates a link with these properties:

```typescript
const link = document.createElement('link')
link.rel = 'preload'
link.as = 'video'
link.href = videoUrl
link.crossOrigin = 'anonymous'
link.fetchPriority = 'low'
```

`fetchPriority` is assigned only when the property exists on the browser's link element. The low priority is deliberate: warmup should improve click-to-first-frame latency without competing aggressively with the page's Largest Contentful Paint image or other first-render resources.

## Lifecycle and Cleanup

The full hook's lifecycle is driven by React effects and the near-viewport observer:

1. Render-time logic resolves the Supabase origin and requests origin preconnects.
2. The near-viewport hook supplies the callback ref and `isNear` state.
3. When the effect dependencies become eligible, the hook appends one preload link to `document.head`.
4. If `isNear`, `videoUrl`, or the resolved origin changes, React runs the previous cleanup before evaluating the new state.
5. Cleanup removes the link created by that effect.
6. Unmounting the consumer also removes an active preload link.

This prevents stale URLs from remaining in the document head when a card, route, or video selection changes.

```mermaid
sequenceDiagram
    participant Consumer
    participant Warmup as Use Video Warmup
    participant Observer as Near Viewport Observer
    participant Document as Document Head
    Consumer->>Warmup: Render with video URL and options
    Warmup->>Warmup: Resolve Supabase origin
    Warmup->>Warmup: Request origin preconnects
    Warmup->>Observer: Subscribe through callback ref
    Observer-->>Warmup: isNear changes to true
    Warmup->>Document: Append low-priority video preload
    Consumer->>Warmup: URL or visibility changes
    Warmup->>Document: Remove previous preload during cleanup
    Warmup->>Document: Append replacement only if eligible
```

## Typical Integration

A component that owns the video section can attach the returned ref to its container and use `isNear` for optional UI decisions:

```typescript
'use client'

import { useVideoWarmup } from './use-video-warmup'

export function VideoCard({ videoUrl }: { videoUrl?: string }) {
  const { ref, isNear } = useVideoWarmup<HTMLDivElement>({
    videoUrl,
    nearMargin: '1000px',
  })

  return (
    <div ref={ref} data-video-near={isNear}>
      {/* The page's video player renders here. */}
    </div>
  )
}
```

When the player is rendered by a sibling or by a delegated release-detail layout, use the preconnect-only hook instead:

```typescript
'use client'

import { useVideoOriginPreconnect } from './use-video-warmup'

export function ReleaseVideoSection() {
  useVideoOriginPreconnect()

  return <VideoPlayer />
}
```

The examples show the intended hook shape. The actual player remains responsible for rendering and playback configuration.

## Data Flow and Resource Decisions

```mermaid
flowchart LR
    Props["Hook options"] --> Resolve["Resolve origins"]
    Runtime["Chat runtime"] --> Resolve
    Resolve --> Connect["Preconnect Mux and Supabase"]
    Props --> Observe["Observe container"]
    Observe --> Near["Near-viewport state"]
    Props --> Candidate["Video URL"]
    Near --> Decision["Eligibility checks"]
    Candidate --> Decision
    Resolve --> Decision
    Browser["Navigator connection"] --> Decision
    Decision -->|"Supabase URL and unrestricted data"| Preload["Browser fetches video hint"]
    Decision -->|"Other URL or restricted data"| Player["Player handles its own startup"]
```

## Server Rendering and Browser Safety

The file is marked as a client module because it uses React hooks, browser resource hints, `navigator`, and `document`.

The Save-Data helper is SSR-safe: it checks for `navigator` before reading connection information. DOM access for preload creation occurs inside `useEffect`, so it runs only in the browser after rendering. Preconnect calls are guarded by a `try`/`catch` to prevent resource-hint failures from breaking the component render.

Consumers should still use the hook from a client-rendered component and should pass the same effective video URL that the player will render. Passing a different URL can warm the wrong resource or cause the preload to be replaced unnecessarily.

## Performance and Network Trade-Offs

The module makes conservative choices to balance responsiveness and bandwidth:

- **Preconnect is broad:** Mux Stream and Mux Image are prepared even when no video URL is currently available because the page may later render a Mux-backed video.
- **Byte preload is narrow:** only a near-viewport URL hosted on the configured Supabase origin is preloaded.
- **Save-Data is respected:** users who opt into reduced data usage do not receive the byte preload.
- **Priority is low:** the preload should not displace critical first-paint resources.
- **Cleanup is explicit:** a no-longer-relevant video does not leave its preload link behind.

A larger `nearMargin` can improve perceived startup time by beginning work earlier, but it also increases the chance of warming videos users never select. A smaller margin reduces speculative network use at the cost of less preparation time.

## Failure Modes and Diagnostics

| Condition | Preconnect behavior | Preload behavior |
| --- | --- | --- |
| No video URL | Mux and configured Supabase origins are prepared | Skipped |
| No Supabase origin | Mux origins are prepared | Skipped |
| Save-Data is enabled | Origins are prepared | Skipped |
| Mux URL | Mux origins are prepared | Skipped; Mux player startup handles warming |
| YouTube URL | Known origins are prepared | Skipped |
| Invalid URL | Origins are prepared | Skipped |
| Supabase URL outside the configured origin | Origins are prepared | Skipped |
| Preconnect API failure | Other work continues | No preload impact unless its own gates pass |

In development, a preconnect failure produces a console warning. Preload eligibility failures are intentionally silent because they represent normal policy decisions rather than exceptional errors.

## Testing Considerations

Tests for this module should verify behavior rather than implementation timing:

- `saveDataEnabled` returns `false` without `navigator` and `true` only for an explicit `saveData: true` value.
- The preconnect-only hook requests both Mux origins and the resolved Supabase origin when available.
- An explicit Supabase origin overrides the runtime endpoint.
- The full hook does not append a preload before the element is near the viewport.
- Save-Data prevents preload insertion.
- Mux, YouTube, invalid, and cross-origin URLs do not create preload links.
- A matching Supabase URL creates a `rel=preload`, `as=video`, anonymous link with low fetch priority when supported.
- Cleanup removes the exact link created by the effect.
- Changing the URL removes the old link before a new eligible link is inserted.

## Design Summary

Use Video Warmup is a small coordination layer between the browser's resource-hint APIs, the chat runtime's deployment configuration, and the shared near-viewport observer. Its central invariant is that preconnects are safe and broadly useful, while video-byte preloads are restricted to nearby, same-origin Supabase media on connections that have not enabled Save-Data. This keeps the warmup behavior reusable across video surfaces without taking ownership of playback itself.
