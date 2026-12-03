# Slot Geometry

The Slot Geometry module contains the pure arithmetic used by the vertical sortable-list interaction. It converts a one-time measurement of list items into stable drop locations, chooses the slot nearest to the dragged item, and calculates the displacement applied to items that must move aside.

The module is intentionally independent of rendering, pointer events, and drag-and-drop framework state. The DOM is read once through `measureSlots`; subsequent calculations operate only on numbers. This keeps drag behavior deterministic and makes the geometry straightforward to unit-test.

## Purpose And Scope

Slot Geometry supports three related responsibilities:

- Capture item positions in a list-local coordinate system when a drag begins.
- Resolve the dragged item to the slot whose resting position is nearest to its current centre.
- Return the one-step translation required for each non-dragged item while the dragged item targets a new index.

The module models a vertical list. It assumes that the dragged item retains its measured height while the drag is active and that displaced rows move by a common `step` consisting of the dragged height plus the row gap.

## Module Position

Slot Geometry is a child of the sortable-list feature in the frontend component library. It supplies geometry to the sortable-list runtime, while item controls provide the drag handle and movement controls. The runtime owns interaction state and rendering; Slot Geometry owns only measurements and calculations.

```mermaid
flowchart LR
    Items["Rendered list items"] --> Measure["measureSlots"]
    Measure --> Snapshot["DragSlots snapshot"]
    Snapshot --> Resolve["resolveSlot"]
    Snapshot --> Shift["shiftFor"]
    Resolve --> Runtime["Sortable list runtime"]
    Shift --> Runtime
    Runtime --> Render["Translated list items"]
```

## Core Data Model

### DragSlots

`DragSlots` is the immutable-style numeric snapshot used during a drag:

| Field | Type | Meaning |
| --- | --- | --- |
| `tops` | `number[]` | Each item’s top edge relative to the list origin. |
| `bottoms` | `number[]` | Each item’s bottom edge relative to the list origin. |
| `height` | `number` | Height of the item being dragged. |
| `from` | `number` | Index from which the drag started. |
| `step` | `number` | The dragged item height plus the row gap. |

The arrays preserve the original list order and are indexed by the original item indices. They are not recomputed after rows are displaced.

### Coordinate System

`measureSlots` subtracts the list’s `origin` from every viewport-relative rectangle. The resulting coordinates are local to the list:

```mermaid
flowchart TD
    Viewport["Viewport coordinates"] --> Subtract["Subtract list origin"]
    Subtract --> Local["List-local top and bottom edges"]
    Scroll["Ancestor or page scroll"] --> Viewport
    Scroll --> Pointer["Pointer and dragged item move together"]
    Local --> Stable["Snapshot remains valid during drag"]
    Pointer --> Stable
```

This prevents a page or ancestor scroll from invalidating the snapshot. The module does not need to observe scroll events after measurement.

## Measurement Flow

### `measureSlots`

Signature:

```typescript
measureSlots(
  items: readonly HTMLElement[],
  from: number,
  gap: number,
  origin: number,
): DragSlots
```

The function performs the module’s only DOM access:

1. Call `getBoundingClientRect()` once for every item.
2. Convert each rectangle’s `top` and `bottom` from viewport coordinates to list-local coordinates.
3. Read the dragged item’s height from the rectangle at `from`.
4. Compute `step` as `height + gap`.
5. Return the numeric snapshot.

The function does not mutate the elements or retain DOM references. A caller should invoke it at drag start, before layout changes caused by displacement occur.

```mermaid
sequenceDiagram
    participant Runtime as Sortable list runtime
    participant DOM as List item elements
    participant Geometry as Slot Geometry
    Runtime->>Geometry: measureSlots(items, from, gap, origin)
    Geometry->>DOM: Read each bounding rectangle
    DOM-->>Geometry: Top, bottom, and height values
    Geometry-->>Runtime: DragSlots snapshot
    Runtime->>Geometry: resolveSlot or shiftFor using numeric state
    Geometry-->>Runtime: Target index or translation
```

### Measurement Invariants

- `tops[i]` and `bottoms[i]` use the same list-local coordinate frame.
- `bottoms[i]` represents the original bottom edge, not a bottom edge after displacement.
- `height` is the dragged item’s height, not necessarily every item’s height.
- `step` includes the gap because a displaced row must clear both the dragged item and the space between rows.
- The validity of the snapshot depends on the dragged item’s height and the original item arrangement remaining the reference geometry for the drag.

## Resting Positions

`restingCentre` is an internal helper that calculates the centre position the dragged item would occupy at a candidate index.

- For an index at or above `from`, the dragged item takes over the candidate item’s top edge, so its centre is `tops[index] + height / 2`.
- For an index below `from`, the dragged item rests against the candidate item’s bottom edge, so its centre is `bottoms[index] - height / 2`.

This distinction matters for mixed-height rows. The target is the position where the dragged item rests relative to the candidate row, not necessarily the candidate row’s centre.

```mermaid
flowchart TD
    Candidate["Candidate index"] --> Compare["Compare with original index"]
    Compare --> Above["Index at or above origin"]
    Compare --> Below["Index below origin"]
    Above --> TopEdge["Candidate top plus half dragged height"]
    Below --> BottomEdge["Candidate bottom minus half dragged height"]
    TopEdge --> Centre["Candidate resting centre"]
    BottomEdge --> Centre
```

## Slot Resolution

### `resolveSlot`

Signature:

```typescript
resolveSlot(slots: DragSlots, held: number, offset: number): number
```

The function determines which slot is nearest to the dragged item’s current centre.

1. Establish the dragged item’s initial centre from `tops[from]` and `height`.
2. Add `offset` to obtain the current centre.
3. Calculate the resting centre for the currently held slot.
4. Give the held slot a stickiness advantage.
5. Compare the current centre with every other candidate resting centre.
6. Return the candidate with the lowest effective distance.

The comparison uses nearest resting position rather than a simple “crossed the next row” test. As a result, the list can open when the dragged item has travelled approximately halfway toward the next slot instead of waiting until it passes the neighbouring item completely.

### Stickiness

`SLOT_STICKINESS` is set to `0.25`. The held slot’s effective distance is reduced by one quarter of `step`:

```text
held effective distance = held distance - step * SLOT_STICKINESS
other effective distance = other distance
```

This creates a dead band around the current slot. Small pointer jitter or a pointer stopping near a boundary does not immediately cause the target index to alternate. The held slot must lose by enough distance to overcome the handicap before another slot becomes the result.

```mermaid
stateDiagram-v2
    [*] --> HeldSlot
    HeldSlot --> HeldSlot: Current slot remains effectively nearest
    HeldSlot --> AdjacentSlot: Candidate overcomes stickiness-adjusted distance
    AdjacentSlot --> AdjacentSlot: Pointer remains nearest to new slot
    AdjacentSlot --> HeldSlot: Previous slot becomes nearest by enough margin
```

### Resolution Properties

- The returned index is always an existing index in `slots.tops`.
- The current `held` index is preserved when it remains effectively nearest.
- Candidate distances use absolute centre-to-resting-centre distance.
- Ties do not replace the current best result because a candidate must have a strictly smaller distance.
- The result depends only on the snapshot, `held`, and `offset`; it does not read the DOM.

## Displacement Calculation

### `shiftFor`

Signature:

```typescript
shiftFor(slots: DragSlots, index: number, to: number): number
```

The function returns the translation for the item at `index` while the dragged item is aimed at `to`.

| Condition | Returned shift | Interpretation |
| --- | ---: | --- |
| `index === from` | `0` | The dragged item is controlled separately. |
| `index > from && index <= to` | `-step` | Items after the original position move upward. |
| `index < from && index >= to` | `step` | Items before the original position move downward. |
| Otherwise | `0` | The item is outside the affected interval. |

The affected range is inclusive at the destination and excludes the dragged item’s original index. This produces one uniform row-sized translation for every item crossed by the drag.

```mermaid
flowchart TD
    Start["Original index from"] --> Direction{"Destination is after origin?"}
    Direction -->|"Yes"| Forward["Indices from plus one through to"]
    Direction -->|"No"| Backward["Indices to through from minus one"]
    Forward --> Up["Return negative step"]
    Backward --> Down["Return positive step"]
    Direction -->|"No affected range"| None["Return zero"]
```

## End-To-End Drag Calculation

For each drag update, the surrounding sortable-list runtime can use the module in this order:

1. Measure the original item layout with `measureSlots`.
2. Track the dragged item’s pointer-derived `offset` outside this module.
3. Resolve the target index with `resolveSlot(slots, held, offset)`.
4. Compute `shiftFor(slots, index, to)` for each item.
5. Render the dragged item at its current offset and apply each returned translation to displaced items.
6. Repeat steps 2 through 5 without remeasuring the DOM.

```mermaid
flowchart TD
    Begin["Drag begins"] --> Capture["Capture original geometry"]
    Capture --> Offset["Receive current drag offset"]
    Offset --> Target["Resolve nearest target slot"]
    Target --> Translations["Calculate item translations"]
    Translations --> Paint["Render dragged item and displaced rows"]
    Paint --> More["More drag movement?"]
    More -->|"Yes"| Offset
    More -->|"No"| Drop["Drop at resolved slot"]
```

## Example With Uniform Rows

Assume the dragged item starts at index `1`, has height `40`, and the row gap is `8`. The resulting `step` is `48`.

- Dragging toward a later index shifts every crossed item by `-48` pixels.
- Dragging toward an earlier index shifts every crossed item by `48` pixels.
- The dragged item itself receives no shift from `shiftFor`.
- The target is selected by comparing the dragged centre with candidate resting centres, with the held slot receiving a `12` pixel stickiness advantage because `48 * 0.25 = 12`.

This example illustrates why the module can support mixed row heights: target positions are derived from the measured tops and bottoms, while displacement uses the dragged item’s travel step consistently.

## Complexity And Performance

For `n` items:

- `measureSlots` performs `n` rectangle reads and creates arrays of length `n`.
- `resolveSlot` scans all `n` candidate slots, so each resolution is `O(n)`.
- `shiftFor` is `O(1)` for each item.

The design avoids repeated layout reads during pointer movement. That separation reduces layout-thrashing risk and ensures that a displaced card cannot change the geometry used to decide why it was displaced.

## Testing Guidance

Because the calculation functions are pure after measurement, tests can construct `DragSlots` directly and assert numerical results without a browser layout. Important cases include:

- Measurement relative to a non-zero list origin.
- A dragged item at the first, middle, and last index.
- Mixed item heights, especially targets above and below the origin.
- Resolution at the midpoint between two resting centres.
- Stickiness preventing rapid alternation near a boundary.
- Forward displacement, backward displacement, and items outside the affected interval.
- The original dragged index receiving zero displacement.
- A zero gap and a positive gap.

## Design Constraints

- Keep geometry calculations independent of React state, drag sensors, and rendering.
- Do not remeasure item rectangles on every pointer update.
- Preserve the list-local coordinate frame when the page or an ancestor scrolls.
- Treat `held` as the currently committed slot and use stickiness to avoid boundary jitter.
- Keep the original snapshot as the source of truth throughout one drag operation.

## Source Location

The implementation is in [`slot-geometry.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/sortable-list/slot-geometry.ts).