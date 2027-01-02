# Notification Stack

Notification Stack is an animated presentation primitive for a history of notifications. It accepts records in oldest-first order, keeps the newest notification at the top, and progressively folds older whole cards behind the remaining cards. The component is located at `openframe-frontend-core/src/components/ui/notification-stack.tsx`.

## Public Contracts

### Notification Stack Item

`NotificationStackItem` contains:

- `key`: a stable identity used as the React key for presence and layout animation.
- `node`: the notification content, represented as a `ReactNode` and supplied by the host.

### Notification Stack Props

`NotificationStackProps` contains:

- `items`: a readonly oldest-first collection.
- `maxExpanded`: the maximum number of whole cards shown after an arrival. The default is `3`.
- `lingerMs`: the initial period during which whole cards remain visible. The default is `1800` milliseconds.
- `foldEveryMs`: the delay between sequential folds after the initial linger. The default is `900` milliseconds.
- `className`: optional classes applied to the outer stack.

## State Model

The component tracks three values derived from the incoming collection:

1. `seenCount` records the last item count observed by the component.
2. `whole` records how many of the newest cards remain whole.
3. `justArrived` selects the initial linger delay before the first fold.

When the collection grows, the new arrivals join cards that are still whole. Cards already folded remain folded. When a collection restarts or shrinks, the whole-card count is reopened from the current collection size. The visible slice is then reversed so that the newest item renders first while the source contract remains oldest-first.

## Rendering and Animation

The stack renders a full-width column with a small gap between cards. `AnimatePresence` coordinates additions and removals, while `motion.div` supplies layout movement and entry and exit transitions.

- New cards enter from above with a gentle spring.
- Existing whole cards use a softer push spring while the new card takes the top position.
- The oldest whole card exits upward and shrinks slightly behind the card above it.
- The component uses `MAX_PILE_EDGES = 2`, so older folded cards are represented by no more than two decorative edges.
- Pile edges are absolutely positioned, scaled horizontally, placed below the visible card through negative z-index values, and marked `aria-hidden`.

```mermaid
flowchart TD
    Input["Oldest-First Items"] --> Count["Compare Item Count"]
    Count --> Arrivals["Add New Arrivals to Whole Count"]
    Count --> Restart["Reopen on Collection Restart"]
    Arrivals --> Visible["Select Newest Whole Cards"]
    Restart --> Visible
    Visible --> Reverse["Render Newest First"]
    Reverse --> Animate["Animate Presence and Layout"]
    Animate --> Pile["Show Up to Two Folded Edges"]
```

## Folding Lifecycle

The effect schedules a timer whenever more than one card remains whole. The first timer uses `lingerMs` when an arrival has just occurred. Later timers use `foldEveryMs`. Each timer decrements `whole` by one and clears itself during cleanup, preventing stale timers after prop or state changes.

The lifecycle is deliberately sequential: a single oldest card folds per timer. This lets the viewer follow each notification rather than having several cards disappear simultaneously.

## Reduced Motion

`useReducedMotion` changes the behavior in two ways:

- Positional layout animation is disabled.
- Entry, push, exit, and pile-edge transitions use zero duration and keep the element in place.

The stack still changes its visible membership, but it avoids travel, scaling, and spring motion for users who request reduced motion.

## Integration Notes

Use stable keys that identify notification instances rather than array positions. Keep the source list oldest-first even though the newest visible card appears first. The host owns the notification tile's semantics, actions, and dismissal behavior; Notification Stack owns ordering, timing, and presentation choreography only.