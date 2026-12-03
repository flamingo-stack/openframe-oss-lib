# Features Approval Board

The Features Approval Board module provides the reusable ticket-board experience in the OpenFrame frontend core library. It presents tickets as status lanes, supports pointer and keyboard reordering, adapts between desktop drag-and-drop and touch lane paging, and exposes approval actions directly on ticket cards.

The module is published as part of the `@flamingo-stack/openframe-frontend-core` npm package. Its implementation is in the `openframe-frontend-core/src/components/features/board` directory, with shared approval-level presentation in `openframe-frontend-core/src/components/features/approval-level.tsx`.

## Purpose and Scope

Features Approval Board separates board mechanics from host application data. A host supplies column definitions and ticket records, receives a normalized `BoardChange`, and remains responsible for persistence, authorization, refetching, and error handling. The board supplies the interaction model and keeps the visual state coherent while the host catches up.

The module covers:

- Status-oriented ticket lanes with custom labels, colors, totals, tooltips, and pagination.
- Pointer drag-and-drop using Atlassian Pragmatic Drag and Drop.
- Keyboard lift, arrow-key navigation, and single-commit drop behavior.
- Touch-friendly lane paging with no misleading drag affordance.
- Optimistic rendering while a reported move is pending.
- Lane collapse state in memory or local storage.
- Ticket cards with metadata, priorities, assignees, tags, live activity, escalation, and pending approvals.
- Loading skeletons, infinite lane loading, scroll anchoring, and lane auto-scroll.
- Shared approval-level terminology and iconography for guardrail settings.

## Architecture Overview

The board is a controlled component. `Board` chooses the interaction surface, `DragBoard` handles desktop input, and `TouchBoard` handles touch input. Both surfaces reuse `BoardColumn`, which renders the header and ticket list. The board never owns the authoritative ticket collection; it derives a short-lived view only when a move has been reported but the host has not yet returned the changed columns.

```mermaid
flowchart TD
    Host["Host application"] -->|"columns and callbacks"| Board["Board"]
    Board --> Mode["Input mode selection"]
    Mode --> Drag["Drag board"]
    Mode --> Touch["Touch board"]
    Drag --> Columns["Board columns"]
    Touch --> Columns
    Columns --> Header["Column header"]
    Columns --> Cards["Ticket cards"]
    Cards --> Approval["Inline approval section"]
    Drag --> Aim["Drop aim and keyboard aim"]
    Aim --> Change["Board change"]
    Change --> Host
    Board --> Pending["Pending move view"]
    Pending --> Columns
```

### Runtime Responsibilities

| Area | Responsibility | Primary components |
| --- | --- | --- |
| Input selection | Choose desktop drag board, touch board, or inert hydration shell | `Board` |
| Board orchestration | Register drag monitoring, keyboard movement, optimistic rendering, and horizontal scrolling | `Board` and `DragBoard` |
| Lane rendering | Render headers, cards, loading states, auto-scroll, and pagination | `BoardColumn`, `BoardColumnHeader` |
| Card rendering | Present ticket details and register card drag/drop behavior | `TicketCard`, `TicketCardView`, `TicketCardBody` |
| Position resolution | Convert targets and arrow keys into one insertion-slot model | `aim.ts`, `resolve-drop.ts` |
| Move continuity | Keep the moved ticket visible until host data settles | `pending-move.ts` |
| Shared state | Distribute the active aim and keyboard lift action | `drop-aim.ts` |
| Data contract | Define ticket, lane, and change shapes | `types.ts` |
| Approval presentation | Show and execute pending client or technician approvals | `BoardTicketApproval` |

## Input Mode Selection

`Board` reads `DRAG_AND_DROP_MEDIA_QUERY`, which combines pointer capability, hover capability, and viewport width. This avoids treating a touchscreen laptop or an iPad as a desktop drag surface merely because it has a sufficiently wide viewport.

While the media query is unresolved during server rendering and hydration, `BoardShell` renders the lanes in the desktop arrangement but marks the subtree inert. After the query resolves:

- Desktop-capable input mounts `DragBoard`.
- Touch-oriented input mounts `TouchBoard`, a swipeable, scroll-snap lane pager.
- The touch surface registers no drag targets, disables card dragging, and uses empty-state copy that explains status-based movement instead of asking the user to drag.

This arrangement prevents server markup from mounting effects for the wrong interaction model and avoids a first paint with an empty board.

## Data Model

### Board Columns

`BoardColumnDef` is the lane contract. Every column has an `id`, display `label`, `color`, and `tickets` array. Optional fields control data loading, appearance, and movement policy:

- `statusKey` lets a custom column use a canonical status tag variant.
- `tooltip` adds explanatory information to the header.
- `total`, `hasMore`, `isLoading`, `isLoadingMore`, and `pageSize` support paged data.
- `system` identifies system lanes that receive the joined visual treatment.
- `dropDisabled` disables incoming drops.
- `dragDisabled` disables dragging cards from the lane.
- `allowedFromColumns` restricts which source lanes can enter the lane.
- `archivable` enables the archive action in the header.

`columnFromTicketStatus` creates standard columns for `ACTIVE`, `AI_ASSISTANCE`, `TECH_REQUIRED`, `ON_HOLD`, `RESOLVED`, and `ARCHIVED`. `groupTicketsByStatus` canonicalizes status strings, including the `ACTION_REQUIRED` alias for `TECH_REQUIRED`, and distributes tickets into the requested status order.

### Board Tickets

`BoardTicket` is deliberately display-oriented. It includes the title, display-ready ticket number, status, device and organization context, priority, assignees, tags, creation time, new-message state, escalation state, live activity, owning agent, and an optional pending approval.

A ticket has at most one `BoardTicketActivity` value. The host chooses the highest-priority signal before passing it to the board. The supported activity kinds are `ai-working`, `user-typing`, `waiting-external`, and `stale`.

### Move Events

A successful pointer or keyboard interaction produces one `BoardChange`:

```typescript
interface BoardChange {
  ticketId: string;
  fromColumnId: string;
  toColumnId: string;
  afterTicketId: string | null;
  beforeTicketId: string | null;
}
```

`afterTicketId` and `beforeTicketId` describe the destination slot. The host may use either or both values when persisting an ordering change. A move that returns to the original slot produces no change event.

## Position Resolution

The board has one position vocabulary: `BoardAim`.

```typescript
interface BoardAim {
  columnId: string;
  index: number;
}
```

The index is measured among the cards other than the card being moved, and ranges from zero through the number of remaining cards. This avoids treating “above card A” and “below card B” as different positions when they describe the same gap.

The resolution pipeline is:

1. A card or lane drop target reports a column and, for a card target, its closest edge.
2. `aimFromTarget` converts that target into a `BoardAim`.
3. `aimAnchor` converts the aim into the card and edge used to draw the insertion line.
4. `aimToChange` converts the aim into the host-facing `BoardChange`.
5. `resolveBoardDrop` uses the same functions for pointer drops, ensuring the preview and committed move cannot disagree.

```mermaid
flowchart LR
    Pointer["Pointer or arrow key"] --> Target["Card or lane target"]
    Target --> Slot["Board aim: lane and index"]
    Slot --> Anchor["Preview anchor"]
    Slot --> Event["Board change"]
    Anchor --> Line["Insertion line"]
    Event --> Host["Host persistence"]
```

### Keyboard Movement

Pressing Space on a draggable card calls the board lift handler. While lifted:

- Arrow Up and Arrow Down change the insertion index within the current lane.
- Arrow Left and Arrow Right move to the next permitted lane and preserve the index as far as that lane allows.
- Escape cancels the move.
- Space or Enter commits the move once.
- The board announces lift, position, cancellation, and drop results through an aria-live region.

The board scrolls the insertion line into view after each keyboard step. Keyboard movement uses the same lane acceptance rules as pointer drops, including collapsed and disabled lanes.

## Drag-and-Drop Flow

A desktop drag uses the browser's native drag image. The card registers both a draggable source and a card-level drop target. The lane registers a broader target for gaps, headers, padding, and empty columns.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Card as "Ticket card"
    participant Board as "Drag board"
    participant Host as "Host application"

    User->>Card: Start drag
    Card->>Board: Publish ticket identity and native preview
    Board->>Board: Resolve target into a board aim
    Board->>Card: Draw insertion line
    User->>Board: Release pointer
    Board->>Board: Create board change
    Board->>Board: Apply pending move view
    Board->>Host: Call onChange
    Host-->>Board: Return updated columns
    Board->>Board: Stop pending view when move settles
```

The board prevents unhandled native drops so releasing outside an accepted lane cancels without producing a misleading change. It also auto-scrolls the horizontal board and the relevant vertical lane while dragging.

After a valid drop, a portal-mounted landing preview glides from the pointer position to the destination card. The real card is hidden only during that short handoff. If the destination is outside the visible lane viewport, the animation is skipped rather than clipped.

## Optimistic Move Handling

The host callback is asynchronous from the board's point of view. `pending-move.ts` therefore supplies a derived view immediately after `onChange`:

- The ticket is removed from its source lane.
- The ticket is inserted at the requested destination slot.
- Unchanged columns retain their object identity so memoized lanes can skip rendering.
- A cross-lane move settles when the ticket appears in the destination and is absent from the source.
- A same-lane reorder settles only when the ticket's predecessor matches `afterTicketId`.
- A move is abandoned after two seconds if the host does not reflect it, allowing the board to return to authoritative host data.

This distinction matters when source and destination queries refresh independently or when a lane sorts tickets differently from the requested insertion position.

## Lane Rendering and Loading

`BoardColumn` is memoized so a drag mainly re-renders the lanes touched by the interaction. It renders:

- `BoardColumnHeader`, including status tag, count, tooltip, collapse, archive, and add-ticket actions.
- A scrollable card body.
- A loading page using `BOARD_COLUMN_PAGE_SIZE` or the supplied `pageSize`.
- A loading-more skeleton while the next page is requested.
- An empty state with an insertion line when a drop aims at an empty lane.
- An `IntersectionObserver` sentinel for `hasMore` columns.

The observer uses the lane's scroll container as its root and a configurable `loadMoreRootMargin`, defaulting to `200px 0px`. Callback and column identifiers are kept in refs so observer registration does not churn when the host supplies new callback identities.

`useLaneScrollAnchor` compensates for ticket insertion above a scrolled viewport. It records card layout positions before a ticket-list update and restores the same visual distance from the first visible card afterward. The lane disables native overflow anchoring to prevent a second correction.

## Ticket Card Presentation

`TicketCardBody` is the single visual definition shared by the draggable card and the static `TicketCardView`. It can show:

- Ticket title.
- Device hostnames and organization.
- Priority icon and AI agent mark.
- Assignee avatars, deleted-user placeholders, and overflow count.
- Up to two tags plus a hidden-tag count.
- Ticket number and relative creation time with a full timestamp tooltip.
- Escalation indicator.
- One live activity footer.
- A “New Message” tag using the lane color.
- An inline pending approval section.

`TicketCardView` is useful for static previews and landing animations because it registers no drag behavior. `TicketCard` switches between the draggable implementation and a skeleton based on the loading scope or a null ticket.

Cards are memoized, and the expensive body is memoized separately from the thin interaction wrapper. Hosts should provide stable `renderAssignSlot`, `onApprove`, and `onReject` callbacks to preserve that optimization.

## Approval Interaction

`BoardTicketApproval` is collapsed by default and expands in place using the shared `ApprovalBatchMessage` component. Its header distinguishes:

- `ADMIN`: “Technician approval required,” shown with a shield and warning color.
- Other approval types: “Pending client approval,” shown with a pending indicator and secondary color.

Approval and rejection callbacks receive the pending request identifier. The board adapts those callbacks to the ticket identifier when invoking the `BoardProps` handlers, allowing the host to update the corresponding ticket or approval request.

The related `ApprovalLevelView` and `APPROVAL_LEVEL_META` provide the shared guardrail vocabulary:

| Level | Meaning |
| --- | --- |
| `ALLOW` | Runs independently and provides a summary afterward. |
| `ASK_USER` | Asks the person at the computer first. |
| `ASK_TECHNICIAN` | Requires technician approval before execution. |
| `DENY` | Never runs. |

`ApprovalLevelView` supports read-only and editable modes, accessible labels, touch-friendly hints, disabled states, and loading skeletons.

## Collapse State

`useBoardCollapse` exposes `collapsed`, `toggle`, and `setCollapsed`. With a `collapseStorageKey`, the map persists through the shared local-storage hook. Without a key, it starts from `initialCollapsed` and remains in memory.

Collapsed lanes retain a compact vertical status presentation and ticket count, but do not register a drop zone or render a card list. This prevents users from aiming a move at a lane that cannot display or accept its contents.

## Host Integration

A minimal host integration supplies columns and handles changes:

```tsx
<Board
  columns={columns}
  onChange={change => {
    saveTicketOrder(change);
  }}
  onLoadMore={columnId => loadNextPage(columnId)}
  onAddTicket={columnId => openNewTicket(columnId)}
  onApprove={(ticketId, requestId) => approveTicketRequest(ticketId, requestId)}
  onReject={(ticketId, requestId) => rejectTicketRequest(ticketId, requestId)}
  collapseStorageKey="support-board-columns"
/>
```

Recommended host responsibilities:

1. Normalize backend statuses before constructing columns, or use `groupTicketsByStatus` for the standard status set.
2. Enforce the same movement policy server-side; client flags improve interaction feedback but are not authorization.
3. Persist both lane changes and within-lane ordering from `BoardChange`.
4. Replace or refetch `columns` after `onChange` so the pending move can settle.
5. Keep callback identities stable with `useCallback` when rendering many cards.
6. Return explicit loading and pagination state for each lane.
7. Decide which activity signal wins before setting `BoardTicket.activity`.

## Accessibility and Responsive Behavior

The module supports keyboard movement, focusable card activation, `aria-keyshortcuts`, an aria-live announcement region, visible insertion lines, descriptive action labels, and touch-friendly tooltips. Enter retains normal ticket-link behavior; Space lifts a card when drag interaction is available.

On touch devices, the board does not expose a drag operation that the platform cannot reliably perform. Users navigate lanes with horizontal paging and move tickets through status changes. The board shell is inert while input capability is being determined, avoiding duplicate controls during hydration.

## Performance Characteristics

The implementation is designed to keep pointer movement local:

- The board resolves the active aim once and avoids replacing the aim object when the answer is unchanged.
- Cards own their drag and hover registrations instead of making every pointer move update the entire board.
- Columns and cards are memoized.
- The source card remains in place at reduced opacity; the board does not reparent it on every target change.
- A single pending-move derivation provides optimistic rendering without mutating host data.
- Native drag previews avoid a React subtree that would otherwise follow the pointer.
- Lane auto-scroll and horizontal auto-scroll are registered at the appropriate container level.

## Source Components

The implementation can be inspected in the repository:

- [`Board`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/board/board.tsx) and board orchestration.
- [`BoardColumn`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/board/board-column.tsx) and lane loading behavior.
- [`TicketCard`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/board/ticket-card.tsx) and shared card presentation.
- [`types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/board/types.ts) for public data contracts.
- [`aim.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/board/aim.ts) for position resolution.
- [`pending-move.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/board/pending-move.ts) for optimistic move state.
- [`approval-level.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/approval-level.tsx) for shared approval-level presentation.

## Operational Considerations

Features Approval Board does not persist ticket changes itself. A failed or rejected host operation is represented by the host's next `columns` value, potentially after the two-second pending window. Hosts should surface persistence failures independently and should avoid treating `onChange` as confirmation of a successful backend write.

The board also does not decide whether a ticket is authorized to move. `dropDisabled`, `dragDisabled`, and `allowedFromColumns` constrain the client interaction, while the backend must enforce the final policy. Approval callbacks likewise remain host-owned so the host can apply authorization, audit, and error handling consistently with the rest of the application.
