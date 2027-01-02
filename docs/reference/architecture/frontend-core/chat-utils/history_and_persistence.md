# History And Persistence

The History And Persistence module provides the client-side boundary between persisted chat conversations and the live message stream. It reconstructs historical rows into the same `ChatMessage` shape used by realtime chunks, reconciles persisted and synthetic messages without losing in-flight turns, preserves pagination order, and supplies the conversation-id and conversation-list clients used by the SSE and Guide chat experiences.

The module is intentionally split into three responsibilities:

- **History reconstruction** converts GraphQL historical rows into renderable chat messages.
- **History reconciliation** combines fetched history with messages already held by a host store.
- **Conversation persistence and management** stores the server-issued conversation identifier and exposes list, rename, archive, and restore operations.

The implementation is pure where possible. Hosts decide when to fetch, merge, prepend, or write to a store; History And Persistence defines how the data is interpreted and combined.

## Module Scope

History And Persistence is located under `openframe-frontend-core/src/components/chat/utils`. Its core components are implemented in four files:

- [`history-merge.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/history-merge.ts) contains reconciliation, pagination, deduplication, and freshness logic.
- [`process-historical-messages.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/process-historical-messages.ts) converts persisted rows into `ChatMessage` instances.
- [`chat-conversation-storage.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/chat-conversation-storage.ts) persists a server-minted conversation identifier in namespaced local storage.
- [`chat-conversations-api.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/utils/chat-conversations-api.ts) provides the conversation-list HTTP contract.

The module does not generate conversation identifiers, own the message store, or decide when a host should refetch data.

## Architecture Overview

```mermaid
flowchart LR
    Host["Chat Host"] --> HistoryAPI["History Endpoint"]
    Host --> Live["Realtime Chunk Stream"]
    HistoryAPI --> Rows["Historical Message Rows"]
    Rows --> Processor["processHistoricalMessages"]
    Live --> LiveReducer["Realtime Message Reducer"]
    Processor --> Merge["mergeHistoryWithRealtime"]
    LiveReducer --> Merge
    Merge --> Thread["Chronological Chat Thread"]
    Host --> Storage["Conversation Storage"]
    Storage --> ConversationId["Server-Minted Conversation ID"]
    Host --> Conversations["Chat Conversations API"]
    Conversations --> Dialogs["Dialog List and Mutations"]
```

The central invariant is that historical and realtime messages must render as one thread. A persisted message and its client-minted realtime twin may have different identifiers, so reconciliation uses stream sequence numbers, request identifiers, content, role, author type, and message shape as appropriate.

## Historical Message Reconstruction

`processHistoricalMessages` accepts persisted `HistoricalMessage` rows and returns a `ProcessHistoricalMessagesResult` containing a chronological `messages` array. It uses the same decoder and chunk application path as live messages:

1. Create a Mingo decoder and wire state.
2. Apply the optional chat-type filter.
3. Classify each row as a system row, ticket-files receipt, user row, or assistant-turn row.
4. Decode row entries into `UiChunk` values.
5. Apply ordinary chunks through `applyChunkToMessages`.
6. Flush assistant turns when a user or standalone system row begins, or at the end of the input.
7. Attach persisted metadata such as author information, timestamps, model/provider labels, attachments, context items, and the highest persisted stream sequence.

```mermaid
flowchart TD
    Input["Historical Message Rows"] --> Filter["Apply Chat Type Filter"]
    Filter --> Kind{{"Row Kind?"}}
    Kind -->|"System"| System["Create System Row"]
    Kind -->|"Ticket Files"| Receipt["Create Ticket Files Receipt"]
    Kind -->|"User, Admin, or Email"| User["Create User Row"]
    Kind -->|"Assistant"| Decode["Decode Message Data"]
    Decode --> Apply["Apply UiChunk Values"]
    Apply --> Turn["Accumulate Assistant Turn"]
    User --> Flush["Flush Open Turn"]
    System --> Flush
    Receipt --> Flush
    Turn --> Boundary{{"Next Row Ends Turn?"}}
    Boundary -->|"Yes"| Flush
    Boundary -->|"No"| Filter
    Flush --> Output["Chronological ChatMessage List"]
```

### User And Email Rows

Rows owned by a client, administrator, or email sender are represented as `role: 'user'` messages. The processor preserves the source of the message through `authorType` and resolves display metadata as follows:

- Email authors use the sender name, then the sender address, then `Email`.
- Administrators use their first and last name when available, otherwise `Admin`.
- Other user rows default to `You`.
- An administrator profile image becomes the message avatar.
- Email parts become a `data-email` part with direction, addresses, subject, quoted text, delivery state, and automatic-delivery metadata.
- Attachments are attached once, on the final body generated for the row.
- Text context items are normalized to `{ type, id, label }`, using the identifier as the label when the persisted wire format has no label.

An email or attachment-only row still produces a message with an empty text body when necessary, so the sender and attachment remain visible even without ordinary text.

### Assistant Turns

Assistant rows do not necessarily correspond one-to-one with rendered messages. Several persisted rows can form one assistant turn. The processor opens a turn on the first assistant row, applies all decoded chunks to that turn, and gives the resulting message the identifier of the last row in the turn. This provides a stable React key when a page boundary splits the rows that compose a turn.

A turn containing only source parts is removed because it has no visible body. Model metadata is copied from assistant-owned rows, including the model identifier, display label, and provider name.

Approval and escalation state can come from a status map supplied by the host. Known approval results override stale or incomplete row data, and known escalation states replace pending offers. This lets a historical reload show current resolution state even when the result row is outside the fetched page.

### Standalone System Rows And Ticket Receipts

System entries terminate any open assistant turn and become independent system messages. Ticket-file entries are similarly represented as system messages containing an `openframeTicketFiles` receipt. A ticket-files row with no usable receipt is skipped because it has nothing meaningful to render.

For ticket events, a single-entry row's `lastChunkStreamSeq` is passed to the decoder as the event identity. Bundled rows are not stamped this way because their row-level sequence belongs to the final chunk and could otherwise be assigned to the wrong event.

## History And Realtime Reconciliation

`mergeHistoryWithRealtime` accepts processed history, the host's existing messages, and optional sequence metadata. It returns one chronological list containing older retained messages, the current persisted window, and realtime messages not represented by that window.

The function is designed for asynchronous persistence. A live stream can be ahead of the database, a history page can be stale, and a replay can mint fresh synthetic identifiers for a turn that is already persisted. The merge therefore avoids treating identifier equality or wall-clock age as sufficient proof of coverage.

### Merge Inputs

`HistoryMergeInput` contains the following important fields:

| Field | Purpose |
| --- | --- |
| `processedHistory` | All fetched history already converted into chronological `ChatMessage` values. |
| `rawHistoryIds` | Optional raw row identifiers, used when processing merged or renamed rows changes their rendered identifier. |
| `existingMessages` | Messages currently held by the host, including realtime and prior merge results. |
| `streamingMessageId` | The active streaming message that must not be dropped. It must be cleared when the stream is no longer active. |
| `historyFetchedAt` | Fetch timestamp used as a legacy freshness fallback. |
| `historyMaxStreamSeq` | Highest persisted chunk sequence in the fetched snapshot. |
| `realtimeSeenStreamSeq` | Highest sequence consumed by the client for this dialog. |

An empty history snapshot returns `existingMessages` unchanged. This protects a fresh conversation from persistence lag and prevents an empty response from erasing messages that the user has already seen.

### Coverage Signals

The preferred coverage signal is the persisted stream sequence. When both the history and realtime sides have positive sequence values, history covers realtime when `historyMaxStreamSeq` is at least `realtimeSeenStreamSeq`.

For individual synthetic messages, the implementation improves this global signal with per-role coverage. It calculates the highest persisted `metadata.streamSeq` independently for assistant and user roles. A synthetic message is dropped only when a persisted row of the same role has reached that message's sequence. This prevents a later row from another role from falsely covering an interrupted or asynchronously persisted turn.

When sequence metadata is unavailable, the implementation falls back to timestamps. A synthetic created after `historyFetchedAt` cannot be represented by the snapshot and is retained. This fallback is deliberately weaker because replayed chunks can mint fresh identifiers and timestamps for older turns.

### Twin Recognition

When IDs differ, the merge identifies possible copies using `TwinSignals`:

- Tool-call, approval, batch, and escalation-offer identifiers identify a turn.
- Assistant answer text identifies a turn when no request identifier exists. Prefix matching handles a persisted answer that is shorter or longer because streaming appended text.
- User content is keyed by author kind plus text and attachments. The author kind prevents a technician message with the same text from being mistaken for the current user's message.

`TwinVerdict` classifies a candidate as `twin`, `distinct`, or `unknown`. Unknown is important: an empty tool-only or textless row has no safe identity signal and must not be discarded merely because no match was found.

### Synthetic Identifier Classes

The exported `SYNTHETIC_REALTIME_ID_PREFIXES` is the shared contract for client-minted realtime rows:

- `assistant-` and `stream-` identify assistant streaming bubbles.
- `user-` identifies peer `MESSAGE_REQUEST` echoes.
- `direct-` and `system-` identify persisted administrative or system messages replayed by JetStream.

`optimistic-` IDs represent host-minted sends in flight and are handled separately. `welcome-` IDs are intentionally not treated as persisted twins because welcome bubbles are not stored server-side.

### Trailing Turn Protection

Persistence is asynchronous per chunk. A history snapshot can contain only the approval portion of an assistant turn while the realtime copy already contains reasoning, text, and approval parts. The merge compares body size and request keys:

- If the realtime copy is still streaming or visibly richer, history's partial trailing row is removed and the realtime copy is pinned.
- If history is at least as complete, the realtime copy is dropped.
- The same-id adoption rule protects a persisted Mongo ID that a stream processor has adopted and then enriched with later chunks.
- A content-equality fallback removes a replayed assistant synthetic when its rendered answer text exactly matches the trailing persisted answer, even if sequence stamps are temporarily behind.

Pinned messages bypass normal ID and window filtering so that removing the history copy cannot accidentally remove the richer realtime copy as well.

### Ticket Event Deduplication

Ticket lifecycle receipts are persisted as standalone rows. A live message can contain several receipts while its stream sequence advances. Once history includes a receipt sequence, the merge removes only that receipt part from the live message. The rest of the live message remains intact, and a message is removed only if no parts remain and it is not the active streaming message.

## Window Boundaries And Ordering

History is fetched newest-first in fixed-size pages, while the host store is chronological. The merge identifies the first history row already present in the existing thread as the window boundary. Rows before that boundary remain older content; rows at or after it are evaluated as the current persisted window or live tail.

This shape-based boundary is preferred over clocks because:

- A ticket preview or other host-minted row may have a misleading timestamp.
- A replayed synthetic can have a fresh timestamp even though it represents an old turn.
- A history page may contain only part of an assistant turn.
- The visible thread may already contain rows older than the current fixed-size history window.

Rows older than the current window are kept verbatim at the front of the result. Persisted rows that are outside the window and have no live bridge can be discarded from the current store because a future older-page request can refetch them.

## Pagination And Refetch Helpers

### `flattenMessagePagesChronological`

This helper converts pages ordered newest-first, with messages within each page also newest-first, into one chronological list. It returns an empty list for an absent page collection.

### `maxPersistedStreamSeq`

This helper scans raw pages and returns the maximum numeric `lastChunkStreamSeq`. It returns `0` when no page or stamped row exists. Hosts can use the result both for merge coverage and as a JetStream replay start offset.

### `computeHistoryPrepend`

Used when an older page arrives through pagination, this helper:

1. Finds the first row already present as the pagination boundary.
2. Selects only rows before that boundary for insertion.
3. Excludes persisted twins of live rows still shown above the boundary.
4. Produces an optional `boundaryUpdates` value when the shared boundary row has richer or changed parts.
5. Returns `null` when there is no insertion or update to apply.

Assistant twins are matched by request IDs or by the persisted answer being an extension of the live answer. User twins use counted content matches so repeated prompts are paired with the nearest appropriate occurrence rather than all being collapsed.

### `refetchedFirstPageThread`

This helper preserves older content when a first page is fetched again over a thread that already contains that page. It requires the page's second row to be the existing boundary and the page's first row to be immediately before it. If the older prefix contains client-minted rows, it returns `null` because the relationship is no longer safe to infer.

### `rowsDrawnDuringRead`

A first-page read can overlap with new live rows. This helper finds client-minted rows added after the read began that the replacement page does not contain. Sequence-stamped rows are retained when their sequence is beyond the page maximum; unstamped rows are retained when no same-role text in the newly read page proves that they were persisted.

## Conversation Identifier Storage

`createChatConversationStorage` returns a validated local-storage adapter for `PersistedChatConversation`. The stored `conversationId` is always server-minted and is received from the stream's message metadata. The client never invents a conversation identifier.

The storage namespace is based on the chat source and, when present, the lowercased proxy-auth email:

```text
mingo-chat-<source>[-u-<encoded-email>].conversation
```

The adapter resolves the namespace on every read and write. Consequently, an identity change during a page lifetime automatically switches storage partitions instead of reusing another identity's conversation.

The adapter also provides SSR safety, exception handling, validation, quota-failure logging, and dynamic namespacing. `pruneStaleChatConversationStorage` removes stale keys belonging to the exact source, including retired raw and versioned key shapes. It deliberately does not remove hyphen-extended sibling sources, such as a source named `openframe-dashboard` when the active source is `openframe`.

## Conversation List API

`createChatConversationsApi` creates the HTTP client for conversation-list operations. It removes trailing slashes from the configured base URL and uses `embedAuthedFetch` without overriding credentials. This preserves the default same-origin cookie behavior used to identify anonymous or embedded visitors.

### Endpoints

| Operation | Request |
| --- | --- |
| Fetch dialogs | `GET <base>?status=active\|archived&limit=&cursor=&search=` |
| Rename | `PATCH <base>/<id>` with `{ "title": "..." }` |
| Archive | `PATCH <base>/<id>` with `{ "archived": true }` |
| Restore | `PATCH <base>/<id>` with `{ "archived": false }` |

Responses are narrowed defensively. Dialog rows without a non-empty string ID are ignored, missing titles become `Untitled chat`, valid ISO timestamps become `Date` values, and malformed timestamps are omitted. The list response is unwrapped before reading `dialogs` and `nextCursor`.

Failed requests are converted into errors using the server's error-message reader, with an operation-specific fallback that includes the HTTP status code.

## End-To-End Data Flow

```mermaid
sequenceDiagram
    participant Host as Chat Host
    participant Store as Conversation Storage
    participant Stream as Realtime Stream
    participant API as History API
    participant Process as History Processor
    participant Merge as History Merge
    Host->>Store: Read server conversation ID
    Host->>Stream: Open or resume conversation
    Stream-->>Host: Receive chunks and update live store
    Host->>API: Fetch historical pages
    API-->>Process: Return persisted rows
    Process-->>Merge: Produce chronological history
    Host->>Merge: Supply live messages and sequence watermarks
    Merge-->>Host: Return one deduplicated thread
    Host->>Store: Save server conversation ID from metadata
```

## Operational Invariants

Maintainers changing this module should preserve these invariants:

1. **Do not generate conversation IDs in the browser.** The persisted value must come from the server.
2. **Do not treat an empty history page as authoritative deletion.** Persistence can lag realtime delivery.
3. **Prefer sequence coverage to wall-clock age.** Replays make timestamps unreliable.
4. **Use per-role sequence coverage when row-level stamps exist.** A user row must not cover an unrelated assistant turn.
5. **Never drop the active streaming message.** Hosts must pass only the currently active streaming ID.
6. **Keep `welcome-` and optimistic-message semantics distinct.** They are not persisted twins in the same way as stream-generated rows.
7. **Preserve chronological ordering across pagination.** Older rows belong before the current history window.
8. **Use counted matching for repeated user content.** Equal text does not imply equal turns.
9. **Keep historical and live decoding aligned.** Historical rows must pass through the same decoder and chunk application semantics as live chunks.
10. **Keep local-storage cleanup source-bounded.** A source must never prune a sibling source's keys.

## Failure And Recovery Behavior

- **Persistence lag:** realtime messages remain visible until history proves coverage.
- **Mid-stream refetch:** the active or richer realtime copy is pinned instead of being replaced by a partial persisted row.
- **Replay after reconnect:** sequence and twin recognition remove replayed synthetic duplicates.
- **Repeated prompts:** positional user-content matching retains a newer repeated send when history contains only an older occurrence.
- **Missing sequence stamps:** timestamp and content fallbacks preserve compatibility with legacy transports.
- **Malformed dialog rows:** invalid rows are skipped without failing the entire conversation list.
- **Unavailable local storage:** storage errors are non-fatal; the chat can continue using server-side history.

## Testing Considerations

Tests for this module should exercise combinations rather than isolated happy paths. Important scenarios include:

- A history snapshot that is empty while the realtime store contains completed messages.
- A persisted assistant row that is a partial approval or tool turn.
- A replay-minted assistant synthetic whose timestamp is newer than the fetch but whose turn is already persisted.
- An interrupted assistant turn whose sequence is not covered by another role's later sequence.
- Two identical user prompts, with only the first present in history.
- Ticket receipts where history contains some, but not all, live receipt parts.
- A first-page refetch with an older prefix and a first row that is only a partial turn.
- An older page whose rows are persisted twins of still-visible synthetic rows.
- Proxy identity changes while the application remains mounted.
- Stale storage keys for a source with a hyphenated sibling source.
- Conversation-list responses with invalid rows, missing timestamps, or server error envelopes.

## Public Components Summary

| Component | Responsibility |
| --- | --- |
| `HistoryMergeInput` | Defines the history, realtime, freshness, and sequence inputs to reconciliation. |
| `HistoryPrependResult` | Describes older messages and an optional boundary update. |
| `TwinSignals` | Captures request-key, assistant-text, and user-content evidence for twin detection. |
| `ProcessHistoricalMessagesResult` | Wraps the chronological messages reconstructed from persisted rows. |
| `PersistedChatConversation` | Defines the validated server-minted conversation identifier stored locally. |
| `ChatConversationsApi` | Defines conversation listing and rename, archive, and restore operations. |

Together, these components make persisted chat history behave like a continuation of the live stream rather than a competing source of truth.