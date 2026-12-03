# Message Model and Tool Approvals

## Purpose

The Message Model and Tool Approvals sub-module defines the single in-memory and wire-compatible message shape and the lifecycle of dynamic tool calls.

## Message Shape

`ChatMessage` has an id, role, optional metadata, and ordered `ChatPart` values. Parts include text, reasoning, source references, files, record cards, ask and suggestion cards, escalation and ticket events, errors, context compaction, and dynamic tools. The model intentionally has no parallel content field.

`storablePartsOf` writes the durable subset: it removes streaming state and reasoning, merges adjacent text with paragraph-safe separators, places unique sources first, and retains supported data parts. `parseStoredParts` and `parseMessageMetadata` validate values field by field when reading history.

## Approval Lifecycle

```mermaid
stateDiagram-v2
    [*] --> InputAvailable
    InputAvailable --> ApprovalRequested: approval request
    InputAvailable --> OutputAvailable: tool runs
    ApprovalRequested --> ApprovalResponded: user decision
    ApprovalResponded --> OutputAvailable: approved
    ApprovalResponded --> OutputDenied: rejected
    OutputAvailable --> [*]
    OutputDenied --> [*]
    InputAvailable --> OutputError: input failure
    ApprovalResponded --> OutputError: execution failure
```

`ChatApprovalDescriptor` carries display fields, expiry, approval tier, and optional batch identity. `approvalStatusOf` distinguishes pending, approving, approved, rejected, cancelled, failed, and unknown outcomes. An approved output can carry the granted approval response; a denied part always carries a negative response.

## Request and Response Helpers

`pendingApprovalPartsOf` finds tool parts in `approval-requested`. `approvalResponsesOf` reads only answered parts, validates the approval id and boolean decision, preserves a non-empty rejection reason, and exposes edited arguments when present. `approvalRequestIdOf` resolves a row approval to its batch id when the backend expects a batch request.

## Integration Boundary

Hosts should render the part states but should not infer execution from `approval-responded` alone. `answerSent` means the client has submitted an answer and the server has not settled the row. `outcomeUnknown` means an approved call may have run even though its output was not observed.
