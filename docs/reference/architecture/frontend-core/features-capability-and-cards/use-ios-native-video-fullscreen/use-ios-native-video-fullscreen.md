# Use Ios Native Video Fullscreen

The Use Ios Native Video Fullscreen module adapts video fullscreen behavior for the iOS Capacitor app shell. It intercepts the Mux/media-chrome fullscreen request before the player attempts WebKit element fullscreen, then delegates directly to the native iOS video presentation APIs. This avoids the safe-area and scroll-inset corruption that can occur when a Capacitor `WKWebView` enters and exits element fullscreen.

The module is intentionally narrow. It changes fullscreen entry only when all of the following are true:

- The application is running as a native Capacitor iOS app.
- The referenced player is an `EventTarget`.
- A native `HTMLVideoElement` can be obtained from the player.
- WebKit reports that native video fullscreen is supported.
- WebKit exposes `webkitEnterFullscreen`.

When those conditions are not met, the event is left untouched so media-chrome can handle it normally.

Source: [Use Ios Native Video Fullscreen source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/use-ios-native-video-fullscreen.ts)

## Purpose and Scope

The module exports one React hook, `useIosNativeVideoFullscreen`, and uses two local structural interfaces to describe platform-specific values that are not part of the standard DOM type library:

| Symbol | Responsibility |
| --- | --- |
| `useIosNativeVideoFullscreen` | Installs and removes the capture-phase fullscreen request listener for a player. |
| `NativeFullscreenVideo` | Extends `HTMLVideoElement` with WebKit's optional native fullscreen members. |
| `CapacitorGlobal` | Describes the optional Capacitor platform-detection methods read from `globalThis`. |
|
| `isIosAppShell` | Confirms that the current runtime is a native Capacitor iOS application. |
| `nativeVideoElement` | Resolves the real video element behind a Mux player or its media element. |

The hook is marked for client execution and relies on React's `useEffect`, browser event targets, `HTMLVideoElement`, and the optional global Capacitor object.

## Why Native Fullscreen Is Required

On iPhone Safari, the Fullscreen API is unavailable on `Element.prototype`. media-chrome therefore falls back to the WebKit video method and hands the video to Apple's system player. In the Capacitor shell, element fullscreen is enabled by the `WKWebView`, so media-chrome can instead enter the Fullscreen API branch.

That branch causes WebKit and Capacitor to disagree about the web view's safe-area state. On return from playback, the scroll view can have its `contentInsetAdjustmentBehavior` restored to `.automatic` while Capacitor expects `.never`, and fullscreen safe-area values can remain associated with the fullscreen container. The visible result is a doubled top inset and dead space near the home indicator until the device rotates.

The module prevents the problematic transition rather than repairing the layout afterwards:

```mermaid
flowchart TD
    Request["Fullscreen button request"] --> Capture["Capture listener on mux-player"]
    Capture --> ShellCheck{{"Native Capacitor iOS shell?"}}
    ShellCheck -->|"No"| MediaChrome["media-chrome handles request"]
    ShellCheck -->|"Yes"| VideoCheck{{"Supported native video API available?"}}
    VideoCheck -->|"No"| MediaChrome
    VideoCheck -->|"Yes"| NativeCall["video.webkitEnterFullscreen()"]
    NativeCall --> SystemPlayer["Apple system video player"]
    SystemPlayer --> StateEvents["Native begin and end fullscreen events"]
    StateEvents --> PlayerState["Mux and media-chrome update state"]
```

## Architecture

The module sits at the boundary between a React component, a Mux player host, media-chrome's event protocol, Capacitor runtime detection, and WebKit's video-specific fullscreen API.

```mermaid
flowchart LR
    React["React component"] --> Hook["useIosNativeVideoFullscreen"]
    Hook --> Player["mux-player EventTarget"]
    Player -->|"mediaenterfullscreenrequest"| CaptureListener["Capture-phase takeover"]
    CaptureListener --> Resolver["nativeVideoElement"]
    Resolver --> Video["Underlying HTMLVideoElement"]
    Video --> WebKit["WebKit native fullscreen"]
    Capacitor["globalThis.Capacitor"] --> Gate["isIosAppShell"]
    Gate --> Hook
    WebKit --> State["webkitbeginfullscreen and webkitendfullscreen"]
    State --> Player
```

The listener is attached to the player host rather than to a shadow-tree control. The fullscreen button dispatches `mediaenterfullscreenrequest` with bubbling and composition enabled, so a capture listener on the host sees the request before the media-controller handler that would normally service it.

## Public Hook API

### `useIosNativeVideoFullscreen`

```typescript
useIosNativeVideoFullscreen(playerRef: { current: unknown }): void
```

The hook accepts a ref-like object whose `current` value is expected to be the player host. It returns no value. Its effect performs the following operations:

1. Calls `isIosAppShell`.
2. Stops without installing a listener when the runtime is not a native Capacitor iOS shell.
3. Reads `playerRef.current` once for the effect execution.
4. Stops when the current value is not an `EventTarget`.
5. Registers a capture-phase listener for `mediaenterfullscreenrequest`.
6. Removes that exact listener and capture configuration during cleanup.

The dependency array contains `playerRef`, so callers should provide a stable ref object. The hook does not attempt to discover a player later if the ref is temporarily empty; the effect must run again with an appropriate lifecycle or ref arrangement for the listener to be installed.

## Runtime Gating

### Capacitor Detection

`isIosAppShell` reads `globalThis.Capacitor` through the local `CapacitorGlobal` interface. The result is true only when:

```typescript
capacitor?.isNativePlatform?.() === true && capacitor.getPlatform?.() === 'ios'
```

This is a shell check rather than a generic browser-platform check. It deliberately does not enable the takeover for:

- iPhone Safari outside the native shell.
- iPad Safari, where element fullscreen behavior is acceptable for this use case.
- Desktop browsers.
- A desktop Capacitor shell.
- Environments without Capacitor.

The optional methods and optional global access also make the gate safe in server-rendered or non-Capacitor contexts, although the hook's client directive means its effect is intended to run in a browser.

### Native Video Resolution

`nativeVideoElement` accepts an `EventTarget` and checks the player's optional `media` property. It resolves the candidate in this order:

1. `player.media.nativeEl`, when present.
2. `player.media`, when `nativeEl` is absent.
3. `null`, when no media object exists.

The candidate is returned only if it is an actual `HTMLVideoElement`. This protects the handler from invoking WebKit methods on a custom element, an incomplete mock, or an unrelated event target.

```mermaid
flowchart TD
    PlayerInput["Player EventTarget"] --> Media["Read player.media"]
    Media --> NativeEl{{"media.nativeEl exists?"}}
    NativeEl -->|"Yes"| CandidateNative["Use media.nativeEl"]
    NativeEl -->|"No"| CandidateMedia["Use media"]
    CandidateNative --> HtmlCheck{{"Candidate is HTMLVideoElement?"}}
    CandidateMedia --> HtmlCheck
    HtmlCheck -->|"Yes"| Resolved["Return native video"]
    HtmlCheck -->|"No"| Missing["Return null"]
```

## Fullscreen Request Flow

The event handler, `takeOver`, is intentionally small and conservative:

1. Resolve the underlying video element.
2. Check `webkitSupportsFullscreen`.
3. Check that `webkitEnterFullscreen` is a function.
4. If either capability is missing, return without changing the event.
5. Stop immediate propagation when the native path is usable.
6. Call `video.webkitEnterFullscreen()`.

The event is not canceled with `preventDefault`. The takeover depends on stopping propagation so that the downstream media-controller does not also attempt element fullscreen. `stopImmediatePropagation` is used because it prevents later listeners on the same event dispatch from handling the request.

```mermaid
sequenceDiagram
    participant Control as "Fullscreen control"
    participant Player as "mux-player"
    participant Hook as "Capture listener"
    participant Video as "HTMLVideoElement"
    participant Apple as "Apple video player"
    Control->>Player: "Dispatch mediaenterfullscreenrequest"
    Player->>Hook: "Capture request"
    Hook->>Video: "Resolve native element"
    alt "Native fullscreen unavailable"
        Hook-->>Player: "Leave event unchanged"
        Player-->>Control: "media-chrome handles request"
    else "Native fullscreen available"
        Hook->>Player: "stopImmediatePropagation()"
        Hook->>Video: "webkitEnterFullscreen()"
        Video->>Apple: "Present system player"
    end
```

## Fullscreen State Synchronization

The hook does not manually set a fullscreen state, add CSS classes, or listen for exit events. WebKit emits `webkitbeginfullscreen` and `webkitendfullscreen` on the video element. The Mux video layer re-dispatches those events, and media-chrome's existing state mediator already consumes them.

This separation is important:

- The hook owns only entry-path interception.
- WebKit owns native presentation and dismissal.
- Mux owns event propagation through its player abstraction.
- media-chrome owns player fullscreen state.

As a result, the native player can enter and exit without creating a second state machine in this module.

## Event Listener Lifecycle

The effect registers the listener with three exact parameters:

- Event name: `mediaenterfullscreenrequest`.
- Callback: the local `takeOver` function.
- Capture: `true`.

Cleanup calls `removeEventListener` with the same event name, callback, and capture value. This prevents stale listeners when the component unmounts and avoids accumulating handlers across effect re-runs.

```mermaid
stateDiagram-v2
    [*] --> NotInstalled
    NotInstalled --> NotInstalled: "Not native iOS shell"
    NotInstalled --> Listening: "Valid EventTarget in native iOS shell"
    Listening --> Listening: "Fullscreen request received"
    Listening --> NativePlayback: "Supported video uses WebKit API"
    Listening --> MediaChromePath: "Video missing or unsupported"
    NativePlayback --> Listening: "System player exits"
    MediaChromePath --> Listening: "Request completes"
    Listening --> Removed: "Effect cleanup"
    Removed --> [*]
```

## Failure and Fallback Behavior

The module preserves the existing player behavior whenever it cannot safely provide native fullscreen. Specifically, it falls through when:

- Capacitor is absent or reports a non-iOS platform.
- The app is not running as a native platform.
- `playerRef.current` is empty or not an `EventTarget`.
- `player.media` is unavailable.
- `media.nativeEl` and `media` are not an `HTMLVideoElement`.
- `webkitSupportsFullscreen` is false or absent.
- `webkitEnterFullscreen` is absent or not callable.

The support check is intentionally performed at request time. WebKit can report support only after video metadata has loaded, and a `preload` value of `none` can delay that point, including on a Save-Data connection. A false result therefore does not permanently disable later media-chrome handling.

## Integration Guidance

A component integrating the hook should:

1. Keep a stable ref-like object for the Mux player host.
2. Pass that object to `useIosNativeVideoFullscreen` from a client component.
3. Ensure the ref points to the player host by the time the effect runs.
4. Let the player and media-chrome retain responsibility for controls and fullscreen state.
5. Avoid adding a second fullscreen listener that invokes the Fullscreen API for the same player.

The hook does not create a player, load media, manage captions, or implement playback controls. Those concerns remain in the surrounding frontend video features.

## Testing Considerations

Tests should cover both the native takeover and the unchanged fallback path. Useful cases include:

- Capacitor reports native iOS: the capture listener is installed.
- Capacitor reports Android, desktop, or web: no listener is installed.
- The ref is not an `EventTarget`: the effect exits safely.
- `media.nativeEl` is a video: that element is preferred.
- `media.nativeEl` is absent and `media` is a video: the media value is used.
- The resolved element is not a video: the event is not stopped.
- `webkitSupportsFullscreen` is false: media-chrome remains responsible.
- `webkitEnterFullscreen` is missing: media-chrome remains responsible.
- Both WebKit capabilities are present: immediate propagation is stopped and native entry is called once.
- Cleanup removes the listener with capture enabled.
- A later metadata load can make the WebKit support check pass after an earlier unsupported request.

For browser tests, WebKit-only properties should be defined on a test video element or supplied through a controlled mock. The test should also verify that no Fullscreen API call is made by this module; its contract is specifically to call `webkitEnterFullscreen`.

## Design Constraints

The implementation intentionally uses structural typing and a string event name:

- `NativeFullscreenVideo` keeps WebKit members local instead of widening global DOM declarations.
- `CapacitorGlobal` avoids requiring a direct Capacitor package import.
- The event name is spelled out because media-chrome is a transitive dependency of the Mux player rather than a declared dependency of this module.
- Event interception avoids monkey-patching media-chrome or browser prototypes.
- Native support is checked dynamically so delayed metadata does not create a permanent decision.

These constraints keep the module small, portable across build environments, and isolated from dependency-version details while preserving the existing player fallback behavior.

## Operational Summary

Use Ios Native Video Fullscreen is a targeted compatibility adapter for one runtime combination: a Mux-backed video player inside a native Capacitor iOS shell. It captures the player's fullscreen request early, verifies the native WebKit capability at the moment it is needed, and delegates to Apple's system player. Every other environment and every unsupported state continues through the existing media-chrome flow.
