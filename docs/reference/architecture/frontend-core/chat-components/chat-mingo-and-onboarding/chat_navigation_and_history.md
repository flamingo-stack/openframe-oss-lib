# Chat Navigation And History

## Overview

The Chat Navigation And History module provides the reusable navigation surfaces for Mingo conversations in OpenFrame's frontend core. It presents current chats, archived chats, date-grouped history, ownership scope, search state, status indicators, row actions, loading placeholders, empty states, errors, and paginated loading.

The module is intentionally host-driven. It does not fetch dialogs, filter server results, mutate conversations, build share URLs, or open management modals. Instead, the host supplies dialog data and callbacks, while the module turns that state into accessible navigation components with consistent interaction and visual behavior.

The module is located under `openframe-frontend-core/src/components/chat/` and is part of the `frontend-core` library. Its six documented public component contracts are:

| Contract | Primary responsibility |
| --- | --- |
| `MingoChatRailProps` | Mingo's compact panel rail or a sidebar history section |
| `MingoHistoryRailProps` | Persistent history rail beside the wide chat layout |
| `MingoChatHistoryProps` | Date-grouped conversation history with row actions |
| `MingoArchiveListProps` | Archived conversation list with relative activity times |
| `MingoChatListProps` | Shared data and behavior contract for Mingo list variants |
| `DialogDayGroup` | Stable day-group representation for dialog history |

## Module Boundaries

The module has a presentational boundary around conversation navigation. The host owns the application state and supplies `DialogItem` objects. The module owns layout, grouping, loading visuals, accessibility labels, event wiring, and pagination triggers.

```mermaid
flowchart LR
    Host["Host application"] --> State["Dialog state and callbacks"]
    State --> Rail["MingoChatRail"]
    State --> HistoryRail["MingoHistoryRail"]
    State --> Archive["MingoArchiveList"]
    Rail --> Shared["Shared list helpers"]
    HistoryRail --> History["MingoChatHistory"]
    Archive --> Shared
    History --> Shared
    Shared --> Ui["Shared UI primitives"]
    Rail --> Ui
    HistoryRail --> Ui
```

### Responsibilities of the Host

The host should:

- Fetch the first and subsequent dialog pages.
- Keep dialogs ordered newest first before passing them to the history components.
- Maintain the active dialog, search term, ownership scope, loading state, and error state.
- Implement selection, new-chat, rename, archive, copy-link, compact-memory, and retry behavior.
- Decide whether pagination is scroll-triggered or button-triggered where the contract allows both.
- Supply owner information when a row should display another user's identity.

### Responsibilities of the Module

The module:

- Renders current, archived, and historical chat rows.
- Groups dialogs by the viewer's local calendar day where appropriate.
- Displays active, unread, working, approval, loading, empty, and error states.
- Exposes callback events without assuming application routes or modal implementations.
- Starts the next-page callback through an `IntersectionObserver` or a Show more button.
- Preserves stable row layout while menus and owner avatars change visibility.

## Component Architecture

`MingoChatRail` is the main composition entry point. Its default `rail` variant renders the fixed Mingo panel. Its `section` variant delegates to the host-sidebar history section, allowing the same list contract to be embedded in a broader navigation layout.

`MingoHistoryRail` is a dedicated wide-layout column. It adds a persistent Start New Chat action and an optional My Chats or All Chats selector before rendering `MingoChatHistory`.

`MingoChatHistory` is the detailed history view. It groups rows into Today, Yesterday, and Older sections, supports server-side search results, renders row action menus, and provides both infinite scroll and explicit pagination.

`MingoArchiveList` is a simpler archive surface. It renders one row per archived dialog, adds relative activity time and an owner avatar, and loads more entries when its sentinel becomes visible.

```mermaid
flowchart TD
    Rail["MingoChatRail"] --> RailPanel["Mingo chat panel"]
    Rail --> Section["Sidebar history section"]
    HistoryRail["MingoHistoryRail"] --> NewChat["Start New Chat"]
    HistoryRail --> Scope["My Chats or All Chats"]
    HistoryRail --> History["MingoChatHistory"]
    RailPanel --> CurrentRows["Current chat rows"]
    RailPanel --> ScopeMenu["Scope and search menu"]
    History --> Groups["Today, Yesterday, Older"]
    History --> RowActions["Rename, archive, link, compact"]
    Archive["MingoArchiveList"] --> ArchiveRows["Archived chat rows"]
```

## Data Model And Day Grouping

The components consume `DialogItem` values from `./types/component.types`. The supplied contracts use the following dialog properties:

- `id` identifies the row and is used when selection callbacks fire.
- `title` supplies the displayed name; missing titles become `Untitled Chat`.
- `timestamp` may be a string or a `Date`, and may be absent or invalid.
- `owner` may provide an identifier, name, and avatar URL.
- `unreadMessagesCount` drives unread status and the history badge.

`dialogTimestamp` normalizes a dialog timestamp to milliseconds. Invalid or absent values become `null`. `groupDialogsByDay` then groups by the viewer's local calendar day, preserving the order in which groups and rows first appear in the supplied list. Future timestamps are treated as Today. Untimed dialogs are placed in an `Older` group.

The detailed history component has a local grouping helper that presents the same three user-facing buckets: Today, Yesterday, and Older. The standalone day-group utility additionally exposes stable keys for individual older dates, which is useful to consumers that need one group per calendar day.

```mermaid
flowchart TD
    Dialogs["Newest-first dialogs"] --> Normalize["Normalize timestamp"]
    Normalize --> Valid{{"Timestamp valid?"}}
    Valid -->|"No"| Older["Older or undated group"]
    Valid -->|"Yes"| Today{{"Today or future?"}}
    Today -->|"Yes"| TodayGroup["Today"]
    Today -->|"No"| Yesterday{{"Yesterday?"}}
    Yesterday -->|"Yes"| YesterdayGroup["Yesterday"]
    Yesterday -->|"No"| DateGroup["Local calendar-date group"]
    TodayGroup --> Render["Render ordered groups"]
    YesterdayGroup --> Render
    DateGroup --> Render
    Older --> Render
```

Local calendar arithmetic is used for day boundaries. This avoids assuming every day is exactly 24 hours, which matters across daylight-saving transitions.

## Chat Rail Behavior

### Current Chats

The default `MingoChatRail` panel presents the Mingo mark, optional panel controls, Start New Chat, Chat Archive, pinned commands, and the current chat list. A draft title can be rendered as a selected top row before persisted dialogs are listed.

Each current-chat row can show one status glyph:

| Status | Meaning |
| --- | --- |
| `working` | Mingo is currently answering in the chat |
| `unread` | The user has an unseen reply |
| `approval` | Mingo is waiting for approval |

A supplied `statusOf` callback takes precedence. If it returns no status and the dialog has unread messages, the shared helper assigns `unread` automatically. When row actions exist, the action menu replaces the status glyph on hover or keyboard focus without changing the row's title position.

### Scope And Search

The optional `scope` contract supports `my` and `all`. The host refilters dialogs after receiving `onScopeChange`; the list does not perform that filtering itself. Search is also server-side. `onSearchChange` receives the debounced input, while `searchQuery` controls the current value and empty-state wording.

The rail keeps search open state controllable. A host can provide `searchOpen` and `onSearchOpenChange`, or allow the component to manage the state. The search field is placed in the rail header, while the detailed history view receives the term and only renders the no-results state.

## History And Archive Behavior

### Detailed History

`MingoChatHistory` renders a scrollable list of bordered date groups. Each row includes:

- The active-chat treatment, including an accent fill and leading accent bar.
- An optional unread count, capped visually at `99+`.
- A truncated title with an `Untitled Chat` fallback.
- An owner avatar when owner data is available.
- Optional row actions for rename, archive, copy link, and context compaction.

The component does not perform inline editing or archive mutations. It invokes the corresponding request callback and leaves modal and server behavior to the host.

When `searchQuery` contains non-whitespace text and no groups remain, the component displays `No Chats Found` with a prompt to try another term. Without a search term, an empty history is handled by the containing rail so it can choose the correct surrounding empty state.

### Wide History Rail

`MingoHistoryRail` keeps Start New Chat visible whenever its callback is supplied, including during loading, errors, and no-chat states. The scope selector remains available for empty scope-filtered results, but is hidden when the initial load failed. A load error replaces the list with a retry block.

### Archived Chats

`MingoArchiveList` renders archived dialogs under an `Archived Chats` section. Each row shows a relative timestamp when present and an owner avatar when owner information includes a name or avatar URL. Empty archives display `No Archived Chats` and explain that archived Mingo sessions will appear there.

## Loading, Empty, And Error States

The components use a single effective loading switch: their explicit loading prop or an enclosing `LoadingScope`. This prevents a partially loaded list from flashing an empty state and makes loading behavior consistent when a parent controls a larger loading region.

Loading states are shaped like the loaded content:

- `MingoChatHistory` draws one page of rows, divided across two representative date groups.
- The rail and archive list draw one page of list-row skeletons.
- A supplied `pageSize` controls the number of skeleton rows; the history default is `CHAT_HISTORY_PAGE_SIZE`, which is `20`.
- Existing cached data is not replaced by a first-page error flag unless the host chooses to render the error state.

The shared `ChatListLoadError` component provides consistent retry wording and an optional Try again action. Empty states distinguish no current chats, no search matches, and no archived chats so users understand whether the issue is data absence, filtering, or archive state.

```mermaid
stateDiagram-v2
    [*] --> Initial
    Initial --> Loading: first page requested
    Loading --> Loaded: dialogs received
    Loading --> Error: request failed with no cached data
    Loaded --> LoadingMore: next page requested
    LoadingMore --> Loaded: page appended
    Loaded --> Empty: no dialogs
    Empty --> Loaded: dialog created or scope changed
    Loaded --> SearchEmpty: search has no matches
    SearchEmpty --> Loaded: query changed or cleared
    Error --> Loading: retry requested
```

## Pagination And Scroll Coordination

The history and current-chat lists use a one-pixel sentinel at the end of the rendered rows. `useLoadMoreSentinel` creates an `IntersectionObserver` with a 600-pixel lower look-ahead. It keeps callback references in refs so the observer does not need to be recreated for every callback identity change, and it blocks duplicate requests while `isLoadingMore` is true.

The observer is re-armed when the item count or loading state changes. This matters when a short page leaves the sentinel visible: after a page lands, the observer can request another page until the list fills or `hasMore` becomes false. The observer also supports a supplied scrolling root for nested sidebar layouts.

`MingoChatHistory` supports two modes:

- `scroll`, the default, loads when the sentinel approaches the list end.
- `button`, renders a Show more control and loads only after a click.

`MingoArchiveList` uses its own observer with a 120-pixel root margin. Both observers safely do nothing when `IntersectionObserver` is unavailable.

```mermaid
sequenceDiagram
    participant User as User
    participant List as Chat list
    participant Observer as Intersection observer
    participant Host as Host data owner
    User->>List: Scrolls toward the end
    List->>Observer: Sentinel enters look-ahead region
    Observer->>List: Intersection callback
    List->>Host: onLoadMore
    Host-->>List: Appends next dialog page
    List->>Observer: Re-arms with new item count
    Observer-->>List: Requests again if sentinel remains visible
```

## Accessibility And Interaction Details

Rows are keyboard-selectable when loaded. Enter and Space select the dialog, while loading rows are marked as hidden from interaction. Archive and history sections expose descriptive labels such as `Archived chats` and `Mingo chats`. Status glyphs include accessible labels, and action triggers identify the chat whose actions they open.

Menu triggers preserve visibility while a menu is open, even though focus moves into portalled menu content. Owner avatars remain clickable for row selection when no action menu is active. On mobile, hover-only action affordances are reduced so the row remains usable without pointer hover.

The scrollable history region also uses top and bottom edge fades as a visual indication that more content exists outside the viewport. Fade measurement is delegated to the shared scroll-fade utility rather than being duplicated in the list.

## Integration Guidance

A typical integration follows this sequence:

1. Fetch a newest-first dialog page in the host.
2. Convert the response to the shared `DialogItem` shape.
3. Render `MingoChatRail`, `MingoHistoryRail`, or `MingoArchiveList` with the page and state callbacks.
4. Update `activeDialogId` when a selection callback fires.
5. Implement rename, archive, copy-link, and compact-memory requests in host-owned UI.
6. Set `hasMore`, `isLoadingMore`, and `onLoadMore` for cursor pagination.
7. Set `loading` or `isLoadingHistory` for the first page and `loadError` for an unrecoverable initial failure.

```typescript
<MingoHistoryRail
  dialogs={dialogs}
  activeDialogId={activeDialogId}
  onSelectDialog={openDialog}
  onNewChat={startNewChat}
  searchQuery={searchQuery}
  hasMore={hasMore}
  isLoadingMore={isLoadingMore}
  onLoadMore={loadNextPage}
  isLoadingHistory={isLoadingHistory}
  loadError={loadError}
  onRetry={retryDialogs}
/>
```

The host should avoid passing a filtered client-side subset while also describing the term as server-side search. The component assumes the supplied list is authoritative for the current query and scope.

## Source Components

The implementation is distributed across these verified source files in `openframe-frontend-core`:

- `src/components/chat/mingo-chat-rail.tsx` — rail and sidebar-section composition, current-chat rows, scope and search controls.
- `src/components/chat/mingo-history-rail.tsx` — wide-layout history column and top-level empty, loading, and error selection.
- `src/components/chat/mingo-chat-history.tsx` — grouped history, row actions, skeletons, scroll fades, and pagination mode.
- `src/components/chat/mingo-archive-list.tsx` — archived rows, relative activity time, and archive pagination.
- `src/components/chat/mingo-chat-list-shared.tsx` — shared list types, status helpers, load errors, and the pagination sentinel.
- `src/components/chat/mingo-chat-day-groups.ts` — timestamp normalization and local-day grouping.

Related behavior is intentionally delegated to neighboring chat modules rather than reimplemented here. `chat-nav-sidebar` supplies common row and sidebar primitives, `chat-dialog-menu-items` defines the available row actions, `chat-list-empty-state` standardizes empty content, and shared loading, button, avatar, and scroll-fade primitives provide the surrounding interaction behavior.

## Operational Considerations

- Keep dialog ordering newest first; grouping preserves incoming order and does not sort rows.
- Treat `hasMore` and `isLoadingMore` as a coordinated pair to prevent repeated requests.
- Keep callbacks stable where practical, although the pagination hook protects observer callbacks with refs.
- Provide an explicit `pageSize` when the host's page size differs from the default 20 rows so skeletons match the expected page.
- Supply `owner.id` and `currentUserId`, or use `ownedByOther`, when the section must distinguish another user's chats.
- Preserve the host's server-side search and scope semantics; the components are display and interaction layers, not data repositories.
