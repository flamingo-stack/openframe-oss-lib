# Chat Engine And Transport

## Overview

The Chat Engine And Transport module is the frontend runtime for OpenFrame conversations. It presents one `UnifiedChatState` to chat surfaces while hiding whether answers arrive through a live NATS-style subscription or through a request-scoped asynchronous stream.

The module coordinates five concerns:

- Transport ports for publishing messages, opening streamed turns, receiving live events, and answering approvals.
- History ports for dialog lists, persisted messages, dialog records, and dialog mutations.
- A framework-independent thread store that decodes chunks, applies reducer state, batches deltas, hydrates history, and retains active conversations.
- Engine orchestration for selection, optimistic sends, reconnects, catch-up, approvals, refresh, and capability gating.
- React context and hooks that let panels share one long-lived engine instead of creating duplicate tails or dialog lists.

The module is implemented in the `openframe-frontend-core` package and is consumed by chat surfaces such as the OpenFrame operator experience and client-facing chat modes.

## Architecture Overview

```mermaid
flowchart LR
    Surface["Chat Surface"] --> Context["Chat Engine Context"]
    Context --> Engine["useChatEngine"]
    Engine --> Store["Chat Thread Store"]
    Store --> Reducer["Chat Stream Reducer"]
    Engine --> History["Chat History Backend"]
    Engine --> Transport["Chat Transport"]
    Transport --> Live["Live Tail"]
    Transport --> Stream["Request Stream"]
    Live --> Decoder["Stateful Chunk Decoder"]
    Stream --> Decoder
    Decoder --> Store
    History --> Store
```

`useChatEngine` is the composition boundary. A host supplies transport and history capabilities; the engine supplies message state, dialog operations, loading and connection status, approval actions, usage information, and refresh behavior.

The transport kind is fixed for the lifetime of an engine:

- A **live tail** publishes a send and receives the answer on a dialog subscription. NATS WebSocket and JetStream are examples.
- A **stream** opens a request whose response is an `AsyncIterable<UiChunk>`. The response itself carries the answer and may identify a server-minted dialog.

## Module Components

### Thread Store and Sides

See [Thread Store And Sides](thread-store-and-sides.md) for the detailed store contracts.

This area contains `ChatThreadStore`, `ChatThreadSnapshot`, and `BoundChatThread`. The store owns one decoder and reducer sequence per key, stable snapshots, delta batching, history hydration, optimistic sends, approval status merging, and safe LRU eviction. A bound thread is the identity-stable handle used by subscriptions and chunk processors.

`createChatDialogSidesStore` extends the model for dialogs with multiple views of one conversation. A key is represented as `(dialogId, side)` using a control-character separator. Non-delta events can project across sibling sides, allowing a client-side thread and an operator-side thread to observe shared approval and tool state without sharing their displayed messages.

`chatThreadReducerOptions` captures creation-time reducer policy, including whether administrative echoes represent the current viewer, a lazy signed-in user id, and model metadata callbacks.

### Transport and History

See [Transport And History](transport-and-history.md) for the detailed port definitions and GraphQL adapters.

`ChatLiveTailTransport` describes subscription-backed conversations. It can declare whether the tail replays missed events, whether publishing must wait for subscription, and which operations are available for stopping turns or resolving approvals. `ChatStreamTransport` describes request-backed turns, attachment conversion, document lookup narrowing, and server-minted dialog ids.

`ChatHistoryBackend` is capability-based. Each optional callback exposes one feature: dialog lists, message pages, dialog creation, record lookup, rename, archive, restore, deletion, or compaction. The absence of a callback hides that capability rather than emulating it.

`createMingoGraphqlHistory` and `createMingoGraphqlDialogs` adapt the OpenFrame GraphQL documents to these ports. They normalize dialog nodes, cursor pages, token usage, attachment options, pending approvals, unread counts, generated titles, and user errors.

### Engine and Streams

See [Engine And Streams](engine-and-streams.md) for the orchestration lifecycle.

`useChatEngine` owns active-dialog selection, managed versus controlled mode, history loading, connection state, catch-up, optimistic sends, stop behavior, approval actions, dialog capabilities, model and token readouts, and refresh timers. It can use an engine-local store or a module-level store supplied by the host.

`useStreamTurns` is the stream-only request coordinator. It prevents overlapping requests, maps each `UiChunk` into the current thread, handles aborts, records server-minted dialogs, and closes turns only after the reader has stopped. Approval answers are represented as new stream turns and preserve useful failure semantics when a request is refused or its outcome is unknown.

### Chunk Processing and Context

See [Chunk Processing And Context](chunk-processing-and-context.md) for observer and provider behavior.

`useChatChunkProcessor` is the live-event boundary. It decodes raw payloads through the key's one stateful decoder, removes the viewer's own direct-message echo when appropriate, applies the remaining entry to the reducer, and notifies observers about token usage, ticket events, dialog closure, errors, approval resolution, and direct-message activity.

`ChatEngineProvider` shares a single `UnifiedChatState` with descendant panels. `useChatEngineContext` returns the provided engine or `null`, allowing a panel without a host-provided engine to decide whether to create its own.

## End-To-End Data Flow

```mermaid
sequenceDiagram
    participant Panel as "Chat Panel"
    participant Engine as "useChatEngine"
    participant Port as "Transport Port"
    participant Store as "Chat Thread Store"
    participant Backend as "Chat Backend"

    Panel->>Engine: sendMessage(text, options)
    Engine->>Store: pushOptimisticSend()
    Engine->>Port: publish or openTurn()
    Port->>Backend: send request or publish event
    Backend-->>Port: live event or UI chunk
    Port-->>Engine: raw payload
    Engine->>Store: decode, batch, and apply
    Store-->>Panel: stable snapshot update
    Engine->>Backend: optional history refresh
```

For history, the engine fetches a page, converts backend rows to standard `ChatMessage` objects, computes the highest stream sequence, and enters the store through `hydrate`. Hydration also restores incomplete-tail state and configures whether a subsequent replay may adopt a partial assistant message.

## Live Tail Processing

A live tail follows this path:

1. The engine selects the active dialog and derives its history sequence.
2. The tail connects and reports subscription, replay, catch-up, or resynchronization events.
3. A raw payload passes through an optional host transform and the catch-up buffer when the tail does not replay.
4. `useChatChunkProcessor` decodes the payload once for the thread key.
5. The processor separates direct-message echo handling from observer notifications.
6. The thread store batches consecutive deltas and applies non-delta entries immediately, preserving ordering.
7. The reducer produces a reference-stable snapshot for subscribed views.

JetStream-style at-least-once delivery uses `redeliveryGate`. It resets when the dialog changes and rejects a numeric `streamSeq` that is not greater than the last delivered sequence. Payloads without a sequence pass through because they cannot be deduplicated by this rule.

Plain NATS WebSocket tails do not replay. On reconnect, the engine reads history first, buffers live events, then performs chunk catch-up before releasing the buffer. Replaying tails start after the highest sequence retained by history and request a history resynchronization after replay completes.

## Stream Processing

A stream transport has no live-tail subscription. `useStreamTurns` opens one request per message or approval response and consumes its `AsyncIterable<UiChunk>`:

- `beginSseSend` creates the optimistic user state and assistant placeholder.
- Each chunk is applied to the thread reducer.
- `dialogIdOf` can promote a draft into a server-created dialog.
- `stop` aborts the request and marks the partial turn as stopped while retaining received content.
- A request refusal is distinguished from an unknown failure.
- The reducer is flushed before the turn is settled, preventing an empty placeholder or pending delta from surviving completion.

Approval answers update the relevant tool parts optimistically, stream the answer, and then mark unanswered parts with either a refusal message or an outcome-unknown message. This prevents a card from remaining indefinitely in a loading state after a failed or interrupted request.

## State, Retention, And Eviction

The store deliberately separates reducer state from view state. A `ChatThreadSnapshot` contains the message array, streaming phase, current streaming message id, and the full reducer state, including approval statuses and usage data.

The retention policy follows what is displayed:

- `setActiveKeys` pins keys currently visible on screen.
- Other reducers are eligible for LRU eviction unless a live stream guard protects them.
- Before eviction, the dialog store parks messages, sequence cursors, approval statuses, pending echoes, and replay flags.
- The next access recreates the reducer and restores the parked state before publishing a snapshot.
- `evictionEpoch` lets React bindings repeat one-shot hydration work against the replacement reducer.

This design keeps memory bounded without losing an in-progress conversation when a panel unmounts or a user changes dialogs.

## Dialog Modes And Sides

The engine supports three selection modes:

- **Managed mode:** `history.fetchDialogs` exists, so the engine owns the list and selection.
- **Controlled mode:** the host supplies `dialogId`, including `null` for no active dialog.
- **Single-thread mode:** no list and no controlled id leaves selection to the engine; this is useful for a client chat with one visible conversation.

A side-aware engine must use a store created by `createChatDialogSidesStore`. The engine validates this invariant and fails early if a side is configured with a store that treats the side key as a plain dialog id.

## History And GraphQL Normalization

The GraphQL adapters keep backend-specific details outside the engine:

- Message pages may arrive as historical rows or already-normalized thread messages.
- Dialog lists are sorted by latest activity and use cursor pagination.
- Dialog records include ownership, archive state, generated-title hints, stream state, and token usage.
- Token usage may be supplemented by a separate cache-split query with bounded timeout and refusal backoff.
- Email and attachment fields are opt-in because unsupported backend schemas can refuse those queries.
- Mutations route GraphQL user errors through a common error helper.

The engine treats a missing first page carefully. A dialog that is not readable is left only when it has no local messages and was not freshly created by the current flow. This prevents a transient propagation delay after dialog creation from discarding a user's send.

## Optimistic Sends And Ordering Guarantees

Optimistic sends are recorded by the reducer, which tracks the echo expected from the backend. The engine waits before publishing when history must load first or when a replaying tail has not subscribed. This avoids both lost starts and history replacing a just-typed message.

Important ordering rules are centralized in the store:

- A pending delta batch is flushed before switching keys or mutating reducer state.
- Non-delta entries are applied after the batch that precedes them.
- Sibling reducers are created before cross-side projection and synchronized afterward.
- History is prepended around in-flight sends rather than replacing them.
- An approval status learned from the live stream takes precedence over persisted status.

## Capabilities And Failure Handling

The public engine state exposes operations only when the corresponding backend capability exists. Examples include archive, rename, compaction, escalation actions, dialog lists, and archived-dialog browsing.

Failure behavior is intentionally differentiated:

- A refused send retracts its optimistic row when the host identifies the error as a server refusal.
- A transport or connectivity failure can leave a failure row and returns the composer to idle.
- A user stop keeps partial content and does not present it as a send failure.
- Approval failures restore the prior optimistic status and notify `onActionError`.
- A lost turn end can be recovered by polling the dialog record until the backend reports `IDLE`.

## Integration Guidance

A host integrating the module should:

1. Choose a live-tail or stream transport and keep its kind stable for the engine's lifetime.
2. Supply history callbacks only for capabilities the backend supports.
3. Use a long-lived `ChatThreadStore` when chat state must survive panel unmounts.
4. Pass a side-aware store when one dialog has independently displayed client and operator threads.
5. Provide stable identity and authentication thunks for direct-message and optimistic-echo classification.
6. Use `ChatEngineProvider` when multiple surfaces need the same list, selected dialog, and live tail.
7. Treat `dialogError`, `connectionState`, `isMessagesLoading`, and `isLoading` as separate states rather than collapsing them into one spinner.
8. Ensure a replaying backend supplies monotonically increasing stream sequences and that a non-replaying backend supplies `fetchChunks` for catch-up.

## Related Module Documentation

- [Thread Store And Sides](thread-store-and-sides.md)
- [Transport And History](transport-and-history.md)
- [Engine And Streams](engine-and-streams.md)
- [Chunk Processing And Context](chunk-processing-and-context.md)

## Published Package Context

The module is part of the published npm package `@flamingo-stack/openframe-frontend-core`, version `0.0.108`, from the OpenFrame OSS Library. The library also publishes related Maven and Rust artifacts, but this module's documented implementation is TypeScript and React frontend code.
