# Chunk Processing And History

The Chunk Processing And History module provides the chat engine's boundary between live NATS chat chunks, the bound conversation thread, host-level side effects, and persisted dialog history. It contains two complementary capabilities:

- **Chunk processing** decodes one raw chunk, applies the resulting stream entry to the correct thread reducer, handles direct-message ownership, and reports non-thread events to the host.
- **GraphQL history** adapts OpenFrame's Mingo GraphQL documents to the chat engine's history backend, including paginated messages, dialog lists, dialog mutations, token usage, attachments, and capability-dependent fields.

The module is implemented in [`use-chat-chunk-processor.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/use-chat-chunk-processor.ts) and [`mingo-graphql-history.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/engine/mingo-graphql-history.ts).

## Module Position

Chunk Processing And History is a child of the frontend chat engine's transport and lifecycle area. It does not own the decoder, reducer, transport subscription, or GraphQL client. Instead, it supplies stable adapters that those surrounding systems can use.

```mermaid
flowchart LR
    Host["Chat host"] --> Transport["Chat transport"]
    Transport --> Processor["Chunk processor"]
    Processor --> Decoder["Bound thread decoder"]
    Decoder --> Entry["Chat stream entry"]
    Entry --> Reducer["Bound thread reducer"]
    Processor --> Observers["Host observers"]
    Host --> History["GraphQL history adapter"]
    History --> GraphQL["Mingo GraphQL endpoint"]
    History --> Backend["Chat history backend"]
    Backend --> Host
```

## Responsibilities

### Live Chunk Processing

The `useChatChunkProcessor` hook returns an identity-stable callback suitable for a long-lived subscription. For every raw input, the callback:

1. Uses the bound thread's decoder to turn the raw value into a `ChatStreamEntry`.
2. Drops entries whose decoded chunk list is empty.
3. Determines which direct-message chunks are echoes of the viewer's own sends.
4. Removes own echoes from the entry applied to the thread and supplies a display name for otherwise nameless incoming direct messages.
5. Applies the transformed entry to the bound thread.
6. Notifies optional observers about token usage, ticket events, dialog closure, approvals, offers, errors, and direct messages.
7. Optionally logs the decoded result and approval parts for diagnostics.

The hook deliberately leaves chunk meaning to the key-specific decoder and leaves message construction to the thread reducer. Its role is orchestration and policy wiring.

### Dialog History And Lists

The GraphQL adapters expose the history backend operations expected by the chat engine:

- Fetch a page of messages for one dialog.
- Fetch active or archived dialog pages.
- Fetch one dialog record and its stream state.
- Rename, archive, unarchive, or compact a dialog.
- Read token usage, including optional cache and compaction fields.
- Include optional attachments, unread counts, pending approvals, email metadata, applied rules, session notes, approval scopes, and playbook commands when the backend supports them.

The host supplies authentication and transport through `MingoGraphqlPost`. The module supplies query selection, variables, pagination mapping, feature flags, result normalization, and mutation error handling.

## Component Architecture

```mermaid
flowchart TD
    Raw["Unknown raw chunk"] --> Callback["Stable processor callback"]
    Callback --> Decode["thread.decode"]
    Decode --> Entry["ChatStreamEntry"]
    Entry --> Direct["Direct-message classification"]
    Direct --> Applied["threadEntryOf"]
    Applied --> Thread["thread.apply"]
    Entry --> SideEffects["observeChatEntry"]
    SideEffects --> Usage["Token usage"]
    SideEffects --> Ticket["Ticket event"]
    SideEffects --> Approval["Approval or offer resolution"]
    SideEffects --> Dialog["Dialog closure or error"]
    Entry --> Debug["Optional debug logging"]

    Post["MingoGraphqlPost"] --> MessageFactory["createMingoGraphqlHistory"]
    Post --> DialogFactory["createMingoGraphqlDialogs"]
    MessageFactory --> Messages["Paginated message result"]
    DialogFactory --> Dialogs["Dialog and list backend"]
```

## Core Types

### `ChatChunkObservers`

`ChatChunkObservers` defines callbacks for information that should be visible to the host but should not become ordinary thread messages:

| Callback | Trigger | Payload |
| --- | --- | --- |
| `onTokenUsage` | `data-token-usage` | Token usage data |
| `onDialogClosed` | `data-dialog-closed` | None |
| `onTicketEvent` | `data-ticket-event` | Ticket event data |
| `onOtherDirectMessage` | An incoming direct message that is not the viewer's echo | None |
| `onOwnDirectEcho` | The viewer's direct message is echoed by the stream | Stream sequence, when present |
| `onOfferResolved` | A non-pending escalation offer | Offer ID and approval status |
| `onApprovalResolved` | A tool approval response that is not its own row grant | Approval ID, status, and optional resolver name |
| `onError` | `data-error` | None |

Every callback is optional. The processor can therefore be used by hosts that need only thread updates, or by hosts that also maintain unread state, approval state, ticket state, and usage displays.

### `ChatDirectMessageRules`

Direct-message handling is configurable because the same chat stream can be viewed by different actors. The rules include:

- `ownDirectOwnerType`: identifies the owner type used when the viewer's own direct message returns from the backend.
- `ownUserId`: lazily supplies the signed-in user's identifier when messages include an author.
- `otherDisplayName`: supplies the fallback display name for a direct message with no author name.

The lazy user-ID function is read while each chunk is processed, so a host can update identity without replacing a long-lived subscription callback.

### `MingoGraphqlHistoryOptions`

`MingoGraphqlHistoryOptions` selects the chat-specific and optional message fields used by `createMingoGraphqlHistory`:

- `chatType` restricts history to one side of a dialog, such as an operator or ticket chat.
- `email` enables email sender and envelope fields.
- `attachments` enables message attachments and ticket-file receipts.
- `appliedRules` and `appliedSessionNotes` enable Mingo Memory information.
- `approvalRuleScopes` enables pending approval capabilities.
- `playbookCommand` enables playbook metadata.

Each optional feature may be a boolean or a function. Functions are evaluated for every message page, allowing a host to change capability decisions without rebuilding the adapter.

### `MingoGraphqlDialogsOptions`

`MingoGraphqlDialogsOptions` controls dialog-list behavior:

- `agentTypes` and `statuses` define the list scope.
- `chatType` selects the usage entry shown for the current chat.
- `pendingApproval` and `unread` request row-level status fields.
- `imageUrlOf` converts stored image data into a host-specific avatar URL.
- `tokenUsageSplit` enables a separate cache-split and compaction query.
- `attachments` requests the dialog-wide attachment count.

## Chunk Processing Flow

```mermaid
sequenceDiagram
    participant Subscription as NATS subscription
    participant Processor as Chunk processor
    participant Thread as Bound chat thread
    participant Host as Host observers

    Subscription->>Processor: Raw chunk
    Processor->>Thread: decode(raw chunk)
    Thread-->>Processor: Chat stream entry
    Processor->>Thread: Classify own direct echoes
    Processor->>Thread: apply(transformed entry)
    Processor->>Host: Notify non-thread observers
    Processor-->>Subscription: Return
```

### Decoding And Dropping

The callback accepts `unknown`, allowing the transport to pass its raw subscription value directly. The bound thread performs decoding. If decoding produces no chunks, the processor returns without mutating the thread or invoking observers. When debug logging is enabled, the dropped result is recorded as `DROPPED`.

### Direct-Message Ownership

`ownDirectEchoesOf` evaluates every chunk in an entry and returns the exact chunk objects identified as the viewer's own direct-message echoes. This set is computed once and reused for both thread transformation and observer notification, preventing inconsistent classification.

A chunk is eligible to be the viewer's own echo only when:

1. `ownDirectOwnerType` is configured.
2. The chunk is a `data-chat-participant` direct message.
3. Its owner type matches the configured owner type.
4. If a `userId` is present, it is absent from the configured identity or matches the viewer's ID.
5. If no `userId` is present, the supplied `answersOwnSend` function confirms a matching armed send.

Nameless direct messages are deliberately conservative. Without an armed matching send, they are treated as another person's message rather than silently discarding a message from another participant.

### Thread Transformation

`threadEntryOf` creates the entry that is applied to the reducer:

- Own direct echoes are removed because the optimistic message already represents the viewer's send.
- Nameless direct messages that remain are copied with `otherDisplayName` when configured.
- Entries are returned unchanged when neither direct-message rule is active.

The original entry remains available to `observeChatEntry`, so hosts can still receive `onOwnDirectEcho` notifications even though the echo is not drawn as a second thread row.

### Observer Semantics

`observeChatEntry` scans the original entry in order. It emits:

- Usage, closure, ticket, and error events directly from their corresponding chunk types.
- `onOtherDirectMessage` for a direct message not identified as an own echo.
- `onOwnDirectEcho` for each own echo, using the entry sequence.
- `onOfferResolved` only after an escalation offer leaves the pending state and has an ID.
- `onApprovalResolved` for approval responses except a tool's grant of its own row, which is not considered an answer to the user.

### Eviction Recovery And Hydration

A bound thread can replace its reducer instance behind an unchanged key when it is evicted. The hook observes `thread.evictionEpoch` and uses it to re-arm two effects:

- Persisted approval statuses are merged into the new reducer instance.
- The host-held `messages` snapshot is used to hydrate the new instance without expecting a replay.

The hydration effect intentionally does not restore an unfinished turn's busy phase and does not arm replay adoption. Ordinary hydration remains the responsibility of the thread store's normal hydration path.

### Stable Subscription Callback

The hook stores the latest thread, observers, direct-message rules, and debug switch in a ref updated after commit. The returned `useCallback` has no dependencies, so its identity remains stable for a long-lived subscription while each invocation still uses current host values.

## GraphQL History Flow

```mermaid
flowchart TD
    Request["History request"] --> Adapter["GraphQL history adapter"]
    Adapter --> Variables["Build query variables"]
    Variables --> Post["MingoGraphqlPost"]
    Post --> Server["Chat GraphQL server"]
    Server --> Result["GraphQL data"]
    Result --> Normalize["Normalize connection or node"]
    Normalize --> BackendResult["Chat history backend result"]
```

### Message Pages

`createMingoGraphqlHistory` returns a function accepting `dialogId`, `cursor`, and `limit`. It selects the message query with the current optional-field settings, builds variables with `mingoMessagesVariables`, and converts the returned connection through `mingoMessagesPage`.

A missing `messages` connection is normalized to an empty page with no cursor. This makes an absent history result safe for callers and prevents pagination from continuing when no connection exists.

### Dialog Pages

The dialog adapter uses a shared page function for active and archived lists. Requests include:

- Agent-type and status filters.
- Optional `MY` or `ALL` scope mapping.
- Search text, normalized to `null` when empty.
- Cursor pagination.
- Descending `lastActivityAt` ordering.

Each GraphQL edge becomes a `DialogItem`. The next cursor is present only when `pageInfo.hasNextPage` is true. Archived dialogs use the dedicated archived query and the `ARCHIVED` status.

### Dialog Normalization

`dialogItemOfNode` maps a GraphQL dialog node into the UI model:

- Uses the raw `dialogId` for selection and active-dialog matching.
- Maps `ARCHIVED` to the `archived` flag.
- Uses `New Chat` when the backend has not generated a title.
- Marks a recently created untitled dialog with `awaitsTitle` for up to ten minutes.
- Converts activity or creation timestamps into `Date` values.
- Preserves attachment counts when numeric.
- Maps owner identity, display name, and an avatar URL when available.

The adapter also maps a dialog's stream state to `IDLE`, `STREAMING`, or `null`; unknown backend values are not exposed as valid client states.

### Token Usage And Split Data

The selected chat's usage entry supplies input, output, total, and context token counts. Missing numeric totals default to zero. Optional split fields are included only when the backend reports a number:

- Uncached input tokens.
- Cache-read tokens.
- Cache-write tokens.
- Compaction threshold.

When enabled, split data is fetched separately and in parallel with the main dialog query. The split request waits up to four seconds. A timeout pauses further split requests for one minute; a schema refusal pauses them for thirty minutes. Other failures do not pause future attempts. The pause only grows, so a late refusal cannot shorten an already longer pause.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Waiting: Split requested
    Waiting --> Ready: Split returned
    Waiting --> TimeoutPause: Four second timeout
    Waiting --> RefusalPause: Schema refusal
    Waiting --> Ready: Temporary failure
    TimeoutPause --> Ready: One minute elapsed
    RefusalPause --> Ready: Thirty minutes elapsed
```

A split timeout does not block the main dialog record. The record is returned without split fields, while the original request may finish in the background. A late schema refusal still activates the longer refusal pause.

### Mutations And User Errors

Rename, archive, unarchive, and compact operations all use the same mutation helper. The helper posts an `input` object, selects the expected response field, and delegates user-error interpretation to `throwOnUserErrors`. GraphQL transport failures reject through `MingoGraphqlPost`; backend-declared user errors are also surfaced rather than silently treated as success.

## Error And Compatibility Model

`MingoGraphqlError` distinguishes a permanent schema refusal from a temporary failure:

- `refused: true` means the server could not execute the requested document, commonly because fields are not present in that backend schema. Retrying the same request immediately is not useful.
- Other errors, including ordinary `Error` instances, are treated as temporary by the split-reader policy.

The refusal check is structural rather than dependent only on `instanceof`, allowing a host that bundles a separate copy of the library to communicate the same refusal state.

Optional GraphQL fields are therefore opt-in. Hosts should enable them only for compatible backends. The message adapter requests optional fields on every page when enabled, while the dialog adapter evaluates dynamic capability functions on every dialog read.

## Integration Contract

A host integrating this module supplies:

1. A `BoundChatThread` with `decode`, `apply`, `mutate`, `hydrate`, `mergeApprovalStatuses`, and `evictionEpoch` behavior.
2. Optional direct-message rules and observers.
3. Optional current messages and persisted approval statuses for eviction recovery.
4. A `MingoGraphqlPost` implementation that applies authentication and posts to the host's GraphQL endpoint.
5. Dialog-list scope, agent types, statuses, and backend capability flags.
6. An image URL resolver when dialog owners can have stored images.

The module supplies the stable processing callback and the `ChatHistoryBackend` operations returned by the GraphQL factories. It does not choose authentication, transport subscription lifetime, UI rendering, or the server's GraphQL schema.

## Operational Considerations

- Keep the processor callback attached to the subscription for its full lifetime; its identity is intentionally stable.
- Treat `messages` as a parked snapshot for eviction recovery, not as a signal to replay the stream.
- Preserve the single `ownDirectEchoesOf` decision per entry so reducer and observer behavior cannot diverge.
- Configure `otherDisplayName` when a backend may omit author names from direct messages.
- Enable optional GraphQL fields only when the target backend supports them.
- Expect token-usage split data to be absent after a timeout, refusal, or before the retry pause expires.
- Use `debug` only when needed; approval logging serializes the parts of the last drawn message and can be verbose.

## Summary

Chunk Processing And History keeps live chat and persisted history consistent without coupling the host to decoder internals or GraphQL document details. The chunk processor protects against duplicate optimistic direct messages, restores evicted thread state, and exposes stream events through focused observers. The GraphQL adapters provide a normalized, paginated history backend with explicit compatibility controls, resilient token-usage enrichment, and consistent dialog mutations.
