# Chat Types Message

The Chat Types Message module defines the shared vocabulary and TypeScript data contracts for chat messages in OpenFrame's frontend. It describes message parts as they appear in live NATS or streaming chunks, persisted GraphQL history, and rendered chat cards. The module is intentionally type-oriented: it does not fetch data, mutate conversations, or render UI. Instead, it gives transport adapters, history processors, reducers, and message components one stable contract.

The implementation is in [`message.types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/chat/types/message.types.ts).

## Purpose And Scope

Chat messages are represented as a collection of typed parts. A single response can therefore contain ordinary text, sources, record cards, tool activity, approvals, token statistics, ticket events, and metadata without forcing every consumer to understand every shape. The module supplies:

- A closed set of currently known message type identifiers through `MESSAGE_TYPE` and `MessageType`.
- Wire and persisted data interfaces for each message part.
- Normalized render-oriented data for tools, approvals, escalations, and ticket lifecycle events.
- Historical message envelopes used to merge persisted history with realtime messages.
- Action callback contracts that keep behavior outside the message data model.
- Forward-compatible open strings for server vocabularies that may gain new values.

The module is consumed by the chat protocol, message history processing, stream reducers, chat cards, and chat message rows. Those consumers are represented elsewhere in the module tree; this document focuses on the contracts they exchange.

## Architectural Position

The module sits between transport and presentation. Live chunks and GraphQL responses enter as wire-shaped data, while card components consume normalized message parts and action callbacks.

```mermaid
flowchart LR
    Transport["NATS Or Streaming Transport"] --> Wire["Message Wire Parts"]
    History["GraphQL Message History"] --> Wire
    Wire --> Types["Chat Types Message"]
    Types --> Normalize["Protocol And History Decoders"]
    Normalize --> State["Chat Reducer And Thread State"]
    State --> Cards["Message Rows And Cards"]
    Cards --> Actions["Chat Message Actions"]
    Actions --> Transport
```

### Data Ownership Boundaries

| Boundary | Main Contract | Responsibility |
| --- | --- | --- |
| Transport to decoder | `MessageData` and message type literals | Describe the shape received from a live stream or API. |
| Decoder to UI state | `ToolExecutionData`, `ApprovalBatchData`, `AskOptionData`, and related normalized types | Convert permissive wire fields into safe render inputs. |
| Persistence to history | `HistoricalMessage` | Preserve message identity, ordering, ownership, parts, attachments, and stream coverage. |
| UI to behavior adapter | `ChatMessageActions` | Supply callbacks without placing functions in persisted message data. |

## Message Type Vocabulary

`MESSAGE_TYPE` is the canonical runtime object. `MessageType` is the union derived from its values. The vocabulary includes ordinary conversation parts and control or lifecycle parts.

| Type | Meaning |
| --- | --- |
| `TEXT` | User or assistant text, optionally associated with context entity references. |
| `THINKING` | Assistant reasoning or progress text intended for a thinking presentation. |
| `ASK` | An assistant question with selectable options. |
| `ATTACHMENTS` | Sources associated with an answer. |
| `RECORD_CARDS` | Server-approved records selected for card rendering. |
| `EXECUTING_TOOL` / `EXECUTED_TOOL` | The beginning and completion of an integrated tool call. |
| `APPROVAL_REQUEST` / `APPROVAL_RESULT` | A request for user approval and its resolution. |
| `ESCALATION_OFFER` | An offer to hand a conversation to a technician or another workflow. |
| `TICKET_ESCALATED` | A receipt that escalation created or handed off to a ticket. |
| `TICKET_FILES_ADDED` | A system part reporting files attached to a ticket. |
| `TICKET_EVENT` | A ticket lifecycle event such as resolution or reopening. |
| `ERROR` | An error and optional detail text. |
| `MESSAGE_START` / `MESSAGE_END` / `MESSAGE_REQUEST` | Stream and request boundary markers. |
| `AI_METADATA` | Model, provider, and context-window information. |
| `TOKEN_USAGE` | Input, output, total, and context token measurements. |
| `CONTEXT_COMPACTION_START` / `CONTEXT_COMPACTION_END` | The beginning and completion of conversation-memory compaction. |
| `DIRECT_MESSAGE` | A realtime technician takeover message. |
| `SYSTEM` | A system-authored informational message. |
| `DIALOG_CLOSED` | A dialog lifecycle marker. |
| `EMAIL` | An email envelope paired with an email body's `TEXT` part. |

Unknown server message types cannot be represented by `MessageType` without a type update. In contrast, several fields inside known message types deliberately use open strings so that new backend vocabulary can remain renderable.

## Message Data Model

All API and persisted parts extend `MessageDataBase`, whose required `type` discriminator enables narrowing. `MessageData` is the discriminated union of the supported part interfaces.

```mermaid
classDiagram
    class MessageDataBase {
        +MessageType type
    }
    class TextMessageData {
        +TEXT type
        +string text
        +ContextItem[] contextItems
    }
    class ToolMessageData {
        +EXECUTING_TOOL or EXECUTED_TOOL type
        +string integratedToolType
        +string toolFunction
        +Record parameters
    }
    class ApprovalMessageData {
        +APPROVAL_REQUEST or APPROVAL_RESULT type
        +string approvalRequestId
        +string approvalType
    }
    class HistoricalMessage {
        +string id
        +string createdAt
        +MessageData[] parts
        +number lastChunkStreamSeq
    }
    MessageDataBase <|-- TextMessageData
    MessageDataBase <|-- ToolMessageData
    MessageDataBase <|-- ApprovalMessageData
    HistoricalMessage o-- MessageDataBase
```

### Conversation Content Parts

- `TextMessageData` contains optional text and optional context references. Context references use `{ type, id }`; history processing drops references without an `id`.
- `ThinkingMessageData` carries optional progress text.
- `AskMessageData` carries an introductory `text`, a `question`, and wire options. Options may lack labels on the wire; decoders discard those entries before creating `AskOptionData` values.
- `AttachmentsMessageData` preserves unvalidated `sources` data for the message decoder.
- `RecordCardsMessageData` preserves unvalidated `records` data selected by the server's record-display tool.
- `SystemMessageData` and `DirectMessageData` carry simple text. A direct message is realtime-only in behavior: a persisted row contributes nothing after reload.
- `ErrorMessageData` carries an error and optional details.

Attachments and record data are typed as `unknown` intentionally. Their validation and conversion belong to the protocol decoder, rather than this transport-facing vocabulary module.

## Tool Execution And Policy Review

Tool execution has two related representations:

1. `ExecutingToolMessageData` and `ExecutedToolMessageData` describe permissive wire or persisted rows.
2. `ToolExecutionData` describes the normalized state used by a tool card.

`ToolExecutionData` preserves the integrated tool type, function, optional title, explanation, parameters, result, success state, status label, and the backend-issued `toolExecutionRequestId`. The request ID lets execution rows attach to the matching approval-batch row instead of appearing as unrelated messages.

`PolicyReviewData` explains why a security policy selected an approval level. It records the review source, decision, effective and configured approval levels, operation codes, matched rules, and an optional reason. `PolicyReviewRuleData` keeps both the stable rule code and the historical display label. The decision and source fields remain open strings for forward compatibility and normalization of backend values such as soft and hard denials.

```mermaid
flowchart TD
    ToolRequest["Tool Request"] --> Review["Policy Review"]
    Review --> Level["Approval Level"]
    Level --> Approval["Approval Request"]
    Approval -->|"approved"| Execute["Executing Tool"]
    Execute --> Complete["Executed Tool"]
    Approval -->|"rejected"| Refused["Refused Or Rejected Result"]
    Complete --> Batch["Approval Batch Execution State"]
```

## Approval Contracts

`PendingToolCallData` describes one tool call in a batch approval request. It includes the request ID, tool name, optional human-readable title and explanation, tool type, whether approval is required, approval type, arguments, and an optional policy review.

`ApprovalBatchData` groups tool calls under one approval request. Its `approvalType` is the highest required approval level across the batch. Once approved, executions are keyed by each tool call's `toolExecutionRequestId`. A missing execution entry means the call is still queued.

`ApprovalBatchExecutionState` distinguishes `executing` and `done` states and can additionally record a result, success, unknown outcome, or server refusal. This prevents the UI from treating a missing success flag as either success or failure.

The legacy or single-request API shape is represented by `ApprovalRequestMessageData`, with optional command and explanation fields. `ApprovalResultMessageData` records the decision and optional resolver display name. The normalized `ApprovalResultData` requires the approval request ID and boolean decision.

`ApprovalRequestField` provides label-value rows for approval cards. Values preserve wrapping and line breaks when rendered.

## Escalation And Ticket Lifecycle

Escalation is modeled as a sequence rather than a mutation of one message:

1. `EscalationOfferMessageData` represents a pending offer, including backend-authored copy and origin.
2. A later row with the same `offerId` records its resolution state.
3. `TicketEscalatedMessageData` is a separate handoff receipt and is not inferred from the offer.

`TicketEscalatedData` uses the open `TicketEscalationReason` type. `INACTIVITY` is currently known, but future reasons remain renderable. The optional text is backend-authored and allows the card to fall back to generic copy when omitted.

`TicketEventData` and `TicketEventMessageData` model ticket lifecycle events. Known kinds are `RESOLVED` and `REOPENED`, while unknown kinds remain valid. Actor fields are optional so events remain displayable when attribution is unavailable. `targetStatusKind` provides the destination status for reopened tickets.

`TicketFilesAddedMessageData` is a standalone system part reporting a ticket's attached file count. It uses nullable wire fields because it mirrors GraphQL data directly.

## Metadata, Usage, And Context Compaction

`AIMetadataMessageData` identifies the model and provider and may include a context-window size. `TokenUsageData` records input, output, total, and context sizes. Its `TokenUsageCacheSplit` extension optionally records uncached input, cache reads, cache writes, and the compaction threshold.

Optional cache fields are not defaulted to zero. Absence means the backend did not record the split, which is different from a measured value of zero.

`ContextCompactionStartMessageData` marks the beginning of memory compaction. `ContextCompactionEndMessageData` marks completion and may include the generated summary.

## Email Message Parts

`EmailMessageData` represents the envelope of an email-to-ticket message. The email body is carried separately as a `TEXT` part, followed by the envelope part. The contract includes:

- Direction, sender, recipients, and carbon-copy recipients.
- Subject and folded quoted text, including signatures.
- Provider delivery state and failure reason for outbound messages.
- An `automatic` flag for out-of-office messages and delivery reports.

`EmailAddressData` keeps an address and an optional display name. Most envelope fields are nullable because the interface mirrors provider and GraphQL responses.

## Historical Messages And Replay

`HistoricalMessage` is the persisted envelope used when rebuilding a chat thread. It contains an ID, optional dialog and chat type, creation timestamp, optional owner, message parts, an optional stream sequence, and unvalidated attachments.

```mermaid
sequenceDiagram
    participant History as History API
    participant Decoder as History Decoder
    participant Merge as Realtime Merge
    participant Thread as Chat Thread
    History->>Decoder: HistoricalMessage with parts
    Decoder->>Merge: Decoded persisted parts and stream sequence
    Merge->>Merge: Compare role and last chunk sequence
    Merge->>Thread: Keep history and add uncovered realtime parts
    Thread->>Thread: Render ordered message parts
```

`lastChunkStreamSeq` is the persisted row's last stream sequence. It is passed into message metadata so history merging can determine coverage per role. A synthetic message is covered only by a persisted row of the same role that reaches its sequence. Rows without a sequence, including some user request rows, do not participate in sequence coverage.

The `attachments` field remains `unknown`; `openFrameMessageAttachmentsOf` owns its interpretation. Keeping it unvalidated here allows the same message envelope to represent backend versions that do not share an attachment schema.

## Scroll Anchoring

`SCROLL_ANCHOR` provides the per-message `top` and `bottom` values used by message-list behavior. The field is optional in the surrounding metadata. Omission, or `bottom`, preserves normal tail-following behavior. `top` is intended for long article-like answers that should begin at their top rather than force the viewport to the newest content.

This is a rendering hint, not a message type and not a persistence decision.

## UI Actions And Separation Of Concerns

Message parts contain data only. `ChatMessageActions` supplies optional behavior at render time:

| Action | Purpose |
| --- | --- |
| `approve` | Resolve an approval request or batch. A false result indicates failure. |
| `reject` | Reject an approval, optionally with a reason. |
| `approveEscalation` / `rejectEscalation` | Resolve an escalation offer. |
| `pickSuggestion` | Send a suggestion prompt. |
| `selectAsk` | Send an ask option's label verbatim. |

The callbacks may return synchronously or asynchronously. Approval handlers may return `false` to indicate that a confirmation failed; `void` is treated as success. Keeping these functions out of `MessageData` makes persisted history serializable and permits adapters to provide stable callback objects for memoized message components.

## Typical Processing Flow

```mermaid
flowchart TD
    Start["Incoming Message Part"] --> Discriminate["Read Type Discriminator"]
    Discriminate --> Known["Select MessageData Variant"]
    Known --> Normalize["Normalize Optional Wire Fields"]
    Normalize --> Group["Group Related Parts By Message"]
    Group --> Render["Render Text Or Specialized Card"]
    Render --> Act["Invoke Optional Chat Message Action"]
    Act --> Stream["Send Resolution Or Continue Stream"]
```

A typical implementation should:

1. Read `type` before accessing variant-specific fields.
2. Preserve unknown nested vocabulary where the type is explicitly open.
3. Normalize nullable GraphQL values before passing data to render components.
4. Match tool execution rows to approval batches using `toolExecutionRequestId`.
5. Match escalation resolution rows using `offerId`.
6. Treat `ASK` option labels as protocol values and send the selected label verbatim.
7. Preserve optional token cache fields as absent when they were not supplied.
8. Use `HistoricalMessage.lastChunkStreamSeq` only for sequence-aware replay merging.

## Extension Guidelines

When adding a message part:

- Add its runtime identifier to `MESSAGE_TYPE`.
- Define a dedicated interface extending `MessageDataBase` with a literal `type`.
- Add the interface to `MessageData`.
- Document whether the part is live-only, persisted, or shared by both paths.
- Preserve nullable wire fields when mirroring GraphQL responses, then normalize them outside the raw interface.
- Prefer open string unions when the backend may add values without requiring a frontend release.
- Keep actions out of data interfaces and extend `ChatMessageActions` only when a new interactive behavior is needed.
- Update decoders, history replay, reducers, and card renderers together so live and persisted paths remain consistent.

## Related Module Responsibilities

The surrounding chat module tree separates responsibilities around this contract:

- Chat protocol code owns the in-memory message and chunk decoding rules.
- Chat types API owns request, response, dialog, and subscription contracts.
- Chat stream processing owns reducer state, delta batching, and stream effects.
- Chat engine and transport owns dialog history, live tails, and transport adapters.
- Chat core and chat entity cards own visual presentation and user interaction.
- Chat types network and processing owns chunk, buffering, and stream-state contracts.

These modules should consume the types defined here rather than recreate message variants or infer lifecycle semantics from display state.

## Summary

Chat Types Message is the canonical frontend vocabulary for chat message parts. Its discriminated unions make ordinary and specialized content type-safe, its normalized tool and approval contracts support interactive cards, and its historical envelope supports replay without coupling persistence to rendering. The design deliberately separates raw wire shapes, normalized display data, and action callbacks so live streams, stored history, and UI components can evolve independently while sharing one message model.
