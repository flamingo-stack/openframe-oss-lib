# Ui Notification Numbered Overlay

The Ui Notification Numbered Overlay module provides three focused primitives for common interface states in OpenFrame's frontend library:

- **Notification Stack** presents the newest notification above older notifications and gradually folds older cards into a compact pile.
- **Numbered Step** renders a step indicator, title, description, accent state, and loading skeleton for guided flows.
- **Overlay Open Registry** tracks whether one or more transient overlays are open within a surface, allowing that surface to suspend movement-sensitive behavior such as automatic scrolling.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` package. The current repository ecosystem records that package at version `0.0.108`; consumers include OpenFrame OSS Frontend through its prerelease package edge.

## Architecture Overview

These components are intentionally independent at the rendering layer. Notification Stack owns animated notification presentation, Numbered Step owns step-oriented visual semantics, and Overlay Open Registry owns surface-scoped overlay coordination. They can be adopted separately or composed by a host feature.

```mermaid
flowchart TD
    Host["Frontend Host"] --> Notification["Notification Stack"]
    Host --> Steps["Numbered Step"]
    Host --> Surface["Overlay Surface"]
    Surface --> Provider["Overlay Open Registry Provider"]
    Provider --> Overlay["Overlay Components"]
    Notification --> Motion["Framer Motion"]
    Notification --> Styling["cn Utility and ODS Tokens"]
    Steps --> Styling
    Steps --> Skeleton["Unified Skeleton"]
```

## Component Responsibilities

| Component | Responsibility | Main state or contract |
| --- | --- | --- |
| [Notification Stack](ui-notification-numbered-overlay/notification-stack/notification-stack.md) | Animate an oldest-first notification history into a newest-first visible stack and folded pile | `items`, `maxExpanded`, `lingerMs`, and `foldEveryMs` |
| [Numbered Step](ui-notification-numbered-overlay/numbered-step/numbered-step.md) | Display a numbered step with current-state styling and optional loading treatment | `number`, `title`, `description`, `current`, `accent`, and `loading` |
| [Overlay Open Registry](ui-notification-numbered-overlay/overlay-open-registry/overlay-open-registry.md) | Count open overlays in a surface and emit only empty-to-nonempty transitions | `acquire`, `useReportOverlayOpen`, and `onOpenChange` |

## Notification Flow

Notification Stack receives a history whose oldest item is first. A new item is added to the visible whole cards, enters from above, and pushes existing whole cards down. After the linger interval, the oldest whole card folds away one at a time. Folded notifications remain represented by a maximum of two visible pile edges.

```mermaid
sequenceDiagram
    participant Host as "Notification Host"
    participant Stack as "Notification Stack"
    participant Motion as "Animation Layer"
    Host->>Stack: Pass oldest-first items
    Stack->>Stack: Derive visible whole-card count
    Stack->>Motion: Animate newest item from above
    Motion->>Motion: Push existing whole cards down
    Stack->>Stack: Wait linger interval
    Stack->>Motion: Fold oldest whole card
    Motion->>Motion: Reveal pile edge
    Stack->>Stack: Repeat at fold interval
```

## Numbered Step States

Numbered Step exposes a stable visual structure for guided experiences. The number remains visible during loading, while the title and optional description become skeleton bars. When a step is current, the number and title use the platform accent or the supplied custom accent, and the description becomes primary text.

```mermaid
stateDiagram-v2
    [*] --> Resting
    Resting --> Current: current becomes true
    Current --> Resting: current becomes false
    Resting --> Loading: loading is enabled
    Current --> Loading: loading is enabled
    Loading --> Resting: loading is disabled
    Loading --> Current: loading is disabled and current
```

## Overlay Coordination

Overlay Open Registry is a coordination mechanism rather than a visual component. A surface provides a registry, and each overlay reports its open state. The registry counts active acquisitions and invokes the surface callback only when the count changes from zero to one or from one to zero. A stable context value prevents count changes from re-rendering every overlay in the surface.

```mermaid
flowchart LR
    Surface["Scrollable Surface"] --> Provider["Registry Provider"]
    Provider --> Context["Stable Registry Context"]
    Context --> MenuA["Menu A"]
    Context --> MenuB["Menu B"]
    MenuA --> Acquire["Acquire and Release"]
    MenuB --> Acquire
    Acquire --> Callback["Surface Open-State Callback"]
    Callback --> Pause["Suspend Ground Movement"]
```

## Integration Guidance

### Notification Stack

Pass notification records in arrival order and use a stable unique `key` for each item. The `node` is the notification tile rendered by the host. Tune `maxExpanded` for the amount of content that should remain readable, `lingerMs` for the initial reading window, and `foldEveryMs` for the pace of sequential folding. Reduced-motion preferences remove travel and use in-place transitions.

### Numbered Step

Use a one-based `number`. Select the semantic heading element through `titleAs` when the step participates in a page heading hierarchy. Pass a custom `accent` only when the host owns a specific identity color; otherwise the component uses the platform accent for current steps. The loading switch is explicit because the component is designed to remain server-renderable.

### Overlay Open Registry

Place one provider around the surface whose movement should pause. Call `useReportOverlayOpen(open)` unconditionally from each overlay. Without a provider, the reporting hook is inert, so a reusable overlay can operate both inside and outside a coordinated surface. The registry protects its count from duplicate cleanup, including development Strict Mode effect cycles.

## Accessibility and Motion

- Notification Stack marks decorative folded pile edges as hidden from assistive technology.
- Notification Stack honors the user's reduced-motion preference by disabling positional travel and using zero-duration transitions.
- Numbered Step preserves the step number during loading and marks its skeleton representation as hidden because it is a visual loading substitute.
- Overlay Open Registry does not alter overlay semantics; it coordinates host behavior around already-accessible overlays.

## Dependencies and Boundaries

The module depends on shared frontend infrastructure rather than backend services:

- Notification Stack uses `framer-motion` for presence, layout, and spring transitions.
- Notification Stack and Numbered Step use the shared `cn` class-name utility.
- Numbered Step uses the shared unified skeleton primitive for loading bars.
- Overlay Open Registry uses React context, effects, refs, and memoization.

No component in this module directly owns persistence, network access, notification delivery, or overlay rendering. Those concerns remain with the consuming feature.

## Source Layout

The implementation is split across three source files in `openframe-frontend-core`:

- `src/components/ui/notification-stack.tsx`
- `src/components/ui/numbered-step.tsx`
- `src/components/ui/overlay-open-registry.tsx`

Detailed contracts and behavior are documented in the generated child pages: [Notification Stack](ui-notification-numbered-overlay/notification-stack/notification-stack.md), [Numbered Step](ui-notification-numbered-overlay/numbered-step/numbered-step.md), and [Overlay Open Registry](ui-notification-numbered-overlay/overlay-open-registry/overlay-open-registry.md).