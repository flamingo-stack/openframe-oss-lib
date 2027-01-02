# Activity And Display

The Activity And Display module provides the pure presentation logic used by OpenFrame chat interfaces to turn streamed chat parts, tool executions, approvals, ticket metadata, and message authorship into stable view models. It does not render React elements or access the DOM. Instead, it classifies activity, groups related work, derives approval-card state, removes duplicate thread blocks, supplies author fallbacks, and creates the initial receipt for ticket-originated chats.

The module is part of the Frontend Core library's Chat Utilities area. Its parent documentation is [Chat Utils](../chat-utils.md).

## Scope And Responsibilities

Activity And Display contains seven exported component groups:

| Component | Responsibility |
| --- | --- |
| `ActivityLayout` and `ActivityFold` | Place tool calls and reasoning under playbook steps, or fold completed work into a compact activity row. |
| `ApprovalBatchView` | Convert one gated tool call or a batch of calls into the approval-card data and aggregate status consumed by chat views. |
| `CompactCardSkeletonRow` | Describe configurable placeholder rows for compact entity cards and activity-row loading states. |
| `EmbeddedChatViewer` and `ThreadAuthorNames` | Define viewer identity and fallback names used when messages do not contain complete author metadata. |
| Thread display helpers | Find pending decisions, distinguish approval tiers, deduplicate repeated blocks, and enrich messages with authors. |
| `ChatTicketReceipt` | Decide whether a ticket needs an opening receipt and construct that receipt as an assistant message. |

The implementation is deliberately split between pure data transformation and visual skeleton components. This keeps state interpretation testable and allows the same rules to be reused by the hub, OpenFrame Mingo, ticket views, and the Fae client.

## Architecture Overview

```mermaid
flowchart TD
    ChatParts["Chat parts and messages"] --> Activity["Activity layout"]
    ChatParts --> Approval["Approval batch view"]
    ChatParts --> Thread["Thread display"]
    Ticket["Ticket metadata"] --> Receipt["Ticket receipt"]
    Activity --> ChatRows["Activity and tool rows"]
    Approval --> ApprovalCard["Approval card"]
    Thread --> ThreadRows["Deduplicated authored thread"]
    Receipt --> ThreadRows
    Skeleton["Card loading configuration"] --> LoadingRows["Compact card skeletons"]
```

At runtime, consumers supply protocol objects from Chat Protocol and receive plain TypeScript values. React components can then render those values without reimplementing protocol-specific rules.

## Component Relationships

```mermaid
flowchart LR
    Protocol["Chat Protocol"] --> Layout["activity-layout"]
    Protocol --> ToolDisplay["tool-part-display"]
    Protocol --> ThreadDisplay["thread-display"]
    Layout --> ToolDisplay
    ToolDisplay --> ApprovalView["ApprovalBatchView"]
    ToolDisplay --> Layout
    Protocol --> TicketReceipt["ticket-receipt"]
    Layout --> ActivityView["Activity rows"]
    ApprovalView --> ApprovalCard["Approval cards"]
    ThreadDisplay --> ThreadView["Chat thread"]
    TicketReceipt --> ThreadView
```

The main dependency direction is from protocol data toward display models. `activity-layout` reuses tool naming, argument extraction, failure detection, and playbook-run identification from adjacent chat utilities rather than duplicating those rules.

## Activity Layout

### Layout Model

`ActivityLayout` returns three indexes:

- `steps`: maps the message position of a playbook plan to its step number and the part indexes belonging to that step.
- `folds`: maps the first part of a compacted run to an `ActivityFold` containing its indexes, tool-call count, failure count, and first call label.
- `placed`: records parts already drawn under a step or inside an earlier fold, preventing duplicate rendering.

`ActivityFold` keeps enough information for a compact row without retaining a second rendering model. `foldLabelOf` shows the first call alone for a single call, or appends a count such as `first call and 3 more` for a group.

### Placement Rules

`activityLayoutOf(parts, skipFolds)` scans parts in message order:

1. A `data-playbook-steps` part registers the plan's message index by its identifier.
2. Reasoning parts are held temporarily as `thoughts`.
3. A tool part with playbook-step metadata is placed beneath the matching plan and step when that plan has already been seen.
4. Held reasoning parts occurring after the plan are placed with that step and marked as placed.
5. When folding is enabled, completed reasoning and completed tool calls form candidate runs outside step placement.
6. A candidate run is folded only when it has at least three parts and includes a tool call.
7. Text, approval-related rows, failed-before-running calls, and other non-foldable parts close the current run.

The minimum of three parts preserves vertical space: two individual lines and a fold row occupy approximately the same amount of room. A message that is still being written is not treated as finished activity for folding purposes, so the visible work does not appear to have stopped while streaming.

```mermaid
flowchart TD
    Start["Read next chat part"] --> PlanCheck{{"Is it a playbook plan?"}}
    PlanCheck -->|"Yes"| Register["Register plan index"]
    PlanCheck -->|"No"| ReasoningCheck{{"Is it reasoning?"}}
    ReasoningCheck -->|"Yes"| Hold["Hold reasoning index"]
    ReasoningCheck -->|"No"| StepCheck{{"Does a tool call match a known step?"}}
    StepCheck -->|"Yes"| PlaceStep["Place under playbook step"]
    StepCheck -->|"No"| FoldCheck{{"Can completed activity form a fold?"}}
    FoldCheck -->|"Yes"| AddRun["Add to candidate run"]
    FoldCheck -->|"No"| Close["Close current run"]
    Register --> Next["Continue"]
    Hold --> Next
    PlaceStep --> Next
    AddRun --> Next
    Close --> Next
```

### Failure And Approval Indicators

`failedCallsOf` counts output-error tool parts within a step. `awaitsApprovalIn` checks whether any step call has a pending approval. These helpers let a step row expose failure and waiting state even when the step is collapsed. Approval-bearing calls are intentionally excluded from folding because an approval request must remain individually discoverable.

`callsOfRun` finds every part associated with a run identifier, including calls that continued in later messages. This supports views that need to relate work back to the plan that initiated it.

## Tool Execution And Approval Cards

### Tool Row Data

`toolExecutionDataOf` maps a `ChatToolPart` to the common execution shape used by tool rows:

- `input-available` and other not-yet-finished states become `EXECUTING_TOOL`.
- `output-available` becomes `EXECUTED_TOOL` with `success: true` and a serialized result when one exists.
- `output-error` becomes a failed row with the server-provided error text.
- Tool identity, explanation, status labels, policy review, timestamps, parameters, and request identifiers are copied when available.

`argsOf` accepts only non-array objects, preventing primitive inputs and arrays from being presented as named argument maps. `failedBeforeRunning` identifies an output error that has no title or integrated tool type, which means the request failed before an identifiable tool execution began.

### Approval Visibility And Batching

Approval display has two layers:

1. `waitsOnAnotherTier` and `toolPartsWaitingOnAnotherTier` hide approvals answered by another tier, such as an administrative reviewer, until that tier resolves them.
2. `approvalBatchViewOf` assembles the locally visible parts into one `ApprovalBatchView`.

A batch is identified by its batch identifier. A single gated part is treated as a batch of one. Each row is normalized by `batchRowOf`, which prefers human-readable descriptor fields such as title, subject, or name to distinguish records. If descriptor fields are unavailable, proposed arguments or ordinary tool input is retained.

```mermaid
sequenceDiagram
    participant Server as Server
    participant Parts as Chat Parts
    participant Policy as Approval Rules
    participant View as Approval Card
    Server->>Parts: Stream tool and approval states
    Parts->>Policy: Read approval tier and batch identity
    Policy-->>Parts: Inline or another-tier decision
    Parts->>View: Group visible rows into one batch
    View->>View: Derive executions and aggregate status
    View-->>Server: Submit answer for approval request
    Server-->>Parts: Approved, refused, failed, or unknown outcome
    Parts->>View: Refresh card state
```

### Aggregate Status Semantics

`batchStatusOf` combines gate statuses and execution states:

- Any pending gate keeps the card pending.
- An approved gate makes the batch approved.
- An approving gate remains approving unless a row has already produced output, in which case the card is approved.
- A failed or unknown answer is reported as approved when at least one row actually ran; individual failed rows still retain their own failure.
- A row without its own gate can count for the batch's execution because the batch card represents the gate for that row.

`approvalBatchViewOf` also exposes the approval request identifier, per-call execution state, answer-in-flight state, resolver name, and standing approval scope. Execution states distinguish executing, successful completion, failure, refusal, and unknown outcome.

## Thread Display And Authorship

### Pending Decisions

`pendingApprovalIdOf` returns the identifier of a pending approval, while `pendingOfferIdOf` does the same for a pending escalation offer. `findLatestPendingId` searches newest messages and newest parts first, allowing a host to focus on the most recent unresolved decision.

`awaitsDecision` reports whether the current chat waits for the viewer. It includes pending escalation offers and approvals displayed by the current tier. `awaitsOtherTier` reports the complementary case: a pending approval that another tier must answer.

### Deduplication

Live streams and persisted history can contain the same approval or escalation block more than once. `threadForDisplay` applies these rules:

- Approval parts share the approval or batch identifier used as their deduplication key.
- Escalation offers use their own part identifier.
- The first holder remains visible unless an answered copy exists elsewhere; then the answered copy wins.
- A pending older copy cannot hide a newer answered copy.
- Assistant messages left with no retained parts are removed.
- Messages with no changes preserve their original object reference, supporting per-message memoization.

```mermaid
flowchart TD
    Messages["Messages in history and live stream"] --> Scan["Find answered ids"]
    Scan --> Filter["Filter each message by keepPart"]
    Filter --> KeyCheck{{"Does the part have a dedupe id?"}}
    KeyCheck -->|"No"| Keep["Keep part"]
    KeyCheck -->|"Yes"| Answered{{"Is there an answered copy?"}}
    Answered -->|"Yes, elsewhere"| Drop["Drop duplicate"]
    Answered -->|"No"| Holder{{"Has another message already held it?"}}
    Holder -->|"Yes"| Drop
    Holder -->|"No"| Claim["Claim id and keep part"]
    Keep --> Output["Displayable thread"]
    Claim --> Output
    Drop --> Output
```

### Author Fallbacks

`withThreadAuthor` fills missing author metadata according to message role and author type:

- Existing named authors and system messages remain unchanged.
- Assistant messages receive the configured assistant name and avatar.
- User messages are assigned the viewer's name unless they are explicitly marked as admin-authored, in which case the other-person name is used.

`withEmbeddedChatAuthor` applies the rules needed by an embeddable chat. It preserves explicit author fields, identifies the viewer according to `everyUserRow` or an authorless optimistic user message, defaults other user rows to `You`, and marks assistant rows with the Mingo assistant type.

`isForeignReply` matches unread-counter semantics: admin-authored user messages count, assistant messages count unless they contain only an error part, and failed sends do not count.

## Ticket Receipts

A ticket receipt gives a ticket-originated chat a readable first assistant message. `TICKET_CREATION_SOURCE` recognizes four backend values:

- `FAE_FORM`: the end user's request form.
- `ADMIN_DASHBOARD`: a technician-created dashboard ticket.
- `EMAIL`: an email-to-ticket flow, which opens with the email itself rather than a generated receipt.
- `API`: a technician-created ticket through the External API.

`ticketHasReceipt` returns true for Fae form tickets and technician-created tickets. `ticketReceiptText` then chooses the lead sentence, adds the ticket title in Markdown bold, and places the description on the next line. Missing titles and descriptions use safe fallback text.

`ticketReceiptMessage` returns a stable assistant message identifier based on the ticket identifier and normalizes `createdAt` to ISO format. It returns `null` when no receipt applies. Stable identity allows a host to memoize the generated message and prevents the receipt from being duplicated when the same ticket appears in multiple chat surfaces.

## Loading Skeletons

`CompactCardSkeleton` describes the loading state of compact entity cards using the same visual slots as loaded cards: an optional image or icon slot, title bar, optional title badges, metadata rows, preview lines, and an optional external-link icon. Its row configuration supports:

- `width` for a placeholder bar.
- `lines` for a one-line metadata row or a multiline preview.
- `after` for a trailing avatar, count, or other small React node.

`ActivityRowSkeleton` provides the corresponding one-line placeholder for activity cards. The caller supplies leading cells and fixed trailing widths while the central text bar flexes to fill available space. Both skeletons use shared class constants and unified skeleton primitives, so loading states follow the exact geometry of the loaded cards.

## End-To-End Display Flow

```mermaid
flowchart LR
    Input["Streamed chat message"] --> Classify["Classify parts"]
    Classify --> StepLayout["Attach calls to steps"]
    Classify --> ApprovalState["Build approval batch"]
    Classify --> ThreadState["Deduplicate and author"]
    StepLayout --> Fold["Fold completed activity"]
    ApprovalState --> Gate["Render approval state"]
    ThreadState --> Conversation["Render conversation rows"]
    Fold --> Conversation
    Gate --> Conversation
    TicketData["Ticket metadata"] --> Receipt["Create optional receipt"]
    Receipt --> Conversation
```

A typical host first prepares the display thread, enriches author information, and inserts a ticket receipt when applicable. For each message, it computes activity placement and approval state. Rendering code then chooses individual tool rows, step activity, fold rows, approval cards, entity cards, or skeletons from these derived values.

## Behavioral Invariants

- All protocol interpretation is pure; these utilities do not mutate input arrays or message objects.
- A part is rendered in one logical location: a playbook step, a fold, or its original message position.
- Approval requests are never hidden inside ordinary activity folds.
- A batch can represent multiple tool calls, but each call retains its own execution result and failure state.
- Pending approvals are separated by tier so the wrong chat surface does not present an answer control.
- An answered approval or escalation block wins over an older pending duplicate.
- Explicit author metadata always takes precedence over fallback identity.
- Ticket receipts are only synthesized for known receipt-producing creation sources.
- Loading skeleton geometry is configurable but uses the same card and row primitives as the loaded UI.

## Integration Notes

The module expects Chat Protocol message and part shapes, including tool states, approval descriptors, playbook-step metadata, escalation offers, and message authors. Consumers should pass the approval types supported by their surface to the tier-aware helpers. They should also retain the returned object shapes rather than recomputing status in React components, because aggregate approval and deduplication rules intentionally centralize edge-case handling.

For broader Frontend Core context, see [Chat Utils](../chat-utils.md). The module tree identifies this module as a child of Frontend Core's `chat-utils` area; no additional sibling documentation links are assumed here.
