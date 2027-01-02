# Hooks Ui

The Hooks Ui module is the browser-facing interaction layer of OpenFrame's frontend core. It provides reusable React hooks for layout measurement, motion control, focus management, navigation menus, browser permissions, persistence, search, and viewport-aware overlays.

The module is client-only where it touches browser APIs. Its hooks deliberately separate render-time state from external systems such as the DOM, `localStorage`, `IntersectionObserver`, `ResizeObserver`, `visualViewport`, and the Notifications API. That separation keeps server rendering and hydration predictable while allowing interactive surfaces to respond to changes after mount.

## Module Scope

Hooks Ui contains the following source files:

- [`use-auto-limit-tags.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-auto-limit-tags.ts): Calculates how many tags fit in a single-line chip area.
- [`use-autoplay.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-autoplay.ts): Coordinates autoplay with viewport visibility, tab visibility, user holds, and reduced-motion preferences.
- [`use-focus-trap.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-focus-trap.ts): Manages initial focus, keyboard containment, Escape handling, and guarded focus restoration.
- [`use-in-view.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-in-view.ts): Tracks whether an element is currently visible.
- [`use-is-truncated.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-is-truncated.ts): Detects actual horizontal or vertical text clipping.
- [`use-local-storage.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-local-storage.ts): Provides typed local persistence and cross-tab synchronization.
- [`use-marquee-engine.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-marquee-engine.ts): Supplies a shared request-animation-frame engine for continuous scrolling surfaces.
- [`use-menu-tab-out.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-menu-tab-out.ts): Integrates Tab-out behavior with Radix-style menus.
- [`use-nav-menus.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-nav-menus.ts): Controls disclosure menus with click, hover intent, outside-click, Escape, and route-change behavior.
- [`use-notification-permission.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-notification-permission.ts): Tracks and requests browser notification permission.
- [`use-onboarding-state.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-onboarding-state.ts): Persists onboarding completion, skip, dismissal, and reset actions.
- [`use-resizable-panel-size.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-resizable-panel-size.ts): Stores a user's chosen panel size while deriving a responsive rendered size.
- [`use-resumable-timeout.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-resumable-timeout.ts): Accumulates elapsed time across interruptions without restarting the timer.
- [`use-search.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-search.ts): Debounces asynchronous search and normalizes results.
- [`use-sticky-toolbar.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-sticky-toolbar.ts): Publishes a measured toolbar height for a sticky data-table header.
- [`use-viewport-collision-padding.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/hooks/ui/use-viewport-collision-padding.ts): Computes collision padding for Radix poppers around native safe areas, keyboards, and the composer dock.

## Architecture Overview

Hooks Ui is organized around four cooperating concerns: observation, interaction, persistence, and animation. Components consume hook return values and attach the returned refs or event props to the relevant DOM nodes.

```mermaid
flowchart LR
    Components["React Components"] --> Observation["DOM Observation"]
    Components --> Interaction["Keyboard and Pointer Interaction"]
    Components --> Persistence["Browser Persistence"]
    Components --> Animation["Motion and Timing"]
    Observation --> ViewState["Measured UI State"]
    Interaction --> AccessibleState["Accessible Interaction State"]
    Persistence --> DurableState["Local or Cross Tab State"]
    Animation --> MotionState["Playback and Position State"]
    ViewState --> Components
    AccessibleState --> Components
    DurableState --> Components
    MotionState --> Components
```

### External Browser Systems

The module uses browser systems selectively:

- `IntersectionObserver` drives `useInView`.
- `ResizeObserver` drives tag fitting, truncation, marquee-related layout consumers, and sticky toolbar measurement.
- `requestAnimationFrame` drives `useMarqueeEngine`.
- `localStorage`, the native `storage` event, and the module's `localStorageUpdate` event drive persistent hooks.
- `document.visibilityState`, focus, pointer, and page lifecycle events control autoplay and permission refreshes.
- `visualViewport`, `MutationObserver`, and CSS custom properties provide mobile collision measurements.

When an API is unavailable, the hooks use an explicit fallback where appropriate. For example, `useInView` returns its configured `initial` value when no observer exists, and `useIsTruncated` performs a one-time measurement when `ResizeObserver` is unavailable.

## Functional Areas

### Layout Measurement and Responsive Geometry

`useAutoLimitTags` measures every tag in an off-screen, clipped layer and subtracts container padding, gaps, the autocomplete input's reserved width, and the overflow badge. It exposes `visibleCount` plus refs for the measured container, placeholder text, badge, input, and live chip zone. A fixed numeric limit bypasses DOM measurement and is clamped to the tag count.

`useIsTruncated` uses a callback ref so the measured element itself is part of the hook's lifecycle. It checks `scrollWidth` versus `clientWidth` for single-line text, or `scrollHeight` versus `clientHeight` for multiline content, with a one-pixel tolerance for layout rounding. The `value` argument causes a re-check when text changes even if the box does not resize.

`useStickyToolbar` observes a conditionally rendered toolbar and publishes its height as `--sticky-toolbar-h`. The returned `stickyHeaderOffset` is intended for the data-table header, while the returned `containerStyle` supplies the CSS variable to the wrapper.

`useResizablePanelSize` distinguishes a stored user choice from the currently rendered size. The chosen value is persisted only after an explicit resize or keyboard adjustment; the rendered value is clamped to the available room on every render. This allows a panel to shrink temporarily when the viewport narrows and recover the user's chosen size later.

### Visibility, Motion, and Timing

`useInView` is a two-way visibility signal. It observes at 5% intervals, applies the configured threshold to the element or viewport height for very tall elements, and reports both entry and exit. It is intended for behavior that should run only while visible.

`useAutoplay` combines four conditions into `playing`: the caller reports the item on screen, the tab is visible, no pointer or keyboard hold is active, and reduced motion is not enabled. Its `holdProps` can be spread on the moving element. Presses are released through multiple browser event paths, keyboard focus only counts when it arrived through keyboard navigation, and `release` explicitly clears all holds after an in-content choice.

`useMarqueeEngine` is the shared animation core for horizontal or vertical endless-scroll surfaces. It maintains a floating-point position rather than reading and writing rounded DOM positions, eases velocity over approximately 250 ms, wraps positions around a caller-provided copy size, and supports signed glide distances. The caller supplies `apply`, pause reasons, wrap geometry, and optionally `readBack` for user-draggable scrollers.

`useResumableTimeout` banks elapsed time while `running` is true. A changed `resetKey` starts a fresh interval; interruptions preserve progress, making it suitable for carousels or progress indicators that pause when their slide leaves the viewport.

### Focus and Menu Interaction

`useFocusTrap` focuses the first visible focusable descendant when activated, or the container when none exists. When containment is enabled, Tab and Shift+Tab cycle within the surface. Escape is passed through to the supplied callback without stopping propagation, and cleanup restores the previously focused element only when focus is still inside the closing surface or has fallen to `body`.

The container must use `tabIndex={-1}` so clicks on non-focusable areas leave focus inside the surface and the container-scoped key listener remains active. Scoping the listener to the container also prevents a modal above another overlay from leaking Escape events into the lower surface.

`useMenuTabOut` handles the special case where a Radix menu normally cancels Tab. It prevents the menu's default Tab behavior, closes synchronously, computes the next focus target with `tabOutTarget`, and cooperates with `onCloseAutoFocus`. It also selects an input's contents after moving focus so the next typed character replaces the value as it would after native Tab navigation.

`useNavMenus` manages one open header disclosure at a time. Click toggles a menu, the first hover waits for `hoverOpenMs`, moving between already-open triggers switches immediately, and leaving both trigger and panel schedules closure after `hoverCloseMs`. Escape restores focus to the trigger, outside pointer-down closes the menu, and pathname changes remove stale open state during render rather than after an extra frame.

### Persistence and Browser Permissions

`useLocalStorage` delegates decoding, validation, and quota-safe writes to the shared local-storage adapter. An optional type guard validates the initial read and every update. Native `storage` events and the custom `localStorageUpdate` event both re-read through the same adapter, so cross-tab or same-tab updates follow one decoding path.

`useOnboardingState` builds on onboarding storage utilities. It exposes operations for completing, skipping, dismissing, resetting, and completing multiple steps, as well as predicates for individual steps and a complete-all calculation. It listens for `localStorageUpdate` for the configured storage key and reloads the canonical state after an external change.

`useNotificationPermission` avoids reading the Notifications API during render. After mount it reports support and current permission, watches the Permissions API when available, and re-reads on visibility and window focus for browsers with weaker permission-event support. `request` is designed for a user gesture and supports both promise-based and callback-only browser implementations.

### Search and Overlay Placement

`useSearch` keeps query, normalized results, loading state, and error state together. It debounces input, waits until `minQueryLength` is reached, maps raw items to the UI `SearchResult` shape, cancels stale asynchronous responses, and clears stale results immediately when the query falls below the threshold.

`useViewportCollisionPadding` maintains one document-wide external store for native safe-top and keyboard inset changes. It combines those values with the Mingo composer dock height and returns stable padding for Radix poppers. `withViewportPadding` merges component-owned padding with viewport padding by taking the larger value on the top and bottom sides.

## Representative Data Flows

### Autoplay Flow

```mermaid
flowchart TD
    Visibility["Intersection Visibility"] --> PlayDecision["Playback Decision"]
    Tab["Tab Visibility"] --> PlayDecision
    Hold["Pointer or Keyboard Hold"] --> PlayDecision
    Motion["Reduced Motion Preference"] --> PlayDecision
    PlayDecision --> Playing["playing"]
    UserChoice["Tab, Step, or Arrow Choice"] --> Release["release()"]
    Release --> Hold
```

### Persistent State Flow

```mermaid
sequenceDiagram
    participant Component
    participant Hook as "Hooks Ui Hook"
    participant Storage as "Local Storage Adapter"
    participant Browser as "Browser Event"

    Component->>Hook: Update value
    Hook->>Storage: Validate and save
    Browser-->>Hook: storage or localStorageUpdate
    Hook->>Storage: Reload and validate
    Storage-->>Hook: Canonical value
    Hook-->>Component: Re-render
```

### Popper Collision Flow

```mermaid
flowchart TD
    Html["HTML CSS Variables"] --> Measure["Measure Safe Top and Keyboard Inset"]
    VisualViewport["Visual Viewport"] --> Measure
    Composer["Composer Dock Height"] --> Combine["Choose Larger Bottom Inset"]
    Measure --> Combine
    Combine --> Padding["Viewport Collision Padding"]
    Padding --> Popper["Radix Popper"]
```

## Integration Contracts

- Attach every returned callback ref to the actual element that is measured or observed. Do not replace it with a `useRef` when the hook documents a callback ref.
- Render all measurement nodes required by `useAutoLimitTags`; its calculation cannot infer chip widths without the off-screen copies.
- Use `tabIndex={-1}` on a `useFocusTrap` container.
- Treat `useAutoplay.playing` as the single playback verdict rather than adding a competing pause condition in the component.
- Call `useMarqueeEngine.glideBy` for wrapped navigation instead of combining native smooth scrolling with seam wrapping.
- Keep `validate` predicates and search callbacks stable where the hook's subscription or effect contract calls for stable identities; use module-scope functions or `useCallback` when practical.
- Pair viewport collision padding with an available-height constraint on popper content when a dropdown can be taller than the remaining viewport.
- Request notification permission from a user gesture and handle unsupported browsers through the returned `supported` flag.

## Failure and Compatibility Behavior

The hooks are defensive around browser lifecycle and rendering boundaries:

- Measurement hooks avoid exposing stale measurements when their target node is removed.
- Animation hooks cancel timers, observers, and animation frames during cleanup.
- Async search results are ignored after the query effect is cancelled.
- Persistence hooks fall back to initial or default values when stored data is absent or fails validation.
- Focus restoration is guarded so a newly opened dialog is not interrupted by an older overlay's cleanup.
- Autoplay is disabled until reduced-motion preference state is known and never runs while the document is hidden.
- Mobile popper padding defaults to zero outside shells that publish the relevant CSS variables.

## Published Package Context

Hooks Ui is part of the `@flamingo-stack/openframe-frontend-core` npm artifact, published by OpenFrame OSS Library at version `0.0.108`. The module is consumed by OpenFrame OSS Frontend through that frontend-core package. Its implementation also participates in the library's broader frontend integration with NATS, navigation, data tables, chat surfaces, and platform-specific shell context, but the hooks themselves expose browser- and component-level contracts rather than service endpoints.
