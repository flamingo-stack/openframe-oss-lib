# Chat Hooks

The Chat Hooks module provides the client-side orchestration layer for OpenFrame chat experiences. It connects React components to chat runtimes, conversation transports, streamed responses, dialog history, identity capabilities, attachment workflows, empty-state configuration, and image handling.

The module is part of the `openframe-frontend-core` package published by the OpenFrame OSS Library. It is designed for both first-party hub usage and embedded applications. Hosts provide runtime endpoints, authentication adapters, transport callbacks, and capability-specific APIs; the hooks keep presentation components focused on rendering and user interaction.

## Purpose and Scope

Chat Hooks centralizes stateful behavior that would otherwise be duplicated across chat panels and composers:

- Selecting and coordinating Guide and Mingo chat modes.
- Adapting SSE and NATS transports to the shared chat engine.
- Loading, paging, searching, renaming, archiving, deleting, and restoring dialogs.
- Fetching assistant prompts without duplicates across multiple page surfaces.
- Resolving chat identity and server-derived attachment capabilities.
- Uploading, validating, previewing, polling, restoring, and removing attachments.
- Expanding attachment images into a gallery.
- Fetching canonical data for inline entity cards.
- Loading platform-specific empty-state configuration.
- Providing shared UI behavior such as collapsible content and proxied image URLs.

The hooks do not own the visual chat shell. They return state, callbacks, refs, and rendered modal or picker elements that the Chat Core and surrounding component modules consume.

## Architecture Overview

Chat Hooks sits between runtime providers and chat UI components. The shared engine owns conversation state and message processing, while adapters supply transport and history implementations.

```mermaid
flowchart TD
    Runtime["Chat Runtime Provider"] --> Hooks["Chat Hooks"]
    Hooks --> Engine["Unified Chat Engine"]
    Hooks --> Attachments["Attachment Workflows"]
    Hooks --> Capabilities["Identity and Empty State"]
    Hooks --> Dialogs["Dialog Management"]
    Engine --> Sse["SSE Stream Adapter"]
    Engine --> Nats["NATS WebSocket Adapter"]
    Sse --> Hub["Chat Stream and History APIs"]
    Nats --> NatsServer["NATS Live Tail"]
    Attachments --> Storage["Upload and Attachment APIs"]
    Capabilities --> Host["Host-Provided Endpoints"]
    Hooks --> Components["Chat Components and Composer"]
```

### Runtime Boundary

Most hooks use either `useRequiredChatRuntime` or `useChatRuntime`. The runtime supplies deployment-specific values such as:

- Chat stream, history, conversation, identity, prompt, and empty-state URLs.
- Attachment upload and view URL prefixes.
- Image proxy configuration.
- Runtime source identifiers.
- Host-specific URL builders and authentication behavior.

Network calls that need host authentication use `embedAuthedFetch`, which supports the embedded authentication path, session cookies, bearer-act-as credentials, and authentication recovery. Hooks intentionally avoid hard-coding hub-only routes when a runtime endpoint can be injected.

### Shared Engine And Adapters

`useUnifiedChat` is the public mode coordinator. It always invokes both underlying hook paths to satisfy React's Rules of Hooks, but only the selected mode performs live network work. Inactive mode state remains in memory so switching modes restores the previous local thread.

The active mode can be:

- Guide, using `useSseChatAdapter` and the hub's stream endpoint.
- Mingo, using a host-provided `UseChatEngineConfig` or `useNatsChatAdapter`.

```mermaid
flowchart LR
    Unified["useUnifiedChat"] --> Guide["Guide Mode"]
    Unified --> Mingo["Mingo Mode"]
    Guide --> SseAdapter["useSseChatAdapter"]
    Mingo --> NatsAdapter["useNatsChatAdapter"]
    Mingo --> HostEngine["Host Chat Engine Provider"]
    SseAdapter --> Engine["useChatEngine"]
    NatsAdapter --> Engine
    HostEngine --> Engine
```

## Hook Inventory

| Area | Hooks and exports | Responsibility |
|---|---|---|
| Mode and transport | `useUnifiedChat`, `useSseChatAdapter`, `useNatsChatAdapter` | Select a mode and connect it to the shared chat engine. |
| Prompt surfaces | `useAskPrompts`, `useAskSurface` | Fetch host-selected prompts and coordinate prompt uniqueness. |
| Dialogs | `useManagedDialogList`, `useChatDialogManager` | Manage list state, pagination, optimistic writes, archive pages, and modal targets. |
| Identity | `useChatIdentity`, `ChatIdentityProvider` | Resolve the current chat identity and capability tier. |
| Attachments | `useChatAttachments`, `useOpenFrameAttachmentUploads`, `useOpenFrameAttachmentStatusPoll` | Validate, upload, poll, restore, and remove files. |
| File intake | `useOpenFrameFilePicker`, `useOpenFrameDropZone` | Provide file picker and drag-and-drop behavior. |
| Attachment display | `useChatAttachmentImageGallery`, `useOpenFrameAttachmentPreviews` | Expand images and resolve previews for sent files. |
| Entity cards | `useChatCardItem` | Fetch the canonical list entity for an inline card. |
| Empty state | `useEmptyStateConfig` | Load per-platform greeting, icon, quick actions, and RAG filters. |
| Presentation utilities | `useCollapsible`, `useProxiedImageUrl` | Measure collapsible content and consistently resolve image URLs. |

## Mode And Transport Hooks

### `useUnifiedChat`

`useUnifiedChat` exposes one `UnifiedChatState` to the chat shell regardless of the active transport. Its `UseUnifiedChatModes` configuration has two optional slots:

- `guide`, which enables the SSE-backed Guide mode.
- `mingo`, which supplies a host engine configuration for the Mingo mode.

The hook creates a disabled Mingo engine when no Mingo configuration is supplied. This keeps both hooks mounted without allowing an accidental send to silently succeed. Sending while Mingo is selected but unconfigured throws an explicit configuration error.

The returned callbacks are stable wrappers around a ref containing the latest active state. This prevents every streamed chunk from recreating `sendMessage`, dialog actions, and reference actions, which is important for memoized message rows and inline cards.

The returned state includes:

- Messages, actions, streaming phase, loading state, and connection state.
- Model and token-usage information.
- Dialog rows, active dialog, pagination, scope, and dialog capabilities.
- Stable send, stop, clear, selection, rename, archive, delete, and pagination callbacks.
- Optional `displayRef` and `discussRef` actions for entity references.

### `useSseChatAdapter`

The SSE adapter builds a stream transport from the ambient `ChatRuntime`:

1. It posts a new user turn or approval response to `chatStreamUrl`.
2. It reads UI chunks from the response body.
3. It extracts the server-minted conversation id from metadata, start, or finish chunks.
4. It maps attachment metadata into file parts using the runtime's attachment view prefix.
5. It converts HTTP failures into server-facing errors or `ChatTurnRefused` for refusal responses.

`hubChatHistory` reads stored messages from the history endpoint, safely narrows untrusted JSON, and converts stored rows into `ChatMessage` values. When a conversations endpoint is present, it also exposes active and archived dialog operations through the conversation API.

The adapter remembers the server-minted conversation id in local storage. The storage namespace is based on the runtime source, with `embed` as the platform-neutral fallback. The source is not sent in the wire request; the server resolves it.

### `useNatsChatAdapter`

The NATS adapter maps callback configuration to the shared engine and a plain NATS WebSocket live tail. Hosts provide:

- `getNatsWsUrl` and optional client credentials.
- `publishUserMessage` for the upstream user turn.
- Optional historical chunk fetching and generation cancellation.
- Approval and escalation callbacks.
- Optional managed-dialog callbacks for list, history, archive, rename, delete, and restore operations.
- Message topic selection, assistant metadata, and model display defaults.

When `active` is false, the adapter performs no subscription, catch-up fetch, or publish, while preserving local message state. The `topics` option is significant: Mingo and administrative chat can use different NATS subject suffixes, so the host must select the topic that carries the expected assistant replies.

## Prompt Surface Hooks

### `useAskPrompts`

`useAskPrompts` reads prompt suggestions from the assistant runtime's `askPromptsUrl`. It builds a URL containing:

- `count`, defaulting to three prompts.
- An optional `topic`.
- Optional excluded prompt ids.

The hook fetches once per mount, does not cache the result, and returns an empty list after failure. It reports `supported` only when a runtime with a prompt endpoint is available. A disabled surface does not fetch.

### `useAskSurface`

`useAskSurface` is the complete wiring layer for an ask surface. It combines prompt loading with:

- Runtime availability.
- A surface-specific opener.
- Topic propagation into open and report callbacks.
- Prompt uniqueness across all surfaces sharing one endpoint.
- Loading-scope behavior.

The internal queue assigns each surface a turn in layout-effect order. A surface waits for earlier surfaces to settle, excludes their selected ids, and records the exclusions permanently for that mount. Queues are keyed by `askPromptsUrl`, so separate assistants do not block or exclude each other. `resetAskSurfaces` clears the module-level queue for tests.

```mermaid
sequenceDiagram
    participant SurfaceA as "First Ask Surface"
    participant Queue as "Prompt Queue"
    participant Host as "Host Prompt Endpoint"
    participant SurfaceB as "Second Ask Surface"

    SurfaceA->>Queue: Enter and take first turn
    Queue->>Host: Fetch prompts without exclusions
    Host-->>Queue: Return prompt ids
    Queue-->>SurfaceA: Settle selected ids
    SurfaceB->>Queue: Enter and wait
    Queue->>Host: Fetch prompts excluding Surface A ids
    Host-->>Queue: Return different prompt ids
    Queue-->>SurfaceB: Settle selected ids
```

## Dialog Management

### `useManagedDialogList`

`useManagedDialogList` is the transport-neutral cursor-paged dialog list state machine. It owns:

- First-page loading and error state.
- Cursor pagination and deduplicated page appends.
- Optional server-side search and `my` or `all` scope filtering.
- Reload and refresh operations.
- Optimistic rename with rollback.
- Archive and delete mutations with local removal after success.
- Top insertion, recency bumping, and shallow row patching.
- Protection against stale overlapping requests.

The hook uses monotonically increasing request ids so a slower request cannot overwrite a newer search or refresh result. A ref tracks pending requests synchronously, preventing a pagination call from appending to a list while a first-page replacement is in flight.

Mutation callbacks are capability-based. If a host does not provide a callback, that operation is a no-op and the corresponding UI can be hidden. Archive and delete errors are rethrown so confirmation dialogs remain open; rename errors are logged and rolled back because the existing manager closes its rename modal immediately.

### `useChatDialogManager`

`useChatDialogManager` owns panel-level dialog navigation and confirmation-modal targets. It builds on active dialogs supplied by the engine and optionally manages an archived-dialog page.

It supports:

- Opening and refreshing the archive page.
- Cursor pagination for archived dialogs.
- Read-only viewing of an archived conversation.
- Restoring an archived conversation.
- Returning from an archived conversation to the archive.
- Returning from an active conversation to the list.
- Starting a new conversation.
- Rename and archive confirmation targets.
- Immediate visual transition while a selected dialog's messages load.

Archived page refreshes use stale-while-revalidate behavior. The current list remains visible while page one refreshes, and a delayed skeleton avoids flashing a loading state for fast responses. Overlapping archive requests are guarded so an older result cannot replace newer rows.

## Identity And Capability Hooks

### `useChatIdentity` And `ChatIdentityProvider`

`useChatIdentity` resolves the server's current chat identity without requiring the user to send a message. The response contains:

- `authTier`: `session`, `bearer-act-as`, or `anon`.
- The resolved source.
- Server-computed `attachmentsEnabled`.
- Optional display identity, including name, email, first name, last name, and avatar URL.
- `isLoading` for the initial resolution.

Failures and non-OK responses degrade to anonymous defaults rather than throwing. The hook deliberately uses `useEffect` and `useState` without a client query cache. This prevents stale identity after credential rotation and follows the module's prop-drilling data-flow pattern.

`ChatIdentityProvider` is an opt-in lifted resolution for independent surfaces in one subtree. It does not persist a cache. It shares one resolver, refetches when the embedded proxy identity changes, and can be disabled until the chat is opened.

The server computes attachment capability from authentication tier and source. Consumers should use `attachmentsEnabled` directly rather than recomputing it from `authTier` and `source`.

## Attachment Intake And Uploads

The module contains two attachment paths: the general chat attachment flow and the OpenFrame attachment flow. Both keep credentials and backend policy at the host boundary while exposing predictable React state to the composer.

### `useChatAttachments`

`useChatAttachments` implements a multi-file upload state machine:

```mermaid
flowchart LR
    Pick["File Picked"] --> Sniff["Magic Byte Validation"]
    Sniff --> Uploading["Mint URL and Upload Bytes"]
    Uploading --> Ready["Ready Attachment"]
    Sniff --> Error["Error"]
    Uploading --> Error
    Uploading --> Removed["Removed or Aborted"]
```

The workflow is:

1. Deduplicate by file name, size, and modification time.
2. Reject files over the client-side size limit before a network round trip.
3. Inspect magic bytes with `file-type`, rather than trusting the extension or browser MIME.
4. Request a signed upload URL through `embedAuthedFetch`.
5. Upload bytes with progress through `putFileWithProgress`.
6. Require a server-issued view token.
7. Project ready files to the wire-level `ChatAttachment` shape.

Each file has an independent `AbortController`. Removing or clearing attachments aborts in-flight work. A synchronous ref mirrors staged files so two file-input events in the same tick cannot bypass deduplication. State updater functions remain pure, protecting against React Strict Mode's repeated updater evaluation.

The returned API includes `attachments`, `readyAttachments`, `hasInflightUploads`, `addFiles`, `removeAttachment`, and `clear`.

### OpenFrame Attachment Uploads

`useOpenFrameAttachmentUploads` supports the richer Mingo and Fae workflow. It coordinates pure tray transitions, an upload queue, host-provided uploader methods, server status polling, local image thumbnails, chat-level counts, and failed-send restoration.

The lifecycle is:

1. Intake validates files against the active attachment profile.
2. Accepted files enter the tray and receive local image previews where applicable.
3. A concurrency-limited queue uploads files through the host uploader.
4. Uploaded files remain `uploading` until the server returns a status.
5. Waiting files are polled in a shared batch.
6. Files become ready, scanning, blocked, or failed according to server status.
7. `takeForSend` removes ready files from the visible tray while retaining enough metadata for restoration.
8. `restore` returns files from a failed send, including server-refused file codes.
9. `clear` cancels work and drops drafts when the composer resets or changes conversation.

The hook exposes `items`, `addFiles`, `remove`, `ready`, `pending`, `takeForSend`, `restore`, `clear`, `chatFileCount`, and an optional refusal notice.

### `useOpenFrameAttachmentStatusPoll`

The status poller batches all currently waiting files into one host `getStatuses` call. It performs an immediate scheduled read, then repeats at the configured interval. It aborts reads on cancellation or unmount, drops files that become overdue, and fails all waiting files after repeated read failures. A callback-based `waiting` reader ensures removed files disappear from the next poll immediately.

### File Picker And Drop Zone

`useOpenFrameFilePicker` returns an `open` callback and a hidden file input. The accepted MIME attribute comes from the attachment profile, and the input value is reset after every selection so the same file can be selected twice.

`useOpenFrameDropZone` returns drag handlers and a `dragging` flag. It accepts only file drags, maintains a nested enter/leave depth counter, prevents browser navigation, and stops propagation when a nested composer receives a drop. Passing no callback returns no handlers, preserving disabled behavior.

## Attachment Display Hooks

### `useChatAttachmentImageGallery`

This hook exposes `{ panelRef, modal }`. Attach `panelRef` to the chat content wrapper and render `modal` beside the chat panel. A delegated click listener:

1. Limits interception to images whose asset address matches the runtime attachment view prefix.
2. Finds the nearest message boundary using `data-message-role`.
3. Collects matching attachment images in DOM order.
4. Opens `ImageGalleryModal` at the clicked image's index.

It supports relative and absolute URL prefixes. It also reads `data-asset-src` for authenticated images rendered through blob URLs, allowing native shells to open the gallery correctly.

### `useOpenFrameAttachmentPreviews`

Sent OpenFrame images without a thumbnail or preview URL can be resolved through a host callback. A module-level external store deduplicates concurrent requests by attachment id and shares results across remounts. Resolved URLs have a ten-minute handout TTL, while active consumers may continue using an already resolved URL. A failed image receives one retry with a newly resolved URL; a second failure becomes a terminal file-style fallback until all consumers release it.

## Inline Entity Cards

### `useChatCardItem`

`useChatCardItem` retrieves the full canonical item for an inline chat card using the same list endpoint used by public pages. The runtime supplies `buildListUrl`, allowing embedded deployments to route requests through their own proxy.

TanStack Query deduplicates concurrent requests with the key `['chat-card-item', type, id]`. Card data is always considered stale, so every mount refetches mutable entities such as tickets and tasks. A 404 is distinguished from a transport failure:

- `notFound` means the host answered that the entity is absent or unreadable.
- `isError` means the request failed and should not be rendered as a deletion tombstone.
- `isFetched` distinguishes a completed read from a disabled query.

The response is normalized through shared item extraction helpers rather than synthesizing card metadata locally.

## Empty-State Configuration

### `useEmptyStateConfig`

This hook loads deployment-specific empty-state configuration for embedded chat surfaces. It combines the runtime endpoint with the current page topic and fetches:

- Agent name and icon when supplied by agent configuration.
- Admin-edited greeting.
- Enabled RAG table ids.
- Icon-bearing quick actions.
- Legacy string-only suggested queries.

The request is authenticated, does not send a client-provided source, and treats the host as the authority for platform selection. Non-OK responses return neutral defaults. Cancellation propagates so query cancellation remains correct, while ordinary network and proxy failures settle to defaults without breaking the chat.

Configuration is cached for the session with infinite stale and garbage-collection times. The query key contains the final URL, including topic, so each topic is resolved independently. Disabling the hook or omitting the URL performs no request and reports the fallback as loaded.

## Presentation Utilities

### `useCollapsible`

`useCollapsible` measures an element with `ResizeObserver` and returns:

- `innerRef` for the measured element.
- `isOverflowing` based on measured content and collapsed heights.
- `containerStyle` with overflow clipping, max-height, and transition settings.

The special `1lh` collapsed height is converted to the inner element's measured line height. This avoids differences between outer and inner line-height values leaking content beyond the intended clip.

### `useProxiedImageUrl`

`useProxiedImageUrl` is the standard React image URL resolver for chat-related avatars, logos, and covers. Resolution order is:

1. A host-injected `proxyImageUrl` function.
2. Runtime image proxy prefix and skip-domain configuration.
3. The original URL when no proxy is needed or no runtime is mounted.

HTTPS images load directly by default. Callers can disable direct HTTPS handling when a particular image must pass through the proxy. Empty input returns an empty string so components can choose an initials or placeholder fallback.

## State, Concurrency, And Failure Semantics

Several implementation patterns are shared across Chat Hooks:

- **Capability by callback:** Optional host callbacks determine whether an operation exists. Hooks do not invent backend behavior.
- **Latest-request wins:** Dialog list and archive loaders use request ids to ignore superseded responses.
- **Abort on lifecycle changes:** Uploads, identity resolution, status polling, and stream work are cancelled on removal, reset, or unmount.
- **Synchronous refs for async workflows:** Attachment and dialog operations use refs when a same-tick event must see state that React has not committed yet.
- **Pure state updaters:** Side effects such as id creation, controller registration, and upload starts occur outside React updater functions.
- **Graceful degradation:** Identity, empty-state configuration, and optional preview resolution fall back to safe UI states instead of blocking chat rendering.
- **Explicit absence versus failure:** Card fetches distinguish 404 absence from network failure; dialog mutations distinguish successful local removal from rejected writes.
- **Stable callback identity:** Unified-chat forwards and memoized projections reduce remounts during streaming.

## Integration Guidance

A host integrating Chat Hooks should:

1. Mount the required chat runtime provider before runtime-dependent hooks.
2. Supply endpoint URLs and authentication through the runtime rather than hard-coding deployment routes.
3. Choose one active transport mode through `useUnifiedChat`.
4. Configure NATS topics to match the backend subject used by the selected chat.
5. Provide history and dialog callbacks when sidebar or archive behavior is required.
6. Use `attachmentsEnabled` from chat identity to gate attachment controls.
7. Pass ready attachment projections to the engine's send operation and disable send while uploads are pending.
8. Render the gallery modal outside overflow-hidden message bubbles.
9. Use `isFetched`, `notFound`, and `isError` separately when rendering entity-card fallbacks.
10. Treat host-provided callbacks as the authority for credentials, upload policy, and backend mutations.

## Module Boundaries

Chat Hooks depends on the following neighboring responsibilities without duplicating them:

- Chat runtime and assistant runtime contexts provide deployment and assistant capabilities.
- Chat protocol modules define wire-level attachments, messages, chunks, and server errors.
- Chat engine modules process turns, history, reducers, and transport events.
- Chat Core components render the state returned by these hooks.
- Utility modules provide authenticated fetch, file upload progress, image proxying, and item extraction.

This separation keeps Chat Hooks portable across the OpenFrame hub, embedded applications, and native clients while preserving one set of state and failure semantics for the chat UI.
