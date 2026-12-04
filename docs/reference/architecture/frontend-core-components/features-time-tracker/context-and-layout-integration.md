# Context And Layout Integration

The Context And Layout Integration module connects the time-tracking state model to the application shell. It provides a React context for session data and panel visibility, exposes strict and optional hooks for consumers, and integrates the time-tracker header button with the shared application-layout drawer coordinator.

The module contains two public surfaces:

- `TimeTrackerProviderProps` and `TimeTrackerContextValue`, which define the context contract.
- `TimeTrackerHeaderButtonProps`, which defines the header and sidebar integration contract.

The implementation lives in the OpenFrame frontend core package:

- [Time Tracker Context source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/time-tracker/time-tracker-context.tsx)
- [Time Tracker Header Button source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/time-tracker/time-tracker-header-button.tsx)

## Purpose And Scope

Context And Layout Integration is deliberately an integration layer rather than the complete time-tracking feature. It does not define the time-entry data contract or the panel's editing behavior. Instead, it supplies the shared state and coordinates the panel with the surrounding layout.

Its responsibilities are to:

1. Keep the tracker available at a stable position in the React tree.
2. Expose time-tracking data and panel controls through context.
3. Allow a host to disable the feature without conditionally mounting or unmounting the provider.
4. Render no header affordance when the feature is unavailable.
5. Present the tracker panel through a Radix Popover.
6. Place the backdrop and panel in the correct application-layout containers.
7. Close other coordinated drawers when the tracker opens.
8. Allow another coordinated drawer to close the tracker when it opens.
9. Provide a live elapsed-time label without placing the per-second clock state in the shared context.

## Position In The Time-Tracker Feature

The module is a child of the time-tracker feature within frontend core components. The neighboring data-contract-and-clock area supplies the `TimeTrackerData` shape and the clock behavior consumed here. The tracking-panel area supplies the `TimeTrackerPanel` rendered inside the popover.

```mermaid
flowchart TD
    Host["Application Shell"] --> Provider["TimeTrackerProvider"]
    Provider --> Context["TimeTracker Context"]
    Context --> Header["TimeTrackerHeaderButton"]
    Header --> Panel["TimeTrackerPanel"]
    Data["TimeTrackerData"] --> Provider
    Clock["useTrackerClock"] --> Header
    Layout["App Layout Drawer Coordination"] --> Header
    Portal["Portal Containers"] --> Header
```

The provider is intended to remain mounted even when a feature flag, entitlement, or session condition changes. The `enabled` property changes the context value without changing the element type at the provider's position.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host Application"] --> Provider["TimeTrackerProvider"]
    Provider --> State["Open State"]
    Provider --> Value["Context Value"]
    Value --> StrictHook["useTimeTracker"]
    Value --> OptionalHook["useOptionalTimeTracker"]
    OptionalHook --> Button["TimeTrackerHeaderButton"]
    Button --> Trigger["Header Button Trigger"]
    Trigger --> Popover["Radix Popover"]
    Popover --> Backdrop["Layout-Aware Backdrop"]
    Popover --> Content["Popover Content"]
    Content --> TrackerPanel["TimeTrackerPanel"]
    Button --> Clock["useTrackerClock"]
    Button --> Coordination["Drawer Coordinator"]
    Coordination --> LayoutContainer["Main-Area Overlay Container"]
    Popover --> PortalContainer["Panel Portal Container"]
```

### Provider Responsibilities

`TimeTrackerProvider` accepts the time-tracking data properties plus `children`, `defaultOpen`, and `enabled`.

- `defaultOpen` initializes the panel visibility state and defaults to `false`.
- `enabled` defaults to `true` and controls whether the context provider exposes a value.
- `children` remains mounted in both enabled and disabled modes.
- The provider creates `open`, `close`, and `toggle` callbacks around its local `isOpen` state.

When `enabled` is `false`, the provider still renders its children but supplies `null` as the context value. This gives optional consumers the same behavior as an absent provider while preserving the React tree and its mounted state.

### Header Button Responsibilities

`TimeTrackerHeaderButton` is an optional consumer of the context. It reads the context with `useOptionalTimeTracker`, so it can safely be placed in a shared header or sidebar that is used by hosts without time tracking.

When no context value is available, the component returns `null`. When a value exists, it renders:

- A standard `HeaderButton` as the popover trigger.
- A clock icon whose styling reflects tracking or paused state.
- An inline elapsed-time label for the regular cell variant on medium and larger viewports.
- A tooltip carrying the elapsed time for the compact variant.
- A Radix Popover containing `TimeTrackerPanel`.
- A dimming backdrop in either the layout's main-area container or the viewport.

## Context Contract

### TimeTrackerContextValue

`TimeTrackerContextValue` extends `TimeTrackerData` and adds the UI state and controls needed by the header and panel:

| Property | Type | Meaning |
| --- | --- | --- |
| Data properties | `TimeTrackerData` | Current customer, ticket, status, elapsed-time inputs, and other tracker data supplied by the host. |
| `isOpen` | `boolean` | Whether the tracker panel is open. |
| `open` | `() => void` | Opens the panel. |
| `close` | `() => void` | Closes the panel. |
| `toggle` | `() => void` | Inverts the panel's open state. |

The context is initialized with `null`, which makes the distinction between an available tracker and an unavailable tracker explicit.

### TimeTrackerProviderProps

`TimeTrackerProviderProps` extends `TimeTrackerData` with:

| Property | Type | Default | Meaning |
| --- | --- | --- | --- |
| `children` | `ReactNode` | Required | Application content that should access the provider. |
| `defaultOpen` | `boolean` | `false` | Initial panel visibility. |
| `enabled` | `boolean` | `true` | Whether consumers receive tracker context. |

The `enabled` property is the important layout-stability mechanism. A host should mount the provider unconditionally and pass the current availability decision through `enabled`, rather than switching between two different child trees at the provider location.

## Hook Behavior

### Strict Consumption With useTimeTracker

`useTimeTracker` is intended for components that require the tracker. It throws an error when the component is outside an enabled provider:

```typescript
const { status, isOpen, open, close } = useTimeTracker();
```

This makes configuration errors visible during development and prevents required consumers from silently rendering with incomplete state.

### Optional Consumption With useOptionalTimeTracker

`useOptionalTimeTracker` returns either the full context value or `null`:

```typescript
const tracker = useOptionalTimeTracker();
if (!tracker) return null;
```

This is the appropriate hook for shared shell surfaces. `TimeTrackerHeaderButton` uses it so the same header or sidebar can be rendered for tenants or hosts that do not have the feature enabled.

## Provider State And Render Behavior

The provider owns only panel visibility state. It creates the following callbacks with `useCallback`:

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Open: open()
    Open --> Closed: close()
    Closed --> Open: toggle()
    Open --> Closed: toggle()
```

The tracker clock is intentionally not stored in this context. `TimeTrackerHeaderButton` calls `useTrackerClock` with the current status, `runningSince`, and `accumulatedMs`. This keeps the per-second clock update local to the button and avoids making every context consumer re-render on every clock tick.

The context value is assembled as a new object during provider rendering:

```typescript
const value: TimeTrackerContextValue = { ...data, isOpen, open, close, toggle };
```

Consequently, consumers respond to host data or panel-state changes, while the elapsed-time refresh remains localized to the clock consumer.

## Header Button Variants

The header button supports two presentation modes through `TimeTrackerHeaderButtonProps`.

| Variant | Intended location | Trigger behavior | Panel anchoring default |
| --- | --- | --- | --- |
| `cell` | Top navigation bar | Shows the clock inline while tracking or paused, widening to a minimum 144-pixel cell on medium and larger screens. | Below the trigger, aligned to the end. |
| `compact` | Navigation sidebar footer or account row | Keeps a compact icon footprint. The live clock is available through the tooltip instead of widening the trigger. | Below the trigger, aligned to the start. |

Additional props are:

- `className`: passes styling through to the header button.
- `disabled`: passes the disabled state through to the header button.
- `popoverSide`: selects `top`, `right`, `bottom`, or `left` placement.
- `popoverAlign`: selects `start`, `center`, or `end` alignment.

The component derives active styling from the tracker status. Both `tracking` and `paused` are considered active. Paused sessions use secondary text colors, while active tracking uses the accent color.

## Layout Coordination

The header button participates in the shared application-layout drawer protocol through `useAppLayoutDrawerContainer` and `useAppLayoutDrawerCoordination`.

A stable `AppLayoutDrawerHandle` is created once with a lazy `useState` initializer. The handle reads the latest open state and close callback through refs. This gives the coordinator a stable identity while ensuring that a close request invokes the current callback.

The integration follows this sequence:

1. Register the stable handle with the layout coordinator.
2. When the tracker opens, notify the coordinator that this drawer became active.
3. The coordinator closes other registered in-layout panels.
4. If another panel opens later, the coordinator invokes this tracker's handle unless it is the panel identified as the source of the notification.

```mermaid
sequenceDiagram
    participant User as User
    participant Button as Header Button
    participant Tracker as Time Tracker Context
    participant Coordinator as Drawer Coordinator
    participant Other as Other Layout Panel

    User->>Button: Activate tracker trigger
    Button->>Tracker: open()
    Tracker-->>Button: isOpen becomes true
    Button->>Coordinator: notifyDrawerDidOpen(selfHandle)
    Coordinator->>Other: close other registered panel
    Button->>Button: Render tracker popover
    User->>Other: Open another layout panel
    Other->>Coordinator: notify drawer opened
    Coordinator->>Button: Invoke tracker handle close()
    Button->>Tracker: close()
```

The handle uses refs updated in an effect rather than assigning current render values directly. This prevents a discarded React render from registering a callback that never committed.

## Popover, Portal, And Backdrop Behavior

The panel is a non-modal Radix Popover. The implementation uses separate portal destinations for the backdrop and the content.

### Backdrop Placement

When the button is inside `AppLayout`, the backdrop is portaled into the layout drawer container and positioned absolutely. This dims the main content area while leaving the header and navigation sidebar interactive.

Outside `AppLayout`, the backdrop is portaled using the default viewport behavior and positioned fixed, dimming the whole viewport.

The backdrop is marked `aria-hidden` and uses the shared overlay class. Its open and closed data states drive fade animations.

### Panel Placement

The panel content is portaled into the shared portal container when one is available. Otherwise, Radix uses its default portal destination. The content has:

- A width of 460 pixels with a viewport-constrained maximum width.
- A high stacking order above the backdrop.
- Open and closed fade and zoom animations.
- Collision padding derived from `useViewportCollisionPadding` and an additional eight-pixel margin.

The panel receives the complete context value and an explicit `onClose` callback:

```typescript
<TimeTrackerPanel {...ctx} onClose={close} />
```

### Compact Sidebar Anchoring

For the compact variant, the component supplies a virtual Radix anchor. Its bounding rectangle is calculated from the navigation sidebar's right edge, while preserving the trigger's vertical position and height. This makes the panel open beside the sidebar rather than over the main page when the trigger itself is positioned at a sidebar edge.

## Interaction And Data Flow

```mermaid
flowchart TD
    Input["User Selects Header Button"] --> ContextOpen["Context open()"]
    ContextOpen --> OpenState["isOpen = true"]
    OpenState --> PopoverOpen["Radix Popover Opens"]
    PopoverOpen --> Overlay["Backdrop Is Portaled"]
    PopoverOpen --> Panel["TimeTrackerPanel Renders"]
    Status["Tracker Status"] --> Clock["useTrackerClock"]
    Since["runningSince"] --> Clock
    Accumulated["accumulatedMs"] --> Clock
    Clock --> Label["Elapsed-Time Label"]
    Status --> Icon["Icon And Text Styling"]
    UserClose["User Dismisses Popover"] --> ContextClose["Context close()"]
    ContextClose --> ClosedState["isOpen = false"]
    ClosedState --> CloseAnimation["Popover And Backdrop Close"]
```

The panel is responsible for the feature-specific controls and data updates. Context and Layout Integration supplies the visibility boundary, shell trigger, placement, and coordination behavior around that panel.

## Lifecycle And Stability Considerations

### Keep The Provider Mounted

Do not conditionally replace the provider with a fragment when the feature is unavailable. That pattern changes the element type at the same tree position when the availability result arrives and can remount the application shell beneath it.

Prefer a stable provider boundary:

```tsx
<TimeTrackerProvider enabled={hasTimeTrackerAccess} {...timeTrackerData}>
  {children}
</TimeTrackerProvider>
```

With this arrangement, disabled hosts preserve the mounted tree while optional surfaces hide themselves because the context value is `null`.

### Keep The Coordinator Handle Stable

The drawer coordinator expects registration and notification to use the same handle object. The header button therefore creates the handle once and updates refs as state and callbacks change.

### Avoid Global Clock Re-renders

The provider should not be expanded to own the per-second clock tick. The current design keeps the clock in `useTrackerClock`, which limits frequent updates to the surfaces that display elapsed time.

### Respect Portal Ownership

The backdrop and panel intentionally use different portal containers. Moving either portal without checking the application shell can change which regions are dimmed, alter stacking behavior, or cause the panel to appear under a shell layer.

## Accessibility And User Experience

The trigger uses the accessible label `Time tracker`. The compact variant also places the current elapsed label in its title when a session is active, ensuring that the compact icon communicates the running state without widening.

The panel remains a popover rather than a modal drawer. This matches the intended interaction model: the main content can be dimmed while the header and sidebar remain interactive inside the application layout.

The backdrop is hidden from assistive technology with `aria-hidden="true"`; interaction is handled by the popover's outside-click behavior because the backdrop is outside the popover content.

## Failure Modes And Diagnostics

| Situation | Result | Diagnostic implication |
| --- | --- | --- |
| Required consumer is outside an enabled provider | `useTimeTracker` throws | The component hierarchy is missing the provider or the provider is disabled. |
| Optional consumer is outside an enabled provider | `useOptionalTimeTracker` returns `null` | The consumer should hide itself or render its host-specific fallback. |
| `enabled` changes to `false` | Children stay mounted, context becomes `null` | Shell state is preserved while tracker surfaces disappear. |
| Another coordinated drawer opens | Tracker handle closes the popover | This is expected single-panel coordination behavior. |
| No application-layout container exists | Backdrop covers the viewport | The component is running in standalone or non-shell mode. |
| Compact trigger is inside a navigation sidebar | Virtual anchor uses the sidebar edge | The panel is positioned beside the sidebar. |

## Extension Guidance

When adding a new consumer:

1. Use `useTimeTracker` if the component cannot operate without tracker state.
2. Use `useOptionalTimeTracker` if the component belongs to a shared shell or optional host surface.
3. Reuse `open`, `close`, and `toggle` rather than maintaining a second visibility state.
4. Avoid putting high-frequency clock state into the provider.
5. Register additional panels with the existing layout coordination protocol when they must participate in mutual exclusion.
6. Preserve the distinction between the layout backdrop container and the panel portal container.

When changing the provider contract, consider all time-tracker surfaces that receive the context value, especially the header button and tracking panel. When changing public props or context fields, treat the frontend core package as a published library surface consumed by the OpenFrame frontend and other OpenFrame applications.

## Summary

Context And Layout Integration provides the stable shell boundary for time tracking. `TimeTrackerProvider` owns availability and panel visibility without remounting host content. `useTimeTracker` and `useOptionalTimeTracker` provide strict and optional consumption modes. `TimeTrackerHeaderButton` turns that state into a responsive header or sidebar affordance, renders the tracker panel through Radix Popover, and coordinates its lifecycle with the application layout's other drawers.
