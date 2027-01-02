# Stream Turns

## Overview

The Stream Turns module is the engine-internal controller for request/response chat transports. It coordinates a single streaming turn from the moment a message or approval is submitted until the response reader stops, while routing each UI chunk into the chat thread reducer.

The module is implemented by `useStreamTurns` and is run by the chat engine. Hosts do not call it directly. It works with a `ChatStreamTransport`, a `ChatThreadStore`, and callbacks that let the engine open a server-minted dialog and settle a completed turn.

A stream turn differs from a live tail: the request response is itself the ordered answer. The module therefore owns the active request, abort behavior, stream lifecycle, optimistic state transitions, approval continuation, and handling for a dialog whose identifier has not yet been returned by the server.

## Responsibilities

Stream Turns provides the following public contract through `StreamTurns`:

- `send` submits a user message and returns `true` for a completed, refused, or user-stopped request that was handled by the stream lifecycle, and `false` for a transport failure or an unavailable stream.
- `answer` answers a pending approval card, including every still-pending row in the same approval batch.
- `stop` ends the visible turn in place. Text already received remains in the thread and the turn is marked as aborted.
- `abort` abandons stream writing when the user leaves or switches dialogs. It also prevents a delayed dialog name from reopening the abandoned chat.
- `streamOpen` exposes request-to-reader activity to the UI and engine.
- `writingMessageId` preserves the message being written while the reader is still draining, even after a finish chunk has stopped naming it.

The module deliberately keeps stream-specific behavior out of the host. The host supplies transport and storage capabilities; Stream Turns applies the protocol rules consistently.

## Architecture Overview

```mermaid
flowchart LR
    Engine["Chat Engine"] --> Turns["Stream Turns"]
    Turns --> Transport["Chat Stream Transport"]
    Transport --> Backend["Streaming Chat Backend"]
    Turns --> Store["Chat Thread Store"]
    Store --> Reducers["Message And Chunk Reducers"]
    Turns --> Minted["Dialog Mint Callback"]
    Turns --> Settled["Turn Settled Callback"]
    Protocol["Chat Protocol Types"] --> Turns
```

### Component Boundaries

| Component | Role in Stream Turns |
|---|---|
| `useStreamTurns` | Owns send, approval, stop, abort, naming, and reader lifecycle. |
| `ChatStreamTransport` | Opens a message or approval request and returns an asynchronous UI chunk stream. |
| `ChatStreamTurn` | Describes either a new message turn or an approval response turn. |
| `ChatThreadStore` | Applies optimistic commands and received chunks to the active thread. |
| `UiChunk` | Carries stream events such as start, content, finish, approval response, and tool errors. |
| `ChatTurnRefused` | Identifies a server refusal where the action did not run and may include server wording. |
| `onMinted` | Opens and associates a dialog created by the server during the first stream. |
| `onSettled` | Notifies the engine after a non-aborted turn has completely settled. |

## Turn Lifecycle

A message turn has two related controllers. The outer controller, stored in `abortControllerRef`, controls whether Stream Turns still owns the visible stream. The request controller passed to `openTurn` can continue briefly when a stopped first message still needs to receive the server-minted dialog name. This separation prevents a stopped unnamed request from losing the server response needed to complete naming, while preventing later chunks from being written into the visible thread.

```mermaid
sequenceDiagram
    participant User
    participant Turns as Stream Turns
    participant Store as Chat Thread Store
    participant Transport as Chat Stream Transport
    participant Server as Streaming Backend

    User->>Turns: send(text, options)
    Turns->>Store: beginSseSend
    Turns->>Transport: openTurn(message turn, request signal)
    Transport->>Server: request
    Server-->>Transport: UI chunks
    Transport-->>Turns: async chunk stream
    Turns->>Store: apply chunk
    Turns-->>User: streamOpen and rendered state
    User->>Turns: stop or wait
    Turns->>Store: abort chunk or endSseTurn
    Turns-->>Engine: onMinted and onSettled as applicable
```

### Starting a Message Turn

`send` follows these steps:

1. It rejects immediately when no stream transport exists or another stream is still writing.
2. It reads the current thread key and converts attachments with `filePartsOf`, when supplied.
3. It optimistically calls `beginSseSend`, creating the user bubble, assistant placeholder, and thinking phase in one reducer command.
4. It opens an `AbortController` and marks the stream as open.
5. If a previous first request is still naming a dialog, it waits for that naming operation before sending. If the new request was aborted during the wait, the result reflects whether the old chat was left.
6. It builds a message `ChatStreamTurn` containing the current dialog ID, text, files, optional command override, and optional playbook request.
7. It passes the turn to `streamInto`, which applies chunks in order.
8. It flushes pending deltas, ends the SSE turn if this request still owns the stream, and calls `onSettled` for a non-aborted request.

A command override narrows retrieval for actions such as a card's Discuss operation. A playbook request is carried through the same stream path and is associated with the optimistic send.

## Applying Stream Chunks

`streamInto` binds the requested thread key before reading. For each chunk it:

- derives a dialog ID with `dialogIdOf`, when the transport provides that function;
- detects a newly minted dialog by comparing the chunk's ID with the current dialog ID;
- calls `onMinted` once for a newly named dialog, including whether the turn is hidden;
- clears the unnamed-request marker when a start or later chunk establishes the dialog name;
- enriches interrupted approved turns with approval outcome metadata;
- ignores visible writes after the outer stream has been stopped, except for the limited naming path; and
- applies the chunk through the thread reducer.

The reducer remains the source of truth for message assembly. Stream Turns does not concatenate response text itself.

```mermaid
flowchart TD
    Open["Open Turn"] --> Read["Read Next UI Chunk"]
    Read --> Name{"Dialog ID Available?"}
    Name -->|"Yes And Newly Minted"| Notify["Call onMinted"]
    Name -->|"No Or Existing"| Apply["Apply Chunk To Thread Store"]
    Notify --> Apply
    Apply --> More{"More Chunks?"}
    More -->|"Yes"| Read
    More -->|"No"| Flush["Flush Pending Deltas"]
    Flush --> Settle["End Turn And Notify Settlement"]
```

## Dialog Naming And Abandonment

The first message can have a null dialog ID. In that case, the backend may mint a dialog and identify it inside the stream. Stream Turns tracks this request in `unnamedRef` and waits on a short-lived naming record when a user stops before the name arrives.

`NAMING_LIMIT_MS` limits this special wait to ten seconds. During that period:

- a normal stop aborts the visible stream but allows the naming request to finish when possible;
- a subsequent send waits for the naming promise so it does not race the first request;
- leaving the dialog marks the naming record as `left` and aborts it; and
- an abandoned request cannot call `onMinted` to reopen a dialog that the user has already left.

This is a lifecycle safeguard rather than a retry mechanism. Stream Turns does not replay a message whose server-side outcome is uncertain.

## Approval Turns

Approval responses use the same stream path as messages but have different message semantics. The approval flow is:

1. `answer` rejects if no stream transport exists or another turn is active.
2. The store is flushed and the newest message containing the requested pending approval is located.
3. All still-pending parts sharing the approval ID or batch ID receive a `tool-approval-response` chunk.
4. The answered card is continued when it is the normal card message. For a playbook step, the answer is placed on the latest assistant message when one exists; otherwise a new assistant turn is started.
5. The approval `ChatStreamTurn` is sent with the original message, selected parts, approval decision, and optional reason.
6. After the reader stops, any requested parts still in `approval-responded` state receive a tool output error.
7. A refusal uses the server message or `APPROVAL_REFUSED`. Any other unanswered outcome uses `APPROVAL_OUTCOME_UNKNOWN` and is marked as outcome-unknown.

The distinction is important: a refusal means the server explicitly said the action did not run, while an interrupted or otherwise failed request may have reached the backend and therefore cannot safely be represented as a clean denial.

```mermaid
flowchart TD
    Click["Approval Decision"] --> Find["Find Newest Pending Approval Card"]
    Find --> Batch["Include Pending Parts In Same Batch"]
    Batch --> Respond["Apply Approval Response Chunks"]
    Respond --> Continue["Continue Card Message Or Start Assistant Turn"]
    Continue --> Stream["Open Approval Stream"]
    Stream --> Result{"Every Part Answered?"}
    Result -->|"Yes"| Complete["Complete Turn"]
    Result -->|"No And Refused"| Refused["Write Server Refusal Error"]
    Result -->|"No And Outcome Unknown"| Unknown["Write Unknown Outcome Error"]
    Refused --> Complete
    Unknown --> Complete
```

### Approval Outcome Constants

- `APPROVAL_REFUSED`: indicates an explicit server refusal without a more specific server message.
- `APPROVAL_OUTCOME_UNKNOWN`: indicates that the request stopped before confirming whether the action ran. The UI should ask the user to check before retrying.

For an interrupted approved playbook step, `withApprovalOutcome` flushes the store and inspects the affected tool calls. It attaches `interruptedApproval` metadata as `unknown` or `ran` when the stream finished with an interrupted reason and the approval had been accepted.

## Stop Versus Abort

These operations intentionally have different meanings.

| Operation | Visible text | Reader | Request | Intended use |
|---|---|---|---|---|
| `stop` | Preserved and marked with an abort chunk | Stopped from writing visible output | Aborted, with limited naming continuation | User presses Stop during an active turn. |
| `abort` | No additional stream output | Stopped | Aborted immediately, including pending naming | User leaves, switches dialogs, or discards the active stream. |

`stop` calls `store.flush` first so already buffered deltas are visible, then applies an abort chunk with reason `user`. `abort` only ends stream ownership and naming; it does not add a user-facing abort row to the thread.

## Concurrency And Ownership

Only one active stream belongs to the hook at a time. `abortControllerRef` is the ownership token. `openStream` installs a controller, while `closeStream` succeeds only when the supplied controller is still current. This prevents an older reader from clearing state belonging to a newer request after a stopped stream has been followed by another send.

`isStreamWriting` treats an aborted controller as no longer writing. This permits the engine to accept a new action after a user stop, even if the old asynchronous reader still has cleanup work to perform. The old reader can no longer write visible chunks because `streamInto` checks the outer signal before applying them.

The callback bundle is mirrored in `portsRef`. Long-lived asynchronous readers therefore use the latest transport, dialog accessors, and callbacks rather than closures captured by an earlier render.

## Error Handling

Message and approval turns handle errors differently according to the certainty of the outcome.

### Message Errors

- Missing transport or an active stream returns `false` without changing the thread.
- An abort is treated as handled. Partial content remains and no failure row is added.
- A non-abort error flushes the store, writes `failTurn` with the error message, and returns `false`.
- A successful non-aborted turn settles only after buffered deltas have been flushed and the turn has ended.

### Approval Errors

Approval processing always checks for requested parts that remain unanswered after the stream. A `ChatTurnRefused` produces a refusal message. Other errors, including an interruption or uncertain server failure, produce the unknown-outcome message and metadata. The method returns `false` whenever one or more requested rows remain unresolved.

This policy avoids silently presenting an approval as completed when the network could have delivered it to the backend.

## State And Invariants

The following invariants are central to safe maintenance:

1. **One visible writer:** only the controller currently stored in `abortControllerRef` may close the visible stream.
2. **Reducer-owned assembly:** chunks are applied to `ChatThreadStore`; Stream Turns does not duplicate message reconstruction logic.
3. **No writes after abort:** an outer abort prevents subsequent chunks from changing the visible thread.
4. **Naming is bounded:** an unnamed first request cannot block the next send indefinitely.
5. **Leaving wins over naming:** a request from a departed dialog cannot mint and reopen that dialog.
6. **Approval batches stay together:** all still-pending parts with the same batch identifier are answered together.
7. **Uncertainty is explicit:** refusal and unknown outcome are different states and have different user guidance.
8. **Settlement follows flushing:** pending deltas land before `endSseTurn` and `onSettled`.
9. **Writing identity survives finish:** `writingMessageId` keeps the last known message ID until the reader has actually stopped.

## Integration Contract

A caller integrating Stream Turns must provide:

- a `ChatStreamTransport` whose `openTurn` returns an asynchronous `UiChunk` iterable;
- a thread store supporting `bind`, `mutate`, `flush`, and `snapshotOf`;
- stable accessors for the current thread key and current dialog ID;
- an `onMinted` callback that opens a server-created dialog under the supplied key; and
- an `onSettled` callback that receives whether the turn minted a dialog.

The transport may optionally provide:

- `dialogIdOf` to extract a server-created dialog ID from a chunk; and
- `filePartsOf` to map composer attachments into protocol file parts.

The stream transport is fixed for the lifetime of the engine. Live-tail transports use a different engine path and do not participate in Stream Turns.

## Operational Flow Summary

```mermaid
flowchart LR
    Message["Message Or Approval"] --> Guard["Transport Available And No Active Stream"]
    Guard -->|"No"| Reject["Return False"]
    Guard -->|"Yes"| Optimistic["Create Optimistic Thread State"]
    Optimistic --> Request["Open Stream Request"]
    Request --> Chunks["Read And Reduce UI Chunks"]
    Chunks --> StopCheck{"Stopped?"}
    StopCheck -->|"Yes"| Preserve["Preserve Received Content"]
    StopCheck -->|"No"| Continue["Continue Reading"]
    Continue --> Chunks
    Preserve --> Cleanup["Flush And Close Ownership"]
    Chunks --> Cleanup
    Cleanup --> Outcome["Settle Or Mark Failure"]
```

## Maintenance Guidance

Changes to Stream Turns should preserve the separation between visible stream ownership and the underlying request used for dialog naming. Tests and reviews should particularly cover:

- sending while a stream is active;
- stopping before and after the first dialog name arrives;
- leaving a dialog while naming is pending;
- an old reader finishing after a newer stream has started;
- server refusal versus transport failure;
- approval batches with multiple pending rows;
- playbook approvals whose continuation belongs to the latest assistant message; and
- interrupted approved actions whose outcome is unknown or already ran.

The module is intentionally engine-internal. Changes to its returned interface, `ChatStreamTurn`, or `ChatTurnRefused` can affect every stream-capable chat engine integration and should be treated as protocol changes rather than local UI changes.
