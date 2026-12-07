# Chunk Processing And Context

The Chunk Processing And Context module is the boundary between a live chat transport and the client-side chat engine. It accepts raw NATS payloads, asks the bound thread to decode them into normalized stream entries, removes or enriches participant messages when required, applies the resulting entry to the thread reducer, and reports side effects to the host through observers.

The module also provides the React context used to share one session-level chat engine with multiple chat surfaces. Together, these pieces ensure that a dock, history view, chat list, approval view, or embedded panel can consume one consistent dialog list, live tail, and thread state rather than creating competing subscriptions.

## Responsibilities

The module has two primary responsibilities:

- **Chunk processing:** `useChatChunkProcessor` adapts an unknown incoming payload to the bound thread, performs participant-message ownership handling, applies decoded entries, and emits non-thread effects.
- **Engine sharing:** `ChatEngineProvider` and `useChatEngineContext` make a previously created unified chat engine available to descendant components.

The module deliberately does not define the wire decoder or the thread reducer. The bound thread owns decoding, hydration, approval-status merging, reducer mutation, and entry application. The processor coordinates those operations and supplies host-facing behavior around them.

## Architecture Overview

```mermaid
flowchart LR
    Transport["NATS Chat Transport"] --> Processor["useChatChunkProcessor"]
    Processor --> Decoder["Bound Thread Decoder"]
    Decoder --> Entry["Chat Stream Entry"]
    Entry --> Participant["Direct Message Rules"]
    Participant --> Apply["Bound Thread Apply"]
    Apply --> Reducer["Thread Reducer"]
    Entry --> Observe["Chat Chunk Observers"]
    Observe --> Host["Chat Host"]
    Host --> Provider["Chat Engine Provider"]
    Provider --> Panels["Chat Panels"]
```

A host normally creates the chat engine once for a session and places it in `ChatEngineProvider`. A long-lived transport subscription receives raw chunks and invokes the stable callback returned by `useChatChunkProcessor`. The callback uses the currently committed thread, observers, rules, and debug setting, so subscription ownership can remain stable while React props change.

## Core Components

### Use Chat Chunk Processor Options

`UseChatChunkProcessorOptions` configures the processor with:

- `thread`: the bound thread handle returned by the chat thread store.
- `messages`: the host-held message snapshot used to re-seed a reducer instance after eviction.
- `approvalStatuses`: persisted approval outcomes that replayed approval cards can consult.
- `observers`: optional callbacks for effects that should be visible to the host but are not represented as ordinary thread messages.
- `debug`: an optional function evaluated for each chunk to enable diagnostic logging.
- Direct-message rules inherited from `ChatDirectMessageRules`.

The hook returns a function with the shape `(chunk: unknown) => void`. Its input is intentionally unknown because the transport owns the external payload boundary; decoding and validation remain the responsibility of the bound thread.

### Chat Chunk Observers

`ChatChunkObservers` exposes side effects discovered while scanning a decoded entry:

| Observer | Trigger | Purpose |
| --- | --- | --- |
| `onTokenUsage` | `data-token-usage` | Reports token or usage data to the host. |
| `onDialogClosed` | `data-dialog-closed` | Tells the host that the dialog closed. |
| `onTicketEvent` | `data-ticket-event` | Forwards ticket-specific event data. |
| `onOtherDirectMessage` | A direct message that is not the viewer's own echo | Lets a host indicate that another person participates in the chat. |
| `onOwnDirectEcho` | The viewer's direct message returns from the stream | Lets the host reconcile an optimistic message. The callback receives the stream sequence when available. |
| `onOfferResolved` | A non-pending escalation offer | Reports the offer identifier and final status. |
| `onApprovalResolved` | An approval response that is not the tool's own row grant | Reports the approval identifier, status, and optional resolver name. |
| `onError` | `data-error` | Signals a decoded stream error. |

Observer callbacks are supplementary. The entry is applied to the thread independently, allowing the reducer to remain the source of truth for rendered conversation state.

### Chat Engine Provider Props

`ChatEngineProviderProps` contains:

- `engine`: the `UnifiedChatState` returned by the session-level chat engine.
- `children`: descendant chat surfaces that should use that engine.

`ChatEngineProvider` stores the engine in a private React context. `useChatEngineContext` returns the provided engine or `null` when no provider exists. A panel can therefore support both modes: consume a host-owned engine when present, or create its own engine when it is rendered independently.

## Chunk Processing Pipeline

```mermaid
flowchart TD
    Start["Raw Unknown Chunk"] --> Decode["Decode Through Bound Thread"]
    Decode --> HasEntry{{"Entry Has Chunks?"}}
    HasEntry -->|"No"| Drop["Drop Entry"]
    HasEntry -->|"Yes"| Own["Classify Own Direct Echoes"]
    Own --> Transform["Remove Own Echoes and Name Other Messages"]
    Transform --> Apply["Apply Entry to Thread"]
    Apply --> Scan["Scan Original Entry for Observers"]
    Scan --> Approval{{"Approval Request and Debug Enabled?"}}
    Approval -->|"Yes"| Inspect["Log Resulting Message Parts"]
    Approval -->|"No"| Finish["Finish"]
    Inspect --> Finish
    Drop --> Finish
```

For each incoming chunk, the returned callback performs the following sequence:

1. Reads the latest committed values from a ref: the bound thread, observers, direct-message rules, and debug switch.
2. Calls `thread.decode(chunk)` to obtain a `ChatStreamEntry`.
3. Optionally logs the raw type, decoded chunk types, and whether the entry was dropped.
4. Stops when the decoded entry contains no chunks.
5. Determines which participant chunks are echoes of the viewer's own direct messages.
6. Builds the entry intended for the reducer by excluding own echoes and adding a display name to nameless messages when configured.
7. Calls `thread.apply(...)` with the transformed entry.
8. Scans the original entry and invokes matching observer callbacks.
9. When debug logging is enabled and the entry includes an approval request, inspects the last drawn message and logs its part types.

The original entry is used for observation, while the transformed entry is used for rendering. This distinction prevents an optimistic own-message echo from producing a duplicate visible row while still allowing the host to reconcile that echo.

## Direct Message Ownership

Direct messages need special handling because a shared conversation can contain messages from multiple people with the same owner type, and backend direct-message events may omit a user identifier.

`ChatDirectMessageRules` provides three controls:

- `ownDirectOwnerType` identifies the owner type used when the viewer's own direct message returns. A matching message is treated as an echo rather than a new rendered row.
- `ownUserId` is a thunk that reads the current viewer identifier for messages that include an author identifier. It is evaluated while processing a chunk, not captured permanently when the hook is created.
- `otherDisplayName` supplies a fallback display name for a direct message that has no display name and is not identified as the viewer's own.

The ownership algorithm is intentionally conservative:

1. The chunk must be a `data-chat-participant` chunk whose participant kind is `direct-message`.
2. Its owner type must match `ownDirectOwnerType`.
3. If it has a user identifier, that identifier must match `ownUserId`. When the current user identifier is unavailable, the owner type is sufficient.
4. If it has no user identifier, the processor calls `consumeOwnEcho(text)` on the reducer. A matching armed send is consumed exactly once.
5. If no armed send matches, the nameless message is treated as another person's message rather than silently discarded.

`ownDirectEchoesOf` returns a `ReadonlySet<UiChunk>`, allowing the same classification result to be reused by both `threadEntryOf` and `observeChatEntry` without consuming an armed echo twice.

## Entry Transformation And Observation

### Thread Entry Transformation

`threadEntryOf` creates the reducer-facing entry:

- Own direct echoes are filtered out.
- Nameless non-own direct messages receive `otherDisplayName` when configured.
- All other chunks and entry metadata remain unchanged.
- When no direct-message rules are configured, the original entry is returned without allocation.

This keeps optimistic UI behavior separate from replay behavior. The optimistic message remains visible, while the server echo confirms it through `onOwnDirectEcho`.

### Observer Dispatch

`observeChatEntry` iterates through every chunk in an entry and dispatches by chunk type. It reports resolved escalation offers only when their status is no longer pending. For approval responses, it excludes a tool's own row grant by using `isOwnRowGrant`; other responses are converted to a normalized status with `approvalStatusOfResponse`.

Unknown or unhandled chunk types are ignored by the observer layer. They can still be processed by the thread reducer, so adding a new rendered chunk does not require adding an observer callback unless the host needs a separate side effect.

## Eviction, Hydration, And Approval State

The bound thread can replace its reducer instance when an entry is evicted. The processor handles this lifecycle with `thread.evictionEpoch`:

- When `approvalStatuses` is non-empty, the hook merges the statuses into the current reducer instance.
- A change in `evictionEpoch` re-arms the effects that target the new reducer instance.
- After an eviction, a non-empty `messages` snapshot is hydrated into the replacement thread with `expectingReplay: false`.
- The re-seed restores parked messages, approval statuses, cursor state, and echo state, but does not restore an unfinished turn's busy phase.
- No replay is triggered by this re-seed, preventing the adoption path from being armed accidentally.

Ordinary hydration is owned by the thread's hydration flow. The hook's hydration effect exists specifically to restore state after reducer replacement.

## Stable Subscription Callback

The callback returned by `useChatChunkProcessor` is created with `useCallback` and an empty dependency list. This identity stability is important because hosts pass it to long-lived NATS subscriptions.

Changing React inputs does not require replacing the subscription callback. Instead, an effect updates a ref after commit with the latest thread, observers, rules, and debug function. Subscription callbacks therefore read committed values and avoid stale closures while preserving callback identity.

This design also means that a chunk arriving during a render transition cannot observe partially committed props. It sees the last committed configuration until the update effect writes the new one.

## Chat Engine Context Flow

```mermaid
sequenceDiagram
    participant Host as Chat Host
    participant Engine as Unified Chat Engine
    participant Provider as Chat Engine Provider
    participant Panel as Chat Panel
    participant Context as Chat Engine Context

    Host->>Engine: Create one session engine
    Host->>Provider: Provide engine and children
    Panel->>Context: Read useChatEngineContext
    Context-->>Panel: Shared engine or null
    Panel->>Engine: Use transport, history, and dialog state
    Engine-->>Panel: Live updates and rendered state
```

A host-owned engine is appropriate when several surfaces must see the same dialogs and live tail. The provider prevents each surface from creating a second list, second subscription, or second thread. A standalone panel can receive `null` and construct its own engine according to its host integration.

## Component Relationships

```mermaid
classDiagram
    class UseChatChunkProcessorOptions {
        +BoundChatThread thread
        +ChatMessage[] messages
        +Record approvalStatuses
        +ChatChunkObservers observers
        +debug()
    }
    class ChatChunkObservers {
        +onTokenUsage(data)
        +onDialogClosed()
        +onTicketEvent(event)
        +onOwnDirectEcho(streamSeq)
        +onApprovalResolved(id, status, name)
        +onError()
    }
    class ChatEngineProviderProps {
        +UnifiedChatState engine
        +ReactNode children
    }
    class BoundChatThread {
        +decode(chunk)
        +apply(entry)
        +hydrate(messages, options)
        +mergeApprovalStatuses(statuses)
        +mutate(callback)
        +evictionEpoch
    }
    class ChatEngineProvider {
        +provide(engine, children)
    }
    class ChatPanel {
        +useChatEngineContext()
    }

    UseChatChunkProcessorOptions --> ChatChunkObservers
    UseChatChunkProcessorOptions --> BoundChatThread
    ChatEngineProviderProps --> ChatEngineProvider
    ChatEngineProvider --> ChatPanel
    ChatPanel --> ChatEngineProviderProps
```

## Operational Invariants

- A raw chunk is decoded exactly once by the processor callback.
- An empty decoded entry produces no reducer update and no observer dispatch.
- Own direct-message echo classification is computed once per entry and reused.
- A nameless direct message is discarded as an own echo only when it consumes a matching armed send.
- The reducer receives the transformed entry; observers inspect the original decoded entry.
- Approval responses generated by a tool's own row grant do not resolve the host-level approval observer.
- Approval statuses and re-seeding are re-applied to the reducer instance associated with the current eviction epoch.
- The processing callback remains identity-stable while its behavior follows the latest committed inputs.
- A provider-backed panel shares the host engine; a panel without a provider may operate independently.

## Debugging And Diagnostics

When `debug` returns `true`, each processed payload logs:

- The raw payload type when available.
- The normalized chunk types produced by decoding, or `DROPPED` for an empty entry.
- The full raw payload and decoded entry.
- The message-part types of the last drawn message after an approval request is applied.

Because the debug switch is a thunk, logging can be enabled or disabled without replacing the transport callback. Debug output should be treated as diagnostic information rather than a stable API.

## Extension Guidance

When adding a new chunk type, decide independently whether it needs:

1. A decoder and reducer implementation in the thread and chat protocol layers.
2. A transformed representation for the reducer, especially if it affects participant ownership or optimistic state.
3. An observer callback for a host-level side effect.
4. Debug output or test coverage for the resulting message parts.

Keep host side effects in `ChatChunkObservers` and rendered conversation state in the reducer. This separation allows embedded and full-page chat hosts to react differently without duplicating decoding or thread mutation logic.

When changing direct-message ownership, preserve the single-consumption behavior of `consumeOwnEcho`. Calling it more than once for the same chunk can consume a later send and misclassify another participant's message.

## Summary

Chunk Processing And Context is the coordination layer for live chat updates and shared chat-engine ownership. Its processor turns transport payloads into reducer updates while preserving optimistic direct messages, restoring state after reducer eviction, merging persisted approval outcomes, and exposing host-specific effects. Its context provider lets multiple UI surfaces use one session engine, keeping dialog history, live transport, and thread state consistent across the application.
