# Chat Mingo And Onboarding

## Overview

The Chat Mingo And Onboarding module provides the reusable React presentation layer for Mingo conversations in `openframe-frontend-core`. It covers the current-chat rail, grouped history, archived sessions, chat header controls, dialog action modals, onboarding command cards, record-oriented information cards, and the animated activity edge used while Mingo is working.

The module is intentionally host-driven. It does not fetch dialogs, mutate server state, decide route shapes, or own authentication. Hosts provide dialog data, pagination state, ownership scope, search state, and callbacks. The components translate that state into accessible list rows, menus, loading forms, empty states, and confirmation flows.

## Detailed Documentation

- [Chat Navigation And History](chat_navigation_and_history.md) covers rails, grouped history, archives, shared list semantics, loading states, and pagination.
- [Chat Controls And Cards](chat_controls_and_cards.md) covers headers, dialog modals, information cards, onboarding cards, and the edge-light overlay.

## Responsibilities

- Render current and archived Mingo dialogs.
- Group dialogs by the viewer's local calendar day.
- Provide cursor-pagination triggers through `IntersectionObserver` or an explicit “Show more” button.
- Represent loading, empty, search-no-match, and retryable error states without layout flashes.
- Expose chat-level actions such as rename, archive, restore, compact memory, and copy link through callbacks.
- Provide rail and sidebar variants for different host layouts.
- Render onboarding or slash-command suggestions with optional action chips.
- Render linked Mingo record cards with media, status, navigation, and contextual actions.
- Provide responsive header controls and a non-interactive edge-light visual effect.

## Architecture Overview

The module is a UI boundary between host-owned chat state and shared OpenFrame UI primitives. The host supplies data and callbacks, list components normalize display behavior, and shared controls provide buttons, menus, modals, avatars, skeletons, and loading scopes.

```mermaid
flowchart TD
    HostState["Host chat state and callbacks"] --> ListShells["Mingo rail and history shells"]
    HostState --> Header["Mingo chat header"]
    HostState --> DialogModals["Rename, archive, and restore modals"]
    ListShells --> History["Grouped chat history"]
    ListShells --> Archive["Archived chat list"]
    History --> SharedList["Shared status and pagination helpers"]
    Archive --> SharedList
    History --> DialogRows["Selectable dialog rows"]
    ListShells --> DialogRows
    DialogRows --> DialogModals
    HostCommands["Host-provided commands"] --> Onboarding["Mingo onboarding cards"]
    ChatRecords["Chat record data"] --> InfoCard["Mingo information cards"]
    SharedUI["OpenFrame UI primitives"] --> ListShells
    SharedUI --> Header
    SharedUI --> DialogModals
    SharedUI --> Onboarding
    SharedUI --> InfoCard
```

## Component Families

### Chat Navigation and History

`MingoChatRail` is the primary composition point for Mingo navigation. Its default `rail` variant renders the Mingo mark, start-chat and archive actions, pinned commands, scope/search controls, and current-chat rows. Its `section` variant delegates to the host sidebar's `MingoChatHistorySection`, allowing the same list contract to appear inside a broader navigation surface.

`MingoHistoryRail` is the split-layout history column. It keeps “Start New Chat” visible in every state, optionally exposes the “My Chats / All Chats” selector, and chooses between `MingoChatHistory`, an empty state, and a retryable error state.

`MingoChatHistory` renders dialogs grouped into Today, Yesterday, and Older sections. It owns the scroll region, edge fades, active-row treatment, unread counts, row action menus, loading skeleton, search-no-match state, and either sentinel-based or button-based pagination. The default loading page is `CHAT_HISTORY_PAGE_SIZE`, which is 20 rows unless the host supplies another page size.

`MingoArchiveList` is a smaller archive-specific list. It renders archived titles, relative activity time, owner avatars, loading rows, an empty state, and an intersection sentinel for additional pages.

```mermaid
flowchart LR
    Rail["Mingo chat rail"] --> Current["Current chat rows"]
    Rail --> ArchiveEntry["Archive entry"]
    HistoryRail["Mingo history rail"] --> History["Mingo chat history"]
    History --> Grouping["Today, Yesterday, Older"]
    History --> Search["Server-side search result state"]
    History --> Pagination["Scroll or Show more"]
    ArchiveEntry --> Archive["Mingo archive list"]
    Current --> DialogActions["Rename, archive, copy, compact"]
```

### Shared List Semantics

`MingoChatListProps` is the shared contract used by the rail and sidebar section. It keeps data ownership outside the presentation layer:

- `dialogs` are already supplied in newest-first order.
- `activeDialogId` controls selection styling.
- `statusOf` can provide working, unread, or approval status.
- If no explicit status is supplied, an unread message count produces the unread status.
- `scope` and `onScopeChange` expose current-user versus tenant-wide views.
- `searchQuery` and `onSearchChange` describe server-side search; the list does not filter locally.
- `loadError` and `onRetry` control the no-cache failure state.
- `ownedByOther` takes precedence over the fallback comparison of `dialog.owner.id` and `currentUserId`.

`dialogOwnedByOther` deliberately treats unknown ownership as the viewer's own chat. This avoids exposing another user's initials based on incomplete metadata. `mingoDialogStatusOf` centralizes the status fallback so all list variants display consistent semantics.

`useLoadMoreSentinel` observes a 1-pixel sentinel near the end of a list. It prevents overlapping requests while a page is loading and re-arms after the item count changes. Its look-ahead margin starts loading roughly 600 pixels before the end, which supports nested scrolling containers as well as viewport scrolling.

### Day Grouping

`DialogDayGroup` describes a stable display group with a key, localized label, and ordered items. `dialogTimestamp` accepts either a date string or a `Date`, returning `null` for missing or unparseable values.

`groupDialogsByDay` uses local calendar arithmetic rather than fixed 24-hour offsets. This keeps Today and Yesterday correct across daylight-saving transitions. Future timestamps count as Today, and dialogs without valid timestamps are placed last under Older. The history component uses the same display policy for its three visible sections.

### Header and Panel Controls

`MingoChatHeader` supports two high-level variants:

- `panel` is used above a closable chat panel. It can show the list toggle, owner subtitle/avatar, action menu, collapse control, and close control.
- `page` is used when the chat is the page itself. It omits panel-only list, collapse, and close controls and can show title metadata.

The page variant also supports a `column` look for squeezed work-area layouts. In that look, title truncation, avatar placement, sticky header behavior, and host-supplied action cells are coordinated with the work-area squeeze primitives. Rename mode replaces the title with `ChatHeaderRenameField`; submit and cancel remain host callbacks.

`MingoEdgeLight` is a purely visual overlay. It is absolutely positioned over a relative host, ignores pointer events, and delegates the animated accent arc to the `mingo-edge-frame` and `mingo-edge` styles. Reduced-motion behavior is supplied by the stylesheet rather than JavaScript.

### Dialog Action Modals

`ChatDialogModals` composes the three dialog-action modals and is designed to pair with a host dialog manager:

- `RenameChatModal` seeds its input whenever the modal opens or the target changes, trims the submitted value, and prevents saving an empty name.
- `ArchiveChatModal` confirms that the chat will be hidden from current chats.
- `UnarchiveChatModal` confirms that the chat will return to current chats.

The composite receives nullable targets. A `null` target closes its corresponding modal, while the host remains responsible for the mutation and for clearing the target after completion.

```mermaid
sequenceDiagram
    participant User
    participant Row as "Chat row"
    participant Host as "Host dialog manager"
    participant Modal as "Dialog modal"
    participant API as "Host mutation layer"

    User->>Row: Open row actions
    Row->>Host: Request rename or archive
    Host->>Modal: Set target and open modal
    User->>Modal: Confirm action
    Modal->>Host: Submit trimmed name or confirmation
    Host->>API: Perform mutation
    API-->>Host: Return updated dialog state
    Host-->>Row: Refresh list data
```

### Onboarding and Command Cards

`MingoOnboardingCard` represents one onboarding or slash-command suggestion in an empty-state command list. It supports an icon, title, slash-command label, description, a row of independent action chips, or one card-level click target.

The interaction contract is intentionally exclusive:

- When `actions` is non-empty, the card is static and each action button owns its click event.
- When `actions` is absent or empty and `onClick` is provided, the whole card becomes a row-style button.
- During loading, the same card geometry becomes a skeleton. Known actions remain present but inert; when actions are not yet known, three representative chip skeletons are drawn.

This preserves stable layout while command metadata arrives and avoids nesting multiple interactive controls inside a single card button.

### Information Cards

`MingoInfoCard` renders a linked or actionable record reference inside chat content. It supports:

- A leading image with initials fallback, or a leading icon.
- A title and optional description with truncation.
- An optional status tag.
- A navigation anchor or button-like content region.
- An overflow menu or a host-provided contextual action such as Detach.
- A span-only structure suitable for inline placement inside a chat paragraph.

`MingoInfoCardActionProvider` supplies one contextual trailing action without coupling the card to a particular record type. When that action exists, it takes precedence over the overflow menu. Loading uses a geometry-matched skeleton and respects the shared loading scope.

## State and Data Flow

The components are controlled views. A typical host flow is:

1. Load a page of dialog records and pass them as `dialogs`.
2. Pass the active dialog identifier and an `onSelectDialog` callback.
3. Provide `hasMore`, `isLoadingMore`, and `onLoadMore` for cursor pagination.
4. Provide `isLoadingHistory` for the first-page skeleton and `loadError` for a no-cache failure.
5. Provide action callbacks only for operations the host supports; absent callbacks remove the corresponding menu entries.
6. Open `ChatDialogModals` with a nullable target and perform the confirmed mutation in the host.
7. Replace or append dialog data after the server responds.

```mermaid
flowchart TD
    Load["Load dialog page"] --> Loading["First-page loading"]
    Loading --> Loaded["Render dialogs"]
    Loaded --> Observe["Observe list sentinel"]
    Observe --> More{{"More pages?"}}
    More -->|"Yes"| Request["Request next cursor page"]
    Request --> Append["Append or replace host data"]
    Append --> Loaded
    More -->|"No"| Stable["Keep current list"]
    Loaded --> Action["User selects row action"]
    Action --> Modal["Open confirmation or rename modal"]
    Modal --> Mutation["Host performs mutation"]
    Mutation --> Refresh["Refresh dialog data"]
    Refresh --> Loaded
```

## Loading, Empty, and Error Behavior

The module uses `useLoadingScope` as a global loading override. A component-specific loading prop and the loading scope are combined so a parent can force consistent skeletons across a composite surface.

- Current-chat rail with no data: “No Current Chats”.
- History with an active search and no groups: “No Chats Found”.
- Archive with no data: “No Archived Chats”.
- First page loading: one page of geometry-matched rows or cards.
- First page failure with no cached data: “Couldn’t load your chats” and an optional Try again button.
- Incremental page loading: existing rows remain visible while the host loads more data.

A host should not use an empty state to represent an unresolved first request. Pass the first-page loading flag so the list does not flash an empty message before data arrives.

## Accessibility and Interaction Contracts

- List regions expose labels such as Archived chats and Mingo chats.
- Dialog rows support pointer selection and Enter or Space keyboard activation where the row is rendered as an interactive region.
- Action menus use accessible trigger labels, and menu visibility is retained while portalled menu content owns focus.
- Header controls expose labels such as Show chat list, Chat actions, Collapse chat, Close, and Unarchive chat.
- Loading rows are marked as loading items and are hidden from normal row interaction.
- Decorative sentinels and the edge light are hidden from assistive technology.
- Modal save and destructive actions remain disabled or gated when their contract is not valid.

## Integration Guidance

### Provide Stable Dialog Identity

Every dialog needs a stable `id`. The list uses it for React keys, selection, pagination re-arming, and action callbacks. Do not use array indexes as dialog identifiers.

### Keep Search Server-Side

Pass the server's current search term through `searchQuery` and debounce changes before invoking `onSearchChange`. The history list intentionally does not filter `dialogs`; this keeps result counts and pagination aligned with the server.

### Match the Pagination Mode to the Host

Use `loadMore="scroll"` when the list owns a scroll region and should prefetch near its end. Use `loadMore="button"` when the host needs an explicit user action or when scrolling is not reliable. Do not combine a button mode with an independent sentinel for the same list.

### Supply Only Supported Actions

Handlers are capability declarations. If `onRequestArchive` is omitted, archive is not shown in row menus. The same pattern applies to rename, copy link, and compact memory. This lets a host reuse the same UI for different permission scopes.

### Preserve Layout Context

`MingoChatHeader` expects the host to choose `panel` or `page` according to ownership of the surrounding surface. `MingoEdgeLight` expects a relative host with the desired corner-radius class. `MingoInfoCard` should remain inline-safe when inserted into message paragraphs.

## Boundaries and Non-Responsibilities

This module does not define the chat transport, NATS connection, streaming reducer, message rendering pipeline, GraphQL history adapter, or backend mutation implementation. Those concerns belong to the surrounding chat engine, stream, message, and host application layers. These components only consume their outputs through props and callbacks.

It also does not infer tenant permissions, construct application routes, persist search state, or decide whether a dialog mutation succeeded. The host owns those decisions and should update the supplied props after a successful operation.

## Source Files

The implementation is located under [`openframe-frontend-core/src/components/chat`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/chat) in the OpenFrame OSS Library repository. The principal files are:

- [`mingo-chat-rail.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-rail.tsx) — rail and sidebar-section composition.
- [`mingo-history-rail.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-history-rail.tsx) — split-layout history column.
- [`mingo-chat-history.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-history.tsx) — grouped history, rows, loading, and pagination.
- [`mingo-archive-list.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-archive-list.tsx) — archived dialogs.
- [`mingo-chat-list-shared.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-list-shared.tsx) — shared list types, statuses, errors, and sentinel behavior.
- [`mingo-chat-day-groups.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-day-groups.ts) — timestamp parsing and local-day grouping.
- [`mingo-chat-header.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-header.tsx) — responsive chat header.
- [`mingo-chat-modals.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-chat-modals.tsx) — rename, archive, and restore dialogs.
- [`mingo-onboarding-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-onboarding-card.tsx) — onboarding and slash-command cards.
- [`mingo-info-card.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-info-card.tsx) — inline-safe record cards.
- [`mingo-edge-light.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/mingo-edge-light.tsx) — animated edge overlay.
