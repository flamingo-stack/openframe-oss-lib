# Use File Playback

The Use File Playback module is a client-side TypeScript hook library for controlling file-backed video playback. It does not render UI. Instead, it coordinates browser media APIs with the host player so that file video can autoplay safely, respond to hover state, expose imperative controls, and report playback failures.

The module is implemented in [`use-file-playback.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/use-file-playback.ts) and is consumed by a file-player surface that supplies the media element reference and renders controls, overlays, and status indicators.

## Purpose And Scope

Use File Playback concentrates playback behavior that would otherwise be duplicated across video cards, previews, theater views, and mini-player transitions:

- Applies browser autoplay policy consistently.
- Tries unmuted playback only where requested, then falls back to muted playback when sound is refused.
- Starts and stops playback on local or host-controlled hover state.
- Retries interrupted `play()` calls caused by a media source attaching during hover.
- Exposes a stable imperative player handle for continuation and synchronization.
- Detects media errors and prolonged stalls for monitored players.
- Preserves the approximate playback position when a failed stream is retried.
- Keeps decorative previews from producing user-visible failure state or telemetry.

The module is intentionally presentation-free. Its hooks return state, event handlers, and callbacks that a parent file player maps onto the underlying media element and its own UI.

## Architecture Overview

The module is divided into three cooperating behaviors:

1. **Playback Sound** manages mute state, autoplay refusal, unmute gestures, and the imperative player handle.
2. **Hover Playback** turns hover intent into a bounded playback session and delegates sound policy to Playback Sound.
3. **Playback Health** monitors a user-facing player for errors and stalls, then provides retry behavior.

```mermaid
flowchart TD
    HostPlayer["File Player Host"] --> MediaRef["Media Element Reference"]
    HostPlayer --> Sound["Playback Sound"]
    HostPlayer --> Hover["Hover Playback"]
    HostPlayer --> Health["Playback Health"]
    Sound --> MediaRef
    Hover --> Sound
    Hover --> MediaRef
    Health --> MediaRef
    Sound --> PlayerHandle["Imperative Player Handle"]
    Health --> FailureReport["Playback Failure Report"]
    MediaRef --> Browser["Browser Media API"]
```

## Public Contracts

### Media Element

`MediaElement` is a narrow structural interface over the browser media object. It includes only the operations needed by the hooks:

- Playback operations: `play`, `pause`, and `load`.
- State: `muted`, `volume`, `currentTime`, `duration`, `paused`, and `ended`.
- Event registration: `addEventListener` and `removeEventListener`.

The interface is deliberately permissive because the host can supply a native media element, a media wrapper, or another player implementation with compatible behavior. Optional members also allow the hooks to tolerate partially initialized or already-torn-down elements.

### Playback Sound

`usePlaybackSound` returns a `PlaybackSound` object:

| Member | Purpose |
| --- | --- |
| `mutedFallback` | Indicates that playback is currently muted because sound was refused or the surface started muted. |
| `playWithSound` | Requests playback with the requested mute state and falls back to muted playback only for an autoplay refusal. |
| `playMuted` | Starts muted playback and marks the muted fallback as active. |
| `endMutedFallback` | Clears the fallback state when sound is enabled or the playback session ends. |
| `unmute` | Handles the user gesture that enables sound and starts playback. |

`PlaybackSound` also reports state through `onMutedFallbackChange` when the host requests that callback. The callback distinguishes a normal muted fallback from a case where even muted playback is blocked.

### Hover Playback

`useHoverPlayback` returns:

- `controlled`, which is true when the host supplied `playWhenHovered`.
- `pointerHandlers`, containing pointer-enter and pointer-leave callbacks only for a player that owns hover behavior through `playOnHover`.

The two modes are mutually exclusive at runtime. A host-controlled player does not install its own pointer handlers, preventing two independent hover state machines from competing.

### Playback Health

`usePlaybackHealth` returns:

- `failed`, which is true only for a monitored player with a current failure.
- `retry`, which reloads the source and resumes near the prior position.
- `playerEvents`, a set of event callbacks for error, waiting, stalled, playing, time updates, and pause.

Decorative players pass `monitored: false`; they continue to receive playback behavior but never expose failure state or emit failure reports.

## Playback Sound Behavior

### Autoplay And Mute Policy

Playback Sound handles three distinct states:

1. **Normal playback:** the element uses the requested mute state.
2. **Muted fallback:** unmuted autoplay was rejected with `NotAllowedError`, so the element is muted and playback continues.
3. **Blocked playback:** even muted playback did not start. The host can show a play affordance instead of an unmute affordance.

Only `NotAllowedError` is treated as an autoplay refusal. Other failures are classified as interrupted playback, which is important for hover sessions because a fast pointer leave or a source reload should not silently restart a video.

```mermaid
flowchart TD
    Start["Playback Request"] --> Requested["Apply Requested Mute State"]
    Requested --> Play["Call play()"]
    Play --> Outcome{{"What happened?"}}
    Outcome -->|"Playing"| Active["Playback Active"]
    Outcome -->|"NotAllowedError"| Fallback["Retry Muted"]
    Outcome -->|"Other Rejection"| Interrupted["Return Interrupted"]
    Fallback --> MutedOutcome{{"Muted Playback Started?"}}
    MutedOutcome -->|"Yes"| Muted["Muted Fallback Active"]
    MutedOutcome -->|"No"| Blocked["Playback Blocked"]
```

The initial muted-fallback state is seeded from `startMuted`, so a host-declared muted surface is consistent from its first committed render. The hook does not wait for a later effect to establish that state.

### Unmuting

The `unmute` callback is designed for a reachable host control:

1. Stops propagation and prevents the default action.
2. Sets `muted` to false.
3. Sets volume to `0.5`.
4. Calls `play()` as part of the user gesture.
5. Clears the muted fallback state.

Sound can also be enabled through the player’s own controls or through the imperative handle. A `volumechange` listener observes those paths and clears the fallback once the media element is no longer muted.

### Initial Playback

On mount, the hook makes one initialization attempt after the media element exists:

- `autoPlayUnmuted` requests sound-first playback.
- `startMuted` plus `autoPlay` starts muted playback.
- `startMuted` without `autoPlay` only applies the mute state.

Initialization is latched only after a media element is available. This avoids losing the first attempt when the host renders the player shell before attaching the underlying media element.

### Activation Waiters

When hover begins before any user interaction has occurred, hover playback starts muted because sound would ordinarily be rejected. The hook registers a one-session activation waiter. On the first qualifying page gesture, it enables sound for the still-active hover and removes the waiter when the hover ends.

## Hover Playback Behavior

A hover session is treated as one bounded unit of work. Starting a new hover first cleans up the previous session. Ending a hover:

- Invalidates delayed asynchronous work for that session.
- Removes the first-gesture waiter.
- Ends the muted fallback state.
- Pauses the media element.

This session ownership prevents a late promise rejection or delayed autoplay response from starting playback after the pointer has left.

```mermaid
sequenceDiagram
    participant Host as Host Player
    participant Hover as Hover Playback
    participant Sound as Playback Sound
    participant Media as Media Element

    Host->>Hover: Hover starts
    Hover->>Media: Set volume to 0.5
    Hover->>Sound: Request sound-first or muted playback
    Sound->>Media: Call play()
    alt Sound is refused
        Sound->>Media: Retry muted
        Sound-->>Hover: Muted fallback active
    else Playback is interrupted
        Sound-->>Hover: Interrupted
        Hover->>Media: Retry while hover remains active
    else Playback starts
        Sound-->>Hover: Playing
    end
    Host->>Hover: Hover ends
    Hover->>Media: Pause
    Hover->>Sound: End fallback and remove waiters
```

### Controlled And Uncontrolled Hover

- **Uncontrolled:** `playOnHover` is true and `playWhenHovered` is not a boolean. The hook returns pointer handlers for the host to attach to the player surface.
- **Controlled:** `playWhenHovered` is a boolean. An effect starts or stops playback when that value changes, and no local pointer handlers are returned.
- **Disabled:** neither option activates hover playback.

The host’s standing `mutedIntent` is read when a hover starts rather than treated as a playback effect dependency. Changing it does not restart an already active hover.

### Interrupted Play Retries

A `play()` call can reject with an interruption when the media source is still attaching or when a new load request supersedes the attempt. While the pointer remains over the player and the element is still paused, the hook retries up to two additional times.

The retry is intentionally bounded. It avoids an infinite loop for a permanently unavailable source and stops immediately when the hover session is invalidated.

### Hover Latency Diagnostics

Hover-to-playing latency is measured in development builds. In production, it is measured only when `localStorage` contains the `VIDEO_PERF_DEBUG` key. The diagnostic listens for the next `playing` event and logs the elapsed time, then removes its listener.

Failures while reading storage or interacting with a torn-down element are swallowed so diagnostics cannot affect playback.

## Playback Health Behavior

Playback Health is an opt-in monitor for a player the user is actively watching. It recognizes two failure classes:

- `error`: the media element reports an error.
- `stall`: the element remains in a waiting or stalled state beyond `VIDEO_STALL_TIMEOUT_MS`.

A stall timer is started only when the player is monitored, present, not paused, not ended, and does not already have a timer. Progress events such as `playing` and `timeupdate` clear the timer and the failure overlay state.

```mermaid
stateDiagram-v2
    [*] --> Healthy
    Healthy --> Waiting: waiting or stalled
    Waiting --> Healthy: playing or timeupdate
    Waiting --> Failed: stall timeout
    Healthy --> Failed: error
    Failed --> Retrying: retry()
    Retrying --> Healthy: source reload and progress
    Retrying --> Failed: error or stall
    Healthy --> Healthy: pause clears timer
```

When a failure is detected, the hook calls the shared playback-failure reporter with the file URL and the reason. It does not report decorative previews because those surfaces are expected to be transient and should not create user-facing failure telemetry.

### Retry And Position Preservation

Retrying performs more than another `play()` call:

1. Clears the failure state and any stall timer.
2. Captures the current playback time.
3. Calls `load()` so the source is initialized again.
4. Waits for `loadedmetadata` when there is a saved position.
5. Restores the saved time after metadata is available.
6. Calls `play()` on the reloaded source.

If the replacement source is shorter than the saved position, the browser’s normal media behavior starts playback from the valid range, effectively falling back toward the beginning. The `loadedmetadata` listener removes itself after the first metadata event.

## Imperative Player Handle

When `playerHandleRef` is supplied, Playback Sound installs a `VideoPlayerHandle` with the following operations:

| Operation | Behavior |
| --- | --- |
| `getCurrentTime()` | Returns the current media time, or `0` when unavailable. |
| `getDuration()` | Returns a finite duration, or `0` for an unavailable or non-finite duration. |
| `getPaused()` | Returns the paused state, defaulting to `true`. |
| `getMuted()` | Returns the mute state, defaulting to `false`. |
| `play()` | Delegates to the media element’s `play()` method. |
| `pause()` | Safely delegates to `pause()`. |
| `setMuted(muted)` | Changes the mute state and clears fallback state when sound is enabled. |

This handle supports player continuation, such as handing a playing card video to a larger surface without requiring the host to know the underlying media implementation.

## Event And Lifecycle Safety

The module assumes that media elements can disappear during asynchronous work. Several safeguards make that safe:

- `onLiveElement` catches operations against elements that have already been torn down.
- `useLatest` updates callback references in an effect, so event handlers do not install values from renders React later discards.
- `useMediaEvent` attaches one stable listener per media event and forwards to the latest callback.
- Hover cleanup runs on unmount.
- The health stall timer is cleared during unmount.
- Delayed hover callbacks check whether their session is still wanted before mutating state or media properties.

These protections are particularly important for card lists, route transitions, lazy-mounted players, and host-controlled handoffs.

## Integration Contract For A File Player

A rendering component integrating this module should follow this sequence:

1. Create a media reference compatible with `MediaRef`.
2. Call `usePlaybackSound` with autoplay, mute, callback, and handle options.
3. Pass the returned sound object to `useHoverPlayback`.
4. Call `usePlaybackHealth` with the source URL and a monitored flag.
5. Attach `pointerHandlers` when hover is uncontrolled.
6. Attach `playerEvents` to the media player’s corresponding events.
7. Render the muted fallback or blocked state from the sound callback or returned state.
8. Render a retry affordance when `failed` is true.

```mermaid
flowchart LR
    Props["File Playback Props"] --> SoundHook["usePlaybackSound"]
    SoundHook --> SoundState["Mute State and Controls"]
    SoundHook --> HoverHook["useHoverPlayback"]
    HoverHook --> HoverEvents["Pointer or Controlled Events"]
    Props --> HealthHook["usePlaybackHealth"]
    HealthHook --> HealthEvents["Media Event Handlers"]
    SoundState --> Player["Rendered File Player"]
    HoverEvents --> Player
    HealthEvents --> Player
    Player --> Media["Underlying Media Element"]
```

The host remains responsible for rendering. In particular, this module does not draw a center play button, muted badge, error overlay, loading indicator, or media element itself.

## Configuration Summary

The hooks consume the following file-playback options from the shared video contract:

| Option | Effect on this module |
| --- | --- |
| `autoPlay` | Allows muted autoplay during mount initialization when `startMuted` is active. |
| `autoPlayUnmuted` | Attempts sound-enabled playback on mount and falls back when rejected. |
| `startMuted` | Seeds muted-fallback state and mutes the element during initialization. |
| `playOnHover` | Enables pointer handlers owned by the player. |
| `playWhenHovered` | Enables host-controlled hover playback. |
| `mutedIntent` | Supplies the host’s mute preference when a hover session begins. |
| `onMutedFallbackChange` | Receives muted and blocked state changes for host-rendered controls. |
| `playerHandleRef` | Receives the imperative player handle. |
| `onEnded` | Runs when the media element emits `ended`. |

Options such as captions, looping, preload, fit, and start position belong to the rendering or source-loading layer. Use File Playback does not apply them directly.

## Operational Considerations

### Browser Policy Differences

Unmuted autoplay is inherently dependent on browser and device policy. Consumers should treat muted fallback as a normal path rather than an exceptional failure. A blocked muted playback state is distinct and should expose a play action.

### Decorative Versus Monitored Players

Use `monitored: false` for first-frame images, hover previews, and other players where a transient source failure should not display a retry overlay. Use `monitored: true` for a player the user intentionally opened or is currently watching.

### Teardown And Source Changes

The host should preserve the media reference while a player is active and allow the hooks to clean up before replacing the media element. The module tolerates teardown, but a new media element must be supplied through the same reference for initialization to occur.

### Telemetry

Only health failures call the shared failure reporter. Hover latency diagnostics are development-oriented and opt-in for production. The module does not independently classify network status, source MIME type, or server response details.

## Summary

Use File Playback provides the behavioral foundation for file video surfaces in OpenFrame. Playback Sound centralizes autoplay and mute policy, Hover Playback makes pointer intent reliable, and Playback Health turns media failures into recoverable user-facing state. Together they keep rendering concerns in the host player while making playback behavior consistent across cards, previews, and continuing-player experiences.
