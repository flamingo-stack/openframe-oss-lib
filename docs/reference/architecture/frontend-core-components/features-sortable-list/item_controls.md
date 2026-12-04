# Item Controls

The Item Controls module provides the row-level controls used by the sortable-list feature in the OpenFrame frontend. It combines a drag handle, keyboard reordering, and explicit up/down buttons behind one shared list context. The result is a consistent reorder operation across pointer, keyboard, touch, narrow-viewport, and assistive-technology interactions.

The module is implemented in the OpenFrame frontend core library and is designed to be used with the parent sortable-list runtime. Its public components do not own list state. Instead, they discover the current list through `useSortableListContext()` and delegate every move to the context's `reorder` function.

## Module Scope

Item Controls contains four public TypeScript contracts and implementations:

| Component | Responsibility |
| --- | --- |
| `SortableItem` | Describes the hook result for one sortable row. |
| `SortableDragHandleProps` | Carries the callback ref and keyboard handler for a row's grip. |
| `useSortableItem` | Registers the row with Pragmatic Drag and Drop and implements keyboard movement. |
| `SortableDragHandle` | Renders the standardized pointer and keyboard grip. |
| `SortableMoveButtons` | Renders the touch and narrow-viewport up/down replacement. |
| `SortableGripProps` | Defines labels, bindings, and styling for the drag handle. |
| `SortableMoveButtonsProps` | Defines the row position, list size, label, and styling for explicit controls. |

The module deliberately separates row registration from visual controls. `useSortableItem` supplies behavior, while `SortableDragHandle` and `SortableMoveButtons` supply the appropriate interaction surface for the active input mode.

## Architecture Overview

The parent sortable-list runtime supplies the context. Item Controls consumes that context and routes all successful moves to the same reorder callback, regardless of how the user initiated the move.

```mermaid
flowchart LR
    ListContext["Sortable List Context"] --> ItemHook["useSortableItem"]
    ListContext --> MoveButtons["Sortable Move Buttons"]
    ItemHook --> RowRoot["Sortable Row Root"]
    ItemHook --> HandleBindings["Drag Handle Bindings"]
    HandleBindings --> DragHandle["Sortable Drag Handle"]
    RowRoot --> DragAdapter["Pragmatic Drag and Drop"]
    DragAdapter --> Reorder["Context Reorder"]
    DragHandle --> Reorder
    MoveButtons --> Reorder
    Reorder --> OnReorder["Sortable List onReorder"]
```

### Context Contract

The components depend on these values from the sortable-list context:

- `dragType` distinguishes drags belonging to this list from other drag sources.
- `disabled` turns off both drag interactions and explicit move buttons.
- `dragAndDropEnabled` gates drag registration and keyboard movement. It is false during server-side rendering and for touch or narrow viewports.
- `reorder(from, to)` is the single movement path for drops, arrow keys, and buttons.
- `readItems()` returns registered row elements in DOM order so keyboard movement can determine the current position.

The parent list also exposes `onReorder(from, to)`, which is called once after a drop or a keyboard move rather than continuously during dragging. The optional `getItemLabel` function is used by the parent list's live-region announcements; the controls supply accessible labels for their own buttons and grip.

## Interaction Modes

Item Controls chooses between two row-level presentations:

```mermaid
flowchart TD
    Start["Render sortable row"] --> Gate{{"Drag and drop enabled?"}}
    Gate -->|"Yes"| Handle["Render Sortable Drag Handle"]
    Gate -->|"No"| Buttons["Render Sortable Move Buttons"]
    Handle --> Pointer["Pointer drag from grip"]
    Handle --> Keyboard["Arrow Up or Arrow Down"]
    Buttons --> Explicit["Click up or down button"]
    Pointer --> Move["Call reorder"]
    Keyboard --> Move
    Explicit --> Move
    Move --> Announce["Parent list announces and persists move"]
```

When drag and drop is enabled, only the grip starts a pointer drag. The rest of the row remains available for text selection, links, and normal clicks. When it is disabled, the hook registers no draggable at all, and the consumer should render `SortableMoveButtons` instead of `SortableDragHandle`.

## `useSortableItem`

`useSortableItem` is the behavior layer for one row. It returns the row ref, grip bindings, drag state, and the input-mode flag.

```tsx
const { itemRef, dragHandleProps, isDragging, dragAndDropEnabled } = useSortableItem();

return (
  <div ref={itemRef}>
    {/* Row content */}
    {dragAndDropEnabled ? (
      <SortableDragHandle handleProps={dragHandleProps} label={item.name} />
    ) : (
      <SortableMoveButtons index={index} count={items.length} label={item.name} />
    )}
  </div>
);
```

### Row Registration

`itemRef` is a callback ref. When a row element is attached, the hook adds the private `SORTABLE_ITEM_ATTRIBUTE` marker and stores the element in state. The marker lets the keyboard handler find the row containing the focused grip without requiring an item identifier to pass through the DOM or survive hydration.

The hook also stores the grip element through the callback ref in `dragHandleProps.ref`. Drag registration waits until both the row and its grip have rendered. This prevents registration from occurring before the consumer has supplied the visible grip.

### Pointer Drag Lifecycle

When the row is active, the hook combines two Pragmatic Drag and Drop behaviors:

1. `holdMoveDragEffect(item)` ensures the initial drag presents as a move rather than a copy.
2. `draggable(...)` registers the row as draggable and restricts the drag start to the grip element.

The drag payload contains `{ type: dragType }`. The native drag preview is disabled so the sortable list can render or position the actual row instead of displaying a browser-generated ghost image. `isDragging` becomes true at drag start and returns to false on drop.

```mermaid
sequenceDiagram
    participant User as User
    participant Grip as Sortable Drag Handle
    participant Hook as useSortableItem
    participant Adapter as Drag Adapter
    participant List as Sortable List

    User->>Grip: Press and move grip
    Grip->>Adapter: Start drag for row
    Adapter->>Hook: Emit drag start
    Hook-->>List: Set isDragging true
    Adapter->>List: Resolve drop position
    List->>Hook: Complete drop
    Hook-->>List: Set isDragging false
    List->>List: Call onReorder once
```

### Keyboard Reordering

The grip's `onKeyDown` handler handles only `ArrowUp` and `ArrowDown`. Each valid press moves the row exactly one position; there is no separate lift-and-place mode.

The algorithm is:

1. Ignore the event when the key is not an arrow key or the row is inert.
2. Read current row elements in DOM order.
3. Find the row containing the focused grip using `SORTABLE_ITEM_ATTRIBUTE`.
4. Calculate the target index by adding `-1` or `1`.
5. Ignore movement beyond either list boundary.
6. Prevent the browser's default action and call `reorder(from, to)`.
7. On the next animation frame, focus the grip again after the list has re-rendered.

Keeping focus on the grip allows repeated arrow presses to move the same item and gives screen-reader users a stable control while the parent list announces the new position through its live region.

## `SortableDragHandle`

`SortableDragHandle` is the standard pointer and keyboard grip. It renders the shared `Button` component with:

- `type="button"`, preventing accidental form submission.
- A transparent, small icon-button presentation.
- The complete `handleProps` object, including its callback ref and arrow-key handler.
- A `DraggerIcon` as the visual affordance.
- `touch-none`, preventing a touch gesture from being interpreted as page scrolling while drag and drop is active.
- An accessible label of `Drag <label> to reorder`, or `Drag to reorder` when no label is supplied.

Consumers should spread the complete bindings through `handleProps`; extracting only one property can omit either the registration ref or keyboard behavior.

## `SortableMoveButtons`

`SortableMoveButtons` is the explicit replacement for a drag grip when `dragAndDropEnabled` is false. It renders a joined up/down button pair and delegates both actions to the same context `reorder` function.

The buttons enforce list boundaries locally:

- The up button is disabled when `index` is zero.
- The down button is disabled when `index` is `count - 1`.
- Both buttons are disabled when the parent list is disabled.
- Invalid target indices are ignored before calling `reorder`.

After a move reaches an end of the list, focus is transferred to the remaining enabled half of the pair on the next animation frame. This avoids dropping keyboard focus when the pressed button becomes disabled.

Accessible labels follow the form `Move <label> up` and `Move <label> down`. If no label is supplied, the subject defaults to `item`.

## State And Data Flow

```mermaid
flowchart TD
    Row["Sortable Row"] --> ItemRef["itemRef callback"]
    ItemRef --> Marker["Set sortable item marker"]
    Row --> GripRef["dragHandleProps ref"]
    GripRef --> Registration{{"Row, grip, and input gate ready?"}}
    Registration -->|"Yes"| Register["Register draggable"]
    Registration -->|"No"| Inert["No drag registration"]
    Register --> DragState["Update isDragging"]
    Grip["Grip key event"] --> KeyStep["Calculate adjacent index"]
    KeyStep --> Reorder["reorder from context"]
    Buttons["Move button click"] --> Reorder
    Register --> Reorder
    Reorder --> Callback["onReorder from parent list"]
```

The `inert` condition inside the hook is `disabled || !dragAndDropEnabled`. It stops both drag registration and the keyboard path. The parent list's `disabled` value additionally reaches `SortableMoveButtons`, so explicit touch controls are disabled even though they do not use drag registration.

## Integration Guidance

A consumer should use one hook instance per row and attach `itemRef` to the element that physically moves. The grip bindings belong on the row's grip, not on the entire row. The consumer should render the drag handle only when `dragAndDropEnabled` is true and render move buttons otherwise.

```tsx
<SortableList onReorder={handleReorder} getItemLabel={(position) => items[position]?.name}>
  {items.map((item, index) => {
    const sortable = useSortableItem();

    return (
      <div ref={sortable.itemRef} key={item.id} data-dragging={sortable.isDragging}>
        <span>{item.name}</span>
        {sortable.dragAndDropEnabled ? (
          <SortableDragHandle handleProps={sortable.dragHandleProps} label={item.name} />
        ) : (
          <SortableMoveButtons index={index} count={items.length} label={item.name} />
        )}
      </div>
    );
  })}
</SortableList>
```

The example illustrates the contract, but the surrounding list implementation must follow React's rules for hook usage and keep row identity stable. In particular, the hook must be called consistently for every rendered row, and the row key should identify the item rather than its current index.

## Accessibility And Responsive Behavior

Item Controls treats accessibility and input modality as part of the interaction design rather than as separate enhancements:

- The grip is a real button with an explicit accessible name.
- Keyboard movement uses one arrow press per position, making the operation predictable.
- Focus is restored after DOM reordering.
- Move buttons remain available when drag-and-drop is inappropriate for touch or narrow layouts.
- Button boundary states are communicated through the native disabled state.
- The parent list can announce item names and positions through `getItemLabel` and its live region.
- Text selection and ordinary row interaction are preserved because only the grip starts a pointer drag.

```mermaid
flowchart LR
    Wide["Wide or pointer input"] --> GripMode["Grip plus keyboard arrows"]
    Touch["Touch or narrow viewport"] --> ButtonMode["Explicit up and down buttons"]
    SSR["Server-side rendering"] --> ButtonMode
    GripMode --> Shared["Shared reorder path"]
    ButtonMode --> Shared
    Shared --> Focus["Restore focus"]
    Shared --> Live["Announce result"]
```

## Disabled And Boundary Semantics

There are two different gates:

| Condition | Drag registration | Grip arrow keys | Move buttons |
| --- | --- | --- | --- |
| `disabled` is true | Disabled | Disabled | Disabled |
| `dragAndDropEnabled` is false | Disabled | Disabled | Rendered as the replacement |
| First row | Registered when active | Up ignored | Up disabled |
| Last row | Registered when active | Down ignored | Down disabled |

The hook does not disable the row's content itself. It only prevents Item Controls from initiating or applying a reorder. Consumers remain responsible for disabling unrelated row actions when the surrounding workflow requires it.

## Dependency Boundaries

Item Controls has a small, intentional dependency surface:

- `@atlaskit/pragmatic-drag-and-drop/combine` combines drag behaviors.
- `@atlaskit/pragmatic-drag-and-drop/element/adapter` supplies draggable registration.
- `@atlaskit/pragmatic-drag-and-drop/element/disable-native-drag-preview` suppresses the browser drag image.
- The parent sortable-list context supplies drag type, registration state, DOM discovery, and reorder dispatch.
- Shared frontend utilities provide class-name composition and the drag effect.
- Shared UI primitives provide buttons and the generated drag and arrow icons.

The module does not persist ordering, mutate the item collection, or decide how a drop position is calculated. Those responsibilities remain with the parent sortable-list runtime and the consumer's `onReorder` callback.

## Source References

The implementation is available in the repository at these verified paths:

- [`use-sortable-item.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/use-sortable-item.ts)
- [`sortable-drag-handle.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/sortable-drag-handle.tsx)
- [`sortable-move-buttons.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/sortable-move-buttons.tsx)

For the parent sortable-list runtime, refer to the sortable-list module documentation when it is available in the generated documentation set.
