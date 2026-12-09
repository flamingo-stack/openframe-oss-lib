# Utils Scroll Into View

The Utils Scroll Into View module provides the shared browser-side implementation for moving a target element into view. It supports both document scrolling and scrolling inside the nearest real scrollable ancestor, accounts for sticky page chrome, follows layout changes while moving, respects reduced-motion preferences, and stops when the user takes control.

The module is part of the frontend utility layer exposed by the `@flamingo-stack/openframe-frontend-core` package. Its implementation is located in [`scroll-into-view.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/scroll-into-view.ts).

## Module Scope

The module contains one public options interface and three public functions:

- `ScrollElementIntoViewOptions` describes the scroll request.
- `getScrollableAncestor` identifies the element that should receive scrolling.
- `declaredScrollMarginTop` reads the target element's CSS scroll margin.
- `scrollElementIntoView` performs an instant or animated scroll.

The implementation also maintains module-level state so only one smooth scroll animation is active at a time.

## Architecture Overview

The utility separates target discovery, geometry calculation, motion policy, and animation cancellation. The selected scroller is resolved once at the beginning of a request, while the target position and scroll bounds are recalculated on every animation frame.

```mermaid
flowchart LR
    Caller["UI caller"] --> Entry["scrollElementIntoView"]
    Entry --> Ancestor["getScrollableAncestor"]
    Entry --> Margin["declaredScrollMarginTop"]
    Entry --> Geometry["Live target geometry"]
    Geometry --> Bounds["Live scroll bounds"]
    Bounds --> Policy{{"Motion policy"}}
    Policy -->|"Instant or reduced motion"| Write["One synchronous write"]
    Policy -->|"Smooth motion"| Tween["requestAnimationFrame tween"]
    Gesture["Wheel or touch gesture"] --> Cancel["cancelActiveScroll"]
    Cancel --> Tween
    Write --> Scroller["Window or ancestor scroller"]
    Tween --> Scroller
```

## Core Components

### Scroll Element Into View Options

`ScrollElementIntoViewOptions` configures how `scrollElementIntoView` positions the target.

| Option | Type | Default | Description |
| --- | --- | --- | --- |
| `headerOffset` | `number` | `0` | Pixels subtracted from the target position so it appears below sticky chrome. A common hub-header value is `96`. |
| `behavior` | `ScrollBehavior` | `'smooth'` | Uses the self-driven tween for `'smooth'`; `'instant'` and `'auto'` perform one synchronous write. |
| `adjustTargetY` | `(rawTargetY: number) => number` | Not set | Transforms the calculated target position. This is useful when the caller knows about a layout shift that is not yet represented by the current geometry. |
| `durationMs` | `number` | `320` | Duration of smooth motion in milliseconds. It has no effect on instant scrolling or reduced-motion scrolling. |

The callback passed as `adjustTargetY` receives the raw target after the header offset has been applied. Its return value is then clamped to the current scrollable range.

## Scroller Selection

`getScrollableAncestor` walks from the target's parent toward the root and returns the nearest ancestor that satisfies both conditions:

1. Its computed `overflow-y` is `auto`, `scroll`, or `overlay`.
2. Its `scrollHeight` is greater than its `clientHeight`.

If no ancestor qualifies, the helper uses the window and document as the scroller. This supports both ordinary document pages and fixed-height application shells whose content scrolls inside a main container.

`overflow: hidden` and `overflow: clip` are intentionally excluded. A wrapper that clips content for presentation therefore does not intercept the request from the actual scrolling container.

```mermaid
flowchart TD
    Start["Target element"] --> Parent["Inspect parent ancestor"]
    Parent --> IsContainer{{"Scrollable overflow and extra height?"}}
    IsContainer -->|"Yes"| ElementScroller["Use ancestor scrollTop"]
    IsContainer -->|"No"| MoreParents{{"Another ancestor?"}}
    MoreParents -->|"Yes"| Parent
    MoreParents -->|"No"| WindowScroller["Use window scrollY"]
```

The selected scroller is fixed for the lifetime of a request. Reads and writes are routed consistently through either:

- `container.scrollTop` for an ancestor scroller, or
- `window.scrollY` and `window.scrollTo` for document scrolling.

## Target Geometry

The target is positioned at the top of the selected viewport, subject to two offset sources:

- `headerOffset`, supplied by the caller.
- The target's declared CSS `scroll-margin-top`, read by `declaredScrollMarginTop`.

The larger value wins. This makes programmatic scrolling agree with native anchor behavior when a page declares additional sticky chrome on the target itself.

For an ancestor scroller, the raw target is calculated from the target's rectangle relative to the container's rectangle. For document scrolling, it is calculated from the target's viewport top plus the current window scroll position. The optional adjustment callback runs after this calculation and before clamping.

The final value is clamped between zero and the live maximum scroll position. The maximum is based on `scrollHeight - clientHeight` for an ancestor or the document height minus the viewport height for the window.

## Motion And Cancellation

### Instant Paths

The helper writes the computed position immediately when any of the following is true:

- `behavior` is `'instant'`.
- `behavior` is `'auto'`.
- The browser reports `prefers-reduced-motion: reduce`.

Instant paths do not register gesture listeners or schedule animation frames.

### Smooth Path

Smooth motion uses a self-driven `requestAnimationFrame` tween rather than native `scrollTo({ behavior: 'smooth' })`. Each frame:

1. Captures the starting scroll position on the first frame.
2. Recomputes the target element's position.
3. Recomputes the reachable maximum scroll position.
4. Calculates progress from elapsed time and `durationMs`.
5. Applies an ease-out cubic curve.
6. Writes the resulting position immediately.

Because the position is written directly every frame, browser scroll anchoring and other synchronous corrections cannot permanently cancel the motion. Recomputing geometry also lets the animation follow a target while a drawer expands, an image loads, or surrounding content reflows.

```mermaid
sequenceDiagram
    participant Caller as Caller
    participant Helper as Scroll helper
    participant Browser as Browser layout
    participant Scroller as Selected scroller
    Caller->>Helper: Request smooth scroll
    Helper->>Helper: Cancel previous request
    Helper->>Helper: Resolve window or ancestor
    loop Until duration completes
        Helper->>Browser: Read target geometry and scroll bounds
        Browser-->>Helper: Current layout values
        Helper->>Scroller: Write eased position immediately
    end
    Helper->>Browser: Recompute final target
    Helper->>Scroller: Write exact final position
    Helper-->>Caller: Animation state is complete
```

### Single Active Animation

The module-level `activeRaf` handle identifies the current animation frame. `teardownActive` stores cleanup for the current gesture listeners. Before starting a new request, `cancelActiveScroll`:

- Cancels the pending animation frame.
- Removes the current wheel and touch listeners.
- Clears the active state.

Consequently, a new call supersedes an older call rather than allowing two animations to compete for the same scroll position.

### User Intent

Smooth scrolling listens for `wheel` and `touchmove` on `window` with passive listeners. Either event cancels the animation immediately. Keyboard events are not treated as cancellation signals because opening a ticket composer may focus an input while the scroll should continue.

## Process Flow

```mermaid
flowchart TD
    Request["Scroll request"] --> Safe["Window available and target present?"]
    Safe -->|"No"| NoOp["Return without side effects"]
    Safe -->|"Yes"| Resolve["Resolve scroller and read options"]
    Resolve --> CancelPrevious["Cancel active animation"]
    CancelPrevious --> Reduced{{"Instant, auto, or reduced motion?"}}
    Reduced -->|"Yes"| ComputeInstant["Compute and clamp live target"]
    ComputeInstant --> WriteInstant["Write once"]
    Reduced -->|"No"| Listen["Register wheel and touch cancellation"]
    Listen --> Frame["Schedule animation frame"]
    Frame --> ComputeFrame["Recompute target and bounds"]
    ComputeFrame --> WriteFrame["Write eased position"]
    WriteFrame --> Complete{["Duration complete?"]}
    Complete -->|"No"| Frame
    Complete -->|"Yes"| FinalWrite["Write exact final target and teardown"]
    Gesture["User wheel or touch"] --> CancelPrevious
```

## Runtime Behavior

### Server-Side Rendering Safety

The entry function returns immediately when `window` is unavailable. It also treats a `null` or `undefined` target as a no-op. Callers can therefore pass a DOM ref without adding a separate defensive branch, and importing the utility does not require a browser at evaluation time.

### Layout Shifts

The helper deliberately avoids caching the target's absolute position. A target can move during an animation because of expanding content, collapsing siblings, asynchronous media, or list rendering. Live geometry and live bounds are read on every frame so the motion converges on the target's current resting location.

### Sticky Chrome

Callers can supply a baseline offset through `headerOffset`. The target can independently declare a larger `scroll-margin-top` when a page has additional sticky navigation. The effective offset is always the larger of those values.

### Reachability

The final target is constrained to the selected scroller's reachable range. This prevents writes beyond the current end of a container while its content is still expanding. As the content grows, subsequent frames can use the larger live maximum.

## Integration Points

The source comments identify this helper as the common implementation for several frontend behaviors, including:

- Expanding ticket-drawer navigation.
- Hash navigation performed by the library's navigation executor.
- Documentation-tree navigation.
- Delivery navigation using a `focus` query parameter.
- Sticky-section navigation.

These callers share the same cancellation behavior, sticky-header handling, nested-container support, and layout-shift resilience instead of implementing separate scrolling policies.

## Usage Pattern

A caller supplies an element and optionally an offset or motion policy. The following example demonstrates the public API without depending on a particular component framework.

```typescript
import { scrollElementIntoView } from '@flamingo-stack/openframe-frontend-core'

scrollElementIntoView(targetElement, {
  headerOffset: 96,
  behavior: 'smooth',
  durationMs: 320,
})
```

For a deep-link or a programmatic focus move, an instant request avoids introducing an animation:

```typescript
scrollElementIntoView(targetElement, {
  behavior: 'instant',
})
```

When a caller knows that an adjacent layout operation changes the intended position, it can adjust the computed target:

```typescript
scrollElementIntoView(targetElement, {
  headerOffset: 96,
  adjustTargetY: (rawTargetY) => rawTargetY - drawerHeightDelta,
})
```

## Maintenance Considerations

When changing this module, preserve the following invariants:

- Resolve the scroller once per request so reads and writes remain consistent.
- Keep `overflow: hidden` and `overflow: clip` out of scroll-container detection.
- Recompute target geometry and maximum scroll on each animation frame.
- Clamp every computed target to the current scrollable range.
- Cancel the previous animation before starting another one.
- Remove wheel and touch listeners on cancellation and completion.
- Keep reduced-motion and instant behavior synchronous.
- Preserve the final exact write after the tween completes.

These invariants are central to the module's purpose: predictable navigation that works in both window-scrolled pages and nested application shells without fighting browser layout behavior or user gestures.

## Summary

Utils Scroll Into View is a small but system-wide frontend primitive. It standardizes element positioning across the OpenFrame interface by combining CSS-aware offsets, nested-scroller detection, cancellation-proof frame writes, live layout tracking, reduced-motion support, and explicit user-interaction cancellation. Its single-animation model ensures that navigation requests remain deterministic even when UI transitions and asynchronous layout changes occur at the same time.
