# Activity And Display

The Activity And Display sub-module turns chat parts into stable presentation decisions for playbook steps, folds, tool rows, approval batches, and authored thread messages.

## Responsibilities

- `activityLayoutOf` places reasoning and tool calls beneath playbook steps and folds completed work only when a run is large enough to justify a fold.
- `approvalBatchViewOf` aggregates gated tool calls, execution outcomes, approval tiers, resolver identity, and answer-in-flight state.
- `threadForDisplay` removes duplicate approval or escalation blocks while preferring answered copies and preserving unchanged message references.
- `withThreadAuthor` and `withEmbeddedChatAuthor` supply role-aware author fallbacks.
- Ticket receipt helpers synthesize a stable opening assistant message for Fae-form and technician-created tickets.
- Compact skeleton components preserve loaded-card geometry while data is pending.

```mermaid
flowchart TD
    parts["Chat Parts"] --> layout["Activity Layout"]
    parts --> approvals["Approval Batch View"]
    parts --> thread["Thread Deduplication"]
    ticket["Ticket Metadata"] --> receipt["Ticket Receipt"]
    layout --> rows["Activity Rows"]
    approvals --> cards["Approval Cards"]
    thread --> conversation["Authored Conversation"]
    receipt --> conversation
```

## Key Invariants

A part is drawn in one logical location, approval requests are never hidden inside ordinary folds, and approvals belonging to another tier remain unavailable to the current surface. `ActivityFold` records indexes, call count, failure count, and the first call label. `ActivityLayout` records step placement, folds, and already-placed indexes.

Tool display helpers distinguish executing, successful, failed, refused, and unknown outcomes. Batch status is pending when any gate is pending, approved when work ran, and otherwise reflects the gate result. Ticket receipts use stable `ticket-receipt-<id>` identifiers.

## Related Generated Reference

The generated detailed reference is available in [Activity And Display Reference](../../activity_and_display.md).
