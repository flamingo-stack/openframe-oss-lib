# Features Media More Notifications

The Features Media More Notifications module is a focused collection of reusable React and TypeScript primitives from OpenFrame Frontend Core. It combines media intake and gallery editing, notification state and presentation, search and social-preview metadata editing, operating-system and platform identity display, and platform-specific installation path presentation.

The module is primarily presentational and stateful at the browser edge. It does not own a backend, persistence store, upload service, notification transport, or routing system. Instead, host applications supply upload callbacks, notification persistence callbacks, navigation targets, platform records, and domain-specific renderers through typed props and provider configuration.

The source is part of the `@flamingo-stack/openframe-frontend-core` package. The package is published by OpenFrame OSS Library at version `0.0.108` in the repository ecosystem snapshot.

## Responsibilities

- Accept image and video files through a picker or drag and drop.
- Detect duplicate media by content and by existing file name.
- Upload files sequentially and expose progress and failure notices.
- Display, edit, remove, and reorder media gallery items.
- Provide an in-memory notification store with bounded retention.
- Render notifications as a drawer, transient popups, or host-defined tiles.
- Track unread and settled notification state separately.
- Support browser permission flow for desktop notifications.
- Normalize approval-request metadata into chat approval payloads.
- Edit SEO and Open Graph fields while delegating image upload and preview rendering to the host.
- Present operating-system, platform, and installation-path information with loading states.

## Architecture Overview

The module has four cooperating areas: media management, notification management, content metadata, and operational identity displays.

```mermaid
flowchart LR
    Host["Host Application"] --> Media["Media Intake and Gallery"]
    Host --> Provider["Notifications Provider"]
    Host --> Metadata["SEO and Open Graph Editor"]
    Host --> Identity["OS and Platform Displays"]
    Media --> Upload["Host Upload Callback"]
    Provider --> Drawer["Notification Drawer"]
    Provider --> Popups["Notification Popups"]
    Provider --> Tile["Default or Custom Tile"]
    Identity --> OSUtils["OS and Platform Utilities"]
    Drawer --> Layout["App Layout Drawer or Viewport Drawer"]
```

## Component Inventory

| Area | Source component | Primary responsibility |
| --- | --- | --- |
| Media | `MediaGalleryManager` | Upload, preview, edit, remove, and reorder media. |
| Media | `useMediaIntake` | Shared picker and drop-zone intake pipeline. |
| Media | `MediaUploadArea` | Upload affordance and progress or notice presentation. |
| Navigation | `MoreAboutButton` | “Learn more” action with configurable destination. |
| Notifications | `NotificationsProvider` | Notification reducer, context, preferences, and persistence hooks. |
| Notifications | `NotificationDrawer` | Unread notification list, toggles, history action, and pagination. |
| Notifications | `NotificationPopups` | Time-limited live notification overlays. |
| Notifications | Notification types | Notification variants, approval metadata, and normalization helpers. |
| Metadata | `OGEditorPreview` | SEO fields, Open Graph image slot, and preview slot. |
| Device identity | `OSTypeBadge` and `OSTypeBadgeGroup` | Normalized operating-system labels and icons. |
| Device identity | `PlatformBadge` | Branded platform chip with loading support. |
| Device filtering | `PlatformFilterComponent` | Select-all and platform-specific filter buttons. |
| Diagnostics | `PathsDisplay` | Installation paths, copy actions, and doctor commands. |

## Media Management

### Media Model

`MediaItem` is the persisted shape consumed by `MediaGalleryManager`:

- `id` optionally identifies an existing record.
- `media_type` distinguishes `image`, `video`, `screenshot`, and `demo`.
- `media_url` is the stored media reference.
- `title` and `description` provide optional descriptive content.
- `display_order` records the intended gallery order.

`MediaGalleryManagerProps` requires the current `media` array, an `onChange` callback, and an `onUpload` callback. The callback contract keeps storage outside the component: it receives a `File` and a publishable media type, then returns a URL or reference string.

### Intake Pipeline

`useMediaIntake` is the shared intake implementation used by the gallery and intended for other media-taking screens. It accepts multiple files from either a hidden file input or a drop event and uploads accepted files one at a time.

The pipeline performs these checks in order:

1. Determine whether the file is an accepted image or video.
2. Apply the configured `kinds` restriction: `image`, `video`, or `both`.
3. Compute a content key, falling back to file name and size if hashing fails.
4. Skip duplicate content within the current batch.
5. Skip a file whose normalized name matches an existing title or stored URL.
6. Upload accepted files sequentially.
7. Report each successful upload through `onUploaded`.
8. Remove each completed item from `pending`.
9. Aggregate duplicate, unsupported, and failed-file messages into `notice`.

The sequential upload behavior is intentional. It gives the host a predictable order and allows the gallery to append each returned URL without losing uploads when the parent has not rendered the previous change yet. The gallery uses `batchRef` for this in-flight aggregation and `mediaRef` for the latest committed list.

```mermaid
flowchart TD
    Pick["Picker or Drop Event"] --> Validate["Validate Media Kind"]
    Validate -->|"Unsupported"| Notice["Add Unsupported Notice"]
    Validate -->|"Accepted"| Key["Build Content Key"]
    Key --> Duplicate{{"Duplicate Content or Existing Name?"}}
    Duplicate -->|"Yes"| Skip["Skip and Report Duplicate"]
    Duplicate -->|"No"| Queue["Queue File"]
    Queue --> Upload["Upload One File"]
    Upload -->|"URL Returned"| Append["Notify Host and Append"]
    Upload -->|"Empty or Error"| Failed["Report Failed File"]
    Append --> More{{"More Files?"}}
    Failed --> More
    More -->|"Yes"| Upload
    More -->|"No"| Complete["Clear Input and Publish Notice"]
```

### Upload Area

`MediaUploadArea` is a reusable presentation layer around a `MediaIntake` value. With `ownDrop`, it becomes the drop target itself. A gallery normally attaches `dropHandlers` to its broader container so files can be dropped anywhere over the gallery.

It exposes the current busy state through copy and visual feedback:

- A loader replaces the upload icon during an active batch.
- The heading reports the number of files still pending.
- The file picker is disabled while the batch is running.
- `notice` is announced with a status role.
- The accepted file description changes for image-only, video-only, or mixed intake.

### Gallery Editing

`MediaGalleryManager` renders a responsive card grid with two or three columns. Each card supports:

- Image rendering through the shared image shim.
- Video and demo rendering through the shared `Video` component.
- Desktop drag-and-drop reordering.
- Removal without requiring a server-specific delete operation.
- Optional editing of media type and title.
- Pending upload cards that preserve the selected file name.

A file dragged from the desktop onto a tile is treated as an upload, not as a reorder operation. Reordering only changes the array order and rewrites `display_order` values. Persistence remains the host's responsibility through `onChange`.

## Notification Management

### Provider and State Model

`NotificationsProvider` owns local notification state through a reducer and exposes it through `useNotifications` and `useOptionalNotifications`. A consumer must be inside the provider when using the strict hook; optional consumers return `null` so isolated surfaces can render nothing safely.

The provider maintains:

- The notification list, capped by `maxNotifications`.
- The unread count derived from `read` flags.
- Drawer visibility.
- In-app popup preference.
- Optional desktop popup preference.
- Pagination state and a load-more callback.
- A default or host-supplied tile renderer.

The reducer supports add, upsert, replace, mark read, mark all read, mark settled, remove, and clear operations. Add moves an existing identifier to the front after merging it. Upsert merges an existing identifier in place and inserts a new identifier at the front. Existing `read` and `settled` state is preserved when server refreshes replace notification data, preventing a refresh from replaying already handled items.

```mermaid
stateDiagram-v2
    [*] --> Unread
    Unread --> Read: markRead
    Unread --> Settled: markSettled
    Read --> Settled: markSettled
    Unread --> Removed: remove
    Read --> Removed: remove
    Settled --> Removed: remove
    Unread --> Unread: upsert or refresh
    Read --> Read: refresh preserves read
    Settled --> Settled: refresh preserves settled
```

### Persistence Boundary

Local state changes happen immediately for responsive UI. Optional `NotificationsActions` callbacks then allow a host to persist the change:

- `onMarkRead` persists one read transition.
- `onMarkAllRead` persists a bulk read transition.
- `onMarkSettled` persists that a live popup has been handled.
- `onRemove` persists deletion.

The callbacks are stored in a ref so changing callback identities does not invalidate the reducer-facing handlers. Persistence failures are not converted into local rollbacks; hosts that require reconciliation should refresh the provider input with `setNotifications` or an updated integration strategy.

### Drawer

`NotificationDrawer` reads provider state and chooses its container based on layout context:

- Inside `AppLayout`, it uses `AppLayoutDrawer`, limiting the overlay to the application content area.
- Outside `AppLayout`, it falls back to the viewport-level `Drawer`, which is useful in isolated hosts and component previews.

The drawer shows unread notifications only. It supports custom tiles, default `NotificationTile` rendering, completion actions, an empty state, and lazy pagination through an `IntersectionObserver` sentinel. `loadMoreRootMargin` controls how early the next page is requested.

The footer contains two preference controls and a history action. In-app popup preference is always available. Desktop notification preference appears only when the host provides `onShowDesktopPopupsChange`; enabling it first requests browser permission. A denied permission disables the control and directs the user to browser settings through explanatory copy.

### Popups

`NotificationPopups` renders fixed, accessible overlays for notifications that are unread, unsettled, and younger than `liveDurationMs`. It supports four positions and limits simultaneous items with `maxVisible`.

The component intentionally advances its clock only while an ageing notification exists. This avoids an idle interval and ensures an item that arrived while the drawer was open does not appear later as a stale popup after the drawer closes. By default, popups are hidden while the drawer is open.

A popup can be activated by clicking or by pressing Enter or Space on its body. Nested buttons remain responsible for their own actions. Notifications with `onClick` invoke that callback and are marked read and settled; notifications without it open the drawer and are marked settled.

### Notification Data and Approval Requests

`Notification` supports severity, category, custom icons, image headers, React titles and descriptions, timestamps, read and settled state, arbitrary metadata, and an optional click action. `RenderNotificationTile` lets a host replace the default tile while retaining completion and settlement helpers.

The notification type helpers recognize two approval request types:

- `TICKET_APPROVAL_REQUEST`
- `MINGO_APPROVAL_REQUEST`

`getApprovalMeta` validates the required approval request identifier and tool-call array before exposing normalized metadata. `approvalMetaToBatchData` converts that metadata into the chat approval batch shape, supplies stable fallback tool execution identifiers, defaults approval-required behavior to true, and preserves policy review information through `policyReviewField`. `resolutionToStatus` maps backend resolution strings to pending, approved, rejected, or cancelled chat statuses.

```mermaid
sequenceDiagram
    participant Host as "Host Integration"
    participant Provider as "Notifications Provider"
    participant Popup as "Notification Popups"
    participant Drawer as "Notification Drawer"
    participant Persist as "Persistence Callback"

    Host->>Provider: addNotification or upsertNotification
    Provider->>Popup: expose unread unsettled item
    Popup->>Provider: markSettled on activation
    Provider->>Drawer: open when no direct action exists
    Drawer->>Provider: markRead or markAllRead
    Provider->>Persist: persist local transition
    Persist-->>Host: server acknowledgement or refresh trigger
```

## Navigation and Content Metadata

### More About Button

`MoreAboutButton` is a compact “Learn more” action. It defaults to `/openframe`, accepts a custom `href`, and opens a supplied destination in a new tab when a destination is present. Its `onClick` prop is part of the public type surface, but the current implementation delegates navigation to the shared `Button` through `href`.

### SEO and Open Graph Editor

`OGEditorPreview` is a controlled editor used across content surfaces such as blog posts, case studies, and product releases. It accepts SEO title, description, keywords, and Open Graph image URL state together with change callbacks.

The component deliberately receives `OGImageUploadComponent` and `OGPreviewComponent` as React nodes. This keeps storage, image validation, preview generation, and content-specific rendering in the host while standardizing field layout and disabled behavior. The `title`, `summary`, `featuredImage`, and `categories` props document the source material used by consuming editors, although the current field layout does not render those source values directly.

## Operating-System and Platform Displays

### Operating-System Badges

`OSTypeBadge` normalizes case and aliases through shared OS utilities, then renders an icon, label, icon-only view, or label-only view. Unknown values are suppressed in icon-and-label mode; a missing value returns `Unknown` only for label-only mode.

Loading behavior is integrated with `LoadingScope`. When the OS value is still being read, the component renders a skeleton matching the requested icon or label shape. `OSTypeIcon` and `OSTypeLabel` are convenience wrappers around the same implementation.

`OSTypeBadgeGroup` renders several icon-only badges, optionally truncating the list and showing a `+N more` indicator. Its loading state uses one icon-sized skeleton because the component represents a collection of read platform values rather than a fixed number of records.

### Platform Badge and Filter

`PlatformBadge` displays a platform mark and optional display label using brand classes from shared platform identity utilities. It supports extra-small, small, and medium sizing, loading placeholders, and icon or label visibility. A missing platform renders nothing unless loading is active.

`PlatformFilterComponent` renders an “All Platforms” button followed by one button per `PlatformConfig`. Selection is controlled by the host through `selectedPlatform` and `onPlatformChange`. Icons are enabled by default and can be disabled for compact or text-only filter layouts.

## Installation Paths and Diagnostics

`PathsDisplay` renders platform paths in a bordered, monospace-oriented list with optional titles, descriptions, leading icons, and copy buttons. It preserves the list frame during loading by rendering a matching skeleton under `LoadingScope`.

The module also defines standard OpenFrame path sets for Windows, Darwin, and Linux, plus a doctor command for each platform. `getOpenFramePaths` and `getOpenFrameDoctorCommand` provide typed access to those constants. The paths and commands are display data; execution and clipboard behavior remain host responsibilities.

The current Windows doctor command includes a download URL and should be reviewed by the host before presenting it as an operational instruction. The component does not execute the command.

## Integration Patterns

### Media Integration

1. Keep the canonical media array in the host form or page state.
2. Implement `onUpload` against the host's storage endpoint.
3. Persist `onChange` results, including `display_order` after a reorder.
4. Use `editableDetails` only when the host accepts media type and title edits.
5. Use `MediaUploadArea` with a standalone intake when no gallery is present.

### Notification Integration

1. Wrap the relevant application region with `NotificationsProvider`.
2. Seed it with server-fetched `initialNotifications`.
3. Render `NotificationDrawer` and `NotificationPopups` within the provider.
4. Connect `NotificationsActions` to server persistence.
5. Supply `hasMore`, `isLoadingMore`, and `onLoadMore` for paginated histories.
6. Provide `onShowDesktopPopupsChange` only when OS-level notification behavior is implemented.
7. Use `renderTile` for domain-specific notification content, especially approval requests.

### Loading and Accessibility

The components use shared loading scopes and skeletons rather than removing layout during reads. Interactive surfaces expose labels for file selection, copy buttons, notification toggles, and popup activation. Hosts should preserve the supplied labels and should ensure custom tile renderers expose equivalent keyboard and screen-reader behavior.

## Dependency Relationships

The module depends on shared Frontend Core primitives rather than directly coupling to a particular application:

- Shared media utilities provide file acceptance, media classification, duplicate keys, and media rendering.
- Shared UI primitives provide buttons, cards, inputs, selects, drawers, switches, loading regions, and skeletons.
- Shared navigation primitives determine whether notifications render in the application layout or viewport.
- Shared OS and platform utilities normalize labels, icons, and brand classes.
- Shared chat types and policy helpers provide approval batch compatibility.

The module's external edges are callback-based. Upload persistence, notification persistence, history routing, desktop notification storage, and content-specific preview behavior are all supplied by consumers rather than implemented here.

## Operational Considerations

- `maxNotifications` bounds local memory but does not delete server records.
- `read` controls unread counts and drawer visibility; `settled` controls live-popup replay independently.
- A notification refresh preserves existing read and settled flags by identifier.
- Upload duplicate detection is best effort when file hashing fails because it falls back to name and size.
- Uploads are sequential, so a slow file delays subsequent files but preserves deterministic append order.
- Popup timers are local to the browser and do not replace server-side notification history.
- Desktop notification permission is browser-managed and cannot be programmatically re-requested after denial.
- Custom notification tiles must call the provided completion and settlement helpers when appropriate.
- Host applications should validate and authorize all upload and notification persistence callbacks server-side.

## Source References

The documented implementations are available in the repository source:

- [Media gallery manager](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/media-gallery-manager.tsx)
- [Notification context](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/notifications/notifications-context.tsx)
- [Notification drawer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/notifications/notification-drawer.tsx)
- [Notification popups](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/notifications/notification-popups.tsx)
- [Notification types](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/notifications/types.ts)
- [Open Graph editor preview](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/og-editor-preview.tsx)
- [Operating-system badges](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/os-type-badge.tsx)
- [Installation paths display](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/paths-display.tsx)
