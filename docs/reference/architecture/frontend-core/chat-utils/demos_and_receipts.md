# Demos And Receipts

The Demos And Receipts module provides deterministic chat utilities for two related presentation concerns:

- Replaying scripted conversations so demos, onboarding tours, and preview surfaces behave like a live streamed chat.
- Creating the first assistant message for tickets that need a human-readable receipt before the conversation begins.

The module is located under `openframe-frontend-core/src/components/chat/utils` and is part of the `frontend-core` package. It is a presentation utility layer: it constructs protocol-compatible `ChatMessage` and `ChatPart` values, but it does not make network requests, persist conversations, or submit approvals.

## Responsibilities

The module has three cooperating responsibilities:

1. `buildStreamFrames` converts an existing message thread into timed playback frames.
2. `demoConversationThread` and `demoConversationFrames` convert demo data into a complete scripted conversation and its playback schedule.
3. Ticket receipt helpers decide whether a ticket needs an opening receipt and construct that receipt as a normal assistant message.

The utilities share the chat protocol types used by the surrounding frontend package. The playback functions preserve message and part identities so a host can render them through the same surface used for live streaming.

## Module Architecture

```mermaid
flowchart TD
    DemoData["Demo Conversation Data"] --> ThreadBuilder["demoConversationThread"]
    ThreadBuilder --> DemoThread["Protocol-Compatible Demo Thread"]
    DemoThread --> DemoFrames["demoConversationFrames"]
    DemoFrames --> FrameBuilder["buildStreamFrames"]
    ExistingThread["Existing Chat Thread"] --> FrameBuilder
    FrameBuilder --> Frames["Ordered StreamFrame List"]
    Frames --> PreviewHost["Preview Chat or Demo Surface"]
    Ticket["Ticket Metadata"] --> ReceiptDecision["ticketHasReceipt"]
    ReceiptDecision --> ReceiptMessage["ticketReceiptMessage"]
    ReceiptMessage --> ChatThread["Chat Thread"]
    ChatThread --> PreviewHost
```

### Core Components

| Component | Source file | Role |
| --- | --- | --- |
| `StreamFrame` | `scripted-stream.ts` | Describes one rendered playback state, including messages, phase, typing state, and delay. |
| `StreamFramesOptions` | `scripted-stream.ts` | Customizes non-text part holds and completed-answer holds. |
| `buildStreamFrames` | `scripted-stream.ts` | Replays any protocol-compatible thread with thinking, text streaming, card insertion, and idle states. |
| `DemoThreadOptions` | `demo-conversation-script.ts` | Configures the visitor, answer, and timestamp used to build a demo thread. |
| `demoConversationThread` | `demo-conversation-script.ts` | Builds greeting, request, agent response, approval, and follow-up messages. |
| `demoConversationFrames` | `demo-conversation-script.ts` | Builds a demo thread and applies demo-specific timing. |
| `ChatTicketReceipt` | `ticket-receipt.ts` | Defines the ticket fields needed to produce a receipt. |
| `TICKET_CREATION_SOURCE` | `ticket-receipt.ts` | Names supported ticket creation sources. |
| `ticketHasReceipt` | `ticket-receipt.ts` | Determines whether a ticket should open with a receipt. |
| `ticketReceiptText` | `ticket-receipt.ts` | Formats the user-facing receipt text. |
| `ticketReceiptMessage` | `ticket-receipt.ts` | Creates the receipt as an assistant `ChatMessage`, or returns `null`. |

## Playback Model

A `StreamFrame` is the unit consumed by a host playback clock. It contains a snapshot rather than a mutation instruction:

```typescript
interface StreamFrame {
  messages: ChatMessage[];
  phase: StreamingPhase;
  typing: boolean;
  delayMs: number;
}
```

`messages` is the complete partial thread visible at that point. A consumer can therefore replace the displayed message list on every frame without maintaining a second reconciliation model.

The phases reflect the simulated live-stream lifecycle:

- `thinking`: an assistant turn is about to begin and the typing indicator is shown.
- `streaming`: text is being revealed or a non-text part has appeared.
- `idle`: a user message or completed assistant turn is resting on screen.

The `typing` property is deliberately independent from `phase`. During a replay it remains `true` on every frame except the terminal frame. This prevents the indicator from blinking between a streamed answer, a tool card, and the next turn. A host may still suppress its visible loader when the final visible part represents a pending approval.

## Generic Stream Frame Construction

`buildStreamFrames` accepts a `ChatMessage[]` and returns a deterministic sequence of `StreamFrame` values. Its behavior is ordered by message and then by part.

```mermaid
flowchart TD
    Start["Read Next Message"] --> RoleCheck{{"Assistant Message?"}}
    RoleCheck -->|"No"| UserFrame["Append Whole User Message"]
    UserFrame --> NextMessage["Continue To Next Message"]
    RoleCheck -->|"Yes"| ExistingCheck{{"Already Have Visible Content?"}}
    ExistingCheck -->|"Yes"| Thinking["Emit Thinking Frame"]
    ExistingCheck -->|"No"| PartLoop["Process Assistant Parts"]
    Thinking --> PartLoop
    PartLoop --> PartType{{"Text Part?"}}
    PartType -->|"Yes"| Tokens["Reveal Text Token By Token"]
    PartType -->|"No"| Card["Insert Or Replace Part"]
    Tokens --> MoreParts{{"More Parts?"}}
    Card --> MoreParts
    MoreParts -->|"Yes"| PartLoop
    MoreParts -->|"No"| Completed["Emit Idle Completed Frame"]
    Completed --> NextMessage
    NextMessage --> MoreMessages{{"More Messages?"}}
    MoreMessages -->|"Yes"| Start
    MoreMessages -->|"No"| Terminal["Mark Only Final Frame As Not Typing"]
```

### User Messages

Any message whose role is not `assistant` is appended in full and followed by an `idle` frame. The default dwell is `USER_MS`, which is 480 milliseconds. This makes a visitor request appear immediately while leaving enough time for the demo to read naturally before the assistant begins thinking.

### Assistant Messages

For an assistant message with existing content, the builder first emits a `thinking` frame with a 550 millisecond hold. The initial assistant message does not emit an empty thinking frame, avoiding a flash of an empty chat surface.

Parts are then processed as follows:

- Source parts are copied into the working message before visible streaming begins. They provide supporting context but do not create their own frame.
- Text parts are revealed by whitespace-preserving tokens. The builder emits one `streaming` frame per token, each with a default 55 millisecond hold.
- Tool, approval, and other non-text parts are inserted as complete parts. They normally hold for 340 milliseconds.
- A part with the same identity as an earlier part replaces that part in place instead of being appended.
- After all parts are processed, the complete assistant message is emitted in an `idle` frame.

The text tokenizer keeps surrounding whitespace with each token. For example, the conceptual input `a b` becomes a prefix sequence equivalent to `a ` followed by `b`, so the reconstructed text retains the original spacing.

### In-Place Part Updates

The private identity resolver recognizes tool parts by `toolCallId`. For other parts, it uses the combination of the part type and string `id` when available. This is important for approval flows and step cards, where the same logical card changes from requested to responded or from waiting to completed.

The result is a stable visual update:

```mermaid
sequenceDiagram
    participant Host as Preview Host
    participant Builder as Frame Builder
    participant Card as Logical Card
    Host->>Builder: Request playback frames
    Builder-->>Host: Initial card state
    Builder->>Card: Observe same tool or data identity
    Builder-->>Host: Replacement card state
    Host->>Host: Render one card in its updated state
```

### Timing Defaults

| Constant | Default | Meaning |
| --- | ---: | --- |
| `THINK_MS` | 550 ms | Pause before an assistant turn with visible prior content. |
| `TOKEN_MS` | 55 ms | Hold after each revealed text token. |
| `USER_MS` | 480 ms | Dwell after a user message lands. |
| `PART_MS` | 340 ms | Hold after a tool or approval part appears. |
| `POST_MS` | 240 ms | Dwell after a completed assistant turn. |

These constants are internal. Consumers customize only the supported options, rather than depending on internal timing names.

## Demo Conversation Construction

`demoConversationThread` transforms `DemoConversationData` into the same message shape used by the chat protocol. It can include:

- An optional assistant greeting.
- A user request with the configured visitor identity and timestamp.
- An assistant answer containing text, playbook step cards, findings, and approval transitions.
- Follow-up user requests and assistant replies after an approved run.

The builder uses stable IDs derived from the conversation ID. The step card run ID is formed by appending `-steps`, and the approval tool call ID is formed by appending `-approval`. Stable IDs allow `buildStreamFrames` to recognize a later version of a card as an update to the original card.

```mermaid
flowchart LR
    Conversation["Demo Conversation Data"] --> Greeting["Optional Greeting"]
    Conversation --> Request["Visitor Request"]
    Conversation --> Answer["Answer Parts"]
    Answer --> Reply["Reply Text"]
    Answer --> Steps["Playbook Step States"]
    Answer --> Approval["Approval Request And Response"]
    Answer --> Outcome["Outcome Or Rejection Text"]
    Conversation --> FollowUps["Optional Follow-Up Turns"]
    Greeting --> Thread["Ordered ChatMessage List"]
    Request --> Thread
    Answer --> Thread
    FollowUps --> Thread
```

### Approval Branches

The `answer` option controls the scripted approval path:

- `approved` produces an approval request, an approval response, a step transition, and the configured outcome.
- `rejected` produces an approval request, a denied response, a stopped step, and the fixed text `OK, I did not change anything.`
- `null` or an omitted answer uses the demo's default approved path when the answer parts are constructed. The `DemoThreadOptions` type also permits `null` so a host can distinguish an unset visitor response before choosing its playback behavior.

A scheduled run ends at the waiting step, while a rejected run stops at that step. An approved, unscheduled run continues through the remaining playbook steps.

### Playbook Step States

The generated `data-playbook-steps` part marks each step according to its position relative to the active step:

- Earlier steps are `done`.
- The active step is `doing`, `waiting`, `stopped`, or `todo`, depending on the branch.
- Later steps remain `todo`.

The approval card carries playbook metadata containing the run ID and step index. On approval, it may also carry the configured resolver name.

## Demo Timing

`demoConversationFrames` delegates frame construction to `buildStreamFrames`, while supplying timing that is appropriate for a guided product demonstration.

| Demo condition | Timing behavior |
| --- | --- |
| Active step with readable text | Holds between 1,400 and 3,200 milliseconds, based on word count. |
| Waiting step | Holds for 500 milliseconds before the approval question. |
| Unanswered approval request | Holds for 3,000 milliseconds so the visitor can see the question. |
| Answered approval card | Advances immediately. |
| Settled step card | Holds for 700 milliseconds. |
| Completed answer | Holds for 2,000 milliseconds before the next message. |

If a step card is immediately followed by explanatory text, its work hold is zero so the text can appear without an artificial pause. Otherwise, the hold is calculated from the active step's text length and clamped to the configured minimum and maximum.

## Ticket Receipts

Ticket receipts solve a different problem from demo playback. They create the first assistant message for a chat that originated as a ticket rather than as a normal conversation.

The supported creation sources are:

| Source | Meaning | Receipt behavior |
| --- | --- | --- |
| `FAE_FORM` | The end user submitted a request form in the Fae client. | Opens with a receipt. |
| `ADMIN_DASHBOARD` | A technician created a ticket for the user's device in the dashboard. | Opens with a technician-specific receipt. |
| `API` | A technician created a ticket through the external API. | Opens with a technician-specific receipt. |
| `EMAIL` | The end user emailed the support mailbox. | No generated receipt because the email itself opens the chat. |

`isTechnicianCreated` returns `true` only for `ADMIN_DASHBOARD` and `API`. `ticketHasReceipt` returns `true` for `FAE_FORM` or either technician-created source. Unknown, missing, and email sources do not receive a generated receipt.

### Receipt Text

For a user-created form ticket, the lead text is:

> Your request has been received. We will contact you shortly.

For a technician-created ticket, the lead text includes the creator name, falling back to `Your technician` when no name is available:

> The technician created a ticket for an issue affecting your device. We'll keep you updated here.

The remainder contains the title in Markdown bold followed by the description on the next line. Missing values use `Untitled` for the title and `(No description provided)` for the description.

```text
Your request has been received. We will contact you shortly.

**Unable to connect**  
The device is offline.
```

The two trailing spaces after the bold title create a Markdown hard break. The receipt is intentionally plain chat text so the normal message renderer can display it without a special receipt component.

### Receipt Message Identity

`ticketReceiptMessage` returns `null` when the ticket is absent or does not qualify for a receipt. Otherwise it returns an assistant message with:

- The stable ID `ticket-receipt-<ticket id>`.
- The supplied assistant author.
- A normalized ISO timestamp when `createdAt` is present.
- One text part containing `ticketReceiptText(ticket)`.

The stable ID lets a host memoize the generated message and avoid duplicate opening receipts when the same ticket is observed by more than one chat surface.

## End-To-End Flows

### Demo Playback Flow

```mermaid
sequenceDiagram
    participant Data as Demo Data
    participant Script as Demo Script
    participant Frames as Stream Frame Builder
    participant Clock as Playback Clock
    participant Chat as Chat Surface
    Data->>Script: Provide conversation and options
    Script->>Script: Build ordered user and assistant messages
    Script->>Frames: Supply thread and demo timing
    Frames-->>Clock: Return ordered StreamFrame list
    Clock->>Chat: Apply frame messages
    Clock->>Chat: Apply phase and typing state
    Clock->>Chat: Wait for frame delay
    Clock->>Chat: Apply next frame
```

### Ticket Opening Flow

```mermaid
sequenceDiagram
    participant Host as Chat Host
    participant Receipt as Receipt Utilities
    participant Thread as Chat Thread
    Host->>Receipt: Provide ticket metadata
    Receipt->>Receipt: Check creation source
    alt Receipt is required
        Receipt-->>Host: Return assistant receipt message
        Host->>Thread: Insert receipt as first message
    else Receipt is not required
        Receipt-->>Host: Return null
        Host->>Thread: Keep original opening behavior
    end
```

## Integration Guidance

A host integrating demos should:

1. Build or obtain a protocol-compatible `ChatMessage[]`.
2. Call `demoConversationFrames` for a data-driven demo, or `buildStreamFrames` for a prebuilt thread.
3. Feed each returned frame to the existing playback clock in order.
4. Replace the displayed message snapshot with `frame.messages`.
5. Use `frame.phase` for stream-specific rendering and `frame.typing` for typing indicators.
6. Wait for `frame.delayMs` before applying the next frame.

A host integrating ticket receipts should:

1. Call `ticketReceiptMessage` when opening a ticket-backed chat.
2. Prepend the returned message only when it is not `null`.
3. Preserve the generated receipt ID so repeated renders remain idempotent.
4. Pass the chat assistant author used by the surrounding surface.

The module does not prescribe a playback clock. Its documented contract is the frame list and the delay attached to each frame, which keeps timing orchestration in the host or shared chat playback hook.

## Behavioral Guarantees

The implementation provides several guarantees useful to consumers and tests:

- The frame sequence is deterministic for the same messages and options.
- A shared message prefix produces the same frames when a continuation is appended after that prefix.
- The first assistant turn does not flash an empty frame before its first visible content.
- Source parts are present from the beginning of an assistant turn but do not create independent frames.
- Parts with a stable identity update in place.
- Only the final frame has `typing: false`.
- An empty input still returns one terminal idle frame with a zero-millisecond delay.
- Ticket receipt decisions are limited to explicitly supported creation sources.
- Receipt timestamps are normalized through `Date` and emitted as ISO strings.
- Receipt messages are ordinary assistant messages and therefore use the normal chat rendering pipeline.

## Edge Cases And Operational Notes

- A text part with an empty string emits no token frames, but remains part of the completed assistant message.
- An assistant message containing only source parts still receives its final completed frame.
- A ticket with a blank title or description receives the documented fallback text.
- A technician-created ticket without `creatorName` uses `Your technician`.
- `EMAIL` is intentionally excluded from generated receipts because its original email content is the opening content.
- Unknown creation-source values are treated as having no receipt rather than being guessed as a supported source.
- The demo approval card is emitted first as waiting and then as answered, allowing the identity-based replacement behavior to be observed.
- The playback builder does not validate arbitrary `ChatPart` values beyond the protocol predicates it uses. Invalid protocol data should be rejected by the caller or by the chat protocol layer.

## Testing Strategy

Tests for this module should focus on observable frame and message contracts rather than private timing constant names.

Recommended cases include:

- A user-only thread produces an idle frame containing that user message.
- An assistant text response produces token-level streaming frames and a final idle frame.
- Source parts appear with the first assistant content without their own frame.
- A tool part with a repeated identity replaces the earlier part.
- The first assistant message does not emit a zero-message thinking frame.
- The final frame is the only frame with `typing: false`.
- Approved and rejected demo branches produce the expected step states and terminal text.
- A waiting approval receives a longer hold than an answered approval.
- Each supported ticket source returns the expected receipt decision.
- Email, unknown, missing, and null tickets do not generate a receipt.
- Receipt IDs and normalized timestamps remain stable for the same ticket.

## Source Layout

The module consists of three source files:

- `openframe-frontend-core/src/components/chat/utils/scripted-stream.ts` contains generic frame types and the replay algorithm.
- `openframe-frontend-core/src/components/chat/utils/demo-conversation-script.ts` contains demo-thread construction, approval branching, step-card generation, and demo timing.
- `openframe-frontend-core/src/components/chat/utils/ticket-receipt.ts` contains ticket source classification, receipt formatting, and receipt message construction.

Together, these files let product demos and ticket-backed chats use the same protocol-level message model as live chat without coupling presentation examples to a backend stream or ticket-specific renderer.
