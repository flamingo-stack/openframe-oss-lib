# Utils Motion Timeline

The Utils Motion Timeline module provides a small, framework-free clock for scripted motion scenes. It coordinates two kinds of work on one playing-time axis:

- **Scheduled beats** run callbacks after a delay measured only while the scene is playing.
- **Element animations** use the Web Animations API and are paused or resumed with the same hold state.

The module contains one core component, `MotionTimeline`, and its factory implementation, `createMotionTimeline`. It is part of the `frontend-core` library and is safe to import in server-side code because browser APIs are accessed only when the timeline is started or an animation is requested.

## Module Position

The module is implemented in `openframe-frontend-core/src/utils/motion-timeline.ts` and is published with the `@flamingo-stack/openframe-frontend-core` package. The source of truth is [motion-timeline.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/motion-timeline.ts).

The timeline is intentionally independent of scene content, UI frameworks, and autoplay policy. A host decides when the scene should hold by calling `setHeld`.

```mermaid
flowchart LR
    Host["Scene host"] -->|"start, hold, stop"| Timeline["Utils Motion Timeline"]
    Host -->|"at and animate"| Timeline
    Timeline -->|"scheduled callbacks"| Beats["Scene beats"]
    Timeline -->|"animate"| Browser["Web Animations API"]
    Browser -->|"compositor playback"| Elements["Animated elements"]
    Motion["Motion easing"] -->|"default enter easing"| Timeline
```

## Responsibilities and Boundaries

### Responsibilities

`createMotionTimeline` owns:

1. A monotonic playing-time clock.
2. A queue of callbacks keyed by target playing time.
3. A single wake timer for the next scheduled beat.
4. The active animations created through the timeline.
5. Hold and resume behavior for the clock and active animations.
6. Cleanup of callbacks, timers, and animations when stopped.

### Non-Responsibilities

The timeline does not:

- Decide what a scene beat means.
- Decide when autoplay, a pause button, or another host policy should hold playback.
- Render frames on every `requestAnimationFrame` tick.
- Own scene content or application state.
- Provide a browser fallback for elements that do not implement `animate`.

This separation lets a host combine the timeline with its own playback controls without coupling the utility to a particular framework.

## Architecture

The implementation is a closure-based state machine returned as the `MotionTimeline` interface. Internal state is private, while the returned methods are the public control surface.

```mermaid
flowchart TD
    Factory["createMotionTimeline"] --> State["Private timeline state"]
    State --> Clock["Playing-time clock"]
    State --> Queue["Beat queue"]
    State --> Active["Live animation set"]
    State --> Timer["Next-beat timeout"]
    Clock --> CatchUp["catchUp"]
    Queue --> Schedule["schedule"]
    Timer --> Wake["wake"]
    Active --> Settle["settle"]
    CatchUp --> Wake
    Wake --> Queue
    Wake --> Schedule
    Settle --> Active
```

### Internal State

| State | Purpose |
| --- | --- |
| `queue` | Stores callback records containing a target time and callback function. |
| `live` | Tracks animations created by `animate`, allowing coordinated pause, resume, and cleanup. |
| `clock` | Stores playing time in milliseconds since the current run started. |
| `anchor` | Stores the last wall-clock point used to advance the playing-time clock. |
| `timer` | Holds the timeout scheduled for the next due beat. |
| `held` | Indicates whether the timeline is paused. |
| `running` | Indicates whether the timeline has been started and not stopped. |

The wall-clock source prefers `performance.now()` and falls back to `Date.now()` when `performance` is unavailable. The public clock is not advanced while the timeline is held or stopped.

## Public API

### `at(delayMs, fn)`

Schedules `fn` for `delayMs` milliseconds of playing time from the current clock position.

Behavior:

- The delay is clamped to zero or greater.
- Calling `at` first catches the clock up if the timeline is currently playing.
- The callback remains queued while the timeline is held.
- A callback scheduled before `start` is retained and becomes eligible after the timeline starts.
- A callback is removed before invocation, so it runs at most once for that queue entry.
- Exceptions are caught, logged with the `[motion-timeline]` prefix, and skipped so later beats can continue.

The callback is not guaranteed to run at an exact wall-clock instant. The timeout wakes the main thread near the target, then the timeline decides which beats are due.

### `animate(el, keyframes, options?)`

Creates an element animation through the Web Animations API.

Behavior:

- Returns `null` if `el` is absent or does not expose an `animate` function.
- Settles and cancels any existing timeline-owned animation on the same element before starting the new one.
- Defaults to `fill: 'forwards'` and `MOTION_EASING.enter`; supplied options are applied afterward and may override those defaults.
- Tracks the new animation in the timeline's live set.
- Pauses the animation immediately when the timeline is held.
- Commits the final style and cancels the animation when it finishes, releasing it from the live set.

Settling prevents overlapping timeline-owned animations from fighting over the same element properties. If an element is no longer rendered, `commitStyles()` may fail; the implementation ignores that failure and still cancels and releases the animation.

### `setHeld(held)`

Changes whether the clock and every timeline-owned animation are held.

When the state changes, the method:

1. Catches up the clock using the old state.
2. Stores the new hold state.
3. Pauses or plays every live animation.
4. Cancels or reinstates the next-beat timer as appropriate.

Repeated calls with the current value do nothing. Holding does not clear scheduled beats or reset playing time.

### `held`

A read-only property exposing the current hold state.

### `now()`

Returns playing time in milliseconds since the current `start` call began. While playing, it first catches the clock up to the current wall time. While held, it returns the last playing-time value.

### `start()`

Starts the clock and schedules the next queued beat.

`start` is idempotent while the timeline is already running. It also does nothing when `setTimeout` is unavailable, which keeps the utility safe to load in non-browser environments. Starting does not clear the queue or reset the existing hold flag.

### `stop()`

Stops the timeline and resets the current run.

It clears the next timeout, marks the timeline as not running, removes every queued beat, cancels all tracked animations, and resets playing time to zero. The same timeline instance can be started again after stopping.

## Time and Scheduling Model

The clock advances from wall time only while both conditions are true:

- The timeline is running.
- The timeline is not held.

`at` stores an absolute target equal to the current playing time plus the normalized delay. `schedule` selects the smallest target and creates one timeout. There is no interval and no per-frame callback for scheduling.

```mermaid
sequenceDiagram
    participant Host as Scene host
    participant Timeline as Motion Timeline
    participant Timer as Timeout
    participant Beat as Scheduled beat
    Host->>Timeline: start()
    Host->>Timeline: at(delay, callback)
    Timeline->>Timer: schedule timeout for next target
    Timer->>Timeline: wake(target)
    Timeline->>Timeline: catchUp with lateness cap
    Timeline->>Beat: invoke due callbacks in time order
    Timeline->>Timer: schedule the next target
```

### Late Wake Protection

The implementation uses `MAX_LATE_MS = 64`. When a timeout fires, `wake` advances the clock no farther than the requested target plus this allowance. This prevents a sleeping tab or a stalled main thread from jumping the scene arbitrarily far ahead in one wake.

A wake may therefore process only the beats that are due within the capped clock position. Remaining beats stay queued for a later wake. The clock never moves backward, even if another caller observed a later value before an overdue timer was handled.

### Ordering and Reentrancy

Due entries are selected and sorted by target time before invocation. A callback can schedule another callback through `at`; that new entry is handled by the next scheduling pass rather than being inserted into the current due list. If multiple callbacks share a target time, their relative ordering follows the queue's stable sort behavior.

## Animation Coordination

The timeline separates animation ownership from browser animation discovery:

1. `animate` checks whether the target can animate.
2. It inspects animations on that element.
3. It settles only animations present in the timeline's `live` set.
4. It creates and tracks the replacement animation.
5. It pauses the replacement immediately when held.
6. On finish, it commits the end state, cancels the animation, and removes it from `live`.

This means externally created animations are not canceled by this utility. Only animations created and tracked by the same timeline instance are coordinated or canceled.

```mermaid
flowchart TD
    Request["animate request"] --> Valid["Element supports animate"]
    Valid -->|"No"| NullResult["Return null"]
    Valid -->|"Yes"| Existing["Find existing element animations"]
    Existing --> Owned["Settle timeline-owned animations"]
    Owned --> Create["Create replacement animation"]
    Create --> Track["Add to live set"]
    Track --> HeldCheck{"Held?"}
    HeldCheck -->|"Yes"| Pause["Pause animation"]
    HeldCheck -->|"No"| Play["Allow playback"]
    Pause --> Finish["Finish callback"]
    Play --> Finish
    Finish --> Commit["Commit final styles"]
    Commit --> Cancel["Cancel and release"]
```

## Hold, Resume, and Stop Flows

### Hold and Resume

Holding freezes the utility's clock and pauses every animation in `live`. The queue remains unchanged. On resume, all tracked animations play again and the next timeout is scheduled from the preserved playing-time position.

```mermaid
flowchart LR
    Playing["Playing"] -->|"setHeld(true)"| Held["Held"]
    Held -->|"clock stays fixed"| Held
    Held -->|"setHeld(false)"| Playing
    Playing -->|"clock advances and timer wakes"| Beats["Due beats run"]
    Held -->|"queued beats remain"| Queue["Beat queue"]
    Beats --> Playing
```

### Stop and Restart

Stopping is a destructive reset for the current run. It differs from holding because it removes queued beats, cancels animations, and resets `now()` to zero. A subsequent `start` only restarts work that the host schedules afterward; previously queued callbacks do not return.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Running: start
    Running --> Held: setHeld(true)
    Held --> Running: setHeld(false)
    Running --> Ready: stop
    Held --> Ready: stop
    Ready --> Running: start
```

## Failure and Compatibility Behavior

| Situation | Result |
| --- | --- |
| Missing element | `animate` returns `null`. |
| Element lacks Web Animations API support | `animate` returns `null`. |
| Scheduled callback throws | Error is logged and later callbacks continue. |
| `commitStyles()` cannot apply | The error is ignored, then the animation is canceled and released. |
| `start()` is called twice | The second call has no effect. |
| `stop()` is called while idle | The timeline remains reset and reusable. |
| Hold state is unchanged | `setHeld` returns without rescheduling or touching animations. |
| Timer wakes late | Clock advancement is capped by the target plus 64 milliseconds. |
| Timeline is imported on a server | Import is safe; browser work is deferred until method calls that need it. |

## Integration Guidance

A scene host should treat the timeline as an orchestration primitive:

1. Create one timeline for one scripted scene.
2. Register scene beats with `at` and element transitions with `animate`.
3. Call `start` only when the scene is ready to move.
4. Combine autoplay state and explicit user controls before passing the result to `setHeld`.
5. Call `stop` when the scene is discarded or needs a full reset.

The host should not use `now()` as a frame-rendering loop. The utility deliberately wakes only for scheduled beats, while the browser compositor handles Web Animations playback.

```typescript
import { createMotionTimeline } from './motion-timeline';

const timeline = createMotionTimeline();

timeline.at(400, () => showQuestion());
timeline.at(1600, () => showSecondQuestion());
timeline.at(7800, () => showApproval());

timeline.animate(panel, [
  { opacity: 0, transform: 'translateY(8px)' },
  { opacity: 1, transform: 'translateY(0)' },
]);

timeline.setHeld(userPaused || !autoplayEnabled);
timeline.start();
```

The example illustrates the API shape only. Scene-specific callback names, element ownership, and autoplay policy belong to the consuming host.

## Operational Considerations

- **One timeline per independent scene:** Sharing a timeline couples the scenes' hold state, clock, queue, and animation cleanup.
- **Schedule before or after start:** Both are supported. Scheduling before start prepares the scene, while scheduling during playback uses the current playing-time position.
- **Do not rely on exact timestamps:** Timers are wake-up hints. Browser scheduling, visibility throttling, and main-thread work can affect when callbacks run.
- **Use stop for teardown:** Holding preserves work for later playback. Stopping intentionally discards queued beats and active animations.
- **Keep callbacks resilient:** One failed callback does not stop the scene, but the failed beat is skipped and is not retried.
- **Understand animation ownership:** Only animations created by the current timeline instance are settled, paused, resumed, or canceled.

## Summary

Utils Motion Timeline provides deterministic scene-relative timing without a frame loop. Its central guarantees are preserved playing time during holds, ordered one-shot beats, coordinated Web Animations playback, single-animation ownership per timeline-managed element, capped recovery from late timers, and complete teardown through `stop`. The result is a focused utility that lets frontend scenes coordinate motion and timed events while leaving content and playback policy to their host components.
