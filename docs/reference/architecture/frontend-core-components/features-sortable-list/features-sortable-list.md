# Features Sortable List

The Features Sortable List module provides a reusable, accessible vertical-list reordering experience for the OpenFrame frontend. It combines pointer dragging, keyboard movement, touch-friendly move buttons, geometry-based slot resolution, stable transform animations, and screen-reader announcements behind a small set of React components and hooks.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. It owns interaction mechanics and visual movement, but it does not own the ordered collection, persistence, or domain-specific update API. Consumers provide the rendered rows and commit the new order through `onReorder`.

## Purpose and Scope

Features Sortable List is designed for a single vertical list. Its key design goals are:

- Keep the list's layout and page height stable while an item is dragged.
- Resolve destinations from a snapshot of the original geometry rather than moving DOM measurements.
- Make pointer, keyboard, and explicit button moves use the same reorder path.
- Disable pointer dragging when the input mode is unsuitable, while preserving reordering through buttons.
- Preserve focus and provide polite announcements for non-pointer users.
- Avoid hydration-sensitive per-item identifiers by using DOM markers and a list-scoped drag type.

It is not a kanban board or a cross-column drag system. The list itself is the drop target, and the geometry layer determines the destination slot.

## Module Architecture

```mermaid
flowchart LR
    Consumer["Consumer renders rows and owns ordered data"] --> List["SortableList"]
    List --> Context["List context"]
    Context --> Hook["useSortableItem"]
    Hook --> Handle["SortableDragHandle"]
    Context --> Buttons["SortableMoveButtons"]
    List --> Geometry["Slot geometry"]
    List --> Dnd["Pragmatic drag and drop"]
    Dnd --> Geometry
    Geometry --> Transforms["Slot and neighbor transforms"]
    Transforms --> List
    Handle --> Reorder["Shared reorder"]
    Buttons --> Reorder
    Hook --> Reorder
    Reorder --> Consumer
    Reorder --> Live["Polite live announcement"]
```

The feature has three logical layers:

1. **Geometry:** Captures list-local rectangles and calculates resting positions, target indexes, and translations.
2. **Runtime:** Registers list-level drag behavior, applies transforms, commits reorders, and runs the post-drop FLIP animation.
3. **Item controls:** Registers each row, exposes the drag handle, implements arrow-key movement, and provides up/down buttons for touch or narrow layouts.

## Sub-Module Documentation

The generated detailed documentation is split into the following verified files:

- [Slot Geometry](slot_geometry.md) — numeric measurement, target resolution, stickiness, and displacement rules.
- [Sortable List Runtime](sortable_list_runtime.md) — React context, drag lifecycle, transform-only movement, FLIP animation, and announcements.
- [Item Controls](item_controls.md) — row registration, keyboard behavior, the standard drag grip, and explicit move buttons.

## Core Components and Responsibilities

| Component or contract | Responsibility |
| --- | --- |
| `DragSlots` | Stores the original list-local tops, bottoms, dragged height, source index, and movement step. |
| `SortableListContextValue` | Internal context contract connecting the list runtime to row controls. |
| `SortableListProps` | Public list API, including `onReorder`, optional labels, disabled state, styling, and children. |
| `SortableItem` | Return shape of `useSortableItem`, including refs, drag bindings, drag state, and input capability. |
| `SortableDragHandleProps` | Callback ref and keyboard handler that must be attached to the grip. |
| `SortableGripProps` | Props for the standardized drag-handle button. |
| `SortableMoveButtonsProps` | Props for the touch and narrow-layout up/down controls. |

The source implementation is organized under `openframe-frontend-core/src/components/features/sortable-list/`:

- [`slot-geometry.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/slot-geometry.ts)
- [`sortable-list.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/sortable-list.tsx)
- [`use-sortable-item.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/use-sortable-item.ts)
- [`sortable-drag-handle.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/sortable-drag-handle.tsx)
- [`sortable-move-buttons.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/sortable-move-buttons.tsx)

## End-to-End Interaction Flow

```mermaid
sequenceDiagram
    participant User
    participant Control as "Row control"
    participant List as "SortableList"
    participant Geometry as "Slot geometry"
    participant App as "Consumer state"
    participant Assistive as "Live region"
    User->>Control: Start drag, press arrow, or click move button
    Control->>List: Provide source row or call shared reorder
    List->>Geometry: Measure once and resolve target during drag
    Geometry-->>List: Target index and neighbor shifts
    List->>App: Call onReorder once on completed move
    App-->>List: Commit the new rendered order
    List->>Assistive: Announce item position
```

All completed movement converges on `reorder(from, to)`. This centralization means that drops, arrow keys, and move buttons share callback semantics and announcements.

## Drag Geometry and Stability

At drag start, the runtime reads each row's `getBoundingClientRect()` once and converts viewport coordinates into coordinates relative to the list's top edge. During movement, it uses only this numeric snapshot plus the current pointer offset.

The dragged row remains in its original layout slot and receives a vertical `transform`. Rows crossed by the dragged row move by the dragged row's height plus the row gap. No margins, display state, or DOM occupancy are changed during the drag.

This provides two important guarantees:

- The page and list height do not jump as rows make space.
- A displaced row cannot change the geometry that caused it to move, preventing feedback loops and oscillation.

The target is the nearest candidate resting centre, not merely the first row crossed. The currently held slot receives a `0.25` step stickiness advantage, creating a dead band that prevents jitter near boundaries.

## Drop and Animation Model

The runtime commits semantic order immediately when a valid drop completes. It then uses a FLIP sequence to animate the visual change:

1. Capture each current element's transformed visual top before the reorder commit.
2. Let the consumer render the new order.
3. Measure the same surviving elements in their new positions.
4. Apply the old-to-new delta as an inverted transform.
5. Force one layout read and transition the transform back to zero.

The drop transition lasts 150 milliseconds. Neighbor shifts during the drag last 200 milliseconds and use a cubic-bezier easing curve. The lookup is keyed by actual elements, so a row removed during the consumer update is skipped safely.

## Responsive and Accessible Behavior

The `useDragAndDropEnabled` gate selects the interaction mode:

```mermaid
flowchart TD
    Render["Render row"] --> Gate{{"Drag and drop enabled?"}}
    Gate -->|"Yes"| Grip["Drag grip and arrow keys"]
    Gate -->|"No"| Move["Up and down buttons"]
    Grip --> Shared["Shared reorder path"]
    Move --> Shared
    Shared --> Callback["Consumer onReorder"]
    Shared --> Announcement["Polite position announcement"]
```

When pointer dragging is enabled:

- Only the grip starts the drag, leaving row text and links usable.
- The grip is a real button with an accessible label.
- Arrow Up and Arrow Down move one position per key press.
- Focus is restored to the grip after the DOM order changes.

When dragging is disabled for touch, narrow viewports, or server-side rendering:

- No draggable registration is created.
- Consumers render `SortableMoveButtons` instead of the grip.
- The buttons are disabled at the first and last positions.
- A disabled list disables both buttons and keyboard or pointer movement.
- Focus moves to the remaining enabled half when a button reaches a list boundary.

The parent list renders a polite, visually hidden live region. It announces the destination as a one-based position, optionally using the item name returned by `getItemLabel`.

## Consumer Integration

A consumer supplies stable row identity, attaches `itemRef` to the element that physically moves, and renders the appropriate control for the current input mode.

```tsx
<SortableList
  onReorder={handleReorder}
  getItemLabel={(index) => items[index]?.name}
>
  {items.map((item, index) => {
    const sortable = useSortableItem();

    return (
      <div ref={sortable.itemRef} key={item.id} data-dragging={sortable.isDragging}>
        <span>{item.name}</span>
        {sortable.dragAndDropEnabled ? (
          <SortableDragHandle
            handleProps={sortable.dragHandleProps}
            label={item.name}
          />
        ) : (
          <SortableMoveButtons
            index={index}
            count={items.length}
            label={item.name}
          />
        )}
      </div>
    );
  })}
</SortableList>
```

The example expresses the public contract. In production, hooks must still be called according to React's rules, row keys should identify domain items rather than indexes, and `handleReorder` must update the consumer-owned collection.

## Integration Invariants

Consumers should preserve these assumptions:

- Every sortable row is marked through `itemRef` and remains beneath the `SortableList` container.
- DOM order represents the current semantic order.
- The list is vertical and its spacing is expressed through CSS `row-gap`.
- The item root attached to `itemRef` is the element that should visually move.
- `onReorder` receives zero-based source and destination indexes and is called only for a completed move.
- The consumer, not this module, persists the new ordering or calls a backend API.
- `getItemLabel` should return a useful stable name when accessible announcements need domain context.

## Performance and Testing Considerations

For `n` rows, the initial measurement is `O(n)`, each target resolution scans `O(n)` candidate slots, and each individual shift calculation is `O(1)`. The runtime deliberately avoids layout reads on every pointer update.

The geometry layer can be tested without a browser after constructing a `DragSlots` snapshot. Important cases include mixed-height rows, non-zero list origins, first and last positions, midpoint resolution, stickiness near boundaries, forward and backward shifts, zero gaps, and cancellation behavior.

The runtime should be tested for one callback per completed move, no callback for an outside drop, transform cleanup, post-commit animation, disabled behavior, focus restoration, and live-region announcements.

## Dependency Boundaries

The module uses Pragmatic Drag and Drop for draggable registration, list monitoring, drop targeting, native preview suppression, and behavior composition. Shared OpenFrame utilities provide input capability detection, ancestor auto-scroll, drag effects, and class-name composition. Shared UI primitives provide the buttons and generated icons.

The module does not define domain DTOs, reorder persistence, authorization, or server communication. Those concerns remain in the consuming feature and its application state layer.

## Summary

Features Sortable List is a focused interaction boundary for vertical reordering. Its geometry snapshot makes movement deterministic, its runtime keeps layout stable and animates only after the consumer commits, and its item controls provide equivalent pointer, keyboard, touch, and assistive-technology paths. The result is a reusable frontend primitive that exposes a small indexed reorder callback while leaving data ownership and persistence to its consumer.
