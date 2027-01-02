# Demos And Receipts

The Demos And Receipts sub-module provides deterministic scripted chat playback and ticket-opening receipts.

## Scripted Playback

`buildStreamFrames` converts a protocol-compatible message thread into snapshots with phase, typing state, and delay. User messages arrive whole; assistant text streams using whitespace-preserving tokens; tool and approval parts appear as complete parts and replace earlier parts with the same identity. Typing stays active until the terminal frame to prevent flicker.

`demoConversationThread` builds greetings, requests, playbook steps, approval transitions, outcomes, and follow-ups from demo data. `demoConversationFrames` applies demo-specific holds for work, waiting approvals, answers, and settled cards.

```mermaid
flowchart TD
    data["Demo Conversation"] --> thread["Protocol-Compatible Thread"]
    thread --> frames["StreamFrame Sequence"]
    frames --> clock["Playback Clock"]
    clock --> surface["Chat Preview"]
```

## Ticket Receipts

`ticketHasReceipt` recognizes Fae-form and technician-created tickets. Email-created tickets open with the email itself and do not receive a generated receipt. `ticketReceiptMessage` returns a stable assistant message ID, normalized timestamp, author, and Markdown text, or null when no receipt applies.

## Related Generated Reference

See [Demos And Receipts Reference](../../demos_and_receipts.md).
