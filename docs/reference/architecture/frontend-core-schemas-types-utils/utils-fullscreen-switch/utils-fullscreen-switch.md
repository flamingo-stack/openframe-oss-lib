# Utils Fullscreen Switch

The Utils Fullscreen Switch module provides a framework-agnostic controller for entering and leaving browser fullscreen mode. It centralizes Fullscreen API calls, WebKit fallbacks, state synchronization, resize handling, masking, and geometry re-anchoring so page-level surfaces and element-level viewers share the same transition behavior.

The module is implemented in [`fullscreen-switch.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/fullscreen-switch.ts) and exposes two public components:

- `FullscreenSwitchController` — manages fullscreen lifecycle and transition choreography.
- `FullscreenSwitchOptions` — configures the fullscreen target, CSS classes, callbacks, and timing.

## Purpose And Scope

Fullscreen transitions can produce intermediate resized frames before the browser emits `fullscreenchange`. If a UI updates only after the event, users may see layout flicker, incorrect geometry, or a temporary unmasked viewport. Utils Fullscreen Switch addresses those problems by:

1. Masking the transition before the browser begins resizing.
2. Treating fullscreen state as event-derived rather than optimistically assigned.
3. Re-measuring geometry on every resize while the transition is masked.
4. Ending the transition after a quiet resize interval or a hard timeout.
5. Supporting both standard and WebKit-prefixed browser APIs.
6. Remaining independent of React or another UI framework.

The module does not render controls, own application state, or decide how a fullscreen button looks. Consumers provide callbacks and optional HTML classes for those concerns.

## Architecture Overview

`FullscreenSwitchController` is a small orchestration layer between a consumer surface and browser fullscreen primitives. The controller resolves an optional target at toggle time, which allows consumers to provide a late-bound element reference.

```mermaid
flowchart LR
    Consumer["Fullscreen Consumer"] --> Controller["FullscreenSwitchController"]
    Options["FullscreenSwitchOptions"] --> Controller
    Controller --> StandardApi["Standard Fullscreen API"]
    Controller --> WebkitApi["WebKit Fullscreen Fallback"]
    Controller --> Document["Document Fullscreen Events"]
    Controller --> Window["Window Resize And Keydown Events"]
    Controller --> Styling["HTML Mask And Active Classes"]
    Controller --> Geometry["Geometry Pulse Callback"]
    Controller --> State["Fullscreen Change Callback"]
```

### Consumer Shapes

The controller supports two operating shapes:

| Consumer shape | Target configuration | Fullscreen element | Typical behavior |
|---|---|---|---|
| Page-level surface | `target` omitted | `document.documentElement` | Keeps window scrolling available and can use HTML mask and active classes. |
| Element-level surface | `target` returns an element | The resolved target element | Fullscreens one viewer or embed; styling and geometry callbacks are optional. |

The target callback is evaluated when `toggle()` or `isFullscreen` runs, not when the controller is constructed. This is important for elements created after mount or replaced during a render.

## Public Components

### FullscreenSwitchOptions

`FullscreenSwitchOptions` configures behavior and provides the consumer integration points.

| Option | Type | Default | Description |
|---|---|---:|---|
| `target` | `() => HTMLElement \| null` | Page-level document element | Resolves the element to fullscreen. Omit it for page-level fullscreen. |
| `activeClass` | `string` | None | Class held on the root HTML element while the configured surface is fullscreen. |
| `switchingClass` | `string` | None | Temporary class held on the root HTML element during an enter or exit transition. |
| `onFullscreenChange` | `(isFullscreen: boolean) => void` | Required | Receives state derived from the fullscreen change event. |
| `onGeometryPulse` | `() => void` | None | Re-measures and re-anchors layout during and at the end of a switch. |
| `quietMs` | `number` | `200` | Milliseconds without a resize before a switch ends. |
| `capMs` | `number` | `1000` | Maximum duration of a switch, including failed requests. |

The `onFullscreenChange` callback is the authoritative state notification. Consumers should not treat a successful call to `toggle()` as proof that fullscreen was entered, because browser permission, platform policy, or a rejected request can prevent the transition.

### FullscreenSwitchController

The controller exposes the following public surface:

| Member | Purpose |
|---|---|
| `constructor(options)` | Stores the consumer configuration. |
| `static isSupported()` | Performs SSR-safe capability detection for the standard or WebKit API. |
| `isFullscreen` | Reports current fullscreen state from the document fullscreen element and optional target. |
| `attach()` | Installs fullscreen, WebKit fullscreen, Escape, and later resize listeners. Idempotent. |
| `detach()` | Removes listeners, clears timers, and removes configured HTML classes. Idempotent. |
| `toggle()` | Starts the mask-first choreography and requests entry or exit. |

## Fullscreen State Model

Fullscreen state is read from `document.fullscreenElement` first and `document.webkitFullscreenElement` second. For a page-level consumer, any active fullscreen element means the controller is fullscreen. For an element-level consumer, the fullscreen element must be the resolved target.

```mermaid
flowchart TD
    Query["Read Fullscreen Element"] --> Standard["document.fullscreenElement"]
    Standard --> Fallback["Use WebKit Element When Standard Is Empty"]
    Fallback --> TargetCheck{{"Target Configured?"}}
    TargetCheck -->|"No"| PageState["Fullscreen When Any Element Is Active"]
    TargetCheck -->|"Yes"| ElementState["Fullscreen When Active Element Matches Target"]
```

`isFullscreen` is a getter, so it reflects the browser's current state whenever it is read. It does not depend on a separate mutable boolean maintained by the controller.

## Lifecycle And Event Flow

Consumers should call `isSupported()` after mounting or in another browser-only context before exposing a fullscreen affordance. A typical lifecycle is:

1. Construct the controller with callbacks and optional classes.
2. Call `attach()` once the consumer is active.
3. Call `toggle()` from a user gesture.
4. Receive `onFullscreenChange` when the browser commits the state change.
5. Call `detach()` when the consumer is disposed.

```mermaid
sequenceDiagram
    participant Consumer
    participant Controller
    participant Browser
    participant Geometry

    Consumer->>Controller: attach()
    Consumer->>Controller: toggle()
    Controller->>Controller: Add switching mask
    Controller->>Browser: requestFullscreen() or exitFullscreen()
    Browser-->>Controller: resize events during viewport swap
    Controller->>Geometry: onGeometryPulse()
    Browser-->>Controller: fullscreenchange
    Controller->>Controller: Derive isFullscreen from active element
    Controller->>Consumer: onFullscreenChange(state)
    Controller->>Geometry: requestAnimationFrame geometry pulse
    Controller->>Controller: Wait for quiet resize or hard cap
    Controller->>Geometry: Final geometry pulse
    Controller->>Controller: Remove switching mask
```

### Entry And Exit Through `toggle()`

`toggle()` always calls `beginSwitch()` before interacting with the browser. This ordering is intentional:

- If fullscreen is active, the controller calls `exitFullscreen()` or `webkitExitFullscreen()`.
- Otherwise, it resolves `target` or defaults to `document.documentElement`.
- Standard entry requests `navigationUI: 'hide'` to prefer application space over browser navigation chrome.
- Rejected standard API promises are caught so a failed request does not create an unhandled rejection.
- WebKit methods are invoked when standard methods are unavailable.

The controller does not directly call `onFullscreenChange` from `toggle()`. The browser event remains the single source of truth.

### Escape Handling

Escape is a special exit path because it can bypass `toggle()`. `attach()` installs a capture-phase `keydown` listener on `window`. When the key is Escape and the controller is currently fullscreen, the listener calls `beginSwitch()` before the browser starts the exit transition.

This pre-emptive mask prevents the first resized frames of an Escape-driven exit from being displayed unmasked.

### Fullscreen Change Handling

The standard and WebKit change events share `onChange`:

1. Read the current fullscreen element.
2. Compute whether the configured page or target is fullscreen.
3. Toggle `activeClass` to match that state.
4. Re-run `beginSwitch()` as a fallback for browser-chrome-initiated transitions.
5. Schedule a geometry pulse in the next animation frame.
6. Arm the quiet-resize timer.
7. Notify `onFullscreenChange` with the derived state.

Because the event handler derives state from the browser, button-driven changes, Escape, keyboard shortcuts, and browser chrome all converge on the same state path.

## Transition Mask And Geometry Choreography

The switching class is a temporary curtain. It is added before a request or exit call and remains until the viewport has stopped resizing or the hard cap expires.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Switching: toggle or Escape
    Switching --> Switching: resize / pulse geometry / reset quiet timer
    Switching --> Switching: fullscreenchange / schedule pulse
    Switching --> Idle: quiet interval elapsed
    Switching --> Idle: hard cap elapsed
    Idle --> Detached: detach
    Detached --> [*]
```

During `Switching`:

- Every resize invokes `onGeometryPulse`.
- The quiet timer is reset after each resize.
- The quiet timer ends the switch after `quietMs` without another resize.
- The cap timer ends the switch after `capMs`, even if a request was rejected or resize events never settle.
- `endSwitch()` performs one final geometry pulse, removes the resize listener, clears both timers, and removes `switchingClass`.

The hard cap is a safety mechanism against a permanently visible mask when a pre-emptive mask is raised but the browser refuses to change fullscreen state.

## Listener And Timer Ownership

`attach()` is idempotent. Repeated calls do not register duplicate listeners. `detach()` is also idempotent and owns cleanup for all resources created by the controller:

- `fullscreenchange` listener.
- `webkitfullscreenchange` listener.
- Capture-phase Escape listener.
- Resize listener used only during an active switch.
- Quiet and hard-cap timers.
- `activeClass` and `switchingClass` on the document root.

The resize listener is not installed permanently. It is added by `beginSwitch()` and removed by `endSwitch()` or `detach()`.

## Browser Compatibility And Server Rendering

`FullscreenSwitchController.isSupported()` is safe to call when `document` does not exist. It returns `false` during server-side rendering and checks:

- Standard `requestFullscreen` or WebKit `webkitRequestFullscreen` on the document element.
- `document.fullscreenEnabled` or `document.webkitFullscreenEnabled` when available.
- A permissive fallback when an enablement flag is absent.

The implementation also supports WebKit-prefixed element and document members for older Safari and iPadOS environments. Consumers should still use `isSupported()` to gate the feature because browser and embedding policies can restrict fullscreen even when methods exist.

## Integration Guidance

### Page-Level Integration

Use page-level mode when the surface should fullscreen the document root and preserve window scrolling. Omit `target`, provide an active class for steady-state styling, and provide a switching class if the viewport needs a transition mask.

```typescript
const controller = new FullscreenSwitchController({
  activeClass: 'is-fullscreen',
  switchingClass: 'is-fullscreen-switching',
  onFullscreenChange: setFullscreen,
  onGeometryPulse: reanchorSurface,
});
```

### Element-Level Integration

Use element-level mode when a viewer or embed should fullscreen only its own element. Return the current element from `target`; omit HTML classes when the component already renders its own state.

```typescript
const controller = new FullscreenSwitchController({
  target: () => viewerElement,
  onFullscreenChange: setViewerFullscreen,
  onGeometryPulse: remeasureViewer,
});
```

The examples show the controller contract without prescribing a framework, state library, CSS naming convention, or component lifecycle mechanism.

## Failure Modes And Safeguards

| Situation | Controller behavior |
|---|---|
| Fullscreen request is rejected | Catches the rejected promise; cap timer eventually removes the mask. |
| User presses Escape | Capture listener starts the switch before browser resize; change event reports final state. |
| Browser emits resize before `fullscreenchange` | Pre-emptive switching class is already active. |
| Multiple resize events occur | Each event pulses geometry and resets the quiet timer. |
| Resize never becomes quiet | Hard cap ends the switch and removes the mask. |
| `attach()` is called twice | Second call is ignored. |
| `detach()` is called twice | Second call is ignored. |
| Target is replaced after construction | Callback resolves the current target at toggle and state-check time. |
| Consumer is rendered on the server | `isSupported()` returns `false` without touching browser APIs. |
| Target is absent during an element-level operation | Entry falls back to `document.documentElement`; consumers should ensure target availability when element-level behavior is required. |

## Operational Invariants

The implementation is designed around these invariants:

- Browser events, not optimistic requests, determine fullscreen state.
- Masking begins before a browser viewport swap whenever the controller has a switching class.
- Escape is masked in the capture phase because it bypasses the toggle control.
- Geometry is pulsed during every resize and once after the switch ends.
- Quiet-time completion is bounded by a hard cap.
- Standard and WebKit event paths share the same state and transition logic.
- Listener registration and cleanup are safe to repeat.

## Extension And Maintenance Notes

Changes to this module affect every consumer that uses the shared fullscreen implementation, including page-level decks and element-level embed viewers. Preserve the event ordering when modifying the controller:

1. Keep `beginSwitch()` before browser entry or exit calls.
2. Keep fullscreen state derived from the change event and active fullscreen element.
3. Keep Escape handling in the capture phase.
4. Keep both quiet and cap timers so the mask cannot wedge.
5. Keep standard and WebKit event and method fallbacks aligned.
6. Keep `detach()` responsible for removing classes, listeners, and timers.

The module intentionally stops at fullscreen orchestration. Layout measurement, visual styling, application state storage, and control rendering remain responsibilities of the consuming surface.
