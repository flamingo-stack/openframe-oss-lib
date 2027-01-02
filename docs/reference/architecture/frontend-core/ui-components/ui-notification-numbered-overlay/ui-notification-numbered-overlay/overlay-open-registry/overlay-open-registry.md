# Overlay Open Registry

Overlay Open Registry coordinates transient overlays with movement-sensitive surfaces. A provider owns a count of active overlays, and overlay components acquire a registration while open. The provider reports only the transitions between no open overlays and at least one open overlay, allowing a host surface to pause and resume behavior such as automatic transcript scrolling. The implementation is located at `openframe-frontend-core/src/components/ui/overlay-open-registry.tsx`.

## Public Contracts

### Overlay Open Registry

The registry exposes one operation:

- `acquire()`: increments the open-overlay count and returns an idempotent release function.

### Overlay Open Registry Provider Props

The provider accepts:

- `onOpenChange`: an optional callback receiving `true` on the first acquisition and `false` after the final release.
- `children`: the surface and overlay descendants.

The module also exposes `useOverlayOpenRegistry()` for reading the nearest registry and `useReportOverlayOpen(open)` for reporting an overlay's current open state.

## Coordination Flow

```mermaid
sequenceDiagram
    participant Surface as "Surface"
    participant Provider as "Registry Provider"
    participant Overlay as "Overlay"
    Surface->>Provider: Render provider with callback
    Provider-->>Overlay: Expose stable registry context
    Overlay->>Overlay: Open state becomes true
    Overlay->>Provider: Acquire registration
    Provider->>Surface: Report hasOpenOverlay true
    Overlay->>Overlay: Open state becomes false
    Overlay->>Provider: Release registration
    Provider->>Surface: Report hasOpenOverlay false after final release
```

## Provider Mechanics

The provider stores the count in `countRef`, so changing the count does not trigger a provider render or re-render all descendant overlays. The callback is stored in `onOpenChangeRef` and refreshed after commits. The registry object is created once with `useMemo`, making the context value referentially stable.

When `acquire` runs:

1. The count increments.
2. A transition callback fires only when the new count is one.
3. A release closure is returned.

When the returned release runs:

1. A local `released` guard prevents duplicate decrements.
2. The count decrements.
3. A transition callback fires only when the new count is zero.

This guards against duplicate effect cleanup, including React Strict Mode development cycles.

## Reporting Hook

`useReportOverlayOpen(open)` can be called unconditionally. It reads the nearest registry and creates an effect that acquires only when `open` is true and a provider exists. The effect cleanup releases the registration when the overlay closes, unmounts, or changes registry.

If no provider is present, the hook does nothing. This makes overlay components reusable in surfaces that do not need movement coordination.

## Why Surface Coordination Matters

An overlay is anchored to a trigger. If its containing surface automatically follows newly streamed content, the trigger can move while the overlay remains visually pinned to an old location. The registry lets the surface stop pulling the ground while any overlay is open. Once the final overlay closes, the surface can resume its normal catch-up behavior.

```mermaid
flowchart TD
    Stream["Growing Content"] --> Surface["Auto-Scrolling Surface"]
    Surface --> Provider["Overlay Open Registry Provider"]
    Provider --> Count["Active Overlay Count"]
    Count --> Decision{{"Any Overlay Open?"}}
    Decision -->|"Yes"| Pause["Suspend Ground Movement"]
    Decision -->|"No"| Follow["Allow Normal Following"]
```

## Integration Notes

Wrap only the surface whose movement should be coordinated. Place the provider above all overlays that belong to that surface. Each overlay should report its boolean open state through `useReportOverlayOpen` rather than manually calling `acquire`, which keeps effect lifecycle and cleanup consistent.

The registry does not render menus, popovers, or dialogs and does not dismiss them. It is a narrow coordination layer that communicates aggregate open state to the surface owner.