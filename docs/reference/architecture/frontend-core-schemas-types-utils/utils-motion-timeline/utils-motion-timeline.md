# Utils Motion Timeline

The Utils Motion Timeline module provides a small, framework-independent clock for scripted motion scenes. It coordinates callbacks scheduled at offsets on a playing-time clock with Web Animations API instances, allowing overlapping beats, holds, and restartable scenes without a requestAnimationFrame loop.

The module is implemented in `openframe-frontend-core/src/utils/motion-timeline.ts` and exports the `MotionTimeline` contract together with its factory implementation, `createMotionTimeline`. The implementation is browser-safe to import on a server because it does not access browser APIs until `start` or an animation is requested.

## Purpose and Scope

A conventional step player assumes that one step completes before the next begins. A scripted interface scene often needs a different model: several events can overlap, their offsets can be uneven, and a pause must preserve the exact remaining position of both callbacks and animations. Utils Motion Timeline addresses that coordination problem.

The module owns two concerns:

- **When:** callbacks registered with `at` run against the scene's accumulated playing time.
- **How:** animations created with `animate` are tracked, paused, resumed, and settled as one group.

The host remains responsible for scene content and the rule that decides whether the scene is held. For example, a host can combine an autoplay preference with a pause button and pass the result to `setHeld`.

## Architecture Overview

```mermaid
flowchart LR
    Host["Scene Host"] -->|"start, setHeld, stop"| Timeline["Motion Timeline"]
    Host -->|"at delay and callback"| Queue["Beat Queue"]
    Host -->|"animate element and keyframes"| WebAnimations["Web Animations API"]
    Timeline -->|"playing-time clock"| Queue
    Timeline -->|"pause or play"| LiveAnimations["Live Animation Set"]
    Queue -->|"due callback"| Host
    LiveAnimations --> Elements["DOM Elements"]
```

`createMotionTimeline` closes over all mutable state. The returned object is the only control surface. The clock and callback queue are independent from the browser's animation clock, but `setHeld` applies the same hold state to both.

## Core Components

### Motion Timeline

`MotionTimeline` is the public TypeScript interface. Its operations are:

| Operation | Responsibility |
| --- | --- |
| `at(delayMs, fn)` | Schedule `fn` after the specified amount of playing time from the current clock position. |
| `animate(el, keyframes, options)` | Start and track one Web Animations API animation for an element. |
| `setHeld(held)` | Pause or resume the logical clock and every tracked animation. |
| `held` | Report whether the timeline is currently held. |
| `now()` | Return accumulated playing time in milliseconds. |
| `start()` | Begin clock progression and timer scheduling. |
| `stop()` | Cancel pending beats and animations and reset the playing time. |

The interface deliberately does not expose the queue, timer, clock anchor, or animation set. This prevents callers from mutating internal scheduling state and keeps lifecycle control centralized.

### Timeline Factory

`createMotionTimeline()` constructs an independent timeline instance. Each instance has its own queue, clock, timer, hold state, and live animation set, so multiple scenes can be run independently.

The factory uses `performance.now()` when available and falls back to `Date.now()`. It only uses timers to wake the main thread for the next due beat; the browser's compositor continues to run element animations through the Web Animations API.

### Motion Easing Dependency

When no easing is supplied, `animate` uses `MOTION_EASING.enter` from the sibling `motion` utility and always defaults `fill` to `forwards`. Callers may override either value through `KeyframeAnimationOptions`.

## Clock and Scheduling Model

### Playing Time, Not Wall Time

The clock advances only while all of the following are true:

1. The timeline has been started.
2. The timeline is not held.
3. `now()` or another clock operation catches the timeline up to the current wall time.

`at` stores a target time equal to the current clock plus a non-negative delay. Negative delays are treated as zero. Calling `at` before `start` queues the beat without advancing the clock; starting later activates the queue.

```mermaid
sequenceDiagram
    participant Host
    participant Timeline
    participant Timer
    participant Beat
    Host->>Timeline: at(delay, callback)
    Timeline->>Timeline: Store target at now plus delay
    Host->>Timeline: start()
    Timeline->>Timer: Schedule wake for next target
    Timer-->>Timeline: Wake near target
    Timeline->>Timeline: Catch up, capped for late wakes
    Timeline->>Beat: Run due callbacks in time order
```

### Timer-Based Wakeups

The scheduler selects the smallest target in the queue and installs one timeout. It does not poll on every animation frame. This keeps main-thread work focused on discrete scene beats while CSS and Web Animations API playback can be handled by the browser compositor.

A wake can arrive late because a tab was backgrounded or the main thread was stalled. `MAX_LATE_MS` is 64 milliseconds. The clock is allowed to advance to at most the requested target plus that allowance during a wake. Consequently, a long stall does not jump the scene arbitrarily far ahead and skip every intervening beat. Remaining beats are handled by later wakeups.

Due callbacks are sorted by target time. A callback can schedule another callback; the queue is re-evaluated after the current due set has been processed.

### Callback Failure Isolation

Each callback runs in its own `try` block. If one callback throws, the error is logged with the `[motion-timeline] a scheduled beat failed` prefix and that callback is skipped. Later callbacks and the scene continue running.

## Animation Coordination

`animate` delegates to `Element.animate` and returns the resulting `Animation`, or `null` when the supplied value is absent or does not provide an `animate` function. This makes the method safe for optional elements and for environments without the Web Animations API.

Before starting a new tracked animation, the timeline examines `el.getAnimations()` and settles only animations that belong to its own live set. Settling performs three steps:

1. Attempt to write the current computed animation state to the element with `commitStyles`.
2. Cancel the animation.
3. Remove it from the live set.

This gives each element one active timeline-owned animation at a time. A replacement therefore starts from the old animation's current state instead of allowing two timeline animations to compete over the same property. Animations owned by other code are not cancelled.

When an animation finishes, its `onfinish` handler settles it as well. Finished scenes therefore do not retain running animations. If the element has been removed from the document and `commitStyles` fails, the animation is still cancelled and released.

```mermaid
flowchart TD
    Request["animate element"] --> Capability{{"Element can animate?"}}
    Capability -->|"No"| Null["Return null"]
    Capability -->|"Yes"| Existing["Find tracked animations on element"]
    Existing --> Settle["Commit current styles and cancel old animation"]
    Settle --> Create["Create animation with defaults"]
    Create --> Hold{{"Timeline held?"}}
    Hold -->|"Yes"| Pause["Pause new animation"]
    Hold -->|"No"| Run["Let animation play"]
    Pause --> Track["Track animation"]
    Run --> Track
    Track --> Finish["On finish, commit styles and release"]
```

The default animation options are equivalent to the following values, with caller-provided options taking precedence:

```typescript
const defaults: KeyframeAnimationOptions = {
  fill: 'forwards',
  easing: MOTION_EASING.enter,
};
```

## Hold, Resume, and Lifecycle

### Holding and Resuming

`setHeld(true)` first catches up the clock to the instant the hold begins, then pauses every live animation and stops timer scheduling. While held, `now()` does not advance and no beat is executed.

`setHeld(false)` resumes the clock anchor, plays every live animation, and schedules the next queued beat. Repeating the same value is a no-op. A beat scheduled while held remains in the queue and runs only after enough playing time has elapsed after resumption.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Playing: start()
    Playing --> Held: setHeld(true)
    Held --> Playing: setHeld(false)
    Playing --> Ready: stop()
    Held --> Ready: stop()
    Ready --> Playing: start()
```

### Starting

`start()` is idempotent while the timeline is running. It records a fresh wall-time anchor and schedules the next queued beat. It does nothing when timers are unavailable, which protects non-browser or restricted runtimes.

The normal setup order is:

1. Create the timeline.
2. Register beats with `at`.
3. Create animations with `animate`.
4. Set the initial hold state if needed.
5. Call `start` when the scene is ready to move.

Animations can be created before `start`; `start` controls the logical callback clock and does not retroactively alter an animation already playing. Hosts that need the visual scene to remain still before startup should create the timeline in a held state or call `setHeld(true)` before creating animations.

### Stopping and Restarting

`stop()` clears the timeout, discards all queued beats, cancels every tracked animation, and resets the playing clock to zero. The same timeline object can then be configured again and started.

`stop()` does not change the `held` flag. A stopped timeline that was held remains held when restarted, so a host should explicitly call `setHeld(false)` when a restart is expected to play immediately.

## Typical Integration

The following framework-neutral example shows a scene with uneven, overlapping beats and a pause control. The timeline is imported from the frontend core package source represented by this module.

```typescript
import { createMotionTimeline } from './motion-timeline';

const timeline = createMotionTimeline();
const hero = document.querySelector('.hero');

if (hero) {
  timeline.animate(hero, [
    { opacity: 0, transform: 'translateY(12px)' },
    { opacity: 1, transform: 'translateY(0)' },
  ], { duration: 700 });
}

timeline.at(400, () => {
  console.log('First scene beat');
});

timeline.at(1600, () => {
  console.log('Second scene beat');
});

timeline.at(7800, () => {
  console.log('Approval beat');
});

timeline.start();

pauseButton.addEventListener('click', () => {
  timeline.setHeld(!timeline.held);
});
```

For production integration, the host should retain the timeline instance for the lifetime of the scene, call `stop()` during teardown, and ensure callbacks do not assume that their target elements still exist. `animate` handles missing elements by returning `null`, while scheduled callbacks are intentionally application code and should perform their own lifecycle checks.

## Behavioral Guarantees and Boundaries

### Guarantees

- Scheduled delays are measured in playing time.
- Holding pauses both the callback clock and timeline-owned animations.
- Callback execution is ordered by target time.
- A failing callback does not prevent later beats from running.
- A new timeline-owned animation settles the previous one on the same element.
- Finished animations are committed and removed from the live set.
- `stop()` cancels timers and animations and resets the clock.
- Importing the module does not require a browser global.

### Boundaries

- The timeline does not decide when a scene should hold; the host calls `setHeld`.
- It does not coordinate animations created by other timeline instances or unrelated code.
- It does not guarantee exact wall-clock execution after a long browser suspension; late wake handling intentionally avoids jumping far ahead.
- It does not cancel callbacks individually. Remove and rebuild the scene, or use a host-level guard in the callback, when conditional cancellation is required.
- It does not provide a frame-by-frame progress stream. Use the returned Web Animations API object or another animation-specific mechanism when progress observation is required.

## Performance Considerations

The design avoids a requestAnimationFrame callback for every visual frame. The compositor handles the motion while the main thread wakes only for scheduled beats. This is especially useful for long hero scenes containing many overlapping animations, because the timeline's JavaScript work scales with discrete events rather than display refresh rate.

The queue is small and scene-oriented: selecting the next wake and sorting due beats are performed only when scheduling or waking. The implementation favors predictable lifecycle behavior and low idle overhead over a general-purpose high-volume task scheduler.

## Source Reference

The implementation is available in [`motion-timeline.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/motion-timeline.ts) in the OpenFrame OSS Library repository. The module is published as part of `@flamingo-stack/openframe-frontend-core`.
