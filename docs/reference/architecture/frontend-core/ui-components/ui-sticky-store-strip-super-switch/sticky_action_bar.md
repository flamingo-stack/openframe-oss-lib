# Sticky Action Bar

The Sticky Action Bar module provides a reusable bottom-of-viewport call-to-action surface for React applications. It contains two complementary pieces:

- `useBetweenAnchors`, a viewport-state hook that determines whether the user has scrolled past one anchor but has not yet reached another.
- `StickyActionBar`, a presentational component that renders one action in a fixed bottom bar and makes the bar inert while it is hidden.

Together, these pieces support pages that show a call to action only in the gap between an introductory action and a closing action, avoiding duplicate controls while preserving a persistent mobile-friendly interaction point.

Source: [Sticky Action Bar implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/sticky-action-bar.tsx)

## Module Responsibilities

The module has a deliberately small boundary:

1. Observe scroll and resize changes relative to two caller-provided DOM anchors.
2. Convert anchor geometry into a boolean visibility decision.
3. Render caller-provided React content in a fixed bottom-positioned container.
4. Apply safe-area padding, transition behavior, pointer-event control, and accessibility state.

It does not own the action itself, navigation, analytics, data fetching, or the page layout that supplies the anchors.

## Architecture Overview

```mermaid
flowchart LR
    Page["Page or feature"] -->|"Refs and thresholds"| Hook["useBetweenAnchors"]
    Hook -->|"between boolean"| Bar["StickyActionBar"]
    Page -->|"Action content"| Bar
    Bar -->|"Class composition"| CN["cn utility"]
    Bar -->|"Fixed visual surface"| Viewport["Browser viewport"]
```

The page owns composition. The hook owns viewport-state calculation, while the bar owns presentation and hidden-state semantics. The `cn` utility combines the component's base classes, state classes, and any caller-supplied class name.

## Public API

### `UseBetweenAnchorsOptions`

The hook accepts an object with the following fields:

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `after` | `RefObject<Element \| null>` | Required | The first anchor. The bar may appear after this element has moved above the viewport's covered top boundary. |
| `before` | `RefObject<Element \| null>` | Required | The second anchor. The bar remains eligible until this element approaches the viewport bottom. |
| `topOffset` | `number` | `0` | Height occupied by a fixed top header or other content covering the first anchor. |
| `bottomMargin` | `number` | `0` | Extra distance to preserve before the second anchor reaches the viewport bottom. |

The refs may initially contain `null`. A missing first anchor forces the hook to return `false`; a missing second anchor is treated as having no lower boundary.

### `StickyActionBarProps`

The component accepts:

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `visible` | `boolean` | Yes | Controls whether the bar is on screen and interactive. |
| `children` | `ReactNode` | Yes | The action or controls rendered inside the bar. |
| `className` | `string` | No | Additional classes composed with the module's defaults. |

The component does not constrain the structure of `children`. The caller is responsible for providing an appropriately labelled button, link, form, or other action content.

## `useBetweenAnchors` Behavior

The hook returns `true` only when both conditions are satisfied:

1. The bottom of the first anchor is above `topOffset`.
2. The top of the second anchor is below `window.innerHeight - bottomMargin`, or no second anchor is available.

In terms of viewport coordinates, the decision is equivalent to:

```text
firstAnchor.bottom < topOffset
and
(secondAnchor is absent or secondAnchor.top > viewportHeight - bottomMargin)
```

The first comparison accounts for a fixed header. For example, with a `topOffset` of `64`, the first anchor is considered passed only after its bottom is above the 64-pixel covered region rather than merely above the physical viewport edge.

The second comparison lets a caller reserve space before a closing action becomes visible. A positive `bottomMargin` causes the sticky action to hide earlier.

### Initial Evaluation

The hook evaluates immediately inside its effect, so it does not wait for the first scroll event to establish state. If the first anchor is unavailable during that evaluation, the result is `false`.

Refs are dependencies of the effect by their object identity. The hook expects stable refs, normally created with `useRef` or supplied by a stable callback/ref composition.

### Event Scheduling

The hook listens for `scroll` and `resize` events. Scroll handling is passive and both event types use `requestAnimationFrame` scheduling:

```mermaid
sequenceDiagram
    participant Browser as "Browser"
    participant Hook as "useBetweenAnchors"
    participant Frame as "Animation frame"
    participant React as "React state"
    Browser->>Hook: "Scroll or resize event"
    Hook->>Frame: "Schedule one check"
    Frame->>Hook: "Read anchor rectangles"
    Hook->>React: "Set between state"
    React-->>Browser: "Re-render consumer"
```

At most one pending animation frame is retained at a time. This coalesces bursts of scroll events and avoids performing a geometry read for every individual event in the same frame.

On cleanup, the hook cancels a pending frame and removes both event listeners. This prevents stale listeners and pending checks from surviving component unmounting or option changes.

## `StickyActionBar` Rendering

The bar is rendered as a `div` with these presentation characteristics:

- Fixed to the bottom edge and stretched across the viewport horizontally.
- Layered at `z-[44]` so it can remain above ordinary page content.
- Given a top border and design-system background and border tokens.
- Horizontally padded with `px-4` and top-padded with `pt-3`.
- Bottom-padded with `calc(1rem + env(safe-area-inset-bottom))` for devices with a home-indicator safe area.
- Animated with a transform transition when motion is allowed.

The visible state uses `translate-y-0`. The hidden state uses `translate-y-full`, moving the bar below the viewport. The hidden state also applies `pointer-events-none`, so the off-screen surface cannot intercept pointer input.

```mermaid
stateDiagram-v2
    [*] --> Hidden
    Hidden --> Visible: "visible becomes true"
    Visible --> Hidden: "visible becomes false"
    Hidden: "Translated below viewport"
    Hidden: "Pointer input disabled"
    Hidden: "Assistive technology hidden"
    Visible: "Translated to bottom edge"
    Visible: "Action content available"
```

The `motion-reduce:transition-none` class disables the transform transition for users who request reduced motion. The component still changes position; only the animation is removed.

## Accessibility and Interaction Semantics

Hidden state is represented in three coordinated ways:

- `aria-hidden={!visible}` removes the hidden bar from the accessibility tree.
- `inert={!visible}` prevents focus and interaction with descendants while hidden.
- `pointer-events-none` prevents pointer targeting through the hidden surface.

These mechanisms complement one another. `aria-hidden` communicates visibility to assistive technology, `inert` protects keyboard and programmatic interaction, and the pointer-events rule handles pointer input.

When visible, the component itself does not add a label or landmark role. Action content should provide its own accessible name and semantics. If the bar contains multiple related controls, the page or caller may add an appropriate labelled grouping inside `children`.

## Typical Composition

A page can place an initial action near the top, a closing action near the bottom, and use the hook to display the intermediate bar only between them:

```tsx
import { useRef } from 'react';
import { StickyActionBar, useBetweenAnchors } from './sticky-action-bar';

export function ExamplePage() {
  const firstActionRef = useRef<HTMLElement | null>(null);
  const closingActionRef = useRef<HTMLElement | null>(null);
  const showStickyAction = useBetweenAnchors({
    after: firstActionRef,
    before: closingActionRef,
    topOffset: 64,
    bottomMargin: 24,
  });

  return (
    <>
      <section ref={firstActionRef}>
        {/* Introductory content and its action. */}
      </section>

      <main>{/* Page content. */}</main>

      <StickyActionBar visible={showStickyAction}>
        <button type="button">Continue</button>
      </StickyActionBar>

      <section ref={closingActionRef}>
        {/* Closing content and its action. */}
      </section>
    </>
  );
}
```

The example illustrates ownership boundaries: the page chooses anchors and thresholds, the hook computes visibility, and the bar receives the resulting boolean plus the action to render.

## End-to-End Flow

```mermaid
flowchart TD
    Start["Page mounts"] --> Refs["Anchor refs are assigned"]
    Refs --> Measure["Hook measures anchor rectangles"]
    Measure --> FirstCheck{{"First anchor is above top offset?"}}
    FirstCheck -->|"No"| Hide["Return false"]
    FirstCheck -->|"Yes"| SecondCheck{{"Second anchor is below bottom boundary?"}}
    SecondCheck -->|"No"| Hide
    SecondCheck -->|"Yes"| Show["Return true"]
    Hide --> RenderHidden["Render translated, inert bar"]
    Show --> RenderVisible["Render visible, interactive bar"]
    RenderHidden --> Events["Wait for scroll or resize"]
    RenderVisible --> Events
    Events --> Schedule["Coalesce work in animation frame"]
    Schedule --> Measure
```

This flow repeats whenever a scroll or resize event schedules a new measurement. React state updates only when the computed result changes in the normal state-update path.

## Layout and Threshold Considerations

### Fixed Headers

Set `topOffset` to the height of any fixed header that can cover the first anchor. Without it, the hook may activate while the first anchor is still visually hidden behind that header.

### Closing Content

Use `bottomMargin` when the closing action needs a lead-in distance before the sticky bar disappears. This is useful when the closing action should become visible without competing with the sticky action.

### Missing Anchors

A missing first anchor always hides the bar. A missing second anchor removes the lower boundary, allowing the bar to remain eligible after the first anchor is passed. This makes the second ref optional in practice even though the options type requires a ref object, because the ref object's current value may be `null`.

### Safe Areas and Viewport Changes

The bottom padding includes the browser-provided `safe-area-inset-bottom` environment value. This keeps controls clear of home indicators on supported mobile devices. Resize events also cause a fresh measurement, which accounts for orientation changes and viewport size changes.

## Dependency and Integration Boundaries

The module has no data-layer or network dependencies. Its runtime inputs are browser viewport APIs, DOM geometry, React state/effects, and the shared `cn` class-composition utility.

```mermaid
flowchart LR
    React["React hooks and nodes"] --> Hook["Anchor visibility hook"]
    DOM["DOM getBoundingClientRect"] --> Hook
    Window["Window scroll and resize"] --> Hook
    Hook --> State["Boolean visibility state"]
    State --> Component["Sticky Action Bar"]
    Content["Caller-provided React content"] --> Component
    CN["cn class utility"] --> Component
    Component --> CSS["Utility classes and design tokens"]
```

Because the module reads `window` and DOM rectangles inside an effect, geometry observation starts on the client. Consumers should still render the component consistently in environments that perform server rendering, using the hook's initial `false` state as the non-interactive baseline until the client effect runs.

## Maintenance Notes

- Keep the first-anchor comparison aligned with the top-header behavior of the consuming page.
- Preserve animation-frame coalescing when changing event handling; direct geometry reads for every scroll event can increase main-thread work.
- Preserve all three hidden-state protections unless the interaction contract changes: accessibility exclusion, inertness, and pointer-event suppression serve different purposes.
- Treat the `z-[44]` layer and safe-area padding as layout contracts. Changes can affect overlays, mobile controls, and other fixed surfaces.
- Keep caller content responsible for its own semantic label, disabled state, loading state, and action behavior.

## Limitations

The hook does not use `IntersectionObserver`; it performs viewport checks in response to scroll and resize events. It also does not detect changes caused solely by layout mutation unless those changes coincide with a scroll or resize event. If a consuming page dynamically moves an anchor without either event, the page may need to cause a relevant resize/scroll update or provide a higher-level visibility strategy.

The component provides positioning and interaction containment, not responsive arrangement of its children. Callers should ensure the supplied action content remains usable at the widths and zoom levels supported by the page.
