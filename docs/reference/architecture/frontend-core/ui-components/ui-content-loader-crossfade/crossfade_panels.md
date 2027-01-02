# Crossfade Panels

## Overview

The Crossfade Panels module provides a reusable React component for switching between lightweight content panels without unmounting them. It keeps every panel mounted in the same CSS Grid cell, then changes opacity and visibility so the outgoing and incoming surfaces overlap during a soft transition.

The component is intended for content surfaces where preserving panel state and stabilizing surrounding layout matter more than releasing the hidden panel from the DOM. Typical uses include media rails, strips, dashboards in view, and other tab-controlled surfaces. It complements, rather than replaces, a mount-one-panel-at-a-time tab-content implementation.

The module contains one public component and two public TypeScript interfaces:

- `CrossfadePanels` renders and coordinates the panel stack.
- `CrossfadePanel` describes a panel identifier and its React content.
- `CrossfadePanelsProps` defines the component configuration.

The implementation is part of `openframe-frontend-core`, which is published as `@flamingo-stack/openframe-frontend-core`. The component source is [crossfade-panels.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/crossfade-panels.tsx).

## Position in the Frontend UI Layer

Crossfade Panels is a focused child of the frontend UI component hierarchy. It is adjacent to the broader content-loader UI area and is designed to sit beneath an external tab or selector control. The component does not own tab navigation, selection state, data loading, or panel content; it receives the selected identifier and renders the supplied collection.

```mermaid
flowchart TD
    FrontendCore["Frontend Core"] --> UiComponents["UI Components"]
    UiComponents --> ContentLoaderCrossfade["Content Loader and Crossfade"]
    ContentLoaderCrossfade --> ContentLoader["Content Loader"]
    ContentLoaderCrossfade --> CrossfadePanels["Crossfade Panels"]
    TabControl["Tab Control"] --> CrossfadePanels
    CrossfadePanels --> PanelContent["Mounted Panel Content"]
```

The sibling Content Loader module is documented in [Content Loader](content_loader.md). Crossfade Panels can be used with a loading or placeholder surface, but it does not implement loading behavior itself.

## Responsibilities and Non-Responsibilities

### Responsibilities

- Keep all supplied panels mounted while the collection is non-empty.
- Place panels in one grid cell so the grid row is sized by the tallest panel.
- Mark the selected panel as visible, opaque, interactive, and above the other layers.
- Fade inactive panels out and make them invisible after the opacity transition.
- Remove inactive panels from keyboard, pointer, and assistive-technology interaction.
- Respect reduced-motion preferences through the `motion-reduce` utility class.
- Allow callers to customize transition duration and wrapper classes.

### Non-Responsibilities

- Managing the selected panel identifier.
- Validating that panel identifiers are unique.
- Mounting or unmounting panel content based on selection.
- Pausing timers, requestAnimationFrame loops, media, or other work inside hidden content.
- Providing tab semantics such as `role="tablist"`, `role="tab"`, or `aria-selected`.
- Loading data or rendering a fallback when a panel is empty.

## Public API

### `CrossfadePanel`

`CrossfadePanel` is the input shape for each panel:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Identifier compared with `activeId`. It is also used as the React element key. |
| `content` | `React.ReactNode` | Yes | Content rendered inside the panel wrapper. |

Because `id` is used as the React key, callers should provide stable, unique identifiers. Duplicate identifiers can make multiple panels active at once and can also produce duplicate React keys.

### `CrossfadePanelsProps`

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `activeId` | `string \| undefined` | None | Identifier of the panel that should be active. |
| `panels` | `ReadonlyArray<CrossfadePanel>` | None | Ordered collection of panel definitions. |
| `durationMs` | `number` | `300` | CSS transition duration applied to every panel wrapper. |
| `className` | `string` | None | Additional classes for the outer grid container. |
| `panelClassName` | `string` | None | Additional classes applied to every panel wrapper. `min-w-0` is built in. |

`activeId` may be `undefined`. If it does not match any panel, the component still renders the grid stack, but every panel is hidden. This preserves the stack's reserved height according to the mounted content while presenting no visible panel.

## Rendering Model

The component returns `null` when `panels` is empty. Otherwise, it renders one outer `div` with `grid w-full`, followed by one wrapper for each panel. Each wrapper uses `col-start-1 row-start-1`, so every panel occupies the same grid cell.

```mermaid
flowchart LR
    PanelInput["Panel Array"] --> EmptyCheck{"Any Panels?"}
    EmptyCheck -->|"No"| NullRender["Render Nothing"]
    EmptyCheck -->|"Yes"| GridStack["Outer Grid Stack"]
    GridStack --> PanelMap["Map Each Panel"]
    PanelMap --> ActiveCompare["Compare Panel ID with Active ID"]
    ActiveCompare --> ActiveWrapper["Active Wrapper"]
    ActiveCompare --> HiddenWrapper["Hidden Wrapper"]
    ActiveWrapper --> MountedContent["Mounted Content"]
    HiddenWrapper --> MountedContent
```

The component is a client component because the source begins with `'use client'`. This allows it to participate in client-rendered UI transitions and to pass React nodes through the interactive panel stack.

## Panel State and Accessibility Behavior

For each panel, the implementation computes `active` using strict equality: `p.id === activeId`.

### Active Panel

An active panel receives:

- `visible`, which permits it to paint.
- `z-[1]`, which places it above the other panel layers during a crossfade.
- `opacity-100`, which makes it fully opaque.
- `aria-hidden` omitted, so it remains available to assistive technology.
- `inert` omitted, so its controls can receive normal interaction.

### Inactive Panel

An inactive panel receives:

- `pointer-events-none`, which prevents pointer interaction through the hidden layer.
- `invisible`, which transitions visibility with opacity and settles the layer as non-painting.
- `opacity-0`, which makes it transparent.
- `aria-hidden="true"`, which removes it from the accessibility tree.
- `inert`, which prevents focus and interaction within the subtree.

The combination is intentional. Opacity alone would leave invisible controls and content potentially interactive. `aria-hidden`, `inert`, and disabled pointer events prevent keyboard, screen-reader, hover, and click leakage from hidden layers.

```mermaid
stateDiagram-v2
    [*] --> Hidden
    Hidden --> Active: activeId matches panel id
    Active --> FadingOut: activeId changes
    FadingOut --> Hidden: opacity and visibility transition completes
    FadingOut --> Active: panel becomes selected again
```

## Height Stability and Crossfade Timing

All panel wrappers share a grid cell. CSS Grid sizes the row using the largest participating panel, so changing the active panel does not cause surrounding content to shift to a different height. This is the module's height-lock invariant and helps avoid cumulative layout shift during tab changes.

The wrapper transitions `opacity` and `visibility` together with an ease-out timing function. The outgoing panel remains paintable while the opacity transition is in progress, then settles to `visibility: hidden`. At the same time, the incoming panel is raised with `z-[1]` and becomes fully opaque.

```mermaid
sequenceDiagram
    participant Control as Tab Control
    participant Stack as Crossfade Panels
    participant OldPanel as Outgoing Panel
    participant NewPanel as Incoming Panel
    Control->>Stack: Set activeId to new panel id
    Stack->>OldPanel: Apply opacity 0 and visibility transition
    Stack->>NewPanel: Apply opacity 100, visibility visible, and z-index 1
    OldPanel-->>Stack: Remains mounted during fade
    NewPanel-->>Stack: Paints above outgoing layer
    Stack->>OldPanel: Settle as hidden, inert, and pointer-disabled
```

The default transition duration is 300 milliseconds. A caller may provide another value through `durationMs`; the value is interpolated into the inline `transitionDuration` style for every wrapper. The component does not clamp or validate the value, so callers should provide a finite, non-negative duration appropriate for CSS transitions.

When the user prefers reduced motion, `motion-reduce:transition-none` removes the transition. The panel switch therefore becomes an immediate visual change while the same visibility and interaction safeguards remain in place.

## Content Lifecycle and Performance

Crossfade Panels deliberately keeps hidden content mounted. This preserves local React state, avoids reinitialization on every switch, and makes the visual transition possible. It also means hidden content continues to execute its own effects, timers, subscriptions, and animations unless that content pauses itself.

This trade-off is appropriate for lightweight surfaces. For heavy administrative screens, expensive data views, or content that must stop all background work when hidden, use a mount-on-demand tab-content pattern instead. The component's documentation specifically calls out this distinction: Crossfade Panels is for cheap, stateful surfaces that benefit from seamless switching.

Animated content requires special care. A consumer should provide a visibility signal or otherwise pause work when its panel is inactive. A panel that uses a near-viewport and visibility gate can remain suitable, but always-on animation should not be assumed to stop merely because the wrapper is invisible.

## Integration Flow

A parent owns selection and passes the selected identifier into Crossfade Panels. The component owns only presentation state derived from that identifier.

```mermaid
flowchart TD
    UserAction["User Selects Tab"] --> ParentState["Parent Updates Active ID"]
    ParentState --> CrossfadeProps["Pass activeId and panels"]
    CrossfadeProps --> CompareIds["Compare Each Panel ID"]
    CompareIds --> ApplyActive["Apply Active Classes and Accessibility State"]
    CompareIds --> ApplyHidden["Apply Hidden Classes and Accessibility State"]
    ApplyActive --> PaintStack["Paint Incoming Panel"]
    ApplyHidden --> PreserveHeight["Keep Hidden Panel Mounted for Height Lock"]
```

A typical integration supplies stable panel objects and renders Crossfade Panels beneath an existing tab control. The tab control remains responsible for keyboard behavior and selection semantics; Crossfade Panels remains responsible for the visual stack and panel availability.

```tsx
<CrossfadePanels
  activeId={activePanelId}
  panels={[
    { id: 'overview', content: <OverviewPanel /> },
    { id: 'activity', content: <ActivityPanel /> },
  ]}
  durationMs={300}
  panelClassName="min-w-0"
/>
```

## Styling Contract

The component depends on the shared `cn` utility from `../../utils/cn` to merge its base classes with caller-provided classes. The base styling contract is:

| Layer | Classes or style | Purpose |
| --- | --- | --- |
| Outer wrapper | `grid w-full` | Creates a full-width stacking context and lets the row size to mounted content. |
| Every panel | `col-start-1 row-start-1 min-w-0` | Places all panels in one grid cell and prevents intrinsic width overflow. |
| Every panel | `transition-[opacity,visibility] ease-out` | Crossfades opacity and visibility. |
| Every panel | `motion-reduce:transition-none` | Disables motion for reduced-motion users. |
| Active panel | `visible z-[1] opacity-100` | Shows the selected layer above the stack. |
| Inactive panel | `pointer-events-none invisible opacity-0` | Makes the layer non-interactive and non-painting after the transition. |
| Every panel | Inline `transitionDuration` | Applies `durationMs` in milliseconds. |

`className` changes the outer container. `panelClassName` changes every panel wrapper and is appended after the component's state classes through `cn`. Consumers should avoid overriding the visibility, opacity, positioning, or interaction classes unless they are intentionally replacing the component's invariants.

## Edge Cases

### Empty Panel Collection

When `panels.length === 0`, the function returns `null`. No outer grid or placeholder height is rendered.

### Unknown or Missing Active Identifier

When `activeId` is `undefined`, or when it does not match any `id`, every wrapper takes the inactive state. The stack remains mounted and reserves its grid height, but no panel is visible or interactive.

### Duplicate Identifiers

The component does not detect duplicates. Since the same comparison controls activation, duplicate identifiers make multiple wrappers active. Since the identifier is also the React key, duplicates can produce React key warnings and unstable reconciliation. Callers should enforce uniqueness.

### Dynamic Panel Collections

Adding, removing, or reordering panels is supported by normal React rendering. Stable identifiers are important when content has local state. Removing a panel unmounts that panel's content; changing `activeId` only changes wrapper state and does not unmount either panel.

### Non-Positive or Unusual Durations

`durationMs` is passed directly to CSS as `${durationMs}ms`. The component does not reject negative, fractional, or otherwise unusual values. Use a non-negative finite number to keep browser behavior predictable.

## Testing and Review Checklist

Tests or manual verification for integrations should cover:

- An empty panel collection renders no stack.
- The selected panel has visible, opaque, interactive content.
- An inactive panel has `aria-hidden`, `inert`, hidden visibility, zero opacity, and disabled pointer events.
- Switching panels keeps both panel contents mounted during the transition.
- The outer layout does not collapse to the shorter active panel.
- An unknown `activeId` leaves the reserved stack height but shows no panel.
- Reduced-motion preferences remove the transition.
- Custom outer and panel classes are applied.
- A custom duration appears on every panel wrapper.
- Panel identifiers are unique and stable.
- Heavy or continuously animated panel content pauses itself when hidden.

## Architectural Summary

Crossfade Panels centralizes a small but important UI contract: preserve mounted panel state, stabilize layout height, crossfade layers without a pop-out, and make hidden content inaccessible and non-interactive. Its narrow API leaves selection, data, and tab semantics to the parent while providing consistent behavior wherever lightweight content surfaces need a seamless switch.

```mermaid
flowchart LR
    Selection["Selection State"] --> Crossfade["Crossfade Panels"]
    PanelData["Panel Definitions"] --> Crossfade
    Crossfade --> HeightLock["Height Stability"]
    Crossfade --> SmoothSwitch["Opacity Crossfade"]
    Crossfade --> A11ySafety["Inert and Hidden Inactive Content"]
    Crossfade --> ReducedMotion["Reduced Motion Support"]
    Crossfade --> MountedState["Preserved Panel State"]
```
