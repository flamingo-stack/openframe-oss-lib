# Sortable List Runtime

The Sortable List Runtime module provides the runtime coordinator for a vertical, accessible reorderable list in the OpenFrame frontend. It connects drag-and-drop registration, slot geometry, keyboard and button reordering, animated layout transitions, responsive input behavior, and live-region announcements behind a single React context.

The implementation is located in `openframe-frontend-core/src/components/features/sortable-list/sortable-list.tsx`. It is the runtime portion of the Sortable List feature and works with the feature's item and geometry components: item registration supplies the elements marked with `data-sortable-item`, while slot geometry calculates the destination slot and the transforms applied to neighboring rows.

## Responsibilities

The module is responsible for:

- Creating a list-scoped drag identity so unrelated draggable elements cannot initiate this list's handlers.
- Registering one list-level drop target and one list-level drag monitor.
- Measuring item slots and resolving a vertical drop position from pointer movement.
- Moving the active row and temporarily translating rows displaced by it without changing document layout during the drag.
- Committing a reorder exactly once when a drag ends or when a consumer invokes the shared reorder callback.
- Playing a FLIP-style drop animation after the consumer's state update has committed.
- Disabling drag registration when the list is disabled or drag-and-drop is unavailable for the current input and viewport.
- Exposing the list state and operations to sortable items, drag handles, and move buttons through React context.
- Announcing completed moves through a polite, visually hidden live region.

It is deliberately a single-column sorting runtime. It does not model cards moving between columns or make every row a separate drop target. The list itself is the drop target; geometry determines the final position.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["Consumer state and onReorder"] --> List["SortableList"]
    List --> Context["SortableList context"]
    Context --> Item["Sortable items"]
    Context --> Controls["Drag handles and move buttons"]
    List --> Geometry["Slot geometry"]
    List --> Dnd["Pragmatic drag and drop"]
    List --> Scroll["Ancestor auto-scroll"]
    List --> Animation["FLIP drop animation"]
    List --> Live["Polite live region"]
    Controls -->|"reorder(from, to)"| Context
    Dnd -->|"pointer position"| Geometry
    Geometry -->|"slot and transforms"| List
    List -->|"single committed callback"| Consumer
```

### Core Types

`SortableListProps` is the public component contract:

| Property | Type | Description |
| --- | --- | --- |
| `onReorder` | `(from: number, to: number) => void` | Required callback invoked once for a completed move. It receives zero-based source and destination indexes. |
| `getItemLabel` | `(index: number) => string \| undefined` | Optional label used in the accessibility announcement. The index is the item's source index at the time of the move. |
| `disabled` | `boolean` | Defaults to `false`. Disables the drag runtime and is also exposed to child controls so the entire interaction can be disabled. |
| `className` | `string` | Optional class name applied to the list container. |
| `children` | `ReactNode` | Sortable item and control content. |

`SortableListContextValue` is the internal contract consumed by child sortable components:

| Value | Purpose |
| --- | --- |
| `dragType` | Stable, list-specific identity used to filter drag sources and targets. |
| `disabled` | Propagates the consumer's disabled state. |
| `dragAndDropEnabled` | Reports whether the current device and viewport support drag registration. |
| `reorder` | Shared move operation used by drops, keyboard arrows, and explicit move buttons. |
| `readItems` | Returns registered items in their current DOM order. |

The context is intentionally private. `useSortableListContext` throws when used outside `SortableList`, making incorrect item composition fail immediately rather than silently losing reorder behavior.

## Component Interaction

```mermaid
sequenceDiagram
    participant User as User
    participant Handle as Drag handle or move control
    participant List as SortableList
    participant Geometry as Slot geometry
    participant Consumer as Consumer state
    participant ScreenReader as Live region
    User->>Handle: Starts drag or requests a move
    Handle->>List: Provides source item or calls reorder
    List->>Geometry: Measures slots and resolves destination
    Geometry-->>List: Returns destination and shifts
    List->>Consumer: Calls onReorder once
    Consumer-->>List: Commits new item order
    List->>ScreenReader: Announces destination position
```

A drag handle identifies the source element through the sortable-item marker. The list does not require a callback from each row. All reorder mechanisms converge on the same `reorder` function, which prevents duplicate announcement and callback logic.

## Drag-and-Drop Lifecycle

### Registration

The list installs its drag-and-drop behavior in an effect. Registration is skipped when any of these conditions is true:

- The list container is not mounted.
- `disabled` is true.
- `useDragAndDropEnabled` reports that drag input is unavailable, such as on touch or narrow viewports.

When registration is skipped for input reasons, child controls can expose explicit move buttons instead of a drag handle. This keeps reordering available without initializing pointer dragging where it is unsuitable.

The effect combines four behaviors:

1. Auto-scroll for scrollable ancestors.
2. Bidirectional auto-scroll for the list and surrounding scrolling surfaces.
3. A list-level drop target that accepts only the current list's `dragType`.
4. A monitor that observes only sources carrying the same `dragType`.

`useId` supplies the drag identity. It is stable across renders and is not rendered into the DOM, avoiding hydration differences caused by generated per-item identifiers.

### Drag Start

At drag start, the runtime:

1. Prevents the browser's unhandled native drop behavior so the cursor remains a move operation rather than falling back to the browser's copy effect.
2. Reads all sortable items in DOM order.
3. Finds the source item's zero-based index.
4. Reads the list's row gap from computed styles.
5. Captures the list's top edge as the geometry origin.
6. Measures the source and surrounding slots using the feature's slot-geometry helpers.
7. Stores the source index, current destination, and pointer start offset in a drag-local record.

The native drag image is suppressed by the surrounding drag implementation. The actual row follows the pointer at full opacity, allowing consumer styles to represent the dragging state.

### Drag Movement

Only transforms change during movement. The list's layout remains fixed:

- The active row keeps its original layout slot and receives a pointer-relative vertical transform.
- Rows crossed by the active row receive a transform equal to their measured row height plus the row gap.
- The active row has no transition so it tracks the pointer directly.
- Displaced rows use a 200 millisecond cubic-bezier transition.
- A transition is updated only when the resolved destination changes. Reapplying an unchanged transform every frame would restart the transition and make the rows creep.

The list top is re-read every frame. This compensates for auto-scroll: if the page moves under a stationary pointer, the pointer-relative offset remains correct.

```mermaid
flowchart TD
    Start["Pointer moves"] --> Origin["Read current list origin"]
    Origin --> Offset["Calculate vertical offset"]
    Offset --> Active["Transform active row immediately"]
    Active --> Slot["Resolve destination slot"]
    Slot --> Same{{"Destination unchanged?"}}
    Same -->|"Yes"| Wait["Keep existing neighbor transitions"]
    Same -->|"No"| Neighbors["Apply measured shifts to neighbors"]
    Neighbors --> Wait
```

### Drop and Cancellation

At drop, the runtime stops the unhandled-drop guard and takes ownership of the drag record. Before the consumer changes state, it captures each current item's transformed visual top position in a `Map` keyed by the actual element.

It then clears inline transforms and transitions. If the pointer was released inside the list, `reorder` is called with the original and resolved indexes. If no drop target is present, the operation is treated as cancelled and no consumer callback is made. Both paths still schedule the visual return animation so the dragged row does not snap abruptly back to its slot.

The callback is not delayed for animation. Consumer state is updated immediately, while the animation is applied after React commits the new order.

## FLIP Drop Animation

The drop animation uses a First, Last, Invert, Play sequence:

1. **First:** Before the reorder commit, record each existing element's visual top position.
2. **Last:** After the reorder and animation tick commit, re-query the list in its new DOM order and measure each remaining element.
3. **Invert:** For elements whose positions changed, apply the difference between the old and new top positions as a temporary transform.
4. **Play:** Force one layout read, then transition each inverted element back to no transform over 150 milliseconds.

The lookup is keyed by element rather than by an old array position. This matters when a reorder also removes an item: an element that no longer exists is skipped rather than animated as a detached node. Items that only moved aside during the drag have a zero delta after the final reorder and do not receive a redundant animation.

A cleanup effect clears the animation timer when the component unmounts. The timer also removes the temporary transition style after the 150 millisecond drop animation completes.

## Reordering and Accessibility

The `reorder` callback is the single commit path for all completed moves. It returns early when the source and destination indexes are equal. Otherwise it:

1. Resolves the source label using the latest `getItemLabel` callback.
2. Falls back to the label `Item` when no label is provided.
3. Announces the one-based destination and current item count, for example, `Item moved to position 2 of 5.`
4. Calls the latest `onReorder` callback with zero-based indexes.

The callback and label resolver are stored in refs and refreshed in an unconditional effect. Event handlers therefore use the latest consumer callbacks without recreating drag registration for every render. Updating the refs in an effect also prevents a discarded React render from installing callbacks that never committed.

The announcement is rendered in a polite live region inside the list. Because the live-region element is positioned so it does not participate in layout, it does not change row spacing or interfere with slot measurements.

## Layout Invariants

The runtime depends on several invariants:

- Sortable item elements carry `data-sortable-item` and are discoverable beneath the list container.
- DOM order is the authoritative order returned by `readItems`.
- The list is vertical, and row spacing is represented by the computed `rowGap` value.
- Drag movement changes transforms, not margins, display state, or layout occupancy.
- The list itself is the only drop target needed for destination detection.
- A reorder callback represents a completed semantic move, not an intermediate pointer position.
- The consumer owns the source array and must commit the new order in response to `onReorder`.

These constraints preserve a stable page height during dragging and make transitions safe to interrupt. Changing layout occupancy during a drag would allow the two ends of a transition to run at different rates and could cause visible page jumps.

## Responsive Behavior

`useDragAndDropEnabled` is the input gate. When it returns false, the runtime does not register drag sources or list drop monitoring. The context still exists, and `reorder` remains available so explicit move buttons and keyboard-oriented controls can use the same operation.

This separation is important: disabling pointer dragging does not disable list semantics. It only selects a different interaction mechanism for touch and narrow layouts.

## Error Handling and Cleanup

The module uses defensive guards at interaction boundaries:

- Missing list containers stop registration.
- Unrecognized source elements are ignored at drag start.
- Movement and drop events without an active drag are ignored.
- Drops outside the list do not invoke `onReorder`.
- An absent animation record produces no post-commit work.
- Unmount cleanup clears outstanding animation timers.
- Context misuse throws an explicit error naming the required parent component.

The drag effect returns the cleanup function produced by the combined drag, drop, and auto-scroll registrations. Its dependency list includes the drag identity, disabled state, input capability, item reader, and reorder operation, so registration is refreshed when any behavior that affects the interaction changes.

## Integration Guidance

Consumers should render a stable set of sortable item elements beneath `SortableList`, ensure each item uses the feature's sortable-item hook, and update their source array in `onReorder`. The callback should interpret both indexes against the same array version that produced the rendered DOM order.

Use `getItemLabel` when a meaningful item name is available. This improves announcements without coupling the runtime to a particular domain model. Keep the list's vertical spacing in CSS so the runtime can read the computed row gap and the geometry calculations remain consistent with the rendered layout.

The Sortable List Runtime does not persist ordering, call an API, or own domain data. Persistence belongs to the consumer. Its boundary is the transition from user interaction to one indexed reorder operation and the visual and accessible feedback around that operation.

## Summary

Sortable List Runtime is the interaction and animation boundary for a single-column reorderable list. It combines list-scoped drag filtering, geometry-based destination resolution, transform-only movement, immediate state callbacks, post-commit FLIP animation, responsive fallback behavior, and accessible announcements. By keeping layout stable during the drag and centralizing all move paths in `reorder`, it gives sortable items and controls a consistent runtime without taking ownership of application data or persistence.
