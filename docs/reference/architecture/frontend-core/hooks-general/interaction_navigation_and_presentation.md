# Interaction Navigation And Presentation

The Interaction Navigation And Presentation module is a focused set of React and TypeScript hooks in `frontend-core`. It coordinates visual state, theme presentation, viewport-aware activation, scripted scenario playback, and hash-based navigation. Together, these hooks provide reusable behavior for interactive cards, demos, media-heavy sections, and deep-linked page content without owning the rendered UI.

The module contains seven public component contracts:

- `DynamicThemeContext` and `useDynamicThemeContext`
- `ThemeConfig` and `useDynamicTheming`
- `InteractiveState` and `useInteractiveState`
- `UseNearViewportResult` and `useNearViewport`
- `UseScenarioPlayerOptions`, `UseScenarioPlayerResult`, and `useScenarioPlayer`
- `UseScrollToHashOptions` and `useScrollToHash`

The implementation is intentionally presentation-oriented. It exposes state, callbacks, refs, and timing decisions for consuming components to apply to their own markup.

## Module Position

The module is nested under the frontend general hooks area:

```text
frontend-core
└── hooks-general
    └── authenticated_media
        └── content_downloads_and_scheduling
            └── forms_and_user_feedback
                └── interaction_navigation_and_presentation
```

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. The repository ecosystem records the current published package version as `0.0.108`; the OpenFrame OSS Frontend consumes a preview package URL for its frontend integration.

## Responsibilities

| Concern | Primary hook or contract | Result |
|---|---|---|
| Theme context compatibility | `useDynamicThemeContext` | Stable host-facing theme API with safe fallback behavior |
| Theme configuration | `useDynamicTheming` | Theme tokens, system dark-mode detection, and updates |
| Interaction feedback | `useInteractiveState` | Hover, focus, press, active state, handlers, and element ref |
| Deferred rendering | `useNearViewport` | Shared, threshold-aware viewport gate |
| Scripted demos | `useScenarioPlayer` | Resumable scenario and step clock with accessibility-aware controls |
| Deep linking | `useScrollToHash` | Delayed hash target resolution and offset scrolling |

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Interactive Consumer"]
    Theme["Theme Hooks"]
    State["Interaction State Hook"]
    Viewport["Near Viewport Hook"]
    Scenario["Scenario Player Hook"]
    Hash["Hash Navigation Hook"]
    Browser["Browser APIs"]
    Render["Rendered Presentation"]

    Consumer --> Theme
    Consumer --> State
    Consumer --> Viewport
    Consumer --> Scenario
    Consumer --> Hash
    Theme --> Browser
    Viewport --> Browser
    Scenario --> Browser
    Hash --> Browser
    Theme --> Render
    State --> Render
    Viewport --> Render
    Scenario --> Render
    Hash --> Render
```

The hooks have separate state domains but are designed to compose. For example, a media card can use `useNearViewport` to defer mounting, `useScenarioPlayer` to animate only while visible, and `useInteractiveState` to expose keyboard and pointer feedback. `useScrollToHash` can then bring the card or its surrounding section into view when it is addressed by a URL fragment.

## Theme Presentation

### Dynamic Theme Context

`useDynamicThemeContext` is a host-compatibility seam. Its return value includes theme identity, dark-mode state, color transformation helpers, animation hooks, and platform transition support:

```typescript
interface DynamicThemeContext {
  theme: string;
  setTheme: (theme: string) => void;
  isDark: boolean;
  themeState: Record<string, unknown>;
  applyContextualColor: (color: string) => string;
  animateAccentColor: (color: string) => void;
  generateThemeGradient: (baseColor: string) => string;
  getOptimalTextColor: (backgroundColor: string) => string;
  transitionToPlatform: (platform: string) => void;
}
```

The current library implementation is a deliberate stub:

- The default theme is `light`.
- `isDark` is `false`.
- `themeState` is an empty object.
- `setTheme`, `animateAccentColor`, and `transitionToPlatform` do nothing.
- `applyContextualColor` and `generateThemeGradient` return their input.
- `getOptimalTextColor` always returns `#000000`.

Consumers can therefore depend on the API shape without requiring a host-specific theme engine. They should not assume that the fallback helpers perform contrast calculation, animation, or platform transitions.

### Dynamic Theme Configuration

`useDynamicTheming` manages a concrete `ThemeConfig`:

```typescript
interface ThemeConfig {
  primaryColor: string;
  secondaryColor: string;
  accentColor: string;
  backgroundColor: string;
  textColor: string;
}
```

The default palette is:

- Primary: `#FFC008`
- Secondary: `#161616`
- Accent: `#E5E5E5`
- Background: `#FAFAFA`
- Text: `#161616`

It returns `theme`, `isDark`, `updateTheme`, and `toggleDark`. `updateTheme` merges a partial configuration into the existing theme. The hook also reads `window.matchMedia('(prefers-color-scheme: dark)')` after mount and subscribes to its `change` event. Cleanup removes that listener.

The system preference controls the initial and externally changed `isDark` value. `toggleDark` can then invert the local state, but the next media-query change can overwrite it. Because `window` is accessed inside `useEffect`, the hook does not read browser state during server rendering.

## Interactive State

`useInteractiveState` centralizes transient pointer and keyboard state:

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Hovered: mouse enter
    Hovered --> Idle: mouse leave
    Idle --> Focused: focus
    Focused --> Idle: blur
    Hovered --> Pressed: mouse down
    Focused --> Pressed: mouse down
    Pressed --> Hovered: mouse up
    Pressed --> Focused: mouse up
    Idle --> Active: setActive true
    Hovered --> Active: setActive true
    Focused --> Active: setActive true
    Active --> Idle: setActive false
```

The state tracks `isHovered`, `isFocused`, `isPressed`, and `isActive`. The returned `handlers` object supplies mouse-enter, mouse-leave, focus, blur, mouse-down, mouse-up, and click properties. The click handler is currently a no-op, so activation must be implemented by the consuming component.

The hook also returns:

- `setActive(active)` for controlled active state.
- `state`, which contains the same interaction flags.
- `getStateStyles()` returning an empty object.
- `getStateClasses()` returning an empty string.
- `ripplePosition` fixed at `{ x: 0, y: 0 }`.
- `setLoading` and `setDisabled` no-op setters reserved for API compatibility.
- `ref`, a ref object for an `HTMLElement`.

This API makes the hook safe to adopt before loading, disabled, ripple, or generated-class styling is implemented. Consumers must not infer those behaviors from the presence of the methods.

## Near-Viewport Activation

`useNearViewport` defers expensive content until an element is close to the viewport. Its default lookahead is `500px`, exposed as `NEAR_VIEWPORT_ROOT_MARGIN`.

```mermaid
flowchart LR
    Element["Observed Element"] --> Observer["Shared IntersectionObserver"]
    Observer --> Gate{{"Threshold Met?"}}
    Gate -->|"No"| Wait["Remain Deferred"]
    Gate -->|"Yes"| Near["Set isNear true"]
    Near --> Unobserve["Unobserve Element"]
    Unobserve --> Content["Mount Heavy Content"]
```

### Shared Observer Design

Observers are shared by a `(rootMargin, threshold)` key. This avoids creating one observer per component when lists or grids use the same configuration. Each observed element has one callback in a `WeakMap`.

The hook returns:

```typescript
interface UseNearViewportResult<T extends Element = HTMLElement> {
  ref: (node: T | null) => void;
  isNear: boolean;
}
```

The callback ref handles element replacement by unsubscribing the previous element before registering the new one. When the element intersects and its `intersectionRatio` reaches the configured threshold, the hook sets `isNear` to `true`, unobserves the element, and removes its subscription. The result is one-way: `isNear` never returns to `false` during that hook instance.

A small `0.01` threshold epsilon accommodates floating-point rounding near an exact threshold. The explicit ratio check is important because `isIntersecting` alone only proves that some overlap exists, not that the requested threshold was reached.

### StrictMode And Compatibility Behavior

Cleanup uses subscription identity checks so React development-mode mount and unmount cycles do not remove a replacement subscription. The observer callback also re-reads the current callback before invoking it, preventing stale callbacks after unmount.

If `IntersectionObserver` is unavailable, the hook immediately sets `isNear` to `true`. This fail-open behavior prevents content from remaining permanently hidden in older browsers and test environments.

## Scenario Playback

`useScenarioPlayer` is the timing coordinator for scripted demos. It owns the scenario index and step index, but not the content. The caller derives the rendered stage from `(scenario, step)`, allowing tabs, progress indicators, step controls, and the stage to remain synchronized.

```mermaid
flowchart TD
    Start["Scenario Started"] --> PlayGate{{"Enabled, Visible, And Not Held?"}}
    PlayGate -->|"No"| Pause["Pause With Remaining Time"]
    Pause --> PlayGate
    PlayGate -->|"Yes"| StepClock["Run Resumable Step Clock"]
    StepClock --> Last{{"Last Step?"}}
    Last -->|"No"| NextStep["Advance Step"]
    NextStep --> StepClock
    Last -->|"Yes"| Hold["Hold Final Step"]
    Hold --> NextScenario["Advance Scenario And Reset Step"]
    NextScenario --> StepClock
    StepClock --> Visitor["Visitor Selects Step Or Scenario"]
    Visitor --> Restart["Jump And Release Hold"]
    Restart --> StepClock
```

### Options

`UseScenarioPlayerOptions` defines the playback policy:

- `scenarioCount`: number of scenarios.
- `lastStep`: final step, or a function that determines it per scenario.
- `stepMs`: duration of ordinary steps.
- `holdMs`: duration of the final step.
- `enabled`: whether playback is allowed, normally tied to visibility.
- `initialScenario`: starting scenario index.
- `startAtEnd`: starts the first scenario at its final step for a complete static presentation before playback.
- `emptyFirstStep`: leaves an empty first stage after `300ms` instead of a full step.
- `holdOnHover`: asks the autoplay policy to pause while the pointer rests on the stage.

The result exposes the current `scenario`, `step`, `started`, `held`, `playing`, `holdProps`, `setStep`, `go`, and `reducedMotion` values.

### Timing And Accessibility Semantics

Playback is controlled by an autoplay policy and a resumable timeout. It advances only when enabled, the tab is visible, motion is permitted, and the visitor is not holding the stage. Interruptions preserve the remaining time instead of restarting or skipping a step.

The first empty step uses `START_MS`, currently `300ms`, to avoid a visibly unresponsive stage after a user action. The final step uses `holdMs` so its content remains readable. A manual `setStep` or `go` operation releases any hold and resumes playback from the selected location.

When reduced motion is enabled, the current scenario is presented at its final step and automatic motion effectively parks. Each scenario remains selectable, preserving access to the content without animation.

## Hash-Based Navigation

`useScrollToHash` scrolls to the element named by `window.location.hash` after content is ready. It supports both initially rendered targets and targets that appear shortly afterward because of lazy mounting, accordion expansion, or fetched content.

```mermaid
sequenceDiagram
    participant Page as Page
    participant Hook as Hash Navigation Hook
    participant DOM as Document
    participant Scroll as Scroll Utility

    Page->>Hook: Mount or ready dependency changes
    Hook->>Hook: Check hash and synced-hash guard
    Hook->>DOM: Look up raw or decoded target
    alt Target exists
        DOM-->>Hook: Target element
        Hook->>Scroll: Scroll with header offset
    else Target is not mounted
        Hook->>Hook: Poll with requestAnimationFrame
        Hook->>DOM: Retry lookup for up to 60 frames
    end
    Page->>Hook: hashchange event
    Hook->>DOM: Resolve the new target
```

The hook accepts `headerOffset`, which defaults to `0` pixels. It skips when `readyDep` is `null` or `false`; otherwise it runs on mount, when `readyDep` changes, and on `hashchange`.

The implementation normalizes the fragment before lookup and supports raw-then-decoded matching. It polls for approximately one second at 60 frames, then stops if no target appears. A new invocation cancels an older poll, and effect cleanup removes the event listener and pending animation frame.

Hashes identified as scroll-synchronized are ignored as navigation commands. This preserves browser-restored scroll positions when a scroll spy has written a hash that merely mirrors the reader's current location.

## Cross-Hook Composition

A typical media or demo section can combine the module's concerns as follows:

```mermaid
flowchart TD
    Hash["Deep Link Hash"] --> Section["Section Becomes Addressable"]
    Section --> Scroll["Scroll To Target"]
    Card["Card Mounts"] --> Near["useNearViewport"]
    Near --> Player["useScenarioPlayer"]
    Player --> Visibility["Visible Playback"]
    Pointer["Pointer And Keyboard Input"] --> Interactive["useInteractiveState"]
    Interactive --> Controls["Accessible Visual Feedback"]
    ThemeConfig["Theme Configuration"] --> ThemeRender["Colors And Contrast Inputs"]
    ThemeRender --> Controls
    Visibility --> ThemeRender
```

The hooks do not directly depend on one another. This loose coupling keeps them usable in ordinary cards, marketing demos, media galleries, and deep-linked content sections without imposing a component hierarchy.

## Lifecycle And Failure Modes

| Situation | Behavior |
|---|---|
| Server rendering | Theme media-query detection and hash navigation wait for effects; viewport detection fails open when browser APIs are absent |
| React StrictMode remount | Viewport subscriptions use identity-safe cleanup |
| Missing viewport observer | `useNearViewport` sets `isNear` immediately |
| Target not yet mounted | `useScrollToHash` retries with animation frames, then gives up after the polling window |
| Scroll-spy hash | Navigation is skipped when the hash is recognized as synchronized state |
| Reduced-motion preference | Scenario playback parks on the current scenario's final step |
| Visitor interaction | Manual scenario changes release holds and restart timing from the chosen position |
| Unimplemented presentation features | Theme context transformations, ripple state, loading state, disabled state, and generated classes remain safe no-ops in the current library implementation |

## Integration Guidance

1. Attach the callback `ref` returned by `useNearViewport` to the element that gates expensive work, and render the heavy child when `isNear` is true.
2. Pass the `holdProps` from `useScenarioPlayer` to the stage's outer interaction surface so pointer and keyboard holds are honored.
3. Derive all scenario content from the returned `scenario` and `step` values instead of maintaining a second playback clock.
4. Treat `reducedMotion` as a presentation decision: keep controls and scenario selection available even when automatic animation is parked.
5. Use `headerOffset` with `useScrollToHash` when sticky navigation would cover the target.
6. Treat the dynamic theme context as an interface boundary. Do not rely on its fallback color calculations to provide production contrast or animation.
7. Apply `handlers` from `useInteractiveState` to the relevant interactive element, but provide the actual click action in the consuming component.

## Source Files

The implementation is available in the OpenFrame OSS Library repository:

- [`use-dynamic-theme-context.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-dynamic-theme-context.ts)
- [`use-dynamic-theming.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-dynamic-theming.ts)
- [`use-interactive-state.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-interactive-state.ts)
- [`use-near-viewport.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-near-viewport.ts)
- [`use-scenario-player.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-scenario-player.ts)
- [`use-scroll-to-hash.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/use-scroll-to-hash.ts)

These links point to the repository paths represented by the supplied component sources. No additional module-documentation links are included because their generated files were not verified in this run.
