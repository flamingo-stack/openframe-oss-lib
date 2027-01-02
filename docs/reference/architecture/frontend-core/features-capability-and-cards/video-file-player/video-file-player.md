# Video File Player

The Video File Player module is the file-backed rendering half of the shared Video feature in `openframe-frontend-core`. It renders on-demand video through `@mux/mux-player-react`, supports HLS and plain MP4 sources, and coordinates playback policy, hover behavior, health monitoring, authenticated captions, muted-autoplay recovery, and iOS native fullscreen behavior.

The module is intentionally a leaf renderer. The higher-level Video entry point chooses when to load it, so Mux Player and the file-video runtime are fetched only by pages that render a file video. Consumers should use the Video entry point rather than importing this renderer directly.

Source: [video-file-player.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-file-player.tsx)

## Module Role

Video File Player accepts a file-video URL and playback policy, creates a Mux Player instance, and conditionally wraps it with overlay and pointer behavior. It does not own video selection, page layout, upload management, or server-side media processing.

Its responsibilities are:

- Render an on-demand Mux Player with HLS or MP4 input.
- Apply poster, sizing, object-fit, looping, preload, and start-time settings.
- Coordinate normal playback, autoplay, hover playback, and controlled hover playback.
- Recover from browsers that reject unmuted autoplay by playing muted and exposing an accessible unmute control.
- Monitor playback health and expose retry behavior after errors, waiting, or stalls.
- Attach captions through an authenticated asset URL when the host requires request authentication.
- Adapt fullscreen behavior for the iOS shell.
- Avoid Mux cookies by supplying a locally persisted viewer identifier as metadata.

## Architecture Overview

The renderer separates visual composition from playback policy. `FilePlayer` owns the Mux Player tree and overlays, while specialized hooks own sound, hover, health, warmup, and fullscreen behavior.

```mermaid
flowchart LR
    VideoEntry["Video Entry Point"] --> FilePlayer["File Player"]
    FilePlayer --> MuxPlayer["Mux Player"]
    FilePlayer --> PlaybackSound["Playback Sound"]
    FilePlayer --> HoverPlayback["Hover Playback"]
    FilePlayer --> PlaybackHealth["Playback Health"]
    FilePlayer --> CaptionsAuth["Authenticated Captions URL"]
    FilePlayer --> IOSFullscreen["iOS Native Fullscreen"]
    PlaybackSound --> MediaElement["Media Element Ref"]
    HoverPlayback --> MediaElement
    PlaybackHealth --> MediaElement
    MuxPlayer --> MediaElement
    CaptionsAuth --> NativeTrack["Browser Caption Track"]
    PlaybackHealth --> ErrorOverlay["Video Error Overlay"]
    PlaybackSound --> UnmuteButton["Accessible Unmute Button"]
```

### Loading Boundary

The module is a client component and is intended to be loaded on demand by the shared Video entry point. This keeps the Mux Player and HLS-related runtime out of pages that display only another video source or no video.

The module comments identify the associated environment preparation as `mux-player-environment`. That preparation occurs when this module loads, before a player can mount. The player receives `muxViewerId()` as metadata and disables Mux cookies, keeping viewer identity in local storage rather than in a `muxData` cookie.

## Public Contract

The only core component exposed by this module is `FilePlayerProps`.

```typescript
interface FilePlayerProps extends VideoFilePlaybackProps {
  url: string;
  poster?: string | null;
  muted?: boolean;
  className?: string;
}
```

`url` is required and is passed to Mux Player as the media source. `poster` is optional; null or an empty value is omitted from the player. `muted` supplies the initial media mute state. `className` is applied to the Mux Player element.

`VideoFilePlaybackProps` supplies the shared playback contract:

| Property | Purpose |
| --- | --- |
| `captionsUrl` | HTTPS VTT caption source. The URL is passed through the host authentication adapter before it is rendered. |
| `autoPlay` | Starts playback muted on mount. |
| `loop` | Repeats the media, useful for short previews. |
| `chromeless` | Hides all Mux Player controls. |
| `playOnHover` | Lets this module own pointer enter and leave playback. |
| `playWhenHovered` | Controlled hover mode in which the host owns hover state. |
| `preload` | Explicitly selects `none`, `metadata`, or `auto`. |
| `fit` | Selects `contain` or `cover` media fitting. |
| `startTime` | Requests a starting position in seconds. |
| `playerHandleRef` | Supplies an imperative handle for continuation or snapshot control. |
| `autoPlayUnmuted` | Attempts unmuted autoplay and falls back to muted playback if policy rejects it. |
| `startMuted` | Arms muted-fallback behavior for a host-controlled flow. |
| `mutedIntent` | Preserves the host's standing mute choice during hover playback. |
| `hideMutedBadge` | Hides the internal unmute glyph when the host renders its own control. |
| `onMutedFallbackChange` | Reports transitions into or out of muted fallback. |
| `onEnded` | Runs when the media element emits its ended event. |

## Component Composition

The component creates one media reference and passes it to all playback hooks. This makes the hooks coordinate against the same underlying media element rather than maintaining separate playback state.

```mermaid
flowchart TD
    Props["File Player Props"] --> Sound["usePlaybackSound"]
    Props --> Hover["useHoverPlayback"]
    Props --> Health["usePlaybackHealth"]
    Props --> Captions["useAuthedAssetSrc"]
    Props --> Fullscreen["useIosNativeVideoFullscreen"]
    Sound --> Ref["Shared Media Ref"]
    Hover --> Ref
    Health --> Ref
    Fullscreen --> Ref
    Ref --> Player["Mux Player"]
    Sound --> SoundOverlay["Unmute Overlay"]
    Health --> HealthOverlay["Retry Overlay"]
    Captions --> Track["English VTT Track"]
```

### Mux Player Configuration

The Mux Player is configured as follows:

- `streamType` is `on-demand`.
- `src` receives `url`.
- `poster` receives the optional poster URL.
- `playsInline` supports inline playback on mobile devices.
- `muted`, `loop`, `startTime`, and `className` are forwarded when applicable.
- `preferCmcd` is set to `header`.
- `disableCookies` prevents the Mux data cookie from being used.
- `metadata.viewer_user_id` receives the value returned by `muxViewerId()`.
- `accentColor` uses `var(--ods-accent, var(--color-accent-primary))`, preserving the platform accent with a semantic fallback.
- `autoPlay` is explicitly set to `muted` for `autoPlay`, to `any` for `autoPlayUnmuted`, or omitted otherwise.

The player fills its caller's reserved box with `width: 100%` and `height: 100%`. When `fit` is `cover`, the CSS custom property `--media-object-fit` is set to `cover`. When `chromeless` is enabled, `--controls: none` removes the complete player chrome.

## Playback Modes

### Standard Playback

A non-chromeless player is boxed in a relative, full-size container. The Mux Player remains responsible for its controls, while the module reserves the container for overlays and any pointer behavior.

### Muted Autoplay

When `autoPlay` is true, the component requests `autoPlay="muted"`. This is deliberately separate from `startMuted`: starting muted does not itself request autoplay. The sound hook tracks whether playback is still wanted and reports muted fallback state when browser policy prevents sound.

If playback must start with sound, `autoPlayUnmuted` requests `autoPlay="any"`. The sound policy still permits the browser to reject sound. In that case playback continues muted and the internal unmute button is shown unless `hideMutedBadge` is true.

### Hover Playback

There are two hover modes:

- `playOnHover` makes the component's wrapper own pointer enter and leave handlers.
- `playWhenHovered` is controlled mode. The host owns pointer state and the hook exposes no internal pointer listeners.

The Mux Player itself receives no pointer handlers. This ensures that the wrapper, not the media element's changing dimensions or controls, defines the hover surface. Hover playback tries sound first at the policy defined by the playback hook and falls back to muted playback when browser autoplay policy rejects sound.

### Chromeless Preview

A chromeless player with no hover behavior, controlled hover state, unmuted autoplay, or starting-muted behavior is returned without the wrapper. This is the minimal first-frame path: the player is drawn bare because it has no overlays or pointer handlers to dock.

A wrapper is used whenever any of the following is true:

- `playOnHover` is enabled.
- `playWhenHovered` is controlled by the host.
- `autoPlayUnmuted` is enabled.
- `startMuted` is enabled.
- `chromeless` is false.

## Preload And Save-Data Behavior

When `preload` is supplied, its value is forwarded unchanged. Otherwise, the module calls `saveDataEnabled()`:

- Save-Data enabled: `preload="none"`, avoiding media work until playback begins.
- Save-Data disabled: `preload="metadata"`, loading the manifest and approximately one segment so a later click or hover can start quickly without eagerly loading the full asset.

This local decision complements the separate video warmup capability, which can preconnect or prepare eligible storage-backed media before a player mounts. Mux HLS and YouTube sources are not preloaded by that warmup path.

## Captions And Authentication

Caption URLs are browser subresources. A native caption track does not carry the custom headers that an authenticated host may require. The component therefore passes `captionsUrl` to `useAuthedAssetSrc` with the accepted type hint `text/vtt, */*`.

The result has two possible behaviors:

1. Header-authenticated hosts receive an authenticated asset URL suitable for the browser track request.
2. Cookie-authenticated hosts can receive the original URL because the browser can authenticate the request through cookies.

When the resulting URL is available, the player renders an English, default captions track. When it is absent, no track is rendered.

## Health Monitoring And Recovery

`usePlaybackHealth` receives the media reference, the source URL, and `!chromeless`. Health monitoring is enabled for visible players and suppressed for decorative or preview-only chromeless players.

The hook supplies event handlers for:

- `error`
- `waiting`
- `stalled`
- `playing`
- `timeupdate`
- `pause`

When health reports failure, `VideoErrorOverlay` is rendered with the hook's retry function. Retry behavior is therefore centralized in the playback hook while the file player owns placement and presentation. A failed chromeless preview can still be monitored internally, but its error UI is intentionally not enabled by the `!chromeless` flag.

## Muted Fallback And Accessibility

The muted fallback is intentionally conservative: the module never forces sound against browser autoplay policy. If sound is rejected, playback continues muted and `sound.mutedFallback` becomes true.

The internal affordance is a shared `Button` using the media glyph variant. It has:

- `type="button"`
- `aria-label="Unmute"`
- `title="Unmute"`
- A click handler connected to `sound.unmute`
- A centered overlay position above the media

A click is treated as the user gesture required by autoplay policy, so the sound hook can retry with sound. Hosts that provide their own reachable control set `hideMutedBadge` and can observe state changes through `onMutedFallbackChange`.

## iOS Fullscreen Handling

`useIosNativeVideoFullscreen` attaches to the same media reference. In an iOS shell, the fullscreen control is routed to Apple's native video player through WebKit's native fullscreen capability rather than element fullscreen. This avoids the safe-area behavior that can occur when WebKit exits element fullscreen.

The related media contract recognizes the optional WebKit properties `webkitSupportsFullscreen` and `webkitEnterFullscreen` on an HTML video element. Other platforms continue to use the normal player behavior.

## Interaction Flow

```mermaid
sequenceDiagram
    participant Host as Host Video Entry
    participant Player as File Player
    participant Mux as Mux Player
    participant Sound as Sound Hook
    participant Health as Health Hook
    participant Browser as Browser Policy

    Host->>Player: Render with URL and playback props
    Player->>Mux: Configure source and on-demand mode
    Player->>Health: Register playback event handlers
    Player->>Mux: Request autoplay or remain paused
    Mux->>Browser: Attempt requested playback
    Browser-->>Sound: Resolve play request
    alt Sound is allowed
        Sound-->>Player: Continue with sound
    else Sound is rejected
        Sound->>Mux: Retry playback muted
        Sound-->>Player: Set muted fallback state
        Player-->>Host: Render unmute affordance
    end
    Mux-->>Health: Emit playing, waiting, stalled, or error
    alt Playback fails
        Health-->>Player: Mark failed
        Player-->>Host: Render retry overlay
    else Playback recovers
        Health-->>Player: Clear failure state
    end
```

## Rendering Decision Flow

```mermaid
flowchart TD
    Start["Receive File Player Props"] --> Configure["Configure Mux Player"]
    Configure --> CaptionCheck{{"Authenticated Captions URL?"}}
    CaptionCheck -->|"Yes"| AddTrack["Add Default English VTT Track"]
    CaptionCheck -->|"No"| NoTrack["Render Without Track"]
    AddTrack --> OverlayCheck["Evaluate Overlay And Pointer Needs"]
    NoTrack --> OverlayCheck
    OverlayCheck -->|"No wrapper needed"| Bare["Return Bare Player"]
    OverlayCheck -->|"Wrapper needed"| Boxed["Render Relative Full-Size Wrapper"]
    Boxed --> MutedCheck{{"Muted Fallback Active?"}}
    MutedCheck -->|"Yes and badge visible"| Unmute["Render Unmute Button"]
    MutedCheck -->|"No or hidden"| FailureCheck["Check Playback Failure"]
    Unmute --> FailureCheck
    FailureCheck -->|"Failed"| Retry["Render Retry Overlay"]
    FailureCheck -->|"Healthy"| Complete["Render Player"]
    Retry --> Complete
    Bare --> Complete
```

## Integration Guidance

Use the shared Video abstraction as the public integration point. It is responsible for selecting file playback and for preventing consumers from coupling themselves to this lazy-loaded implementation.

When supplying props:

- Reserve an aspect-ratio box in the caller so the player can fill it from the first paint.
- Use `poster` for a stable first frame where loading latency matters.
- Use `preload="none"` for highly decorative or data-constrained surfaces; otherwise let the Save-Data default choose between `none` and `metadata`.
- Use `playOnHover` only when this component should own pointer entry and exit.
- Use `playWhenHovered` when a parent already owns hover state.
- Set `hideMutedBadge` only when the host renders an equivalent reachable unmute action.
- Provide `captionsUrl` for VTT captions and allow the authentication adapter to produce the browser-safe URL.
- Use `playerHandleRef` only when a host needs continuation or imperative media coordination.

## Failure Modes And Diagnostics

| Symptom | Likely cause | Module behavior |
| --- | --- | --- |
| Video starts without sound | Browser rejected unmuted autoplay | Continues muted and shows the unmute button unless suppressed. |
| Video does not preload on a constrained connection | Save-Data is enabled or `preload="none"` was supplied | Defers media loading until playback is requested. |
| Captions fail only on header-authenticated hosts | Native track requests do not include custom headers | Routes the caption URL through `useAuthedAssetSrc`. |
| Retry UI appears | Mux emitted error, waiting, or stalled conditions | Health hook marks the player failed and the overlay invokes retry. |
| Hover state does not change playback | Controlled mode is active | Parent must update `playWhenHovered`; the player does not attach pointer listeners in this mode. |
| Fullscreen breaks iOS safe areas | Element fullscreen was used in the iOS shell | The fullscreen hook uses native WebKit fullscreen when available. |
| A preview is silent about health failures | The player is chromeless | Health monitoring is still wired, but visible health UI is disabled for chromeless rendering. |

## Related Runtime Responsibilities

The module works with adjacent capabilities in `openframe-frontend-core`:

- `use-file-playback` owns sound policy, hover state, media health, retry state, and the media element contract.
- `video-shared` owns the shared file-playback property contract, player handles, muted-fallback state, and failure details.
- `use-video-warmup` supplies connection-aware preparation for eligible video URLs before playback.
- `use-ios-native-video-fullscreen` adapts fullscreen controls for the iOS shell.
- `video-center-badge` supplies the visual unmute glyph.
- The shared UI Button supplies the accessible overlay control.
- `mux-player-environment` prepares the Mux environment and viewer identity before a player mounts.

These responsibilities remain separate so that other video surfaces can reuse playback policy without duplicating player rendering, and so the file renderer can remain a focused lazy-loaded implementation.

## Maintenance Notes

When changing this module, preserve the following invariants:

1. Keep the Mux Player behind the Video entry point's loading boundary.
2. Keep all playback policy on the shared media reference.
3. Do not force unmuted playback after browser rejection.
4. Keep captions behind the authenticated asset URL adapter.
5. Preserve the wrapper decision, because bare chromeless previews are an intentional performance path.
6. Use the shared Button primitive for overlay controls.
7. Keep Mux cookies disabled and continue passing the viewer identifier through metadata.
8. Maintain the distinction between `autoPlay` and `startMuted`; the latter does not request autoplay by itself.
