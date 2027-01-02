# Features Board

The Features Board module provides a reusable, client-side ticket board for OpenFrame frontends. It presents tickets as cards arranged in status-oriented columns and supports pointer drag-and-drop, keyboard-assisted movement, touch-friendly lane paging, optimistic updates, incremental loading, lane collapse, approval actions, and accessible status announcements.

The module is implemented in the `openframe-frontend-core` package under `src/components/features/board`. Its public surface is centered on `Board`, `BoardProps`, the board data types, and the ticket-card primitives. The board is intentionally host-controlled: callers provide the columns and receive a normalized `BoardChange` through `onChange`.

## Purpose And Scope

Features Board solves the presentation and interaction problems involved in moving tickets between lanes without coupling the UI to a particular API, query library, or persistence mechanism.

Its responsibilities are to:

- Render lanes, headers, counts, tickets, loading states, empty states, and approval sections.
- Resolve pointer and keyboard movement to one canonical insertion slot.
- Enforce lane-level movement rules in both pointer and keyboard paths.
- Provide an immediate visual result while the host processes a reported move.
- Preserve scroll position when live updates insert tickets above the viewport.
- Adapt the interaction model to the current input device.
- Expose ticket and column data through stable TypeScript contracts.

The host remains responsible for fetching data, persisting status or ordering changes, deciding which columns exist, and updating `columns` after `onChange`.

## Architecture Overview

The board has four conceptual layers:

1. **Data contracts** define tickets, columns, approval requests, activities, and the change emitted to the host.
2. **Interaction resolution** converts a pointer target or arrow-key action into a `BoardAim`, then converts that aim into a `BoardChange`.
3. **Presentation** renders columns, headers, cards, insertion lines, loading placeholders, and approval controls.
4. **Synchronization** provides an optimistic pending view, landing animation, collapse state, pagination, and scroll anchoring.

```mermaid
flowchart TD
    Host["Host Application"] --> Board["Board"]
    Board --> InputMode{{"Drag And Drop Enabled?"}}
    InputMode -->|"Pointer And Hover"| DragBoard["Drag Board"]
    InputMode -->|"Touch Or Unknown"| TouchBoard["Touch Board Or Shell"]
    DragBoard --> Columns["Board Columns"]
    TouchBoard --> Columns
    Columns --> Column["Board Column"]
    Column --> Header["Board Column Header"]
    Column --> Cards["Ticket Cards"]
    Cards --> Approval["Board Ticket Approval"]
    DragBoard --> Aim["Canonical Drop Aim"]
    Aim --> Change["Board Change"]
    Change --> Host
    Host -->|"Updated Columns"| Board
```

## Component Responsibilities

### Board

`Board` is the public entry point. It selects one of three render states:

- **Board shell:** used during server rendering and hydration uncertainty. It paints inert lanes without registering drag-and-drop effects.
- **Drag board:** used when the `DRAG_AND_DROP_MEDIA_QUERY` indicates a pointer device with hover support and the required viewport width.
- **Touch board:** used for touch-oriented input. It uses a swipeable lane-pager model and deliberately registers no drag-and-drop behavior.

The board keeps the host's `columns` as the source of truth. It does not maintain a general local copy of the board. A short-lived pending move is derived only when a change has been reported and the host has not yet returned data that reflects it.

### Board Column

`BoardColumn` renders one lane and coordinates lane-specific behavior:

- Registers the whole expanded lane as a drop target unless the lane is collapsed, touch mode is active, or dropping is disabled.
- Resolves gaps between cards to the nearest card and its closest edge.
- Renders `BoardColumnHeader` and the lane body.
- Registers lane-local vertical auto-scroll for pointer dragging.
- Uses an `IntersectionObserver` sentinel to request the next page.
- Renders loading cards, an empty state, real cards, and a loading-more placeholder.
- Uses memoization so columns untouched by a move can skip rendering.

A collapsed lane shows only its compact header, status label, and count. A single expanded lane receives the full-width lane class so it does not leave unnecessary horizontal space.

### Board Column Header

`BoardColumnHeader` presents the lane label and count, selecting the canonical ticket-status variant when `statusKey` or the column identifier represents a known status. Custom statuses use the supplied color.

Optional actions include:

- Collapse or expand the lane.
- Show a touch-friendly tooltip describing the status.
- Archive resolved tickets.
- Add a ticket.

Collapsed headers use a vertical status tag and retain the expand action when supplied.

### Ticket Card

`TicketCard` is the board-aware card wrapper. It registers draggable and drop-target behavior, handles keyboard lift initiation, displays the insertion line, and fades or hides the card during movement phases.

`TicketCardBody` is the shared presentational body. It renders:

- Ticket title.
- Device hostnames and organization.
- Priority indicator.
- AI agent mark and assignees.
- Tags, limited to two visible tags with a count for additional tags.
- Ticket number and relative creation time.
- Escalation indicator.
- Live activity indicator.
- New-message tag.
- Pending approval section.

`TicketCardView` renders the same visual card without board or drag behavior. The board uses it for the short landing animation after a pointer drop, and consumers can use it for static previews.

### Board Ticket Approval

`BoardTicketApproval` is a collapsed-by-default approval row embedded in a card. It distinguishes client approval from technician or administrator approval, then expands the shared `ApprovalBatchMessage` when opened.

Approval callbacks receive the approval request identifier. `TicketCard` adapts the board-level callback shape by adding the ticket identifier before invoking the host callback.

### Drop Aim And Move Resolution

The interaction model uses one normalized insertion representation:

```text
BoardAim = { columnId, index }
```

The index is measured among the other tickets in the destination lane, excluding the ticket being moved. This prevents the same slot from being represented in two ways, such as “below card A” and “above card B.”

The resolution pipeline is:

```mermaid
flowchart LR
    Pointer["Pointer Target"] --> TargetAim["aimFromTarget"]
    Keyboard["Arrow Key"] --> KeyboardAim["moveAim"]
    TargetAim --> Aim["Board Aim"]
    KeyboardAim --> Aim
    Aim --> Anchor["aimAnchor"]
    Aim --> Change["aimToChange"]
    Change --> Resolve["resolveBoardDrop Or Board Drop Handler"]
    Resolve --> Host["Host OnChange"]
```

The key functions have distinct roles:

- `laneOf` finds the current lane for a ticket.
- `initialAim` starts keyboard movement at the ticket's current slot.
- `aimFromTarget` converts a card or lane drop target to a slot.
- `moveAim` moves vertically through slots or horizontally through acceptable lanes.
- `aimAnchor` converts a slot into the card and edge used for the visual line.
- `aimToChange` suppresses no-op moves and returns `afterTicketId` and `beforeTicketId`.
- `resolveBoardDrop` applies the same conversion used by the preview and keyboard path to a pointer drop.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Board as "Board"
    participant Aim as "Aim Resolver"
    participant Host as "Host Application"

    User->>Board: Drag, drop, or lift with keyboard
    Board->>Aim: Resolve target or arrow-key slot
    Aim-->>Board: BoardAim and visual anchor
    Board->>Aim: Convert aim to BoardChange
    Aim-->>Board: Change or no-op
    Board->>Host: onChange(change)
    Host-->>Board: Updated columns
```

## Pointer Drag And Drop

Pointer dragging uses Atlassian Pragmatic Drag and Drop.

### Drag Sources

Each active `TicketCard` registers as a draggable source with ticket and column identity. The native drag preview is a cloned card DOM node, preserving the visible card footprint, assignee area, and styling. The clone is sized to the source card and keeps the pointer's original grab offset.

The source card remains in place with reduced opacity while it is carried. The board does not reorder cards on every pointer movement. Instead, it draws a two-pixel insertion line at the resolved slot. This avoids repeated list re-layout, card remounting, and expensive card-body renders.

### Drop Targets

Cards and lanes both participate in target resolution:

- A card target reports the closest top or bottom edge.
- A lane target handles gaps, empty lanes, and positions where no card target is directly under the pointer.
- The lane uses the nearest card and attaches the closest edge so lane and card targets describe the same slot.
- A collapsed or touch-mode lane does not accept drops.
- `dropDisabled` and `allowedFromColumns` are enforced on both lane and card targets.

Only the board's lanes are drop targets. Releasing over unrelated page areas produces no change and cancels the drag.

### Auto-Scroll

The board registers horizontal auto-scroll for the board track and page-level scrolling for the relevant scroll parent. Each expanded lane registers its own vertical auto-scroll. Touch mode registers neither because it has no drag interaction.

### Landing Animation

After a valid drop, the board immediately derives a pending view and reports the change. A portal-mounted `TicketCardView` then glides from the release point to the destination card position for `160ms`. The real destination card is temporarily hidden during the glide and becomes visible when the animation completes.

If the destination is outside the visible lane bounds, the animation is skipped rather than allowing the preview to be clipped or appear to jump.

## Keyboard Movement And Accessibility

On the drag board, a focused card can be lifted with the Space key. Once lifted:

- Arrow Up and Arrow Down move through insertion slots.
- Arrow Left and Arrow Right move between lanes, skipping lanes that reject the ticket.
- Space or Enter commits the move.
- Escape cancels the move.

Arrow keys do not write to the host individually. The board keeps the lifted ticket and aim locally, announces the current lane and position through an `aria-live` region, and emits one `BoardChange` only when the user drops.

The keyboard path uses the same aim, anchor, and change functions as pointer dragging. This keeps the drawn insertion line, the eventual change, and the no-op behavior consistent across input methods.

## Touch And Hydration Behavior

The board uses `DRAG_AND_DROP_MEDIA_QUERY` rather than checking only screen width or only touch support. The query accounts for pointer capability, hover capability, and viewport width, which avoids treating hybrid devices as purely touch or purely pointer devices.

Touch mode provides the same lanes, headers, collapse-independent content, loading behavior, and pagination, but uses a swipeable full-height lane pager and no drag affordances. Empty lanes explain that a ticket arrives through a status change rather than suggesting a drag action.

During server rendering and the initial hydration render, `BoardShell` paints inert lanes. This prevents the wrong interaction subtree from registering effects before the media query is known and avoids an empty first paint.

## Optimistic Synchronization

The board reports a change before the host's updated columns necessarily arrive. `PendingMove` bridges that asynchronous gap.

`applyPendingMove` removes the ticket from its source lane and inserts it after the requested ticket in the destination lane. Untouched column objects retain their identity, helping memoized columns avoid unnecessary renders.

`hasMoveSettled` determines when the host data has caught up:

- For a cross-lane move, the ticket must be present in the destination lane and absent from the source lane. The exact destination index is left to the host, allowing server-side sorting.
- For an in-lane reorder, the ticket must have the requested predecessor.
- If the host never reflects the change, the board stops showing the pending view after `2000ms` and returns to the host's data.

This model avoids both a disappearing card between the drop and server response and a visible snap back when unrelated updates produce a new columns array.

## Pagination And Loading States

Each column can independently describe its loading state:

- `isLoading` renders a page of ticket skeletons.
- `isLoadingMore` appends one skeleton while the next page is read.
- `hasMore` enables an intersection sentinel at the bottom of the lane.
- `pageSize` controls the initial skeleton count and defaults to `20` through `BOARD_COLUMN_PAGE_SIZE`.
- `onLoadMore` receives the column identifier.
- `loadMoreRootMargin` controls how early the sentinel requests another page.

The loading observer is rooted in the lane's own scroll container, so pagination remains independent across columns.

## Scroll Stability

`useLaneScrollAnchor` keeps a scrolled lane visually stable when tickets are inserted above the viewport. It records each card's `offsetTop`, identifies the card at the top of the viewport, and adjusts `scrollTop` by that card's positional drift after the ticket list changes.

The lane disables browser scroll anchoring with `overflow-anchor: none` to avoid double correction. At `scrollTop === 0`, the hook deliberately does not compensate, allowing newly arrived tickets to become visible at the top of the lane.

## Collapse State

`useBoardCollapse` supports two modes:

- With `collapseStorageKey`, collapsed lane state is persisted in local storage.
- Without a key, state is held in memory and initialized from `initialCollapsed`.

The hook exposes stable `toggle` and `setCollapsed` callbacks. This is important during drag-heavy interaction because changing callback identity can invalidate memoization across every lane.

## TypeScript Contracts

### BoardTicket

`BoardTicket` is the display model for a card. Required fields are `id`, `title`, `ticketNumber`, and `status`. Optional fields cover device and organization context, priority, assignees, tags, creation time, new-message state, pending approval, escalation, live activity, and owning AI agent.

`BoardTicketActivity` supports one mutually exclusive activity kind: `ai-working`, `user-typing`, `waiting-external`, or `stale`. A consumer can provide a computed label, which is particularly useful for stale-duration text.

### BoardColumnDef

`BoardColumnDef` describes a lane with an identifier, display label, color, ticket list, and optional pagination and interaction controls. Important controls include:

- `statusKey` for canonical status styling when the lane identifier is custom.
- `tooltip` for status descriptions.
- `system` for system-lane styling and adjacent-lane joining.
- `dropDisabled` and `dragDisabled` for movement restrictions.
- `allowedFromColumns` for source-lane restrictions.
- `archivable` for the archive action.

### BoardChange

A successful movement emits:

```typescript
interface BoardChange {
  ticketId: string;
  fromColumnId: string;
  toColumnId: string;
  afterTicketId: string | null;
  beforeTicketId: string | null;
}
```

`afterTicketId` and `beforeTicketId` describe the insertion slot from both sides. The host can use either representation according to its ordering API.

### Status Helpers

`columnFromTicketStatus` creates a lane from a canonical status and applies default labels and colors. `groupTicketsByStatus` buckets tickets into requested statuses and canonicalizes whitespace, casing, and the legacy `ACTION_REQUIRED` value to `TECH_REQUIRED`. Unknown statuses are not placed into canonical buckets.

## Host Integration Model

A host typically performs the following steps:

1. Convert API ticket records into `BoardTicket` values.
2. Create ordered `BoardColumnDef` values, either directly or with status helpers.
3. Render `Board` with stable callbacks.
4. Persist `BoardChange` from `onChange`.
5. Refresh or update the supplied columns after persistence.
6. Supply optional callbacks for pagination, ticket creation, archiving, assignment, and approval actions.

The board does not prescribe the persistence protocol. A host may translate a change into a status mutation, an ordering mutation, or a combined command.

## Performance Characteristics

The implementation is designed to keep pointer movement inexpensive:

- The board-level drag monitor is registered once.
- Current columns and callbacks are read through refs by event handlers.
- Pointer aim updates are ignored when they describe the same visible slot.
- Columns are memoized and untouched column objects are preserved during optimistic moves.
- Ticket cards are memoized.
- The expensive card body is memoized separately from the thin drag wrapper.
- Dragging draws an insertion line instead of opening a full card-sized gap.
- Touch mode avoids all drag-and-drop registrations.

Consumers should pass stable `renderAssignSlot`, `onApprove`, and `onReject` callbacks to retain these benefits.

## Failure And Boundary Behavior

The board intentionally treats several cases as no-ops or safe fallbacks:

- A target with an unknown column resolves to no aim.
- A drop outside the board emits no change.
- Dropping a card back into its original slot emits no change.
- A missing destination ticket during optimistic insertion causes insertion at the end of the destination lane.
- A missing ticket or missing destination lane leaves the supplied columns unchanged.
- A host that never confirms a move is overridden by the pending timeout.
- An off-screen landing target skips the glide and shows the settled card directly.
- Touch mode does not expose drag instructions or register native drag behavior.

## Source Module Map

The Features Board implementation is organized around these source responsibilities:

| Source Area | Responsibility |
| --- | --- |
| `board.tsx` | Public board, input-mode selection, drag monitor, keyboard movement, optimistic view, and landing animation |
| `board-column.tsx` | Lane layout, drop target, pagination observer, vertical scrolling, and card list |
| `board-column-header.tsx` | Status label, count, tooltip, collapse, archive, and add actions |
| `ticket-card.tsx` | Ticket presentation, draggable card, card target, insertion line, and skeleton |
| `board-ticket-approval.tsx` | Inline approval expansion and approval callbacks |
| `types.ts` | Ticket, lane, approval, activity, and change contracts plus status helpers |
| `aim.ts` | Canonical slot arithmetic for pointer and keyboard movement |
| `drop-aim.ts` | Board-wide drop preview context and aim equality |
| `resolve-drop.ts` | Conversion of a resolved target into a board change |
| `pending-move.ts` | Optimistic move application, settlement detection, and landing-card context |
| `use-board-collapse.ts` | Persistent or in-memory collapsed-lane state |
| `use-lane-scroll-anchor.ts` | Manual scroll anchoring across list changes |

## Summary

Features Board is a host-controlled, input-adaptive ticket workflow surface. Its central design decision is to represent every movement as one canonical insertion aim. Pointer targets, keyboard navigation, visual previews, optimistic rendering, and emitted changes all derive from that representation, keeping the board predictable while avoiding unnecessary layout work. The result is a reusable component that behaves consistently across pointer, keyboard, touch, server-rendered, paginated, and asynchronously updated environments.
