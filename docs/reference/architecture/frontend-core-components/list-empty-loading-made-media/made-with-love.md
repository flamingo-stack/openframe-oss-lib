# Made With Love

The Made With Love module provides a small, responsive attribution component for the OpenFrame frontend. It renders the text “Made with love by” next to a linked Flamingo mark and name, with configurable sizing, mobile visibility, and hover styling.

The implementation is a client component because it reads the browser viewport and subscribes to resize events. Its source is [`made-with-love.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/made-with-love.tsx).

## Purpose and Responsibilities

The Made With Love module is responsible for:

- Rendering the attribution copy and Flamingo brand mark.
- Resolving the Flamingo destination through the platform URL helper.
- Selecting mobile or desktop typography from the current viewport width.
- Applying one of three logo and text-size variants.
- Optionally hiding the attribution on narrow screens.
- Providing a new-tab link with `noopener noreferrer` protections.
- Managing hover state for link underlining.

It intentionally uses inline primitive styles rather than a stylesheet or design-system class contract. This keeps the component portable across frontend environments and allows the logo color to use a direct hex value.

## Component Contract

The module exports the `MadeWithLove` component and the `MadeWithLoveProps` interface.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `className` | `string` | `''` | Additional class name applied to the outer container. |
| `size` | `'sm' \| 'md' \| 'lg'` | `'md'` | Controls logo size, typography, and container gap. |
| `showOnMobile` | `boolean` | `true` | When false, hides the component below the 640-pixel small-screen breakpoint. |

The component does not accept custom copy, URL, colors, or link behavior. The attribution text, Flamingo destination, and brand color are intentionally fixed by the implementation.

## Size Variants

The `size` property selects values from an internal configuration table:

| Variant | Logo size | Mobile font size | Desktop font size | Container gap |
| --- | ---: | ---: | ---: | ---: |
| `sm` | 14 px | 12 px | 14 px | 4 px |
| `md` | 16 px | 14 px | 16 px | 4 px |
| `lg` | 20 px | 16 px | 18 px | 6 px |

The link text itself uses a fixed 14-pixel monospace font, regardless of the selected size. The selected variant changes the outer container typography and logo dimensions, while the link has its own explicit font-size declaration.

## Architecture Overview

The component has one rendering boundary and three supporting concerns: platform URL resolution, brand-mark rendering, and browser responsiveness.

```mermaid
flowchart LR
    Props["Made With Love Props"] --> Component["Made With Love Component"]
    Component --> Config["Size Configuration"]
    Component --> Responsive["Viewport State"]
    Component --> Url["Platform URL Resolver"]
    Component --> Brand["Flamingo Mark Icon"]
    Config --> Render["Inline Styled Attribution"]
    Responsive --> Render
    Url --> Render
    Brand --> Render
```

## Runtime Flow

On mount, the component measures the browser width immediately and then subscribes to `resize`. A viewport narrower than 640 pixels is treated as mobile. Every resize updates the `isMobile` state, which can change typography and visibility.

```mermaid
sequenceDiagram
    participant Parent as Parent Component
    participant MadeWithLove as Made With Love
    participant Browser as Browser Window
    participant UrlResolver as Platform URL Resolver
    participant Icon as Flamingo Mark Icon

    Parent->>MadeWithLove: Render props
    MadeWithLove->>UrlResolver: Resolve flamingo destination
    UrlResolver-->>MadeWithLove: Platform URL
    MadeWithLove->>Browser: Register resize listener
    MadeWithLove->>Browser: Read innerWidth
    Browser-->>MadeWithLove: Viewport width
    MadeWithLove->>Icon: Render configured mark
    MadeWithLove-->>Parent: Attribution UI
    Browser-->>MadeWithLove: Resize event
    MadeWithLove->>MadeWithLove: Update mobile state and styles
    MadeWithLove->>Browser: Remove listener on unmount
```

## Rendering Behavior

The rendered structure is an inline-flex outer container containing:

1. The literal text “Made with love by”.
2. A link targeting the resolved Flamingo URL.
3. A logo wrapper containing `FlamingoMarkIcon`.
4. A text span containing “Flamingo”.

The outer container aligns its children vertically, uses the selected gap, inherits the surrounding font family, and uses white text. The link is also inline-flex, has no padding or border, and uses a transparent background. Its underline appears only while the pointer is over the link, with a 200-millisecond text-decoration transition.

```mermaid
flowchart TD
    Start["Render Made With Love"] --> ReadProps["Read props and defaults"]
    ReadProps --> SelectSize["Select size configuration"]
    SelectSize --> ResolveUrl["Resolve Flamingo URL"]
    ResolveUrl --> InitialRender["Render attribution link and mark"]
    InitialRender --> Measure["Measure viewport after mount"]
    Measure --> MobileCheck{{"Viewport below 640 pixels?"}}
    MobileCheck -->|"Yes"| MobileStyles["Use mobile typography"]
    MobileCheck -->|"No"| DesktopStyles["Use desktop typography"]
    MobileStyles --> Visibility["Apply mobile visibility option"]
    DesktopStyles --> Visibility
    Visibility --> Resize["Respond to later resize events"]
    Resize --> Measure
```

## Responsive Behavior

The responsive policy is implemented in JavaScript rather than CSS:

- `window.innerWidth < 640` sets `isMobile` to true.
- Mobile font sizes are selected while `isMobile` is true.
- Desktop font sizes are selected otherwise.
- `showOnMobile={false}` changes the outer container display to `none` while mobile.
- `showOnMobile={true}` keeps the component visible at every viewport width.
- The resize listener is removed when the component unmounts.

Because the initial state is `false`, the first client render starts with desktop assumptions. The mount effect immediately performs a viewport check and reconciles the UI for mobile browsers. Consumers should therefore treat the component as client-rendered and avoid relying on its pre-effect visibility during hydration.

## Interaction and External Navigation

The Flamingo link is opened in a new browser tab through `target="_blank"`. The accompanying `rel="noopener noreferrer"` prevents the destination from receiving the opener reference and limits referrer information.

Pointer entry and exit update `isHovered`:

- Pointer entry applies an underline.
- Pointer exit removes the underline.
- The interaction does not alter the URL, icon, layout, or copy.

The component uses the project’s link shim rather than importing a framework link directly. The resolved URL comes from the platform-domain helper, so the component does not embed a hard-coded Flamingo route.

## Styling and Branding

The component defines three style groups:

- **Container styles:** display mode, alignment, gap, responsive font size, line height, white color, and inherited font family.
- **Link styles:** inline-flex layout, compact gap, transparent primitive button-like presentation, pointer cursor, hover underline, white color, monospace font, and transition.
- **Logo and text styles:** a non-shrinking logo wrapper and a small left offset for the wordmark text.

`FlamingoMarkIcon` receives the configured pixel size and the direct color `#f357bb`. The direct color is documented in the source as a cross-framework compatibility choice, rather than a CSS-variable dependency.

## Dependencies

| Dependency | Role |
| --- | --- |
| React `useState` | Stores mobile and hover state. |
| React `useEffect` | Performs the initial viewport check and manages the resize subscription. |
| Project link shim | Renders the external Flamingo link using the frontend’s link abstraction. |
| Platform-domain helper | Resolves the platform URL for the `flamingo` identifier. |
| `FlamingoMarkIcon` | Renders the Flamingo brand mark at the selected size and color. |

No API request, persistent storage, server mutation, or application data model is used by this component.

## Lifecycle and Resource Management

The effect that handles responsiveness has an empty dependency array, so it runs once after mount. It performs the following operations:

1. Defines a width-checking function.
2. Runs the check immediately.
3. Registers the function for browser resize events.
4. Returns cleanup that removes the same listener.

This cleanup prevents the component from retaining a browser event subscription after it leaves the page. Hover state is local and requires no cleanup.

## Usage Guidance

Use the component where a compact product attribution is appropriate, such as a footer or branded empty state. Select `sm` when horizontal space is constrained, `md` for the normal presentation, and `lg` when the attribution should be more prominent. Set `showOnMobile` to false when the surrounding mobile layout already provides equivalent attribution or when the footer must remain minimal.

Example usage:

```tsx
<MadeWithLove size="sm" showOnMobile={false} className="footer-attribution" />
```

The example assumes the component is available through the consuming package’s normal export surface. The source file itself defines the component export shown in the implementation.

## Operational Considerations

- The component must render in a browser because it accesses `window` inside its effect.
- The 640-pixel breakpoint is an implementation constant and is not configurable through props.
- Typography depends on whether the browser has the declared `Azeret Mono` font available; the fallback is monospace.
- The visual hover affordance is pointer-oriented. Keyboard focus styling is not separately defined in the component’s inline styles, so the surrounding application should ensure its global focus treatment remains visible.
- The component’s fixed copy and platform identifier make it unsuitable for localized or multi-brand attribution without extending its contract.

## Summary

Made With Love is a self-contained frontend attribution component. It combines a platform-resolved Flamingo link, a generated brand icon, three size variants, and browser-driven responsive behavior. Its only external runtime concerns are the project link abstraction, the platform URL helper, and the Flamingo mark icon; it has no data-fetching or persistence responsibilities.
