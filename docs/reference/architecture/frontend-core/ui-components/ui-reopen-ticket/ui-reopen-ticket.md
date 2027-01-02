# Ui Reopen Ticket

## Overview

The Ui Reopen Ticket module provides the client-side dialogs used to reopen a closed ticket from two different product surfaces:

- **Technician or administrator workflow** — `ReopenTicketModal` restores a ticket to a selected board status, assigns it to a technician, and optionally records a reason.
- **End-user workflow** — `ReopenTicketRequestModal` reopens the user’s own resolved ticket and optionally hands it to a technician instead of continuing with the AI assistant.

Both dialogs are presentational. They own transient form state and validation, but the consuming application owns the reopen request, authorization, data fetching, notification behavior, and server error handling through `onConfirm`.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package.

## Source Files

- [`reopen-ticket-modal.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/reopen-ticket-modal.tsx) — technician and administrator reopen flow.
- [`reopen-ticket-request-modal.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/reopen-ticket-request-modal.tsx) — end-user reopen request flow.

## Architecture Overview

The module separates presentation from ticket orchestration. The dialogs collect a typed selection, while their consumers decide which options are valid and invoke the appropriate backend operation.

```mermaid
flowchart LR
    Consumer["Ticket surface or chat consumer"] --> AdminModal["ReopenTicketModal"]
    Consumer --> RequestModal["ReopenTicketRequestModal"]
    AdminModal --> AdminSelection["Status, assignee, reason"]
    RequestModal --> RequestSelection["Reason and optional handoff"]
    AdminSelection --> ReopenHandler["Consumer onConfirm handler"]
    RequestSelection --> ReopenHandler
    ReopenHandler --> Backend["Ticket reopen operation"]
    Backend --> Board["Ticket board and assignment"]
    Backend --> Conversation["AI conversation or technician queue"]
```

## Component Responsibilities

| Component | Surface | Required input | Confirmation payload | Target selection |
| --- | --- | --- | --- | --- |
| `ReopenTicketModal` | Technician or administrator ticket UI | Status and assignee | `ReopenTicketSelection` | Consumer supplies both values |
| `ReopenTicketRequestModal` | End-user closed chat | No selection beyond the optional form fields | `ReopenTicketRequestSelection` | Backend determines the target |

Detailed contracts are documented in [Reopen Ticket Modal](reopen_ticket_modal.md) and [Reopen Ticket Request Modal](reopen_ticket_request_modal.md).

## Shared Interaction Model

Both dialogs use the shared `ModalV2`, `Textarea`, and `Button` primitives. They follow the same lifecycle:

1. The consumer opens the dialog with `isOpen`.
2. The dialog seeds its local state from the supplied defaults.
3. The user edits the available fields.
4. The dialog trims the reason and converts an empty reason to `null`.
5. The dialog invokes `onConfirm` with a stable selection object.
6. The consumer starts the backend operation and sets `isPending`.
7. While pending, editable fields and dismissal are locked according to each dialog's contract, and the modal cannot be dismissed.
8. The consumer closes the dialog after success or handles an error without relying on internal request behavior.

The reason is capped at 1,000 characters in both dialogs, matching the backend contract. The cap is enforced by the textarea and again when the confirmation payload is constructed.

## Technician and Administrator Flow

`ReopenTicketModal` is intended for reopening a Resolved or Archived ticket from an operational ticket interface. Its consumer supplies the allowed statuses and assignable users, including their order and default selections.

The status picker falls back to the first supplied status when no explicit initial status is provided. The assignee picker has no fallback: a technician must be selected before the Reopen Ticket action is enabled. This prevents a reopen from creating an unassigned operational ticket.

The assignee picker supports server-side search. When `onAssigneeSearchChange` is provided, the consumer receives the raw query on each keystroke and an empty query when the picker resets. Loading preserves the previous rows, and `initialAssigneeOption` lets the selected assignee remain readable even when that user is absent from the current server-search page.

The modal resets status, assignee, and reason when a new open session begins. This is performed during render rather than in an effect so the opening frame does not briefly display values from the previous session.

## End-User Request Flow

`ReopenTicketRequestModal` is intended for an end user reopening their own ticket from a closed Fae conversation. The backend chooses the target routing; the user supplies only an optional explanation and, for Fae-resolved tickets, an optional technician handoff choice.

When `showHandoffOption` is false, the handoff control is omitted and the selection payload does not contain `handoffToTechnician`. This represents the technician-closed path, where reopening is routed to a technician automatically.

When the handoff option is shown:

- An unchecked option means the AI assistant continues helping the user.
- A checked option means a technician should review and reply when available.
- `defaultHandoff` initializes the checkbox, which supports entry from a direct “ask for a technician” action.

The explanatory sentence changes immediately with the checkbox state so the user can see the resulting route before confirming.

## State and Validation

```mermaid
flowchart TD
    Closed["Dialog closed"] --> Open["Dialog opens"]
    Open --> Seed["Seed defaults and clear reason"]
    Seed --> Editing["User edits fields"]
    Editing --> AdminCheck{"Status and assignee present?"}
    AdminCheck -->|"No"| Editing
    AdminCheck -->|"Yes"| AdminConfirm["Emit ReopenTicketSelection"]
    Editing --> RequestConfirm["Emit ReopenTicketRequestSelection"]
    AdminConfirm --> Pending["Consumer marks request pending"]
    RequestConfirm --> Pending
    Pending --> Locked["Disable controls and close action"]
    Locked --> Completed["Consumer handles success or failure"]
    Completed --> Closed
```

### Pending Behavior

`isPending` protects against duplicate submissions and accidental dismissal. The modal passes a no-op close handler to `ModalV2`, disables editable controls, and displays the button loading state. The administrator modal also disables its mobile Cancel button. Consumers should clear `isPending` when the request settles.

### Reason normalization

The reason normalization contract is identical in both variants:

- Leading and trailing whitespace is removed.
- Blank input becomes `null`.
- Non-blank input is limited to 1,000 characters.

This means consumers do not need to repeat trimming before sending the selection to their request layer.

## Integration Guidance

### Administrator integration

Provide:

- `ticketRef` for the explanatory text.
- `statusOptions` in display order, including status values and colors.
- `assigneeOptions` in display order.
- `initialStatusId` and `initialAssigneeId` when restoring the intended defaults.
- `initialAssigneeOption` when the selected assignee may not appear in the current search result.
- `onAssigneeSearchChange` when assignees are loaded from a server search.
- `onConfirm` to perform the authorized reopen operation.

The consumer should debounce server search outside the component, as the component intentionally reports the raw query for every keystroke.

### End-user integration

Provide:

- `showHandoffOption` according to who resolved the ticket and the backend routing rules.
- `defaultHandoff` when the user entered the dialog through a technician-request action.
- `onConfirm` to invoke the request-reopen operation.

The consumer should treat an omitted `handoffToTechnician` property differently from `handoffToTechnician: false`; the omission identifies the technician-closed variant.

## Accessibility and Responsive Behavior

Both dialogs use labeled form controls and shared modal primitives. The end-user dialog shows Cancel and Reopen Ticket actions at all viewport sizes. The administrator dialog follows the Take Over interaction pattern: desktop emphasizes the accent Reopen Ticket action with the modal close control, while mobile includes an explicit Cancel button.

The administrator status and assignee fields are side by side on medium and larger layouts and stack vertically on smaller screens. The reason field remains full width in both variants.

## Failure Boundaries

The module does not perform network calls, interpret authorization, or display backend errors. Consumers are responsible for:

- Ensuring supplied statuses and assignees are allowed for the current user and ticket.
- Translating the selection into the correct backend mutation or command.
- Handling rejected requests and presenting errors.
- Refreshing ticket, board, conversation, assignment, and notification state after success.
- Keeping `isPending` synchronized with the request lifecycle.

## Related Detailed Documentation

- [Reopen Ticket Modal](reopen_ticket_modal.md)
- [Reopen Ticket Request Modal](reopen_ticket_request_modal.md)
