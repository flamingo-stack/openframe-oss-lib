# Cards Strip

The Cards Strip module is the shared horizontal card-strip engine in OpenFrame Frontend Core. It provides one implementation for responsive card rows, optional marquee scrolling, manual navigation, full-bleed presentation, hover and focus activation, clone accessibility, viewport-aware mounting, loading skeletons, and touch or wheel interaction.

Cards Strip supports two input modes:

- **Children mode** renders arbitrary card components as managed cells without requiring strip-specific registration.
- **Render-card mode** accepts typed items and a render function, passing a `CardStripRenderCtx` object to the card so advanced card implementations retain control over their own markup and accessibility behavior.

The implementation is available in [`cards-strip.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/cards-strip.tsx).

## Purpose And Scope

Cards Strip centralizes behavior that would otherwise be duplicated across video, entity, and content-card rows. Its main responsibilities are:

- Render one or two copies of a card sequence.
- Measure overflow and determine whether marquee scrolling is safe.
- Animate horizontal movement through the shared marquee engine.
- Pause movement for hover, focus, hidden tabs, reduced motion, off-screen strips, and recent manual interaction.
- Keep the strip navigable through chevrons, wheel input, touch input, and native scrolling.
- Re-center the duplicated track at the seam without visible jumps.
- Mount expensive card content only when the corresponding item is near the viewport.
- Preserve clone accessibility while keeping visible clone cards clickable.
- Provide a consistent heading, header slot, skeleton, width, and full-bleed layout contract.

Cards Strip is a presentation and interaction engine. It does not fetch card data, own card-specific overlays, or decide how a card renders its content.

## Position In The Frontend Architecture

Cards Strip belongs to the Frontend Core `features` layer. It composes shared UI primitives and hooks rather than implementing those concerns locally.

```mermaid
flowchart LR
    Host["Feature Or Page"] --> Strip["Cards Strip"]
    Strip --> Mode["Input Mode Normalization"]
    Mode --> Managed["Managed Cells"]
    Mode --> Render["Render Card Context"]
    Strip --> Measure["Overflow And Bleed Measurement"]
    Strip --> Marquee["Marquee Engine"]
    Strip --> Viewport["Viewport And Mount Gates"]
    Strip --> Navigation["Chevrons And Native Scrolling"]
    Managed --> Cards["Card Components"]
    Render --> Cards
    Marquee --> Scroller["Horizontal Scroller"]
    Navigation --> Scroller
```

### Composed Dependencies

The implementation relies on the following shared frontend primitives:

| Dependency | Responsibility in Cards Strip |
| --- | --- |
| `useAutoplay` | Controls whether animation is allowed while the strip is near the viewport and the page is active. |
| `useInView` | Provides the two-way near-viewport state used to start and stop the animation loop. |
| `useMarqueeEngine` | Owns animation position, speed, wrapping, and chevron glide behavior. |
| `useResetOnPageHidden` | Clears stale hover state when the tab hides or the window loses focus. |
| `useSuppressCloneFocus` | Removes clone descendants from keyboard navigation while preserving pointer interaction. |
| `useLoadingScope` | Allows a host loading state to render a strip skeleton when items are not available yet. |
| `Button` | Supplies the design-system outline buttons used for previous and next navigation. |
| `cn` | Merges the root class name with the engine's layout classes. |
| `NEAR_VIEWPORT_ROOT_MARGIN` | Defines the shared distance for item-level near-viewport mounting. |

These dependencies are imported directly by the implementation and are not reimplemented by Cards Strip.

## Core Type: Card Strip Render Context

`CardStripRenderCtx` is the public context passed to render-card implementations and is also used internally by managed cells.

| Field | Type | Meaning |
| --- | --- | --- |
| `index` | `number` | Position of the item in the original sequence. The clone repeats the same index. |
| `cardKey` | `string` | Copy-aware key in the form `itemKey__copyIndex__index`. |
| `isClone` | `boolean` | Indicates that the card belongs to the second, duplicated copy. |
| `isTouch` | `boolean` | Indicates that the `(hover: none)` media query is active. |
| `isMobile` | `boolean` | Indicates that the viewport is at most 767 pixels wide. |
| `active` | `boolean` | Indicates controlled activation for this particular rendered copy. |
| `onActivate` | `(key: string) => void` | Activates a card by its copy-aware key. |
| `onDeactivate` | `(key: string) => void` | Deactivates a card when its pointer or focus leaves. |
| `mounted` | `boolean` | Indicates that the item index is near the viewport in either copy. |
| `rootRef` | `(element: HTMLDivElement \| null) => (() => void) \| undefined` | Registers a card root with the shared item-level mount observer. |

The `index` and `mounted` fields are intentionally copy-independent. If either copy is near the viewport, both copies of that item can mount identical expensive content before a seam warp.

## Input Modes

### Children Mode

Children mode accepts ordinary React children and wraps each child in a managed cell. It is the default when `renderCard` is not supplied.

```tsx
<CardsStrip
  title="Recent activity"
  cardWidthDesktop={400}
  cardWidthMobile={320}
  autoScroll={false}
>
  {rows.map(row => (
    <ActivityCard key={row.id} row={row} />
  ))}
</CardsStrip>
```

The managed cell supplies:

- Fixed responsive width using `cardWidthMobile` and `cardWidthDesktop`.
- A desktop width override from the child's `data-strip-cell-width` property.
- Pointer activation for hover-capable devices.
- Focus activation and intra-cell focus handling.
- Clone `aria-hidden` state.
- Clone descendant focus suppression.
- Full-height stretching within the row.
- A `data-strip-card-key` marker used for pointer hit testing.

Children should be passed as an array, commonly through `rows.map(...)`. A single Fragment is treated as one child by the normalization boundary and therefore becomes one large managed cell. Development builds emit a warning for this case.

When `autoScroll` is enabled, children mode mounts a second copy of the cards. Child components should therefore be safe to mount twice: they should not depend on unique DOM IDs, ref ownership by a single instance, or mount effects that must run only once globally.

### Render-Card Mode

Render-card mode accepts an item array, an item-key function, and a render function.

```tsx
<CardsStrip
  title="Video bites"
  items={bites}
  itemKey={(bite, index) => bite.id ?? String(index)}
  renderCard={(bite, ctx) => (
    <VideoBiteCard
      key={ctx.cardKey}
      bite={bite}
      isClone={ctx.isClone}
      active={ctx.active}
      mounted={ctx.mounted}
      rootRef={ctx.rootRef}
      onActivate={() => ctx.onActivate(ctx.cardKey)}
      onDeactivate={() => ctx.onDeactivate(ctx.cardKey)}
    />
  )}
/>
```

In this mode, Cards Strip adds no cell wrapper. The rendered card is the track's direct child. This is important because manual navigation measures `track.firstElementChild.offsetWidth`, and the track's flex sizing contract expects the card root itself to be measured.

The render-card mode owns the activation contract inside the card implementation. The card is responsible for applying clone-specific accessibility treatment, using `isClone`, and deciding how `active` affects overlays or media playback.

### Mode Exclusivity

The two modes are represented as an XOR-style props union. Render-card fields are paired with `never` in children mode, and children-mode width fields are paired with `never` in render-card mode. This prevents mixed configurations from being silently accepted by TypeScript.

## Public Configuration

| Property | Default | Description |
| --- | --- | --- |
| `title` | none | Optional section heading. |
| `showTitle` | `true` | Hides the heading when false. |
| `headerSlot` | none | Content rendered between the heading and the strip. |
| `autoScroll` | `true` | Enables marquee behavior when the strip has sufficient overflow. |
| `autoScrollSpeed` | `60` | Marquee speed in pixels per second. |
| `reverse` | `false` | Reverses only automatic marquee direction. |
| `pauseOnHover` | `true` | Pauses the marquee while the scroller or an activated card is hovered. |
| `showChevrons` | `true` | Displays navigation buttons whenever the row overflows. |
| `prevLabel` | `Previous items` | Accessible label for the previous button. |
| `nextLabel` | `Next items` | Accessible label for the next button. |
| `bleed` | `true` | Allows an overflowing row to extend toward the page edges. |
| `rootRef` | none | Receives the root wrapper element, for example for media warmup. |
| `className` | none | Additional classes for the root wrapper. |
| `skeleton` | none | Defines the skeleton card and count rendered during a scoped loading state. |
| `cardWidthDesktop` | `400` in children mode | Managed cell width at and above 768 pixels. |
| `cardWidthMobile` | `320` in children mode | Managed cell width below 768 pixels. |

The `STRIP_CELL_MAX_WIDTH` constant caps managed cells at `90vw`, preventing a single card from becoming wider than nearly the entire viewport.

## Layout And Overflow Measurement

Cards Strip deliberately distinguishes two overflow states:

1. **`overflows`** means the single copy is wider than the wrapper. It controls whether chevrons appear and whether the edge treatment is active.
2. **`marqueeEligible`** means the single copy is wider than the visible area plus the joining gap. It controls whether the second copy and animation are enabled.

This distinction prevents a thin overflow from entering a duplicated-track loop that cannot reach a safe wrap position.

```mermaid
flowchart TD
    Start["Measure Wrapper And Track"] --> Copies["Determine Copy Count"]
    Copies --> Width["Calculate Single Copy Width"]
    Width --> Overflow{"Single Copy Exceeds Wrapper?"}
    Overflow -->|"No"| Static["One Copy, No Chevrons"]
    Overflow -->|"Yes"| Bleed["Measure Page Edge Insets"]
    Bleed --> Chevrons["Enable Overflow Navigation"]
    Chevrons --> Eligible{"Enough Width For Joining Gap?"}
    Eligible -->|"No"| StaticNav["Static Scrollable Row"]
    Eligible -->|"Yes"| Clone["Render Two Copies"]
    Clone --> Animate["Enable Marquee When Other Gates Pass"]
```

The measurement callback observes both the wrapper and the track with `ResizeObserver`, and it also listens to window resize events. It calculates bleed boundaries by walking ancestors and checking sibling columns, clipping ancestors, and pinned sidebars. The wrapper itself does not bleed, so the bleed adjustment does not feed back into the overflow measurement.

When a row bleeds, Cards Strip applies a horizontal mask that dissolves the visible ends. While marquee mode is inactive, the row uses inset padding so the first and last cards remain aligned with the container rather than starting under the fade.

## Marquee State Model

The marquee is active only when all of the following are true:

- `autoScroll` is enabled.
- Reduced motion is not requested.
- The row is `marqueeEligible`.
- At least one item exists.
- The strip is near the viewport.
- The page is visible and autoplay is allowed.
- No pause reason is active.
- The current time is beyond both manual-interaction suppression windows.

The implementation keeps pause reasons separate instead of collapsing them into one timer.

```mermaid
flowchart TD
    Candidate["Marquee Candidate"] --> Motion{"Reduced Motion?"}
    Motion -->|"Yes"| Disabled["Animation Disabled"]
    Motion -->|"No"| WidthGate{"Marquee Eligible?"}
    WidthGate -->|"No"| Disabled
    WidthGate -->|"Yes"| ViewGate{"Near Viewport And Autoplay Allowed?"}
    ViewGate -->|"No"| Disabled
    ViewGate -->|"Yes"| PauseSet{"Pause Set Empty?"}
    PauseSet -->|"No"| Disabled
    PauseSet -->|"Yes"| Suppression{"Past Interaction Suppression Windows?"}
    Suppression -->|"No"| Disabled
    Suppression -->|"Yes"| Frame["Advance Through requestAnimationFrame"]
```

The pause and suppression inputs are:

- **Container hover:** Prevents cards from moving underneath a pointing cursor.
- **Card activation:** Keeps the row still while a card is hovered or focused.
- **Off viewport:** Stops the animation loop rather than leaving a paused loop scheduling frames.
- **Hidden page:** Clears hover state and prevents stale interaction state after tab changes.
- **Reduced motion:** Disables marquee animation in accordance with the media query.
- **Chevron suppression:** Lasts 4,000 milliseconds after a chevron action.
- **User-scroll suppression:** Lasts 3,000 milliseconds after horizontal wheel or touch intent.

Vertical wheel events and ordinary clicks do not arm the user-scroll suppression window.

## Seam Wrapping And Direction

When marquee mode is active, the track renders two identical copies separated by a 16-pixel gap. The scroller is re-centered whenever it approaches either physical edge. A half-copy jump is visually invisible because both copies contain the same sequence.

The seam uses a buffer rather than exact edge checks. This avoids a race where an animation frame moves the scroller one or two pixels away from zero before the scroll handler samples it. The buffer is also constrained by the physical slack between the copy width, viewport, and joining gap, so a barely overflowing strip does not wrap beyond the track's reachable range.

For a reversed strip, the engine continues counting upward in its own coordinate space while `scrollLeft` moves in the opposite direction. Cards Strip mirrors positions when applying and reading the scroller position. Chevrons, wheel scrolling, drag scrolling, seam wrapping, and reduced-motion behavior retain their normal semantics.

```mermaid
sequenceDiagram
    participant User as "User Or Animation"
    participant Scroll as "Horizontal Scroller"
    participant Warp as "Seam Handler"
    participant Engine as "Marquee Engine"
    User->>Scroll: "Change scroll position"
    Scroll->>Warp: "Run onScroll"
    Warp->>Warp: "Resolve hovered card under pointer"
    alt "Marquee is active"
        Warp->>Warp: "Check buffered seam zones"
        Warp->>Engine: "Synchronize mirrored position"
        Engine->>Scroll: "Apply wrapped scroll position"
    else "Marquee is inactive"
        Warp-->>Scroll: "Keep native position"
    end
```

## Hover, Focus, And Pointer Synchronization

Card activation and marquee pausing are related but deliberately separate:

- The scroller-level pointer tracker records where a mouse or pen is positioned.
- Managed cells or render-card implementations activate a specific copy-aware card key.
- When the track moves under a stationary pointer, `elementFromPoint` is used to resolve the new card beneath that pointer.
- The lookup is scoped to the current scroller, so stacked Cards Strip instances cannot activate one another.
- Touch pointers do not create synthetic hover state.
- Pointer cancellation, tab hiding, and window focus loss clear state that might otherwise leave the marquee frozen.

Managed cells keep the outer cell interactive. Only the inner clone wrapper receives `aria-hidden` and clone focus suppression. This preserves clickability for a visible clone while removing duplicate controls from the keyboard and accessibility tree.

Keyboard focus pauses the marquee as well. Moving focus between descendants inside one cell does not briefly deactivate the card; deactivation occurs only when focus leaves the cell.

## Item-Level Mount Gate

Cards Strip creates one `IntersectionObserver` for registered card roots. Each root is associated with its original item index, not its rendered copy. If either copy is near the viewport, that index is included in `mountedIdx` and both copies receive `mounted: true`.

This copy-independent gate prevents a seam warp from replacing a visible mounted card with an unmounted clone. Cards that do not call `ctx.rootRef` are not observed and do not receive an item-level mount restriction.

The strip also uses a strip-level near-viewport gate through `useInView`. The strip-level gate controls animation, while the item-level gate controls optional expensive card content. They solve different problems and should not be combined.

## Loading And Empty States

When the item list is empty, Cards Strip returns no output unless both conditions hold:

- The component is inside an active loading scope.
- A `skeleton` configuration was supplied.

When both conditions hold, it renders the heading, header slot, and the requested number of skeleton cards. In children mode, skeletons use the same managed-cell width contract as real cards. Outside a loading scope, or without a skeleton configuration, an empty strip renders nothing.

This allows a host to distinguish between “data is still loading” and “there are intentionally no cards.”

## Manual Navigation

Chevron actions measure the first direct track child and add the 16-pixel track gap to determine one-card movement.

- In marquee mode, navigation uses `useMarqueeEngine` glide behavior and remains wrap-aware.
- In static mode, navigation uses native smooth scrolling.
- Static navigation loops from the end to the beginning and from the beginning to the end.
- Reversed marquee mode mirrors the engine direction so the visual meaning of previous and next remains stable.
- Chevrons are hidden when the row does not overflow, even if `showChevrons` is true.

Native horizontal wheel and touch interaction remain available through the scroller. Horizontal wheel intent and touch start arm the user-scroll suppression window, while vertical page scrolling does not.

## Accessibility Contract

Cards Strip's accessibility behavior is distributed between the engine and the card implementation:

- Chevron buttons always receive an accessible label through `prevLabel` and `nextLabel`.
- Cloned children are marked `aria-hidden` on the inner clone wrapper.
- Focusable descendants in clones are removed from the tab order by `useSuppressCloneFocus`.
- Visible clone cards remain pointer-interactive so users can click the card currently under the pointer.
- Keyboard focus activates the corresponding card and pauses movement.
- Render-card consumers must apply clone-specific accessibility behavior using `ctx.isClone`, because render-card mode intentionally adds no wrapper.
- Consumers should provide meaningful custom labels when “Previous items” and “Next items” are insufficient for the surrounding section.

## Rendering And Interaction Flow

```mermaid
flowchart TD
    Props["Receive Cards Strip Props"] --> Normalize["Normalize Children Or Items"]
    Normalize --> Environment["Read Motion, Touch, And Mobile Media Queries"]
    Environment --> Observe["Observe Wrapper, Track, And Card Roots"]
    Observe --> Measure["Measure Overflow And Bleed"]
    Measure --> Render["Render One Or Two Copies"]
    Render --> Interact["Handle Hover, Focus, Wheel, Touch, And Scroll"]
    Interact --> Pause["Update Pause And Suppression State"]
    Pause --> Animate["Advance Or Stop Marquee Engine"]
    Animate --> Wrap["Re-center At Buffered Seam"]
    Wrap --> Resolve["Re-resolve Card Under Pointer"]
    Resolve --> Render
```

## Invariants For Consumers

The following invariants are important when extending or integrating Cards Strip:

1. **One activation owner:** children mode activates in `ManagedCell`; render-card mode activates in the card. Do not wire both layers to the same activation behavior.
2. **Direct render-card child:** render-card mode must return the card root directly because navigation measures the first track child.
3. **Stable keys:** render-card `itemKey` values should identify the logical item. Cards Strip adds copy and index segments to make every rendered card unique.
4. **Array children:** pass mapped card arrays rather than one Fragment containing all cards.
5. **Clone-safe children:** auto-scrolling children must tolerate a second mounted copy.
6. **Index-based mount behavior:** expensive content should use `mounted` and `rootRef` together when copy symmetry matters.
7. **Respect reduced motion:** callers should not add independent animation around the strip that ignores the engine's reduced-motion gate.
8. **Use the provided context keys:** card activation should use `ctx.cardKey`, not only the logical item key, so activation remains correct at the clone seam.

## Operational Considerations

### Performance

Cards Strip avoids unnecessary work in several ways:

- It stops the marquee loop while the strip is far from the viewport.
- It uses `ResizeObserver` instead of polling layout dimensions.
- It observes card roots only when a card opts into the mount gate.
- It keeps stable per-index ref callbacks to avoid repeatedly unregistering and registering observers.
- It updates hover identity only when the scroller position changes.

The deliberate hot path is pointer hit testing during movement. When a hover-capable pointer is parked over the strip, the implementation may call `document.elementFromPoint` once per changed scroll position to detect which card moved beneath the pointer. This preserves immediate activation correctness for moving cards and stacked strips.

### Responsive Behavior

The mobile breakpoint is 767 pixels, matching the managed-cell CSS breakpoint. Mobile and desktop widths are emitted as CSS variables so the first layout uses its final width without waiting for hydration-driven script measurement.

Touch devices disable pointer-hover handlers but retain touch scrolling and click interaction. Reduced-motion users receive a static, navigable strip rather than a moving marquee.

### Full-Bleed Behavior

Bleed measurement stops at the nearest horizontal clipping ancestor or at a sibling column beside the strip. Fixed or sticky siblings tall enough to represent a page column are treated as pinned boundaries. The resulting left and right insets determine wrapper margins, edge masks, and chevron offsets.

## Troubleshooting

| Symptom | Likely cause | Resolution |
| --- | --- | --- |
| All cards appear as one wide cell | A single Fragment was passed as the only child. | Pass an array of card elements, such as `{rows.map(...)}`. |
| A render-card row scrolls by an unexpected width | The render function wrapped the card in an extra layout element. | Return the card root directly or ensure the direct child is the intended measured width. |
| A card's effect runs twice | Auto-scroll rendered a clone copy. | Make the child clone-safe and avoid mount effects that assume singleton ownership. |
| The marquee remains frozen after leaving the page | Hover state may have been retained through an interrupted pointer event. | The built-in reset handles page hiding, focus loss, and cancellation; verify custom overlays do not prevent those events from reaching the scroller. |
| Chevrons are absent | The single copy does not exceed the wrapper width. | This is expected; chevrons are shown only for overflowing rows. |
| Animation is absent despite overflow | Reduced motion, insufficient overflow for a safe loop, off-screen state, or a suppression window may be active. | Check `autoScroll`, the viewport position, the reduced-motion setting, and recent horizontal interaction. |
| Cloned controls appear in keyboard navigation | The card is rendered through render-card mode without applying clone handling. | Use `ctx.isClone` to provide clone `aria-hidden` and focus suppression, or use children mode. |

## Summary

Cards Strip is the single horizontal card-row engine for OpenFrame Frontend Core. It normalizes arbitrary children and advanced render-card implementations into the same measured track, navigation model, seam behavior, and viewport-aware animation lifecycle. Its strongest design constraints are the mode-specific activation ownership, copy-safe accessibility, index-based mounting, buffered seam wrapping, and explicit separation of pause reasons from interaction suppression windows.
