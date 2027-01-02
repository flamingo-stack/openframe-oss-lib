# Utils Scroll Into View

The Utils Scroll Into View module provides the shared scrolling primitive used by OpenFrame frontend features that need to reveal an element below sticky interface chrome. It supports both document scrolling and scrolling inside a nested, overflow-enabled container, while remaining resilient to layout shifts, browser scroll anchoring, repeated invocations, and user interruption.

The implementation is defined in [`openframe-frontend-core/src/utils/scroll-into-view.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/scroll-into-view.ts).

## Purpose And Scope

The module centralizes scroll behavior so callers do not each need to solve the same browser and application-shell problems. Its responsibilities are:

- Finding the actual scroll container for a target element.
- Converting the target element's geometry into a scroll position below sticky chrome.
- Respecting the target's CSS `scroll-margin-top` declaration.
- Providing instant and self-driven smooth scrolling modes.
- Recomputing geometry and the maximum reachable scroll position during every animation frame.
- Ensuring only one module-managed scroll animation is active at a time.
- Cancelling animation when the user begins a wheel or touch scroll.
- Avoiding browser-only work during server-side rendering.

The module does not own navigation, focus management, routing, or layout changes. Callers are responsible for deciding when an element should be revealed and for supplying any application-specific target adjustment.

## Architecture Overview

The module is a small, browser-facing utility with three layers: public configuration, scroll-container and offset resolution, and a stateful animation driver.

```mermaid
flowchart TD
    Caller["Feature Caller"] --> Entry["scrollElementIntoView"]
    Entry --> Resolve["Resolve Scroll Container"]
    Entry --> Offset["Resolve Header And CSS Offset"]
    Entry --> Mode{{"Instant Or Smooth?"}}
    Mode -->|"Instant"| Write["Write Final Scroll Position"]
    Mode -->|"Smooth"| Tween["Run requestAnimationFrame Tween"]
    Resolve --> Window["Window Scroller"]
    Resolve --> Ancestor["Scrollable Ancestor"]
    Offset --> Target["Target Geometry"]
    Tween --> Target
    Tween --> Write
    Gesture["Wheel Or Touch Gesture"] --> Cancel["Cancel Active Tween"]
    Cancel --> Write
```

### Runtime Context

The module is part of the `frontend-core` library and is intended for browser-based UI code. The exported scrolling function is SSR-safe: it returns before reading browser globals when `window` is unavailable, and it treats a missing target as a no-op.

The utility is suitable for fixed-height application shells, including layouts where the document itself does not scroll and the content is hosted in a scrollable `main` element.

## Public API

### `ScrollElementIntoViewOptions`

`ScrollElementIntoViewOptions` configures how a target is revealed.

| Option | Type | Default | Description |
| --- | --- | --- | --- |
| `headerOffset` | `number` | `0` | Pixels to subtract from the target's computed top position. Use this for sticky headers or other fixed chrome. |
| `behavior` | `ScrollBehavior` | `'smooth'` | Uses the self-driven tween for `'smooth'`. `'instant'` and `'auto'` perform one synchronous write. |
| `adjustTargetY` | `(rawTargetY: number) => number` | Not set | Converts the computed raw target into the final target. Useful when a caller knows that a layout shift is not yet represented by current geometry. |
| `durationMs` | `number` | `320` | Smooth-animation duration in milliseconds. It is ignored by instant paths. |

The effective offset is the larger of `headerOffset` and the target's declared CSS `scroll-margin-top`. This makes the helper compatible with both shared header conventions and anchor-specific sticky layout requirements.

### `scrollElementIntoView`

```typescript
scrollElementIntoView(
  target: HTMLElement | null | undefined,
  options?: ScrollElementIntoViewOptions,
): void
```

The function reveals `target` at the top of its effective scroll viewport, after applying the effective offset and clamping the result to the live scroll range.

Behavioral guarantees include:

- `null` and `undefined` targets do nothing.
- Calls made during SSR do nothing.
- A new call cancels the previous module-managed animation.
- Reduced-motion preferences select the instant path.
- User wheel and touch gestures cancel an active smooth animation.
- Smooth scrolling writes numeric positions directly instead of delegating to native smooth scrolling.

### `getScrollableAncestor`

```typescript
getScrollableAncestor(el: HTMLElement): HTMLElement | null
```

The function walks through the target's ancestors and returns the nearest element whose computed vertical overflow is `auto`, `scroll`, or `overlay`, and whose `scrollHeight` exceeds its `clientHeight`.

It intentionally excludes `hidden` and `clip`. Those values can be used for visual containment or clipping without making the element the intended scrolling surface. If no qualifying ancestor exists, the caller should use the window/document scroller.

### `declaredScrollMarginTop`

```typescript
declaredScrollMarginTop(target: HTMLElement): number
```

The function reads the target's computed `scroll-margin-top`, parses it as a number, and returns `0` when the value is not finite. The result is used as an anchor-level offset and can override a smaller caller-provided header offset.

## Scroll-Container Resolution

The helper resolves the scroller once at the start of a call. This prevents a smooth animation from switching between the window and an ancestor if layout changes occur while the tween is running.

```mermaid
flowchart LR
    TargetElement["Target Element"] --> Parent["Walk Parent Elements"]
    Parent --> Overflow{{"Overflow Is Auto, Scroll, Or Overlay?"}}
    Overflow -->|"No"| Next["Continue To Parent"]
    Next --> Parent
    Overflow -->|"Yes"| Capacity{{"Scroll Height Exceeds Client Height?"}}
    Capacity -->|"No"| Next
    Capacity -->|"Yes"| Container["Use Ancestor As Scroller"]
    Parent --> None["No Qualifying Ancestor"]
    None --> WindowScroller["Use Window"]
```

For an ancestor container, the module reads and writes `scrollTop`. For the document path, it reads `window.scrollY` and writes through `window.scrollTo(0, y)`. The target's position is calculated relative to the selected container when one exists, or relative to the document when the window is the scroller.

## Target Calculation

The target position is calculated as follows:

1. Select the greater of `headerOffset` and `scroll-margin-top`.
2. Measure the target's current position relative to the selected scroller.
3. Subtract the effective offset so the target lands below sticky chrome.
4. Apply `adjustTargetY`, if supplied.
5. Clamp the result between zero and the scroller's current maximum scroll position.

For a nested container, the raw target is conceptually:

```text
container.scrollTop + targetTopWithinContainer - effectiveOffset
```

For the window path, it is conceptually:

```text
targetTopWithinViewport + window.scrollY - effectiveOffset
```

The maximum is recomputed during each smooth-scroll frame. This matters when opening drawers, loading images, or rendering additional content changes the scrollable height while the animation is in progress.

## Smooth-Scroll Process

Native `window.scrollTo({ behavior: 'smooth' })` is deliberately not used. Browser scroll anchoring, a second programmatic scroll, or an unrestricted `focus()` call can abort native smooth scrolling. The module instead uses an explicitly scheduled `requestAnimationFrame` tween and writes an instantaneous numeric position on every frame.

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Helper as "Scroll Helper"
    participant Browser as "Browser Layout"
    participant Scroller as "Window Or Container"
    participant User as "User"

    Caller->>Helper: "Request smooth scroll"
    Helper->>Helper: "Cancel prior animation"
    Helper->>Browser: "Resolve target geometry"
    Helper->>Scroller: "Read initial scroll position"
    loop "Until duration completes"
        Helper->>Browser: "Recompute target and live maximum"
        Helper->>Helper: "Apply ease-out cubic interpolation"
        Helper->>Scroller: "Write numeric scroll position"
        Browser-->>Helper: "Layout may shift"
    end
    Helper->>Browser: "Recompute final target"
    Helper->>Scroller: "Write exact final position"
    Helper->>Helper: "Remove gesture listeners"
    User-->>Helper: "Wheel or touch input"
    Helper->>Helper: "Cancel animation and remove listeners"
```

### Tween State

The module keeps two module-level values:

- `activeRaf` stores the current animation-frame handle.
- `teardownActive` stores cleanup for the current wheel and touch listeners.

Calling `cancelActiveScroll` cancels the scheduled frame, removes the listeners, and clears the active state. This gives the module a single-animation invariant: a new request always wins over an older request.

The first animation frame captures the current scroll position as `startY`. Each subsequent frame computes a fresh target and interpolates between `startY` and that target using `easeOutCubic`:

```text
easeOutCubic(t) = 1 - (1 - t)^3
```

The final frame performs an additional exact write using a newly computed target to remove any sub-pixel gap left by interpolation.

## Instant And Reduced-Motion Paths

The helper takes a synchronous path when any of the following is true:

- `behavior` is `'instant'`.
- `behavior` is `'auto'`.
- `prefers-reduced-motion: reduce` matches through `window.matchMedia`.

The function still resolves and clamps the target normally, but performs only one write. This avoids a tween and avoids an anchoring race for deep-link landing and programmatic focus moves. Reduced-motion handling is evaluated after cancelling any earlier active animation, so an instant request also terminates a previous smooth request.

## Cancellation And User Control

An active smooth animation listens for `wheel` and `touchmove` on `window` with passive listeners. Either event invokes the same cancellation path used by a newer programmatic request.

Keyboard events are not treated as cancellation signals. This is intentional: some UI flows focus a composer while scrolling, and typing should not interrupt the scroll merely because focus changed or a key was pressed.

The helper does not cancel on arbitrary layout changes. Instead, it continues to recompute geometry and overwrites intervening scroll corrections on the next frame. A genuine wheel or touch gesture is treated as explicit user intent and takes precedence.

## Layout-Shift Resilience

The implementation addresses two independent layout-shift problems:

### Moving Target Geometry

A target can move while a drawer expands, a sibling collapses, an image obtains its dimensions, or a list re-renders. Because `computeTarget` is called on every frame, the animation follows the target's current position rather than a stale position captured at the beginning.

### Growing Scroll Range

The reachable maximum can also change while content expands. The helper recomputes the maximum from either:

- `scrollHeight - clientHeight` for a nested container.
- `document.documentElement.scrollHeight - window.innerHeight` for the window path.

The computed target is clamped to this live maximum on every frame.

If the caller has additional knowledge that geometry cannot yet express, `adjustTargetY` can apply a final correction after the raw position has been calculated and before clamping.

## Component Interaction Model

```mermaid
flowchart TD
    Options["ScrollElementIntoViewOptions"] --> Resolution["Container And Offset Resolution"]
    Target["HTMLElement Target"] --> Resolution
    Resolution --> Compute["computeTarget"]
    Compute --> Geometry["Bounding Client Rect"]
    Compute --> Margin["CSS Scroll Margin"]
    Compute --> Adjustment["Optional adjustTargetY"]
    Compute --> Clamp["Clamp To Live Maximum"]
    Clamp --> Instant["Synchronous Write"]
    Clamp --> Frame["Animation Frame Write"]
    Frame --> Recompute["Recompute On Next Frame"]
    Recompute --> Compute
    Gesture["Wheel Or Touchmove"] --> Teardown["cancelActiveScroll"]
    Teardown --> Frame
```

The `ScrollElementIntoViewOptions` interface is the configuration boundary. The target element supplies geometry and CSS offset information. The resolver selects the scroll surface. The target calculator produces a valid numeric position. Finally, either the instant writer or the animation-frame loop drives the selected surface.

## Usage Patterns

### Standard Sticky Header

```typescript
scrollElementIntoView(sectionElement, {
  headerOffset: 96,
});
```

This uses smooth motion by default and places the section below a 96-pixel header, unless the section declares a larger `scroll-margin-top`.

### Instant Deep-Link Landing

```typescript
scrollElementIntoView(targetElement, {
  behavior: 'instant',
  headerOffset: 96,
});
```

Use this when the caller is resolving an initial hash or needs a synchronous programmatic move.

### Layout-Aware Adjustment

```typescript
scrollElementIntoView(targetElement, {
  headerOffset: 96,
  adjustTargetY: (rawTargetY) => rawTargetY - collapsedSiblingHeight,
});
```

The adjustment should represent a caller-known correction. It is applied on each frame, so it should remain deterministic for the current layout state.

### Custom Duration

```typescript
scrollElementIntoView(targetElement, {
  durationMs: 480,
});
```

The duration affects smooth mode only. Instant mode and reduced-motion mode remain synchronous regardless of this value.

## Operational Invariants

Maintainers should preserve these invariants when changing the module:

1. **One active animation:** a new request cancels the old request before starting another.
2. **One selected scroller:** resolve the window or ancestor once per invocation.
3. **Fresh geometry:** recompute target geometry and maximum range on every smooth frame.
4. **User priority:** wheel and touch intent must stop programmatic motion.
5. **Reduced-motion compliance:** never animate when the user requests reduced motion.
6. **CSS compatibility:** a target's larger `scroll-margin-top` must not be ignored.
7. **SSR safety:** browser globals must not be accessed before the environment check.
8. **Exact completion:** perform a final target computation and write at animation completion.
9. **Listener cleanup:** every smooth-scroll exit path must remove gesture listeners.
10. **Container correctness:** `overflow: hidden` and `overflow: clip` must not accidentally become the selected scroll surface.

## Edge Cases And Failure Behavior

- If the target is absent, the function returns without side effects.
- If `window` is unavailable, the function returns without attempting DOM access.
- If no scrollable ancestor exists, the document/window path is used.
- If a CSS margin is missing, malformed, or non-finite, its contribution is treated as zero.
- If the computed target is negative, it is clamped to zero.
- If content is shorter than the viewport, the target is clamped to the maximum of zero and the available range.
- If a gesture arrives during smooth motion, the current position is left where the user took control.
- If a newer call arrives, the earlier animation is abandoned and the newer call determines the final behavior.

## Testing Considerations

Tests for this module should validate observable scrolling behavior rather than implementation timing alone. Important scenarios include:

- Window scrolling when no qualifying ancestor exists.
- Scrolling a fixed-height ancestor with `overflow-y: auto`.
- Ignoring `overflow-y: hidden` and `overflow-y: clip` wrappers.
- Applying the larger of `headerOffset` and `scroll-margin-top`.
- Applying `adjustTargetY` before clamping.
- Recomputing a moving target during animation.
- Recomputing a growing container or document maximum.
- Cancelling a prior animation when a new call begins.
- Cancelling on `wheel` and `touchmove` but not on keyboard input.
- Choosing the instant path for `'instant'`, `'auto'`, and reduced motion.
- Cleaning up animation-frame and event-listener state after completion or cancellation.
- Returning safely for a missing target and in an SSR-like environment.

## Summary

Utils Scroll Into View is the canonical scroll coordinator for frontend-core. It combines scroll-container discovery, sticky-header compensation, CSS anchor margins, layout-shift tracking, reduced-motion support, and explicit user cancellation in one reusable implementation. Its central design choice is to own the animation with per-frame numeric writes, allowing OpenFrame interfaces to reveal content reliably even when the surrounding layout is dynamic or the page scrolls inside an application shell.
