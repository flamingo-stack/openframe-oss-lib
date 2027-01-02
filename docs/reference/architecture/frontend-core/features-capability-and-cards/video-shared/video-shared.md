# Video Shared

## Overview

The Video Shared module is the common contract and browser-runtime coordination layer for OpenFrame's frontend video players. It is implemented in `openframe-frontend-core/src/components/features/video-shared.tsx` and is loaded by both the YouTube facade and the on-demand file player.

The module deliberately contains shared behavior rather than a concrete player implementation. It defines the public prop unions for file and YouTube playback, tracks page interaction for autoplay decisions, exposes visitor-input state for hover previews, normalizes forwarding of player-specific props, and provides a consistent playback-failure event and recovery overlay.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. It is intended to be consumed by applications that compose the package's video, media, walkthrough, and feature surfaces.

## Responsibilities

The Video Shared module has five closely related responsibilities:

1. **Define the public video API** for file, YouTube, and automatic source selection.
2. **Track browser interaction** at module scope so delayed player chunks can make autoplay decisions using interaction that happened before they mounted.
3. **Expose visitor-input state** for surfaces that should defer loading a player until the visitor has shown intent.
4. **Guarantee prop forwarding** from the public dispatcher to the file player and YouTube facade without duplicated key lists drifting apart.
5. **Recover from playback failures** by emitting a host-observable event and rendering retry or YouTube fallback actions.

## Architecture Overview

The module sits between higher-level video surfaces and the concrete player implementations. The shared file has no static dependency on the file player or the YouTube implementation, which keeps the two playback branches independently loadable.

```mermaid
flowchart LR
    HostSurface["Video Surface"] --> Shared["Video Shared"]
    Shared --> Dispatcher["Video Dispatcher"]
    Dispatcher --> FilePlayer["File Player"]
    Dispatcher --> YouTubeFacade["YouTube Facade"]
    Shared --> Activation["User Activation Tracker"]
    Shared --> VisitorInput["Visitor Input Store"]
    Shared --> FailureEvent["Playback Failure Event"]
    FailureEvent --> HostAnalytics["Host Failure Listener"]
    FilePlayer --> FailureEvent
    YouTubeFacade --> FailureEvent
```

### Loading Boundary

`video.tsx` is the entry and YouTube facade, while `video-file-player.tsx` is the on-demand file-player branch. Both import the shared definitions. Neither branch statically imports the other, so selecting a source does not force both implementations into the initial bundle.

The module-scope activation tracker is intentionally located in the shared file. A page click or key press may happen before the file-player chunk is fetched. Keeping the tracker in the common module means the eventual player can still determine whether unmuted playback is permitted.

## Browser Interaction State

### User Activation

The module maintains a page-local `userHasInteracted` flag. `hasUserInteracted()` reports whether the page has received an activation gesture. The tracker listens in the capture phase for:

- `pointerdown`
- `keydown`

The first matching event sets the flag, invokes every callback in `activationWaiters`, clears the waiter set, and removes both event listeners. Callback failures are ignored so one consumer cannot interrupt playback recovery or other waiters.

A window marker named `__VIDEO_ACTIVATION_TRACKED__` prevents duplicate listeners when the module is evaluated more than once in a browser environment. Server execution does not install listeners.

This state supports two important playback decisions:

- A hover preview can attempt sound immediately after activation instead of deliberately causing an autoplay rejection first.
- A muted preview can unmute as soon as the first valid gesture lands.

Pointer movement alone does not count as activation because browser autoplay policy distinguishes movement from an actual user gesture.

### Visitor Input

`useVisitorActed()` tracks broader visitor intent than the activation tracker. It becomes true after the first:

- `pointermove`
- `pointerdown`
- `keydown`
- `wheel`

This store is designed for hover-preview surfaces. Before visitor input, a preview can render its poster without loading the player. Once input occurs, the preview may mount or warm the player.

The hook uses `useSyncExternalStore` with a server snapshot of `false`. That gives server rendering a deterministic result and lets mounted components subscribe and unsubscribe without owning duplicate global event listeners.

```mermaid
stateDiagram-v2
    [*] --> Waiting
    Waiting --> VisitorActed: pointermove, pointerdown, keydown, or wheel
    VisitorActed --> VisitorActed: later input is ignored
    Waiting --> Activated: pointerdown or keydown
    Activated --> Activated: later activation is ignored
```

The states are conceptually independent: a visitor can have moved the pointer without having performed an activation gesture, so `useVisitorActed()` may be true while `hasUserInteracted()` remains false.

## Playback Failure Handling

### Failure Model

The module defines two failure dimensions:

- `VideoFailureKind`: `file` or `youtube`
- `VideoFailureReason`: `error` or `stall`

`VideoPlaybackFailureDetail` carries the source kind, source identifier, reason, and an optional YouTube IFrame API error code. For files, `src` is the file URL. For YouTube, it is the video ID.

The shared event name is:

`flamingo:video-playback-failed`

`reportPlaybackFailure()` dispatches a `CustomEvent` on `window` with the failure detail. It is a no-op during server rendering and catches dispatch errors. The module does not call a vendor analytics global, allowing each consuming application to subscribe with its own analytics or diagnostics integration.

### Stall Detection

`VIDEO_STALL_TIMEOUT_MS` is `15_000` milliseconds. A player that remains buffering for this duration while playback is expected is treated as stalled. This covers the case where the media element does not emit an `error` event even though the user is left on an endless spinner.

The expected host recovery flow is:

```mermaid
flowchart TD
    Playback["Playback expected"] --> Buffering{{"Buffering continues?"}}
    Buffering -->|"No"| Playing["Playback continues"]
    Buffering -->|"Yes"| Timeout{{"15 second stall timeout reached?"}}
    Timeout -->|"No"| Buffering
    Timeout -->|"Yes"| Report["Report playback failure"]
    Report --> Overlay["Show retry overlay"]
    Overlay --> Retry["Try again"]
    Overlay --> YouTube["Open on YouTube when available"]
    Retry --> Playback
```

### Recovery Overlay

`VideoErrorOverlay` is the shared failure UI. It displays:

- A concise failure message.
- A `Try again` outline button that invokes `onRetry`.
- An optional `Watch on YouTube` action when `watchOnYouTubeId` is present.

The YouTube action opens the canonical URL format `https://www.youtube.com/watch?v={videoId}` in a new tab. This is the recovery path for an embed that cannot play because the owner disabled embedding or the iframe cannot recover in place.

## Public Type Contracts

### Common Video Properties

`VideoCommonProps` applies to all source types:

| Property | Purpose |
| --- | --- |
| `layout` | Selects `centered`, `fill`, `native`, or `wide` layout behavior. |
| `poster` | Supplies a poster or thumbnail URL. |
| `muted` | Sets the initial mute intent, useful for autoplay surfaces. |
| `priority` | Requests high poster fetch priority from the YouTube facade. |
| `className` | Adds classes to the underlying player root. |
| `title` | Provides the accessible label for a play control. |
| `lazy` | Defers player mounting until the box approaches the viewport. It defaults to enabled. |
| `minimalControls` | Requests reduced YouTube chrome. It has no effect for file playback. |
| `loading` | Keeps the layout skeleton visible without mounting a player. |

Lazy mounting is especially important for collections of videos: the caller retains the box size while only nearby players mount, reducing the cost of a grid of posters and preventing layout shifts.

### File Playback Properties

`VideoFilePlaybackProps` is the single source of truth for file-player options. It is mixed into the public file and automatic prop types and forwarded to the internal file player.

| Property | Purpose |
| --- | --- |
| `captionsUrl` | HTTPS VTT captions source, rendered as a native track. |
| `autoPlay` | Starts muted on mount. |
| `loop` | Repeats short previews. |
| `chromeless` | Hides Mux player controls. |
| `playOnHover` | Attempts hover playback with sound, then falls back to muted playback when policy rejects sound. |
| `playWhenHovered` | Controlled hover-playback variant where the host owns hover state. |
| `preload` | Uses `none`, `metadata`, or `auto`. |
| `fit` | Chooses `contain` or `cover`. |
| `startTime` | Sets the initial playback position in seconds when the media loads. |
| `playerHandleRef` | Exposes a `VideoPlayerHandle` for snapshots and imperative control. |
| `autoPlayUnmuted` | Attempts unmuted autoplay and falls back to muted playback on rejection. |
| `startMuted` | Arms muted-fallback state for a host-owned unmute control. |
| `mutedIntent` | Preserves a host's standing mute preference during hover playback. |
| `hideMutedBadge` | Removes the internal unmute glyph when the host renders its own accessible control. |
| `onMutedFallbackChange` | Reports whether the player is muted and whether even muted playback was blocked. |
| `onEnded` | Receives the media element's ended notification. |

The forwarding key list is checked twice at build time. `satisfies` rejects misspelled or extra keys, while `AllKeysForwarded` rejects a list that omits a newly added interface key. `pickFilePlayback()` copies only keys that are actually present, preserving the distinction between an absent optional prop and an explicit `undefined` value.

### File, YouTube, and Automatic Props

`VideoFileProps` requires `kind: 'file'` and a URL, and adds `firstFrameOnly` for poster-like file behavior.

`VideoYouTubeFacadeProps` contains behavior that is shared by the YouTube public union member, the facade, and its inner implementation:

- `autoActivate` mounts and starts the iframe immediately for interactions that themselves represent play.
- `suspended` sends a pause command through the existing YouTube JavaScript API channel when it changes from false to true.
- `caption` adds title and metadata over the poster.
- `onPlay` reports a poster play action.

`VideoCaption` contains a required title and optional metadata. A newline in the title is treated as a line break by the poster presentation.

`VideoYouTubeProps` requires `kind: 'youtube'` and accepts either a full YouTube URL or a video ID.

`VideoAutoProps` uses `kind?: 'auto'` and accepts a URL. The dispatcher chooses the appropriate source branch based on the URL or source behavior.

The resulting public union is:

```typescript
export type VideoProps = VideoFileProps | VideoYouTubeProps | VideoAutoProps;
```

## Imperative Playback Control

`VideoPlayerHandle` supports playback-handoff surfaces such as a floating walkthrough mini-player. It provides:

- `getCurrentTime()`
- `getDuration()`
- `getPaused()`
- `getMuted()`
- `play()`
- `pause()`
- `setMuted(muted)`

The duration getter is important for close-time snapshots. A host can determine whether the player is effectively ended by comparing duration and current time without remounting the player during a close and reopen gesture.

`VideoMutedFallbackState` distinguishes two host-visible conditions:

- `muted: true, blocked: false`: muted playback is working and the host can expose an unmute action.
- `blocked: true`: even muted `play()` was rejected, such as under some iOS Low Power Mode conditions. The host control should be presented as a play action rather than an unmute action.

## Data-Flow Summary

```mermaid
sequenceDiagram
    participant Visitor
    participant Shared as "Video Shared"
    participant Surface as "Video Surface"
    participant Player as "Concrete Player"
    participant Host as "Host Listener"

    Visitor->>Shared: First pointer or key input
    Shared-->>Surface: Activation and visitor state become available
    Surface->>Player: Mount or warm player when policy allows
    Player->>Shared: Report file or YouTube failure
    Shared->>Host: Dispatch failure CustomEvent
    Shared-->>Surface: Render retry or YouTube recovery action
    Surface->>Player: Retry playback
```

## Integration Guidance

### Choosing a Source Contract

Use the discriminated file or YouTube member when the source is known. Use the automatic member when a surface accepts more than one source representation and the dispatcher should select the branch.

Keep source-independent props in `VideoCommonProps`. Add file-only behavior through `VideoFilePlaybackProps`, and add YouTube facade behavior through `VideoYouTubeFacadeProps`. This keeps the public union aligned with the implementation boundary.

### Autoplay and Preview Surfaces

For hover previews:

1. Use `useVisitorActed()` to avoid loading a player before the visitor shows intent.
2. Use `hasUserInteracted()` to choose whether an unmuted attempt is allowed.
3. Use `playOnHover` or the controlled `playWhenHovered` behavior according to whether the host or player owns hover state.
4. Use `onMutedFallbackChange` when the host owns the unmute or play affordance.

Do not treat pointer movement as user activation. It is visitor intent for loading, not proof that browser autoplay permits sound.

### Failure Subscription

A host that needs diagnostics can listen for `VIDEO_PLAYBACK_FAILED_EVENT` on `window` and inspect the event detail. The listener should remain optional: playback recovery must continue to work when analytics is absent or unavailable.

### Accessibility

Provide `title` when a player waits for a user click. Preserve captions through `captionsUrl` for file playback. If `hideMutedBadge` is enabled, the host must render its own reachable mute or play control and update it from `onMutedFallbackChange`.

## Invariants and Design Decisions

- The module is client-only because it installs browser event listeners and uses browser events, but server snapshots remain deterministic.
- Global listeners are installed once per browser window and removed after the relevant first event.
- Playback failure reporting never throws into the player path.
- Stall detection treats an indefinitely buffering player as a recoverable failure rather than an infinite loading state.
- Player-specific props are declared once and mechanically forwarded.
- Optional properties that are not present are not synthesized as `undefined` during forwarding.
- The shared layer does not own analytics, navigation, source fetching, or concrete player rendering.
- YouTube fallback navigation is only rendered when a YouTube ID is explicitly available.

## Component Reference

| Component | Responsibility |
| --- | --- |
| `VideoAutoProps` | Public props for automatic source selection. |
| `VideoCaption` | Poster title and optional metadata. |
| `VideoCommonProps` | Source-independent layout, loading, poster, accessibility, and lazy-mount options. |
| `VideoFilePlaybackProps` | File playback and autoplay behavior. |
| `VideoFileProps` | Discriminated file-video props. |
| `VideoMutedFallbackState` | Host-visible muted and blocked playback state. |
| `VideoPlaybackFailureDetail` | Structured failure event payload. |
| `VideoPlayerHandle` | Imperative playback snapshot and control interface. |
| `VideoYouTubeFacadeProps` | YouTube poster, activation, suspension, and callback props. |
| `VideoYouTubeProps` | Discriminated YouTube-video props. |
| `hasUserInteracted` | Reads the page's activation state. |
| `activationWaiters` | One-shot callbacks for the first activation gesture. |
| `useVisitorActed` | Subscribes to broader first-input state. |
| `reportPlaybackFailure` | Dispatches the shared playback-failure event. |
| `VideoErrorOverlay` | Renders retry and optional YouTube recovery actions. |
| `pickFilePlayback` | Copies file-player props from the public union. |
| `pickYouTube` | Copies YouTube facade props from the public union. |
| `VIDEO_STALL_TIMEOUT_MS` | Defines the 15-second buffering failure threshold. |
| `VIDEO_PLAYBACK_FAILED_EVENT` | Names the host-observable failure event. |

## Related Runtime Surfaces

The module is intended to be reused by the frontend-core video surfaces, including file playback, hover preview, video warmup, walkthrough video, video bites, captions, and media-gallery features. Those surfaces own their presentation and data loading; Video Shared supplies the common contracts and browser behavior described here.
