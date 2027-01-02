# Notification State And Surfaces

The Notification State And Surfaces module provides the client-side notification model, state container, notification drawer, and transient popup surface used by the OpenFrame frontend. It separates notification lifecycle state from presentation so host applications can supply initial data, persist state changes, paginate history, and replace the default tile renderer without reimplementing the interaction model.

The module is composed of four supplied areas:

- **Notification types and approval metadata** define notification records, insertion inputs, renderer hooks, approval detection, and conversion to chat approval data.
- **Notifications context** owns the reducer-backed collection and exposes mutation, visibility, persistence, pagination, and rendering APIs.
- **Notification drawer** presents unread notifications in an in-layout drawer or a viewport drawer, with settings, loading, empty-state, and history controls.
- **Notification popups** presents recent unread notifications as temporary, accessible overlays.

## Responsibilities

Notification State And Surfaces is responsible for:

1. Maintaining a bounded, ordered notification collection.
2. Preserving local read and settled state when records are merged or refreshed.
3. Exposing synchronous local updates with optional host callbacks for server persistence.
4. Rendering notifications through either the default tile or a host-provided renderer.
5. Coordinating the drawer and popup surfaces through shared context state.
6. Identifying approval-request notifications and translating their metadata into chat approval batches.
7. Supporting incremental drawer loading through an intersection observer.
8. Managing in-app popup preferences and the optional browser desktop-notification preference.

It does not provide a backend notification transport, notification persistence implementation, or a history-page implementation. Those concerns are supplied by the host through provider props and callback functions.

## Architecture Overview

The provider is the state boundary. Both visual surfaces consume it optionally, which allows them to render nothing when mounted outside a provider. The provider does not know how a notification arrived or where it is persisted; it only dispatches local reducer actions and invokes optional host callbacks.

```mermaid
flowchart TD
    Host["Host Application"] --> Provider["NotificationsProvider"]
    Provider --> State["Reducer State"]
    Provider --> Context["Notifications Context"]
    Context --> Drawer["Notification Drawer"]
    Context --> Popups["Notification Popups"]
    Context --> Tile["Default Notification Tile"]
    Context --> Custom["Custom Tile Renderer"]
    Provider --> Persistence["Optional Persistence Callbacks"]
    Provider --> Pagination["Optional Pagination Callback"]
    Types["Notification Types and Approval Mapping"] --> Provider
    Types --> Tile
```

### Component Boundaries

| Area | Primary role | Important boundary |
| --- | --- | --- |
| `types.ts` | Data contracts and approval metadata conversion | Accepts untyped host metadata and validates only the fields needed for approval rendering. |
| `notifications-context.tsx` | Collection state and actions | Performs optimistic local updates, then invokes optional persistence callbacks. |
| `notification-drawer.tsx` | Persistent unread surface | Displays unread items, settings, loading state, empty state, and history navigation. |
| `notification-popups.tsx` | Transient live surface | Filters unread and unsettled recent items and hides them when configured or when the drawer is open. |

## Notification Data Model

A `Notification` has a required identifier, title, and creation timestamp. Most visual fields are optional, allowing a host to provide only the content it needs.

| Field | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable identity used for merge, update, read, settled, and removal operations. |
| `variant` | `default`, `success`, `warning`, `error`, or `info` | General visual variant for the tile. |
| `type` | `string` | Optional uppercase-style kind label for the tile header. |
| `icon` | `ReactNode` | Custom header icon. |
| `imageUrl` | `string` | Header image URL. Consumers are expected to proxy external avatar URLs when necessary. |
| `title` | `ReactNode` | Main notification title. |
| `description` | `ReactNode` | Optional supporting content. |
| `createdAt` | `number` | Creation time in milliseconds since the epoch. |
| `read` | `boolean` | Whether the notification has been completed by the user. |
| `settled` | `boolean` | Whether the live-surface handling for the notification has completed. |
| `severity` | `NotificationSeverity` | Notification severity imported from the shared notification utilities. |
| `category` | `string` | Optional host-defined category. |
| `meta` | `Record<string, unknown>` | Host-defined facts. `notificationType` is interpreted by this module for approval requests. |
| `onClick` | `() => void` | Optional notification-specific action. |

`AddNotificationInput` makes `id`, `createdAt`, `read`, and `settled` optional for insertion. The provider supplies an identifier and timestamp when they are omitted and defaults new notifications to unread.

## Approval Notification Metadata

Approval requests are represented as ordinary notifications whose `meta.notificationType` is one of two recognized backend values:

- `TICKET_APPROVAL_REQUEST`
- `MINGO_APPROVAL_REQUEST`

`isApprovalNotificationType` performs the narrow type check. `isApprovalNotification` applies that check to a complete notification. `getApprovalMeta` then verifies that the approval request identifier is a string and that `toolCalls` is an array before returning normalized metadata. Invalid or incomplete approval metadata returns `null` rather than throwing.

Each approval tool call can carry:

- An optional execution request identifier.
- A tool name, title, explanation, and type.
- An approval requirement and approval type.
- Tool-call arguments.
- An opaque policy review value that is normalized by `policyReviewField`.

`resolutionToStatus` maps backend resolution values to chat approval statuses. `APPROVED`, `REJECTED`, and `CANCELLED` map directly; missing, unknown, or non-string values remain `PENDING`.

`approvalMetaToBatchData` converts the notification payload into an `ApprovalBatchData` structure. If a tool execution identifier is absent, it creates a deterministic fallback using the approval request identifier and the tool-call index. Optional string fields are converted to `undefined` where appropriate, and absent nullable values remain `null` for the fields that preserve nullability.

```mermaid
flowchart LR
    Notification["Notification with meta"] --> TypeCheck["Check notificationType"]
    TypeCheck -->|"Approval type"| ReadMeta["Read approvalRequestId and toolCalls"]
    TypeCheck -->|"Other type"| Standard["Standard notification handling"]
    ReadMeta -->|"Malformed"| Ignore["Return null"]
    ReadMeta -->|"Valid"| Resolution["Map resolution to status"]
    ReadMeta --> Batch["Build ApprovalBatchData"]
    Batch --> Chat["Chat Approval Surface"]
```

## Context State And Actions

`NotificationsProvider` stores four pieces of local state:

- The reducer-managed `notifications` array.
- `isOpen`, which controls drawer visibility.
- `showPopups`, which controls in-app transient popups.
- `showDesktopPopups`, which represents the host-managed OS-level preference when desktop notifications are configured.

The derived `unreadCount` counts notifications with `read` unset or false. It does not exclude settled notifications because settled items remain unread until the user completes them.

### Collection Operations

| Operation | Behavior |
| --- | --- |
| `addNotification` | Creates or merges an item, then places it at the front. A new collection is trimmed to `maxNotifications`. |
| `upsertNotification` | Merges an existing item in place or inserts a new item at the front. |
| `setNotifications` | Replaces the collection while preserving existing `read` and `settled` flags for matching identifiers. |
| `markRead` | Sets one item to `read: true` and invokes `onMarkRead`. |
| `markAllRead` | Sets every item to read and invokes `onMarkAllRead`. |
| `markSettled` | Sets one item to `settled: true` if it was not already settled and invokes `onMarkSettled`. |
| `remove` | Removes one item and invokes `onRemove`. |
| `clear` | Removes all local items without a persistence callback. |
| `open`, `close`, `toggle` | Control drawer visibility. |

All persistence callbacks are invoked after the corresponding local dispatch. They may return a promise, but the provider deliberately does not await or roll back the local state. This gives the surfaces optimistic behavior and leaves error handling to the host.

### Merge Semantics

The merge behavior is intentionally monotonic for lifecycle flags:

- Defined incoming fields replace defined existing fields.
- `read` remains true if either the incoming or existing item is read.
- `settled` remains true if either the incoming or existing item is settled.

This prevents a server refresh or duplicate event from accidentally making a completed notification unread or live again.

```mermaid
flowchart TD
    Incoming["Incoming notification"] --> Existing{{"Matching id exists?"}}
    Existing -->|"No"| Insert["Insert at collection front"]
    Existing -->|"Yes"| Merge["Merge defined fields"]
    Merge --> PreserveRead["Preserve read when either value is true"]
    PreserveRead --> PreserveSettled["Preserve settled when either value is true"]
    PreserveSettled --> Update["Update existing position"]
    Insert --> Limit["Apply maxNotifications"]
    Update --> Done["Updated collection"]
    Limit --> Done
```

## Drawer Surface

`NotificationDrawer` consumes the optional notification context. Without a provider it returns no output, making the component safe to include in shared layouts and isolated stories.

When an `AppLayout` drawer container is available, the drawer renders in-layout and covers the main content area while leaving the header and sidebar interactive. Outside that layout it falls back to the viewport drawer. On smaller screens the drawer becomes full-width; on larger screens it uses a fixed width.

The drawer includes:

- A `New Notifications` title.
- A `Mark All Complete` action, disabled when there are no unread notifications.
- An in-app popup setting.
- An optional desktop-notification setting.
- An unread notification list.
- An empty state when no unread items remain.
- Loading skeletons during pagination.
- A sentinel-driven load-more mechanism.
- A split history button for in-app navigation and opening a configured history destination in a new tab.

Only unread notifications are passed to the drawer list. Each item uses the custom `renderTile` callback when present and otherwise uses the default `NotificationTile`. The callback receives `onComplete`, `onSettle`, and the configured live duration, so a custom tile can participate in the same lifecycle.

### Drawer Pagination

If `onLoadMore` exists, `hasMore` is true, and a load is not already in progress, the drawer observes a small sentinel at the bottom of its scroll container. When the sentinel enters the configured root margin, it invokes the latest load callback. The callback is kept in a ref so the observer does not call a stale function between renders.

The default root margin is `200px`, allowing the host to start loading before the user reaches the end. If pagination is omitted, no sentinel is rendered.

### Drawer Settings

The in-app setting directly updates `showPopups` and invokes `onShowPopupsChange` when supplied.

The desktop setting is shown only when the host provides `onShowDesktopPopupsChange` and the browser reports notification support. Enabling it requests browser permission first. The preference is committed only when permission is granted. A denied permission disables the switch and directs the user to browser settings. Unsupported environments, including server rendering and unsupported mobile browser cases handled by `useNotificationPermission`, hide the row.

## Popup Surface

`NotificationPopups` renders a fixed, pointer-enabled overlay with `aria-live="polite"`. It is also safe outside a provider and returns no output when no context is available.

The popup list is computed from notifications that are:

- Unread.
- Not settled.
- Newer than `liveDurationMs`.
- Within the first `maxVisible` items.

The default live duration is 4,000 milliseconds and the default maximum is four items. Position can be selected from the four corners. Bottom positions reverse the flex direction so newer items appear at the visually appropriate end.

When `hideWhenDrawerOpen` is true, opening the drawer suppresses the popup surface. Notifications that arrive while the drawer is open are excluded from later popup display because their age is evaluated against their original `createdAt`; they do not appear as delayed popups after the drawer closes.

The popup container updates its clock only while at least one unread, unsettled notification could age out. This avoids maintaining an interval while the popup surface is idle.

### Popup Activation

A popup can be activated by clicking its body or by pressing Enter or Space when the body has focus. Nested buttons are excluded so tile-level controls retain their own behavior.

- If the notification has `onClick`, the callback runs, the item is marked read, and the item is settled.
- Otherwise, the drawer opens and the item is marked settled. It remains unread for the drawer until the user completes it.

This distinction lets an actionable notification finish immediately while a general notification moves the user to the persistent list.

```mermaid
sequenceDiagram
    participant Source as Notification Source
    participant Provider as Notifications Provider
    participant Popup as Notification Popups
    participant Drawer as Notification Drawer
    participant Host as Host Persistence

    Source->>Provider: addNotification or upsertNotification
    Provider->>Popup: Publish unread and unsettled item
    Popup->>Popup: Filter by age, visibility, and maxVisible
    alt User activates notification with onClick
        Popup->>Host: Invoke notification action
        Popup->>Provider: markRead and markSettled
        Provider->>Host: Invoke persistence callbacks
    else User activates notification without onClick
        Popup->>Provider: open and markSettled
        Provider->>Drawer: Show item in unread list
        Drawer->>Provider: markRead when completed
        Provider->>Host: Invoke persistence callback
    end
```

## Lifecycle And Surface State

The same notification can have independent read and settled states:

- **Unread and unsettled:** eligible for the popup surface and shown in the drawer.
- **Unread and settled:** no longer eligible for popups, but remains in the drawer until completed.
- **Read and unsettled:** excluded from popups because it is read; possible after external state injection.
- **Read and settled:** completed in both lifecycle dimensions.

The reducer never automatically marks a notification read merely because it was displayed. Popup activation marks it settled, while completion controls mark it read. This keeps transient presentation separate from user completion.

```mermaid
stateDiagram-v2
    [*] --> UnreadUnsettled
    UnreadUnsettled --> UnreadSettled: Popup activation or settle action
    UnreadUnsettled --> ReadUnsettled: Complete action
    UnreadSettled --> ReadSettled: Complete action
    ReadUnsettled --> ReadSettled: Settle action
    ReadUnsettled --> UnreadUnsettled: External refresh cannot clear read
    ReadSettled --> ReadSettled: Merge or refresh
```

## Host Integration Contract

A host typically supplies the provider near the application layout and mounts the drawer and popup surfaces beneath it. The host owns transport and persistence.

```typescript
<NotificationsProvider
  initialNotifications={initialNotifications}
  maxNotifications={50}
  defaultShowPopups={true}
  onShowPopupsChange={savePopupPreference}
  actions={{
    onMarkRead: persistRead,
    onMarkAllRead: persistAllRead,
    onMarkSettled: persistSettled,
    onRemove: persistRemoval,
  }}
  hasMore={hasMore}
  isLoadingMore={isLoadingMore}
  onLoadMore={loadNextPage}
  historyHref={historyHref}
  renderTile={renderNotificationTile}
>
  <NotificationDrawer />
  <NotificationPopups />
  {children}
</NotificationsProvider>
```

The example is an integration shape rather than a required layout. A host may omit persistence, pagination, history, desktop notifications, or custom rendering independently.

### Recommended Event Flow

1. Receive or construct a notification in the host transport layer.
2. Call `addNotification` for a new event or `upsertNotification` when an event updates an existing identifier.
3. Let the popup surface show eligible live items.
4. Let the user activate or complete the item.
5. Persist read, settled, all-read, or removal changes through the provider callbacks.
6. Use `setNotifications` for a server refresh; matching local lifecycle flags are preserved.

## Accessibility And Interaction Notes

- The popup region uses a polite live region so new content can be announced without interrupting the user.
- Popup bodies expose keyboard activation through `Enter` and Space.
- Popup bodies use a `role="button"` wrapper instead of nesting a full button around tile controls.
- Drawer controls use accessible labels and descriptions for notification settings.
- The loading region announces additional notification loading while keeping skeletons in the list layout.
- The drawer's history action has a separate label for opening history in a new tab.
- Browser permission denial is represented as a disabled desktop-notification switch rather than repeatedly requesting permission.

## Operational Considerations

### Ordering And Capacity

New records are generally placed at the front of the bounded collection. `maxNotifications` defaults to 50 and applies when adding or upserting new identifiers. A direct `setNotifications` call accepts the supplied list as-is, so hosts should apply their own size limit before replacing state if they use that path for large datasets.

### Duplicate Events

Use stable identifiers for event deduplication. `addNotification` merges an existing identifier and moves it to the front, while `upsertNotification` merges an existing identifier without changing its position. Both preserve read and settled flags.

### Persistence Failures

Persistence callbacks are fire-and-forget from the provider's perspective. A failed callback does not restore the previous local state. Hosts that need retry, rollback, or error messaging should implement those policies around the callbacks and use `setNotifications` or another explicit operation to reconcile state.

### Rendering Overrides

A custom tile renderer is shared by the drawer and popup surfaces. It should use the supplied completion and settlement helpers rather than maintaining an independent lifecycle. Returning `undefined` delegates to the default tile; returning a node replaces it for that notification.

### Approval Metadata Safety

Approval metadata is stored as `Record<string, unknown>` because it crosses a host/backend boundary. Consumers should use `getApprovalMeta` rather than casting `notification.meta` directly. The helper rejects missing identifiers and non-array tool-call payloads, while the conversion function supplies safe defaults for optional tool-call fields.

## Summary

Notification State And Surfaces establishes a single optimistic notification state model and exposes two coordinated presentation surfaces. The drawer is the durable unread workspace, while popups provide short-lived attention cues. Read and settled flags deliberately represent different lifecycle dimensions, host callbacks provide persistence integration, and approval metadata bridges backend approval notifications into the chat approval model without coupling the notification surfaces to a specific transport or history implementation.
