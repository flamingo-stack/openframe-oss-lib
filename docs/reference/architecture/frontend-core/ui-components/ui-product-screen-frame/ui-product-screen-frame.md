# Ui Product Screen Frame

The Ui Product Screen Frame module provides a responsive, marketing-oriented viewport for rendering a real product screen as a visual picture. It selects among supplied screen renderings, preserves each rendering's intended layout width, scales it when necessary, and keeps overlays inside the frame. The component also prevents the embedded screen from being interpreted as interactive page content.

The implementation is provided by [`product-screen-frame.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/product-screen-frame.tsx) in the published `@flamingo-stack/openframe-frontend-core` package.

## Purpose And Scope

`ProductScreenFrame` is intended for product pages, feature highlights, walkthroughs, and other surfaces where an application screen is shown inside a fixed-height visual frame. It is not a general-purpose responsive application shell. Instead, it treats the child screen as a picture with these characteristics:

- The frame owns the responsive breakpoint decision.
- Each candidate rendering is laid out at its product-native design width.
- A selected rendering may be scaled down to fit the measured frame.
- The embedded screen is inert and hidden from assistive technology.
- The frame exposes one accessible image label.
- Portaled menus and other overlays are hosted inside the frame and use it as their collision boundary.

The module exports three public types or values used to configure this behavior: `Fit`, `ProductScreenLayout`, and `ProductScreenFrameProps`. It also exports the readable-width constants used by the layout-selection model.

## Architecture Overview

The module has one primary component and a small set of collaborating primitives. `ProductScreenFrame` measures the outer frame and decides which `ScreenLayer` to render. `ScreenLayer` supplies the product-picture context, loading behavior, portal host, and inert accessibility boundary for the selected rendering.

```mermaid
flowchart TD
    Consumer["Marketing page or product showcase"] --> Frame["ProductScreenFrame"]
    Frame --> Measure["ResizeObserver and fit calculation"]
    Frame --> Layer["ScreenLayer"]
    Layer --> Loading["LoadingWhen"]
    Layer --> Picture["PagePicture"]
    Layer --> Portal["PortalContainerContext"]
    Frame --> Collision["CollisionBoundaryContext"]
    Layer --> Product["Real product screen with fixture data"]
    Product --> Overlay["Menus and other portaled overlays"]
    Portal --> Overlay
    Collision --> Overlay
```

The implementation imports layout thresholds from `LAYOUT_STEPS`, class-name composition from `cn`, the `PagePicture` context provider, the loading-scope helper `LoadingWhen`, and the portal-container contexts. The child screen remains the consumer's component; this module supplies the rendering environment around it.

## Public API

### `ProductScreenLayout`

A layout describes one rendering of the same product screen:

| Property | Type | Description |
| --- | --- | --- |
| `children` | `ReactNode` | The actual product screen, normally populated with fixture or demonstration data. |
| `width` | `number` | The native design width at which the screen is laid out before any scale is applied. |
| `from` | `number` | Optional minimum frame width at which this layout becomes eligible. If omitted, the value is derived from readable body text. |

The `layouts` array is ordered from the fullest rendering to the simplest rendering. The first layout that fits the measured frame is selected. The last entry is special: it is allowed to represent the product's narrow layout unscaled when the frame is too small for all other candidates.

### `ProductScreenFrameProps`

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `layouts` | `readonly ProductScreenLayout[]` | Required | Candidate screen renderings, ordered from fullest to narrowest. |
| `label` | `string` | Required | Alternative text for the visual screen. The embedded screen itself is hidden from assistive technology. |
| `height` | `number \| string` | Required | Frame height. Numeric values are interpreted as pixels. |
| `appType` | `string` | `openframe` | Product accent identifier exposed through `data-app-type`. |
| `fade` | `boolean` | `true` | Adds a bottom gradient that blends cropped content into the surrounding surface. |
| `className` | `string` | None | Additional classes on the outer frame. |

### `Fit`

`Fit` is the internal selection state returned by the measurement process:

| Property | Type | Meaning |
| --- | --- | --- |
| `layout` | `number` | Index of the selected entry in `layouts`. |
| `scaled` | `boolean` | Whether the selected rendering is reduced to fit the frame width. |

The component does not export this state at runtime; it is used to keep layout changes separate from continuous scale changes.

### Exported Layout Constants

- `PRODUCT_SCREEN_READABLE_WIDTH` is the large content width from `LAYOUT_STEPS.lg.content`. It represents the smallest desktop-oriented layout width.
- `PRODUCT_SCREEN_NARROW_UNDER` is the medium content width from `LAYOUT_STEPS.md.content`. It caps the threshold for the final narrow layout.

The implementation also uses a readable body-text target of `10px`. A candidate becomes eligible by default when its native body text would remain at or above that size in the frame.

## Layout Selection And Scaling

The component separates two decisions: which screen rendering to show and how much to scale that rendering.

For a layout with native width `width`, its default readability threshold is calculated as:

```text
readable frame width = width × 10px ÷ body text size at the frame
```

An explicit `from` value replaces this calculated threshold. For the final layout, the threshold is additionally limited to `PRODUCT_SCREEN_NARROW_UNDER`. This ensures that a narrow product layout is used before its own content, such as a table, is cut off.

The selected layout is the first candidate whose threshold is no greater than the frame's `clientWidth`. If none qualifies, the last layout is selected. The layout is marked as scaled only when a candidate was found and the available width is less than that layout's native width.

```mermaid
flowchart TD
    Start["Frame resize or initial measurement"] --> Width["Read frame client width"]
    Width --> Text["Read body text size"]
    Text --> Thresholds["Compute candidate thresholds"]
    Thresholds --> Candidate{"Candidate fits?"}
    Candidate -->|"Yes"| Selected["Select first eligible layout"]
    Candidate -->|"No"| More{"More candidates?"}
    More -->|"Yes"| Candidate
    More -->|"No"| Narrow["Select final narrow layout"]
    Selected --> Scale{"Frame narrower than native width?"}
    Narrow --> Unscaled["Render narrow layout unscaled"]
    Scale -->|"Yes"| Scaled["Scale selected layer to frame"]
    Scale -->|"No"| Native["Render selected layer at full size"]
```

### Why The Frame Uses Multiple Renderings

A transform changes visual size but does not change the width observed by container queries inside the transformed tree. Each supplied rendering therefore represents a deliberate product layout, such as a desktop table view and a simplified narrow view. The frame chooses the appropriate rendering before applying a scale transform.

This keeps the screen's internal responsive behavior tied to its design width rather than accidentally tying it to the browser window. The screen is laid out in a content area, so `content-*` layout switches read the frame's width.

## Rendering Lifecycle

On the server and during the first client paint, `fit` is `null`. The stylesheet variables returned by `styleOf` allow CSS to select the likely layout while `LoadingWhen` keeps the screen in its loading state. This avoids painting an unscaled real screen for a moment and then visibly replacing it after measurement.

After mount, `useLayoutEffect` performs an immediate measurement and installs a `ResizeObserver`. The observer recalculates the selected layout whenever the frame changes size. The cleanup function disconnects the observer when the component unmounts or when the serialized layout dimensions change.

The serialized `steps` value contains only each layout's `width` and `from` fields. Consequently, changes to layout sizing rules restart measurement, while changes to the child elements themselves do not cause the observer configuration to churn.

```mermaid
sequenceDiagram
    participant Page as "Page"
    participant Frame as "ProductScreenFrame"
    participant Observer as "ResizeObserver"
    participant Layer as "ScreenLayer"
    participant Screen as "Product screen"
    Page->>Frame: Render layouts and frame props
    Frame->>Layer: Render pending layer
    Layer->>Screen: Render loading state
    Frame->>Frame: Measure in useLayoutEffect
    Frame->>Frame: Set selected layout and CSS scale
    Frame->>Layer: Render selected layer
    Layer->>Screen: Render real screen
    Observer-->>Frame: Report frame resize
    Frame->>Frame: Recalculate fit and scale variable
    Frame->>Layer: Change layer only when fit changes
```

## Scaling Model

When a selected layout is scaled, `styleOf` applies the following behavior:

- `width` remains the layout's native design width.
- `height` becomes `100% / scale`, compensating for the transform so the crop is calculated in frame pixels.
- `transform` uses `scale(var(--product-screen-scale))`.
- `transform-origin` is `top left`, keeping the screen anchored to the frame's upper-left corner.

The scale itself is written directly to the frame's `--product-screen-scale` CSS variable. It changes continuously with every resize pixel without requiring React to re-render the product screen. React state stores only the discrete `layout` and `scaled` decision.

When the selected layout is not scaled, the layer uses `width: 100%` and `height: 100%`. It also applies `translateZ(0)` so the screen remains a containing block for product content that uses `position: fixed`, such as a form action bar. Without that containing block, such content could escape to the browser window.

## Portals And Collision Boundaries

The outer frame provides `CollisionBoundaryContext` with the measured frame element. This lets overlay logic treat the frame as the boundary rather than the browser viewport.

Each `ScreenLayer` creates a portal host using a `display: contents` element and provides it through `PortalContainerContext`. A fixture that opens a menu or another overlay can therefore portal into the selected screen layer. The overlay is scaled with the screen and is subject to the frame's collision boundary.

This arrangement is important for screenshots and product demonstrations: an open menu remains visually attached to the screen it belongs to, and it cannot render outside the cropped frame merely because the source component uses a portal.

## Accessibility And Interaction Boundaries

The outer element is rendered with `role="img"` and the supplied `aria-label`. The embedded layer is rendered with `inert` and `aria-hidden`, making the product screen a visual illustration rather than an interactive or duplicate accessibility surface.

The fade layer is also `aria-hidden` and has `pointer-events-none`, so it cannot intercept interaction or add noise to the accessibility tree. The product screen's content is hidden from assistive technologies even when the fixture contains controls, links, menus, or other interactive-looking elements.

Consumers should provide a concise label that explains the screen's meaning in context. The label should describe the image, not repeat every visible control or data value.

## Styling And Data Attributes

The outer frame always receives the `product-screen-frame`, `relative`, and `overflow-hidden` classes, plus any caller-provided `className`. Its inline height is controlled by the `height` prop.

The `data-app-type` attribute carries `appType`. Downstream overlay and theme styles can use this attribute to select the product accent. The default value is `openframe`.

When `fade` is enabled, the component adds an absolutely positioned bottom gradient from the OpenFrame background color to transparency. This visually softens the deliberate crop at the bottom of the frame.

## Usage Pattern

A consumer supplies one or more complete screen renderings. The fullest rendering should come first, and the final rendering should be safe to display in a narrow frame without relying on additional candidates.

```tsx
<ProductScreenFrame
  label="OpenFrame device management dashboard"
  height={420}
  layouts={[
    { width: 1180, children: <DesktopDashboard /> },
    { width: 760, children: <CompactDashboard /> },
    { width: 420, children: <NarrowDashboard /> },
  ]}
/>
```

An explicit threshold is useful when a screen's visual complexity requires a transition earlier or later than the body-text calculation predicts:

```tsx
<ProductScreenFrame
  label="OpenFrame activity report"
  height="min(34rem, 70vw)"
  fade={false}
  layouts={[
    { width: 1120, children: <ReportDesktop />, from: 920 },
    { width: 680, children: <ReportCompact />, from: 560 },
    { width: 420, children: <ReportNarrow /> },
  ]}
/>
```

These examples describe the component contract; the screen components and fixture data remain owned by the consuming feature.

## Operational Considerations

### Provide A Final Narrow Layout

The selection algorithm falls back to the last entry when no threshold fits. The final entry should therefore be intentionally designed for narrow display. If the array is empty, there is no valid fallback layout and the component cannot provide a meaningful screen; callers should always provide at least one layout.

### Keep Native Widths Accurate

`width` is both a layout decision input and the basis for scaling. It should match the width at which the child screen's spacing, typography, tables, and container-query behavior were designed.

### Account For Fixed-Position Content

The component already establishes a containing block for unscaled layers and provides a collision boundary for overlays. Child components should still be tested in the frame because fixed-position controls, menus, and cropped content can change the visual composition at different heights.

### Treat The Screen As A Picture

Because the screen is inert and hidden from assistive technologies, this component should not be used when users need to operate the embedded application. Use it for presentation, documentation, marketing, or demonstrations where the surrounding page supplies the accessible explanation.

### Prefer Stable Layout Descriptors

The measurement effect tracks `width` and `from`, not the identity of `children`. Keep those values stable and use complete renderings for each breakpoint. The component intentionally avoids re-rendering for continuous scale changes, which helps preserve the performance and state behavior of the selected screen.

## Failure Modes And Diagnostics

| Symptom | Likely cause | Diagnostic direction |
| --- | --- | --- |
| A desktop screen is visibly cut off on a narrow frame | No suitable final narrow layout, or the final layout's native design is too wide | Add a narrow final rendering or lower its native width. |
| The screen changes layout too late | The default body-text threshold is too permissive for the design | Supply an explicit `from` threshold. |
| An overlay escapes the frame | The overlay is not using the supplied portal and collision contexts | Ensure the overlay implementation consumes the shared portal-container behavior. |
| The first paint flashes a full-size screen | Loading or stylesheet integration is incomplete | Verify the product-screen-frame CSS variables and loading-scope styles are included. |
| Text becomes too small | A scaled layout remains selected below its readable threshold | Provide a simpler rendering with an appropriate `from` value. |
| Assistive technology announces controls inside the picture | The screen is being rendered outside `ProductScreenFrame`, or the accessibility boundary was overridden | Keep the visual screen inside the component and avoid removing `inert` or `aria-hidden`. |

## Related Module Boundaries

The Ui Product Screen Frame module is a focused UI primitive inside `frontend-core`. It does not own product data, navigation, authentication, device state, or fixture construction. Those concerns belong to the consuming feature and its surrounding frontend modules. The frame only supplies layout selection, visual scaling, loading coordination, accessibility semantics, and overlay containment for the provided screen renderings.

For implementation details, consult the [source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/product-screen-frame.tsx) and the public `@flamingo-stack/openframe-frontend-core` package that contains it.
