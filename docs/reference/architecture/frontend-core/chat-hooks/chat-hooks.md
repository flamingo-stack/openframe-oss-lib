# Chat Hooks

The Chat Hooks module is the React integration layer for OpenFrame chat experiences. It lives in `openframe-frontend-core/src/components/chat/hooks` and coordinates chat identity, conversation state, streaming adapters, composer behavior, slash commands, playbooks, cards, attachments, and image handling.

The module is intentionally host-driven. Hooks obtain endpoint URLs, authentication behavior, record pickers, uploaders, and transport callbacks from chat runtime contexts or adapter configuration instead of assuming hub-only routes. This lets the same UI support the hub's server-sent event transport, NATS WebSocket consumers, embedded applications, and native clients.

## Module Responsibilities

- Connect React components to the ambient `ChatRuntime` and `AssistantRuntime`.
- Keep composer state scoped to the conversation shown on screen.
- Load and coordinate dialogs, archived conversations, history, and optimistic mutations.
- Adapt server-sent event and NATS WebSocket transports to the shared chat engine.
- Fetch slash commands, playbook records, empty-state configuration, and inline card entities.
- Stage, validate, upload, poll, restore, and preview chat attachments.
- Provide focused UI behavior such as collapsible panels, caret restoration, delegated image galleries, and proxied image URLs.
- Derive playbook-run status and approval state from the rendered thread.

## Architecture Overview

The module sits between host configuration and chat UI components. Runtime contexts provide URLs and platform capabilities, while adapter hooks provide the transport-specific ports used by the common chat engine.

```mermaid
flowchart TD
    HostApp["Host Application"] --> Runtime["Chat Runtime Context"]
    HostApp --> AdapterConfig["Adapter Callbacks"]
    Runtime --> CapabilityHooks["Capability and Data Hooks"]
    AdapterConfig --> TransportHooks["Transport Adapter Hooks"]
    CapabilityHooks --> Composer["Composer and Chat UI"]
    TransportHooks --> Engine["Shared Chat Engine"]
    Engine --> Thread["Messages and Thread State"]
    Composer --> Thread
    Thread --> AttachmentViews["Attachment and Card Views"]
```

### Runtime and Authentication Boundary

The hooks use `useRequiredChatRuntime` when a chat runtime is mandatory and `useChatRuntime` when a feature can operate without one. Requests that may cross an embed boundary use `embedAuthedFetch`, preserving host-provided credentials, bearer-act-as headers, cookies, and refresh behavior.

```mermaid
flowchart LR
    Component["Chat Component"] --> Hook["Chat Hook"]
    Hook --> RuntimeEndpoints["Runtime Endpoints"]
    Hook --> AuthFetch["Authenticated Fetch"]
    AuthFetch --> HostAuth["Host Auth Adapter"]
    AuthFetch --> Backend["Chat Backend"]
    Backend --> Hook
    Hook --> Component
```

## Hook Families

### Assistant Prompts and Opening

`useAskPrompts` fetches host-selected questions from `AssistantRuntime.askPromptsUrl`. It builds a URL with `count`, an optional `topic`, and excluded prompt identifiers. A request is read once per mount and is not cached, so a mounted surface remains stable while a later mount can receive a new selection.

`useAskSurface` adds the coordination layer for all ask surfaces on a page. Each surface enters a queue keyed by the questions endpoint, waits for earlier surfaces, excludes prompts already selected by those surfaces, and settles exactly once. Separate assistant runtimes therefore maintain separate queues. The returned `open` function carries the surface topic into the assistant request, and `reportAsk` forwards the selected prompt to the runtime callback.

`useAssistantOpen` resolves opening precedence as follows:

1. The surface's explicit `onOpen` callback.
2. The nearest assistant runtime's `open` method.
3. The runtime-source `ask-ai:open` event.

### Identity and Empty State

`useChatIdentity` resolves the server-owned identity capability bag: authentication tier, source, attachment capability, and optional user identity. It deliberately uses `useEffect` and `useState` rather than a client cache. Failures and loading states resolve to anonymous defaults so callers can render safely. `ChatIdentityProvider` is an opt-in lifted resolution for independent surfaces in one subtree; it still refetches when the embedded proxy identity changes.

`useEmptyStateConfig` loads assistant name, icon, greeting, quick actions, and command cards. The URL is qualified with the current page topic and, when appropriate, the current page record. TanStack Query deduplicates requests and retains this non-critical configuration for the session. Failed reads degrade to neutral defaults rather than blocking chat.

### Conversation Lists and Dialog Management

`useManagedDialogList` is the cursor-paged list state machine shared by transports. It owns:

- First-page loading, search and owner-scope reloads, pagination, and request supersession guards.
- Optimistic rename with rollback.
- Archive and delete mutations with local removal and host notification.
- Top insertion, recency bumping, shallow patching, and fresh first-page reconciliation.

It does not own the active dialog, message history, or transport. Those remain adapter responsibilities.

`useChatDialogManager` owns panel-level dialog concerns: current-dialog selection, archive-page navigation, archived read-only mode, restore behavior, delayed skeletons, modal targets, and back/new-chat transitions. It uses monotonic request identifiers so overlapping archive refreshes cannot overwrite newer results.

```mermaid
flowchart TD
    DialogList["Managed Dialog List"] --> CurrentDialogs["Active Dialogs"]
    DialogList --> ArchiveData["Archived Dialogs"]
    CurrentDialogs --> DialogManager["Dialog Manager"]
    ArchiveData --> DialogManager
    DialogManager --> ActiveDialog["Active Dialog Resolution"]
    DialogManager --> ModalActions["Rename Archive Restore"]
    ActiveDialog --> ComposerScope["Composer Scope"]
    ActiveDialog --> History["Message History"]
```

### Composer State and Input Behavior

`useComposerScope` prevents drafts and staged files from leaking between conversations. It distinguishes a new-chat send that names a dialog, a dialog created from the composer, and a genuine conversation switch. On a genuine leave it increments `composerKey`, allowing the caller to remount the editor without painting the previous draft for one frame.

`useComposerPopups` coordinates slash suggestions and record pickers. Focus within the editor-plus-popup boundary keeps both controls available; leaving the boundary closes them. Escape dismisses the current slash list until the draft changes. Picking a record writes the command argument and restores editor focus, while closing without a pick preserves the typed query.

`useRecordCommand` identifies the command in the live draft, looks up commands not already shown by the slash list, and handles the two-stage group-playbook form. `useEditorCaret` stores a contenteditable selection and restores it after non-pointer focus events. `useCollapsible` measures content with `ResizeObserver` and exposes a max-height transition style.

### Slash Commands and Playbook Records

`fetchSlashCommands` is the stateless authenticated command request. `useSlashCommands` adds debouncing, cancellation, and prefix-tagged results so an old response cannot replace a newer prefix. `useSlashCommandRegistry` provides a session-stable, deduplicated full registry, and `usePinnedCommands` filters server-pinned commands for the chat list.

`useSlashSuggestions` matches the slash syntax in the current draft, fetches suggestions after a short pause, arranges sections, tracks the highlighted row, and retains listed command definitions for later record-command resolution.

`searchPlaybookRecords` searches hub-owned records through the commands endpoint. `usePlaybookRecords` retains the last successful page while a new query is loading, supports incremental pages, deduplicates values, and treats non-abort failures as an empty or unchanged result rather than breaking the composer.

### Chat Card Data

`useChatCardItem` reads an inline card through the same list API used by public pages. Its TanStack Query key is `(type, id)`, allowing concurrent references to share one request. The query is always stale so mutable entities do not display an obsolete status, while a finite garbage-collection period preserves continuity as streaming markdown remounts cards.

A `404` is represented as `notFound`, which can drive a deleted-entity tombstone. Other non-success responses throw and remain distinguishable as transient errors. Disabled queries are not treated as successful missing entities because `isFetched` remains false.

### Transport Adapters

`useSseChatAdapter` configures the common chat engine with the hub's streamed turn transport and history backend. `sseChatTransport` sends messages and approval responses to `chatStreamUrl`, reads UI chunks, extracts the server-minted conversation id, and converts attachment metadata into file parts. `hubChatHistory` reads stored messages and optionally exposes active and archived conversation APIs.

`useNatsChatAdapter` configures the same engine with a plain NATS WebSocket live tail. Host callbacks provide the NATS URL, message publishing, historical chunk catch-up, approvals, escalation actions, dialog operations, and generation cancellation. The adapter can run in bare transport mode or managed-dialog mode. Its `topics` option is significant: administrative Mingo chat commonly uses `admin-message`, while the default client topic is `message`.

```mermaid
flowchart LR
    Engine["Shared Chat Engine"] --> SseAdapter["SSE Adapter"]
    Engine --> NatsAdapter["NATS Adapter"]
    SseAdapter --> SseTransport["Stream Transport"]
    SseAdapter --> HubHistory["Hub History API"]
    NatsAdapter --> NatsTail["NATS WebSocket Tail"]
    NatsAdapter --> CallbackPorts["Host Callback Ports"]
    SseTransport --> Hub["Chat Stream Backend"]
    NatsTail --> Nats["NATS Server"]
    CallbackPorts --> HostBackend["Host Backend"]
```

Both adapters use the same state model after transport setup. The shared engine remains responsible for message accumulation, turn state, approvals, and catch-up; the adapter only supplies ports and transport-specific configuration.

### Chat Attachments

The module contains two attachment pipelines.

#### Standard Chat Attachments

`useChatAttachments` stages files through `sniffing`, `uploading`, `ready`, and `error` states. It validates magic bytes with `file-type` before requesting an upload URL, uses authenticated fetch to mint a server upload, uploads bytes with progress through `putFileWithProgress`, and projects ready files into the wire-level `ChatAttachment` shape. It supports deduplication by name, size, and modification time, per-file cancellation, an upload concurrency cap, and synchronous ref updates to make same-tick additions safe under React concurrency.

#### OpenFrame Attachment Pipeline

`useOpenFrameFilePicker` and `useOpenFrameDropZone` collect files from a hidden picker or drag-and-drop surface. `useOpenFrameAttachmentUploads` then coordinates validation, previews, a bounded upload queue, server completion, status polling, failed-send restoration, chat/message limits, and cleanup. Pure transition helpers in the attachment tray own state decisions; the hook owns React wiring and lifecycle.

`useOpenFrameAttachmentStatusPoll` batches status reads, aborts obsolete requests, resets failure counts for a new waiting set, and fails overdue or repeatedly unreachable files. `useOpenFrameLimitRefill` retries files previously rejected only because a message or chat slot was full.

```mermaid
flowchart TD
    Intake["File Picker or Drop Zone"] --> Validate["Profile and Limit Validation"]
    Validate --> Stage["Staged Tray"]
    Stage --> Queue["Bounded Upload Queue"]
    Queue --> Upload["Upload URL and Byte Upload"]
    Upload --> Poll["Server Status Polling"]
    Poll --> Ready["Ready Attachment"]
    Poll --> Refused["Blocked or Failed"]
    Ready --> Send["Message Send"]
    Send --> Restore["Restore on Failed Send"]
    Restore --> Stage
```

`useOpenFrameAttachmentPreviews` maintains a shared external store keyed by attachment id. It deduplicates resolver calls, keeps fresh short-lived URLs, renews stale URLs before a lightbox opens, retries failed image loads according to freshness, and releases entries when no thread displays them. `useOpenFrameAttachmentStatusPoll` and preview resolution intentionally avoid timer-only refreshes: reads are driven by active files, mounts, views, or image failures.

`useChatAttachmentImageGallery` handles chat-message image clicks with event delegation. It accepts only images matching the runtime attachment-view prefix, groups images by the nearest message boundary, calculates the clicked image index, and returns a modal sibling that is outside overflow-hidden message bubbles.

### Image and Thread Presentation Helpers

`useProxiedImageUrl` is the single React entry point for image URL resolution. A host-injected mapper takes precedence, followed by runtime proxy configuration and skip domains. HTTPS images can be loaded directly by default.

`useThreadPlaybooks` derives playbook plans and liveness from thread messages and assistant busy state. It produces stable run statuses and pins the active or approval-waiting plan beneath the thread. A plan left in a doing state is not considered running after the assistant stops.

## Representative Data Flows

### Sending a Streamed Message

```mermaid
sequenceDiagram
    participant User
    participant Composer
    participant Engine
    participant Adapter
    participant Backend
    User->>Composer: Enter message or choose playbook
    Composer->>Engine: Submit text, files, or command
    Engine->>Adapter: Open turn
    Adapter->>Backend: Authenticated POST
    Backend-->>Adapter: UI message chunks
    Adapter-->>Engine: Decoded chunks
    Engine-->>Composer: Updated thread and status
    Backend-->>Adapter: Conversation id metadata
    Adapter-->>Engine: Remembered dialog id
```

### Selecting an Inline Card

1. The assistant message contains a compact reference with a type and id.
2. `useChatCardItem` asks the runtime's list URL builder for the corresponding endpoint.
3. The authenticated request uses the shared query key for that type and id.
4. The response is normalized through `extractCardItems` and `extractItemId`.
5. The card receives the item, loading state, error state, fetched state, or explicit not-found state.

### Opening an Ask Surface

```mermaid
flowchart TD
    Surface["Ask Surface Mounts"] --> Queue["Endpoint-Scoped Ask Queue"]
    Queue --> Earlier["Earlier Surface Settled"]
    Earlier --> Exclusions["Collect Shown Prompt Ids"]
    Exclusions --> Fetch["Fetch Host Prompt Pick"]
    Fetch --> Render["Render Stable Prompt Set"]
    Render --> Open["Open Assistant with Topic"]
    Open --> Report["Report Prompt Selection"]
```

## Capability and Error Semantics

- Missing runtime capability generally means no request, an empty result, or a hidden affordance rather than a thrown error.
- Abort errors represent lifecycle cancellation and are normally ignored or rethrown only where query cancellation requires it.
- Non-critical command and empty-state endpoints degrade to empty or neutral configuration.
- Card `404` responses are semantic not-found results; authentication, rate-limit, and server failures remain errors.
- Archive, delete, and restore failures are rethrown to keep confirmation UI open for retry. Rename failures roll back the optimistic title because the caller closes its modal immediately.
- Attachment removal aborts local work and cleans associated previews or server drafts where supported.
- Request identifiers and current-value refs prevent stale asynchronous responses from mutating newer state.

## Integration Guidance

1. Mount the required chat runtime before using hooks that call `useRequiredChatRuntime`.
2. Supply endpoint builders and authenticated fetch behavior through the runtime rather than hard-coding hub routes.
3. Choose an adapter according to the backend transport: `useSseChatAdapter` for streamed HTTP turns or `useNatsChatAdapter` for NATS live tails.
4. Pass host callbacks only for capabilities the backend supports. The presence of a callback controls many affordances.
5. Keep composer reset and dialog selection wired through `useComposerScope` and `useChatDialogManager` so drafts and staged files cannot cross conversations.
6. Use the attachment upload hook's `pending` or `hasInflightUploads` state to disable sending until files are valid and ready.
7. Treat `isFetched`, `notFound`, and `isError` separately when rendering card entities.
8. Use `useProxiedImageUrl` for avatars, logos, covers, and other chat-adjacent images instead of resolving proxy endpoints manually.

## Source Files

The module's implementation is distributed across the following verified source files:

- [`use-ask-prompts.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-ask-prompts.ts)
- [`use-chat-attachment-image-gallery.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-chat-attachment-image-gallery.tsx)
- [`use-chat-attachments.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-chat-attachments.ts)
- [`use-chat-card-item.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-chat-card-item.ts)
- [`use-chat-dialog-manager.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-chat-dialog-manager.ts)
- [`use-chat-identity.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-chat-identity.ts)
- [`use-collapsible.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-collapsible.ts)
- [`use-composer-popups.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-composer-popups.ts)
- [`use-composer-scope.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-composer-scope.ts)
- [`use-editor-caret.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-editor-caret.ts)
- [`use-empty-state-config.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-empty-state-config.ts)
- [`use-managed-dialog-list.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-managed-dialog-list.ts)
- [`use-nats-chat-adapter.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-nats-chat-adapter.ts)
- [`use-openframe-attachment-previews.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-openframe-attachment-previews.ts)
- [`use-openframe-attachment-status-poll.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-openframe-attachment-status-poll.ts)
- [`use-openframe-attachment-uploads.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-openframe-attachment-uploads.ts)
- [`use-openframe-file-intake.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-openframe-file-intake.tsx)
- [`use-openframe-limit-refill.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-openframe-limit-refill.ts)
- [`use-playbook-records.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-playbook-records.ts)
- [`use-proxied-image-url.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-proxied-image-url.ts)
- [`use-record-command.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-record-command.ts)
- [`use-slash-commands.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-slash-commands.ts)
- [`use-slash-suggestions.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-slash-suggestions.ts)
- [`use-sse-chat-adapter.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-sse-chat-adapter.ts)
- [`use-thread-playbooks.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/hooks/use-thread-playbooks.ts)

## Summary

Chat Hooks is the orchestration boundary that keeps chat UI reusable across deployments. Its key design choices are host-supplied capabilities, a shared transport-independent engine, explicit conversation scoping, cancellation-safe asynchronous work, semantic error states, and dedicated attachment state machines. Together these hooks let an embedder assemble a complete chat surface without copying hub-specific networking or conversation logic into every component.
