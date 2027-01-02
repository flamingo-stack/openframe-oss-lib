# Figma Prototype Viewer

The Figma Prototype Viewer is a client-side React component in the OpenFrame frontend library. It embeds a Figma prototype, chooses an experience for desktop, mobile, or touch-capable devices, exposes section-based navigation, and keeps the surrounding controls synchronized with the node currently presented by Figma.

The component is implemented in [`openframe-frontend-core/src/components/features/figma-prototype-viewer.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/figma-prototype-viewer.tsx). It is designed for product pages, documentation, demonstrations, and other surfaces that need an interactive prototype without reimplementing the prototype UI locally.

## Responsibilities

The Figma Prototype Viewer owns the integration boundary between the host application and Figma Embed Kit:

- Resolves the Figma file, starting node, dimensions, and client identifier for the current device mode.
- Builds a Figma prototype URL with the required embed and presentation parameters.
- Hosts the prototype in a sandboxed iframe with eager loading and high fetch priority.
- Displays a skeleton until Figma reports that the prototype is ready.
- Provides a vertical section selector unless controls are explicitly hidden.
- Sends navigation commands to Figma when a user selects a section.
- Receives and validates Figma `postMessage` events before updating local state.
- Detects presentation-node changes and synchronizes the active section when navigation was not initiated manually.
- Handles viewport changes and browser visibility changes by reloading the iframe when necessary.
- Adds a short-lived touch overlay on touch devices so the first tap can enable interaction with the embedded prototype.

It does not render Figma frames itself. Figma remains responsible for rendering and scaling the prototype inside the iframe.

## Architecture Overview

The component is a stateful client boundary surrounded by a small presentation component and the reusable section selector. Configuration enters through `FigmaPrototypeViewer`; resolution and state logic produce a unified state object; `UnifiedUI` renders controls, the iframe, touch affordances, and loading feedback.

```mermaid
flowchart TD
    Consumer["Host Application"] --> Viewer["FigmaPrototypeViewer"]
    Viewer --> Resolution["Configuration and URL Resolution"]
    Viewer --> State["Unified Viewer State"]
    State --> UI["UnifiedUI"]
    UI --> Selector["SectionSelector"]
    UI --> Iframe["Figma Prototype Iframe"]
    Iframe -->|"Figma postMessage events"| Viewer
    Viewer -->|"Navigation postMessage commands"| Iframe
    UI --> Skeleton["UnifiedSkeleton"]
    UI --> Badge["Touch Badge"]
```

### Component Boundaries

| Component or helper | Responsibility |
| --- | --- |
| `FigmaPrototypeViewer` | Owns lifecycle, state, event listeners, navigation, and public callbacks. |
| `UnifiedUI` | Renders the section controls, iframe, touch overlay, touch badge, and loading surface from unified state. |
| `FigmaPrototypeViewerConfig` | Defines prototype files, sections, dimensions, styling hooks, and callbacks. |
| `FigmaPrototypeSection` | Describes one navigable section and its desktop and optional mobile starting nodes. |
| `SectionSelector` | Presents section choices and reports user selection. |
| `UnifiedSkeleton` | Masks the iframe area while the prototype is loading or recovering. |
| `Badge` | Explains the touch interaction affordance on touch devices. |
| `cn` | Combines host-provided and component-provided class names. |
| `fetchPriorityProp` | Supplies the library's high-priority loading attribute for the iframe. |

## Runtime Modes

The viewer determines a mode from the viewport width and a touch capability check performed once during mount.

| Mode | Condition | Intended experience |
| --- | --- | --- |
| `DESKTOP` | Screen width is at least `768px` and the device is not touch-capable. | Desktop Figma file or desktop starting point, regular pointer interaction. |
| `MOBILE` | Screen width is below `768px` and the device is not touch-capable. | Mobile Figma file or mobile starting point, non-touch browser interaction. |
| `MOBILE_TOUCH` | The device reports touch support, regardless of width. | Mobile-oriented Figma content with a temporary touch overlay. |

The breakpoint is intentionally exact: `768px` belongs to desktop only when the device is also non-touch. Touch capability takes precedence over width so that a touch laptop or tablet receives the touch interaction model.

```mermaid
flowchart TD
    Start["Read Screen Width and Touch Capability"] --> WidthCheck{{"Screen Width at Least 768px?"}}
    WidthCheck -->|"Yes"| TouchCheck{{"Touch Device?"}}
    WidthCheck -->|"No"| SmallTouchCheck{{"Touch Device?"}}
    TouchCheck -->|"No"| Desktop["DESKTOP"]
    TouchCheck -->|"Yes"| Touch["MOBILE_TOUCH"]
    SmallTouchCheck -->|"No"| Mobile["MOBILE"]
    SmallTouchCheck -->|"Yes"| Touch
```

## Configuration Model

The public configuration is passed as the `config` prop. The component also accepts optional externally controlled section state and an external section-click handler.

### `FigmaPrototypeSection`

| Property | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable identifier used by the section selector and callbacks. |
| `number` | `string` | Display number passed to the section selector. |
| `title` | `string` | Visible section title. |
| `description` | `string` | Optional supporting text. |
| `startingNodeId` | `string` | Primary Figma node identifier, normally the desktop node. |
| `mobileStartingNodeId` | `string` | Optional node used for `MOBILE` and `MOBILE_TOUCH`. |

### `FigmaPrototypeViewerConfig`

| Property | Type | Default or behavior |
| --- | --- | --- |
| `title` | `string` | Accessible iframe title. |
| `sections` | `FigmaPrototypeSection[]` | Supplies the available navigation sections. The first section is the fallback starting point and initial active section. |
| `desktopFileKey` | `string` | Desktop Figma file key. Environment configuration takes precedence. |
| `mobileFileKey` | `string` | Mobile Figma file key. Environment configuration takes precedence. |
| `fileKey` | `string` | Legacy single-file fallback for both modes. |
| `desktopStartingPoint` | `string` | Default desktop node when no section-specific node is selected. |
| `mobileStartingPoint` | `string` | Default mobile node when no section-specific node is selected. |
| `desktopContentDimensions` | `{ width: number; height: number }` | Desktop prototype design dimensions. Defaults to `944 × 600`. |
| `mobileContentDimensions` | `{ width: number; height: number }` | Mobile prototype design dimensions. Defaults to `343 × 600`. |
| `defaultSectionId` | `string` | Initial active section for uncontrolled use. |
| `height` | `string` | Desktop iframe container height. Defaults to `800px`. |
| `className` | `string` | Class names for the outer layout. |
| `iframeClassName` | `string` | Class names for the Figma container. |
| `controlsClassName` | `string` | Class names for section controls and buttons. |
| `activeControlClassName` | `string` | Class names for the active section button. |
| `onSectionChange` | `(sectionId: string) => void` | Called after section selection or recognized Figma node changes. |
| `hideControls` | `boolean` | Removes the section-control column and uses the iframe as the only visible surface. |

The component props are:

| Property | Type | Description |
| --- | --- | --- |
| `config` | `FigmaPrototypeViewerConfig` | Required viewer configuration. |
| `activeSection` | `string` | Optional externally controlled active section. |
| `onSectionClick` | `(sectionId: string) => void` | Optional external handler. When present, it receives section clicks instead of the viewer directly navigating the iframe. |

## Configuration Precedence

File keys and content dimensions resolve from environment variables first, then explicit configuration, then built-in defaults where available. Starting points use the same priority for mode-level defaults, while a section-specific starting node takes precedence when navigating to a section.

```mermaid
flowchart LR
    Environment["NEXT_PUBLIC_FIGMA_* Values"] --> Resolve["Resolve Current Mode"]
    Config["Viewer Configuration"] --> Resolve
    Defaults["Built-In Defaults"] --> Resolve
    Resolve --> Runtime["File Key, Starting Node, or Dimensions"]
```

### Environment Variables

| Variable | Applies to | Purpose |
| --- | --- | --- |
| `NEXT_PUBLIC_FIGMA_CLIENT_ID` | All modes | Figma Embed Kit client identifier. The code uses a built-in client identifier when this is absent. |
| `NEXT_PUBLIC_FIGMA_DESKTOP_FILE_KEY` | `DESKTOP` | Overrides `desktopFileKey`. |
| `NEXT_PUBLIC_FIGMA_MOBILE_FILE_KEY` | `MOBILE` and `MOBILE_TOUCH` | Overrides `mobileFileKey`. |
| `NEXT_PUBLIC_FIGMA_DESKTOP_STARTING_POINT` | `DESKTOP` | Overrides `desktopStartingPoint`. |
| `NEXT_PUBLIC_FIGMA_MOBILE_STARTING_POINT` | `MOBILE` and `MOBILE_TOUCH` | Overrides `mobileStartingPoint`. |
| `NEXT_PUBLIC_FIGMA_DESKTOP_WIDTH` | `DESKTOP` | Overrides desktop content width. |
| `NEXT_PUBLIC_FIGMA_DESKTOP_HEIGHT` | `DESKTOP` | Overrides desktop content height. |
| `NEXT_PUBLIC_FIGMA_MOBILE_WIDTH` | `MOBILE` and `MOBILE_TOUCH` | Overrides mobile content width. |
| `NEXT_PUBLIC_FIGMA_MOBILE_HEIGHT` | `MOBILE` and `MOBILE_TOUCH` | Overrides mobile content height. |
| `NEXT_PUBLIC_FIGMA_DEBUG` | All modes | Set to `true` to display the diagnostic panel. |

Environment values are parsed with `parseInt`. Invalid values are not explicitly rejected by the resolver, so deployments should provide valid integer strings.

## Embed URL Construction

The viewer creates an embed URL using the selected file key and starting node. Node IDs are normalized by replacing the first colon occurrence with a hyphen for the URL parameters.

The generated URL has this shape:

```text
https://embed.figma.com/proto/{fileKey}?node-id={nodeId}&client-id={clientId}&embed-host={host}&hide-ui=1&hotspot-hints=0&scaling={scaling}&starting-point-node-id={nodeId}&mode=prototype&chrome=DOCUMENTATION
```

The exact values are created through `URLSearchParams`, which safely encodes parameter values. The embed host is the browser hostname, or `localhost` during non-browser URL construction.

| Parameter | Value |
| --- | --- |
| `node-id` | Resolved starting node with `:` replaced by `-`. |
| `client-id` | Configured or built-in Figma client identifier. |
| `embed-host` | `window.location.hostname`, or `localhost` outside the browser. |
| `hide-ui` | `1`, hiding Figma's standard UI. |
| `hotspot-hints` | `0`, disabling hotspot hints. |
| `scaling` | `scale-down-width` for desktop and `scale-down` for mobile modes. |
| `starting-point-node-id` | The same normalized starting node. |
| `mode` | `prototype`. |
| `chrome` | `DOCUMENTATION`. |

If no usable file key or starting point exists, URL construction throws internally, the component logs an error, and the computed URL becomes an empty string. A configuration should therefore provide either the appropriate mode-specific values or a valid first section.

## State Model

The viewer consolidates its operational state into `UnifiedState` before passing it to `UnifiedUI`.

### Iframe States

| State | Meaning | Visible behavior |
| --- | --- | --- |
| `INITIAL` | The iframe has not completed its first Figma handshake. | Skeleton visible, iframe hidden, controls disabled. |
| `LOADING` | Reserved loading state for the lifecycle model. | Skeleton visible, iframe hidden, controls disabled. |
| `READY` | Figma has emitted `INITIAL_LOAD` or `NEW_STATE`. | Iframe visible and controls enabled unless navigation is in progress. |
| `RELOADING` | A view-mode change caused the iframe key to change. | Skeleton visible while the new iframe loads. |
| `SLEEP_RECOVERY` | The page became visible again after being hidden while ready. | Skeleton visible while the iframe is recreated. |

The state model uses `iframeKey` to force a fresh iframe instance for mode changes and visibility recovery.

### Derived UI Flags

- `showIframe` is true only when `iframeState` is `READY`.
- `showSkeleton` is true for every state except `READY`.
- `showTouchOverlay` and `showTouchBadge` are true only in `MOBILE_TOUCH` while ready.
- `sectionsDisabled` is true while the iframe is not ready or a section navigation is in progress.
- `showSectionSelector` is always true in unified state, but rendering also checks `hideControls`.

## Data Flow and Lifecycle

```mermaid
sequenceDiagram
    participant Host as Host Application
    participant Viewer as FigmaPrototypeViewer
    participant UI as UnifiedUI
    participant Figma as Figma Embed

    Host->>Viewer: Provide config and optional activeSection
    Viewer->>Viewer: Resolve view mode, file key, node, dimensions, and URL
    Viewer->>UI: Render skeleton and disabled controls
    UI->>Figma: Load embed URL in iframe
    Figma-->>Viewer: INITIAL_LOAD or NEW_STATE
    Viewer->>Viewer: Mark iframe READY and initialized
    Viewer->>UI: Show iframe and enable controls
    Host->>Viewer: Select a section
    Viewer->>Figma: NAVIGATE_TO_FRAME_AND_CLOSE_OVERLAYS
    Figma-->>Viewer: PRESENTED_NODE_CHANGED
    Viewer->>Viewer: Match node to a configured section
    Viewer-->>Host: Invoke onSectionChange when applicable
```

### Initial Render

1. The component initializes screen width, touch capability, iframe state, active section, and default container dimensions.
2. `getViewMode` selects the runtime mode.
3. `resolveStartingPoint` chooses a mode-level starting point or falls back to the first section.
4. `generateEmbedUrl` resolves the file key and constructs the Figma URL.
5. `UnifiedUI` renders a skeleton over a hidden iframe.
6. A resize listener measures the outer container and updates screen and container state.

### Figma Readiness

The window `message` listener accepts messages only when `event.origin` is exactly `https://www.figma.com`. `toFigmaEvent` then narrows the unknown payload to one of three supported event types:

- `INITIAL_LOAD`
- `NEW_STATE`
- `PRESENTED_NODE_CHANGED`

The first two mark the iframe as initialized and ready. Unknown event types, malformed payloads, and messages from other origins are ignored.

### Section Navigation

When a section is selected, navigation proceeds as follows:

1. The section is found by its configured `id`.
2. Navigation is ignored if the section is missing, the iframe window is unavailable, or Figma has not initialized.
3. The viewer marks navigation as active and resolves the section's desktop or mobile node.
4. Uncontrolled usage updates the internal active section; controlled usage leaves ownership with the host.
5. `onSectionChange` is invoked when configured.
6. A `NAVIGATE_TO_FRAME_AND_CLOSE_OVERLAYS` command is posted to Figma with target origin `https://www.figma.com`.
7. A `500ms` timer clears the navigation lock.

The active section is also synchronized from `PRESENTED_NODE_CHANGED` when the change was not caused by a current manual navigation. Both colon-form and hyphen-form node IDs are compared.

## Responsive Layout and Scaling

`calculateScaling` computes a scale and centered margins using the current container size and mode-specific content dimensions:

```text
scale = min(containerWidth / contentWidth, containerHeight / contentHeight, 1)
scaledWidth = contentWidth * scale
scaledHeight = contentHeight * scale
marginX = (containerWidth - scaledWidth) / 2
marginY = (containerHeight - scaledHeight) / 2
```

Horizontal margins are clamped to at least `4px`; vertical margins are allowed to reach zero. The calculation is retained in unified state for diagnostics and layout decisions, while the iframe itself is rendered at the container's full width and height with no CSS transform. Figma's embed scaling parameters perform the actual prototype scaling.

Desktop layout uses a two-column grid when controls are visible. The desktop iframe container defaults to `800px` high or uses `config.height`. Mobile and touch layouts derive their height from the configured mobile content height, enforce a minimum, and cap the result relative to the viewport.

## Touch Interaction

Touch-capable devices use `MOBILE_TOUCH`. Once the iframe is ready, the viewer displays a transparent overlay and the message `Tap twice to click`.

On touch start:

1. The overlay changes its pointer events to `none` so the touch can reach the iframe.
2. A `500ms` timer is started.
3. The overlay is restored to `auto` after the interaction window, allowing scrolling behavior to resume.
4. A new touch clears the previous timer.

The overlay uses vertical panning and pinch zoom through `touchAction: pan-y pinch-zoom`. This behavior is deliberately limited to touch mode and does not affect desktop or non-touch mobile browsers.

## Recovery and Cleanup

### View-Mode Changes

A change in viewport width can change the view mode. When the mode changes while the iframe is ready, the viewer marks it as reloading and increments `iframeKey`. React then creates a new iframe using the newly resolved file key, node, scaling parameters, and dimensions.

### Visibility Changes

When the document becomes visible after being hidden, a ready iframe is recreated for sleep recovery. This addresses embedded prototypes that may no longer respond after a phone or browser tab sleeps.

### Unmounting

The component removes window resize, document visibility, and window message listeners during effect cleanup. It also clears navigation and touch timers on unmount so delayed callbacks do not update detached UI.

## Rendering and Accessibility Details

- The iframe receives `title={config.title}` for an accessible frame name.
- The iframe is sandboxed with scripts, same-origin access, popups, and presentation enabled.
- Clipboard read and write plus fullscreen are allowed for the embedded prototype.
- `referrerPolicy` is set to `no-referrer`.
- The iframe loads eagerly and receives the library's high fetch priority property.
- The loading surface is a rectangular skeleton rather than an additional textual loading message.
- The container uses overflow clipping, rounded borders, and the library's design-system border classes.

## Controlled and Uncontrolled Usage

In uncontrolled usage, the viewer initializes from `defaultSectionId` or the first section and updates its own active section. Selecting a section directly navigates the iframe.

In controlled usage, the host supplies `activeSection` and usually handles `onSectionClick`. The host remains responsible for changing `activeSection`. The viewer still handles Figma readiness and can navigate when the external active section changes after initialization.

A host should avoid rebuilding the configuration unnecessarily. The component extracts `sections` and `onSectionChange` for the message listener, but the full `config` object participates in URL, scaling, and navigation memoization.

## Operational Considerations

- Provide separate desktop and mobile file keys when the prototypes have different frame structures. Use `fileKey` only for the legacy single-file case.
- Give every section a stable `id` and a valid `startingNodeId`.
- Add `mobileStartingNodeId` when mobile navigation should land on a different Figma frame.
- Keep node identifiers consistent with the identifiers emitted by Figma so automatic section synchronization can match them.
- Configure dimensions to match the intended prototype frames. Incorrect dimensions affect scaling calculations and mobile container sizing.
- Treat all `NEXT_PUBLIC_*` values as client-visible configuration. Do not place secrets in them.
- Use `NEXT_PUBLIC_FIGMA_DEBUG=true` only when diagnosing mode, state, node, file-key, starting-point, or dimension resolution.
- Confirm that the embedding page's browser policy permits the Figma iframe and cross-window messaging required by the integration.

## Troubleshooting

| Symptom | Likely cause | What to inspect |
| --- | --- | --- |
| Skeleton never disappears | Figma did not emit a supported readiness event, or the iframe URL is empty. | Browser console, resolved file key, generated starting point, and messages from `https://www.figma.com`. |
| Prototype opens at the wrong frame | The mode-specific starting point or section node is incorrect. | `desktopStartingPoint`, `mobileStartingPoint`, and each section's node IDs. |
| Section controls remain disabled | The iframe is not `READY`, or the `500ms` navigation lock is active. | Iframe state and Figma readiness events. |
| Mobile section navigation lands on a desktop frame | The section has no `mobileStartingNodeId`. | The selected section configuration. |
| Active section does not follow prototype navigation | Figma's presented node does not match a configured node, or navigation is currently locked. | Figma node IDs in both colon and hyphen forms. |
| Touch interaction feels delayed | The transparent overlay intentionally controls the first interaction window. | Touch mode selection and the touch overlay's `500ms` timer. |
| Prototype does not recover after sleep | The browser did not emit a visibility transition or the iframe cannot be recreated. | Visibility events, iframe key changes, and browser console output. |
| Layout appears too small or too large | Content dimensions do not represent the embedded Figma frames. | Mode-specific dimension environment variables and config values. |

## Summary

The Figma Prototype Viewer is a focused orchestration component rather than a Figma rendering engine. It combines deterministic configuration resolution, responsive mode selection, iframe lifecycle management, validated cross-window messaging, section navigation, and touch-specific interaction handling. Its public configuration keeps product-specific prototype details outside the reusable component while its unified state keeps loading, navigation, and recovery behavior consistent across device classes.
