# Utils Fullscreen Switch

The Utils Fullscreen Switch module provides the shared, framework-agnostic fullscreen controller used by OpenFrame frontend surfaces. It centralizes Fullscreen API access, WebKit compatibility, fullscreen state synchronization, transition masking, and geometry stabilization so page-level decks and element-level embed viewers do not each need to reproduce browser-specific fullscreen behavior.

The module is published as part of [`@flamingo-stack/openframe-frontend-core`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/fullscreen-switch.ts). The repository currently publishes that package at version `0.0.108`.

## Purpose and Scope

Fullscreen transitions are not a single synchronous operation. Browser chrome can resize the viewport before the `fullscreenchange` event arrives, Escape can exit fullscreen without going through the controller's toggle method, and some browsers require prefixed APIs. The Utils Fullscreen Switch module addresses these conditions with one controller and a small options interface.

The controller supports two consumer shapes:

- **Page-level surfaces** omit `target`. The controller requests fullscreen for `document.documentElement`, preserving window scrolling for surfaces such as a deck.
- **Element-level surfaces** provide `target`. The controller requests fullscreen for that element and reports fullscreen only when that specific element is the active fullscreen element.

The controller does not render UI and does not depend on React. Consumers provide callbacks for state changes and optional geometry remeasurement.

## Architecture Overview

`FullscreenSwitchOptions` is the configuration boundary. `FullscreenSwitchController` owns browser event listeners, API calls, transition timers, and class management. The consumer remains responsible for the control that calls `toggle()`, the visual styling associated with configured classes, and applying geometry updates after `onGeometryPulse`.

```mermaid
flowchart LR
    Consumer["Fullscreen surface consumer"] --> Options["FullscreenSwitchOptions"]
    Options --> Controller["FullscreenSwitchController"]
    Controller --> StandardApi["Standard Fullscreen API"]
    Controller --> WebkitApi["WebKit Fullscreen fallback"]
    Controller --> Events["fullscreenchange, keydown, resize"]
    Controller --> Classes["Optional html classes"]
    Controller --> StateCallback["onFullscreenChange"]
    Controller --> GeometryCallback["onGeometryPulse"]
```

### Core Components

#### FullscreenSwitchOptions

`FullscreenSwitchOptions` describes the controller's integration points:

| Option | Type | Default | Purpose |
| --- | --- | --- | --- |
| `target` | `() => HTMLElement \| null` | Omitted | Resolves the element to fullscreen at toggle time. Omitting it selects `document.documentElement`. |
| `activeClass` | `string` | None | Class kept on the `html` element while the configured fullscreen target is active. |
| `switchingClass` | `string` | None | Class kept on the `html` element during the enter or exit transition. |
| `onFullscreenChange` | `(isFullscreen: boolean) => void` | Required | Receives state derived from the fullscreen change event. |
| `onGeometryPulse` | `() => void` | None | Requests remeasurement and reanchoring after viewport geometry changes. |
| `quietMs` | `number` | `200` | Duration without resize events before a transition ends. |
| `capMs` | `number` | `1000` | Maximum transition duration and mask-wedge failsafe. |

The `target` callback is intentionally resolved when `toggle()` or `isFullscreen` runs rather than when the controller is constructed. This supports lazily mounted or replaced viewer elements.

#### FullscreenSwitchController

`FullscreenSwitchController` exposes the following public API:

| Member | Description |
| --- | --- |
| `new FullscreenSwitchController(options)` | Creates a controller around a consumer's callbacks and optional target and classes. |
| `FullscreenSwitchController.isSupported()` | Performs SSR-safe feature detection for standard or WebKit fullscreen entry and fullscreen availability. |
| `isFullscreen` | Reads the current fullscreen element. For element-level consumers, it returns true only for the configured target. |
| `attach()` | Installs fullscreen, WebKit fullscreen, Escape, and later resize listeners. The operation is idempotent. |
| `detach()` | Removes listeners, clears timers, and removes configured classes. The operation is idempotent. |
| `toggle()` | Applies the transition mask and requests entry or exit through the standard API or WebKit fallback. |

## Fullscreen State Model

The controller treats the browser's fullscreen change event as the sole authority for fullscreen state. It does not set state optimistically when `toggle()` is called. This means an Escape key, browser chrome action, keyboard shortcut, failed request, and button action all converge on the same state calculation when the browser reports the resulting transition.

For a page-level consumer, any active fullscreen element makes `isFullscreen` true. For an element-level consumer, the active fullscreen element must be the callback-resolved target.

```mermaid
stateDiagram-v2
    [*] --> Normal
    Normal --> SwitchingIn: toggle requests entry
    Normal --> SwitchingIn: browser reports entry
    SwitchingIn --> Fullscreen: fullscreenchange confirms target
    Fullscreen --> SwitchingOut: toggle requests exit
    Fullscreen --> SwitchingOut: Escape keydown or browser exit
    SwitchingOut --> Normal: fullscreenchange reports no target
    SwitchingIn --> Normal: request rejected or cap expires
    SwitchingOut --> Fullscreen: exit rejected or cap expires
```

The transition states in the diagram represent choreography owned by the controller. The externally observable fullscreen state is still reported from the fullscreen change event, not from the transition request.

## Transition Choreography

### Entry and Exit Through `toggle()`

`toggle()` always calls `beginSwitch()` before invoking the browser API. This ordering is essential because Chrome and Safari can paint resized frames before `fullscreenchange` fires. Applying the mask only from the change event would allow a visible flicker.

The operation then follows one of two branches:

1. If a fullscreen element exists, call `document.exitFullscreen()` and ignore a rejected promise. Older WebKit browsers use `webkitExitFullscreen()`.
2. If no fullscreen element exists, resolve `target` or use `document.documentElement`, then call `requestFullscreen({ navigationUI: 'hide' })`. Older WebKit browsers use `webkitRequestFullscreen()`.

The controller does not treat a rejected request as a state change. The cap timer eventually removes the switching mask and prevents a failed request from leaving the surface covered indefinitely.

### Escape Handling

Escape is registered on `window` in the capture phase. When Escape is pressed and the controller considers the relevant target fullscreen, the controller calls `beginSwitch()` before the browser performs its exit. The subsequent fullscreen change event still owns state publication and final transition cleanup.

### Resize Stabilization

During a switch, each `resize` event invokes `onGeometryPulse` and arms a quiet timer. The switch ends after `quietMs` milliseconds without another resize. `endSwitch()` then:

1. Clears the quiet and cap timers.
2. Removes the resize listener.
3. Emits one final geometry pulse.
4. Removes the switching class, if configured.

The cap timer calls the same cleanup path after `capMs`, even if resize events never become quiet. This protects against rejected requests and browser-specific event sequences.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Consumer as "Surface consumer"
    participant Controller as "FullscreenSwitchController"
    participant Browser as "Browser Fullscreen API"
    participant Layout as "Geometry callback"

    User->>Consumer: Activate fullscreen control
    Consumer->>Controller: toggle()
    Controller->>Controller: Add switching class and start cap timer
    Controller->>Browser: requestFullscreen or exitFullscreen
    Browser-->>Controller: Resize events during viewport swap
    Controller->>Layout: onGeometryPulse for each resize
    Browser-->>Controller: fullscreenchange
    Controller->>Controller: Derive state from fullscreen element
    Controller->>Consumer: onFullscreenChange(state)
    Controller->>Layout: Schedule animation-frame pulse
    Controller->>Controller: Wait for quietMs or capMs
    Controller->>Layout: Final onGeometryPulse
    Controller->>Controller: Remove switching class
```

## Event and Data Flow

The following flow shows how browser state and consumer callbacks interact. The controller reads the active fullscreen element rather than maintaining a separate optimistic boolean.

```mermaid
flowchart TD
    Start["User action or browser transition"] --> Entry{"Which path?"}
    Entry -->|"toggle"| Mask["beginSwitch adds mask"]
    Entry -->|"Escape keydown"| EscapeMask["beginSwitch adds mask"]
    Entry -->|"fullscreenchange"| Change["Read active fullscreen element"]
    Mask --> Request["Request or exit fullscreen"]
    EscapeMask --> BrowserExit["Browser performs exit"]
    Request --> Resize["Viewport resize events"]
    BrowserExit --> Change
    Resize --> Pulse["onGeometryPulse"]
    Pulse --> Quiet["Arm quiet timer"]
    Change --> State["Match page or target state"]
    State --> ActiveClass["Toggle active class"]
    ActiveClass --> Notify["onFullscreenChange"]
    Notify --> Frame["Animation-frame geometry pulse"]
    Frame --> Quiet
    Quiet --> End["Remove resize listener and switching class"]
    Request --> Cap["Cap timer"]
    Cap --> End
```

## Lifecycle and Integration

A typical consumer should feature-detect support, construct the controller after the browser environment is available, attach listeners while the surface is mounted, and detach them during teardown.

```typescript
import { FullscreenSwitchController } from '@flamingo-stack/openframe-frontend-core'

const controller = new FullscreenSwitchController({
  target: () => document.querySelector<HTMLElement>('[data-fullscreen-viewer]'),
  activeClass: 'is-fullscreen',
  switchingClass: 'is-fullscreen-switching',
  onFullscreenChange: (isFullscreen) => {
    renderFullscreenState(isFullscreen)
  },
  onGeometryPulse: () => {
    remeasureViewer()
  },
  quietMs: 200,
  capMs: 1000,
})

if (FullscreenSwitchController.isSupported()) {
  controller.attach()
}

function disposeFullscreenController(): void {
  controller.detach()
}
```

For a page-level surface, omit `target`:

```typescript
const pageController = new FullscreenSwitchController({
  activeClass: 'deck-is-fullscreen',
  switchingClass: 'deck-is-switching',
  onFullscreenChange: updateDeckFullscreenState,
  onGeometryPulse: reanchorDeckGeometry,
})
```

The controller does not define the classes themselves. A consumer should provide styles that use the active class for steady-state fullscreen presentation and the switching class for the temporary curtain or mask.

## Page-Level and Element-Level Behavior

### Page-Level Surfaces

When `target` is omitted, entry requests fullscreen for `document.documentElement`. This choice keeps window scrolling available, which is important for page-like surfaces such as decks. The `activeClass` and `switchingClass` are applied to the `html` element when configured.

The page-level `isFullscreen` check is broad: it is true whenever the document has an active fullscreen element. This matches the page surface's responsibility to respond to fullscreen mode rather than to a particular child element.

### Element-Level Surfaces

When `target` is supplied, the callback identifies the element that belongs to this controller. `isFullscreen` and `onFullscreenChange` state are scoped to that element, so a fullscreen transition owned by another element is not reported as this surface's fullscreen state.

Classes and geometry pulses are optional for element-level consumers. A viewer can omit them and use only the state callback if its own layout does not require a transition mask or remeasurement.

## Compatibility and Safety Behavior

- `isSupported()` returns false during server-side rendering because `document` is unavailable.
- Standard `requestFullscreen`, `exitFullscreen`, `fullscreenElement`, and `fullscreenEnabled` are preferred.
- WebKit-prefixed request, exit, active-element, and enabled properties provide fallback support for older Safari and iPadOS environments.
- `navigationUI: 'hide'` is requested for standard entry to prefer available screen space over browser navigation chrome.
- `attach()` prevents duplicate listeners, and `detach()` safely removes all listeners even if it is called more than once.
- `detach()` clears timers and removes configured classes, preventing a destroyed surface from retaining transition styling.
- Failed standard requests and exits are caught without converting the failure into fullscreen state. The cap timer remains the cleanup failsafe.

## Design Invariants

The implementation is organized around several invariants:

1. **Event-derived state:** fullscreen state is published only after a fullscreen change event and is computed from the current fullscreen element.
2. **Pre-emptive masking:** the switching mask starts before entry or exit requests and also starts on capture-phase Escape handling.
3. **Single transition cleanup:** resize quieting and the hard cap both converge on `endSwitch()`.
4. **Repeated geometry correction:** every resize during the switch produces a geometry pulse, followed by a final pulse when the switch ends.
5. **Late target resolution:** target references are resolved at operation time, not construction time.
6. **Shared implementation:** all fullscreen surfaces can use the same event ordering and browser fallback behavior instead of maintaining separate implementations.

## Operational Considerations

When integrating the module, verify the following:

- Call `attach()` only in a browser lifecycle phase where fullscreen APIs can be accessed.
- Call `detach()` when the surface is removed so global listeners and classes do not outlive the consumer.
- Make `onGeometryPulse` inexpensive and idempotent because it can run once per resize and once more at switch completion.
- Ensure the configured switching class visibly masks intermediate layout states if flicker-free transitions are required.
- Keep `target` stable enough to identify the intended viewer, while still resolving it dynamically to accommodate remounts.
- Treat `onFullscreenChange` as authoritative. Do not independently mark fullscreen active immediately after calling `toggle()`.

## Source Reference

The implementation and the two public core components are in [`fullscreen-switch.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/fullscreen-switch.ts):

- `FullscreenSwitchOptions` defines the consumer contract.
- `FullscreenSwitchController` implements support detection, lifecycle management, fullscreen requests, event handling, transition masking, and geometry stabilization.
