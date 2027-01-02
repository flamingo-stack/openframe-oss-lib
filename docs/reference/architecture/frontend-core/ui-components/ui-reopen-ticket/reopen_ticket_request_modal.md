# Reopen Ticket Request Modal

The Reopen Ticket Request Modal is a client-side React dialog in the OpenFrame frontend core library. It collects an optional explanation from an end user who wants to reopen a closed ticket and, when applicable, lets that user choose whether the ticket should return to the AI assistant or be handed to a technician.

The component is presentational: it owns the modal fields and interaction state, but it does not perform the ticket-reopen request. The consumer receives a normalized `ReopenTicketRequestSelection` object through `onConfirm` and is responsible for calling the backend operation.

## Purpose and Scope

The Reopen Ticket Request Modal supports two ticket-closure scenarios:

- **AI-resolved ticket**: reopening can resume the AI conversation, or the user can select **Hand off to a Technician**.
- **Technician-closed ticket**: the handoff choice is not displayed because reopening already targets a technician.

The modal also protects the request boundary by trimming the reason, converting an empty reason to `null`, and enforcing a maximum length of 1,000 characters on both the input and emitted selection.

## Source Location

The implementation is in [`reopen-ticket-request-modal.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/reopen-ticket-request-modal.tsx).

## Architecture Overview

The component sits at the UI boundary between a closed-ticket interaction and the consumer that performs the reopen operation. Shared UI primitives render the dialog, input, checkbox, and actions. Ticket-routing semantics are represented in the selection emitted to the consumer rather than implemented as a network call inside the modal.

```mermaid
flowchart LR
    ClosedChat["Closed Ticket Chat"] --> ReopenTrigger["Reopen Action"]
    ReopenTrigger --> Modal["Reopen Ticket Request Modal"]
    Modal --> ModalV2["ModalV2 Primitives"]
    Modal --> ReasonInput["Reason Textarea"]
    Modal --> HandoffInput["Technician Handoff Checkbox"]
    Modal --> Selection["Reopen Ticket Request Selection"]
    Selection --> Consumer["Consumer onConfirm Handler"]
    Consumer --> Backend["Ticket Reopen Request"]
```

The modal does not determine the ticket identifier, submit HTTP requests, interpret server responses, or update ticket state. Those responsibilities remain with the calling feature.

## Component API

### ReopenTicketRequestModalProps

`ReopenTicketRequestModalProps` defines the controlled visibility and integration contract:

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `isOpen` | `boolean` | Required | Controls whether the dialog is visible. |
| `onClose` | `() => void` | Required | Called when the user cancels or requests dismissal. |
| `showHandoffOption` | `boolean` | `false` | Shows the technician handoff checkbox for the AI-resolved-ticket variant. |
| `defaultHandoff` | `boolean` | `false` | Initial checkbox state whenever the modal opens. Useful when the user explicitly requested technician help before opening the dialog. |
| `isPending` | `boolean` | `false` | Indicates that the reopen request is being confirmed. Disables editable controls, shows loading on the confirm button, and prevents dismissal. |
| `onConfirm` | `(selection: ReopenTicketRequestSelection) => void` | Required | Receives the normalized user selection. The consumer performs the actual reopen request. |

The props are intentionally independent of a ticket object. The caller supplies only the routing context needed to present the correct choice and handles ticket-specific data outside the component.

### ReopenTicketRequestSelection

`ReopenTicketRequestSelection` is the normalized payload emitted by `onConfirm`:

| Property | Type | Description |
| --- | --- | --- |
| `reason` | `string \| null` | Trimmed reason text, capped at 1,000 characters. It is `null` when the field is blank after trimming. |
| `handoffToTechnician` | `boolean \| undefined` | Included only when `showHandoffOption` is true. It is `true` for technician handoff and `false` when the AI assistant should continue. |

The optionality of `handoffToTechnician` is meaningful. A missing property represents the technician-closed variant, where the caller must not receive a redundant handoff field.

## State Model

The modal keeps two input values locally:

- `reason`: the current textarea value, initially empty.
- `handoff`: the current checkbox value, initialized from `defaultHandoff`.

It also tracks the previous `isOpen` value to detect an opening transition. On every transition from closed to open, it clears the previous reason and re-seeds the checkbox from `defaultHandoff`.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> OpenFresh: isOpen becomes true
    OpenFresh --> Editing: fields seeded
    Editing --> Editing: reason or handoff changes
    Editing --> Pending: isPending becomes true
    Pending --> Pending: controls remain locked
    Editing --> Closed: cancel
    Editing --> Confirmed: confirm
    Pending --> Confirmed: request handler completes
    Confirmed --> Closed: consumer closes modal
```

### Why Opening Resets During Rendering

The modal remains mounted when it is closed. If the fields were reset in an effect, the first frame after reopening could briefly display the previous session's values. The implementation instead detects the `isOpen` transition while rendering and immediately resets the fields before the new open frame is painted.

This behavior gives each opening a fresh form while preserving the component's mounted state and avoiding stale input flashes.

## Request Routing Behavior

The displayed explanation is derived from two inputs:

- `showHandoffOption`: whether the user is allowed to choose a technician handoff.
- `handoff`: whether that choice is currently selected.

The component computes `toAssistant` as `showHandoffOption && !handoff`.

```mermaid
flowchart TD
    Open["Open Modal"] --> HandoffShown{{"Handoff Option Shown?"}}
    HandoffShown -->|"No"| TechnicianMessage["Show Technician Reply Message"]
    HandoffShown -->|"Yes"| HandoffChecked{{"Handoff Checked?"}}
    HandoffChecked -->|"No"| AssistantMessage["Show AI Assistant Message"]
    HandoffChecked -->|"Yes"| TechnicianMessage
    AssistantMessage --> Collect["Collect Optional Reason"]
    TechnicianMessage --> Collect
    Collect --> Confirm["Emit Normalized Selection"]
```

The opening sentence and emitted payload remain aligned:

| Variant | Handoff control | Opening message | Emitted routing field |
| --- | --- | --- | --- |
| AI assistant | Shown and unchecked | AI assistant will continue helping | `handoffToTechnician: false` |
| Technician handoff requested | Shown and checked | A technician will reply when available | `handoffToTechnician: true` |
| Technician-closed ticket | Hidden | A technician will reply when available | Field omitted |

## User Interaction Flow

```mermaid
sequenceDiagram
    participant User
    participant Modal as Reopen Ticket Request Modal
    participant Consumer as Consumer Handler
    participant Backend as Ticket Reopen Backend

    User->>Modal: Open closed-ticket reopen dialog
    Modal->>Modal: Reset reason and seed handoff choice
    Modal-->>User: Render routing message and optional controls
    User->>Modal: Enter or edit optional reason
    User->>Modal: Select or clear technician handoff
    User->>Modal: Select Reopen Ticket
    Modal->>Modal: Trim, cap, and normalize reason
    Modal->>Consumer: Call onConfirm with selection
    Consumer->>Backend: Submit ticket reopen request
    Consumer->>Modal: Set isPending while request is active
    Modal-->>User: Lock controls and show confirmation loading
```

## Confirmation and Normalization

When the user confirms, the component follows this sequence:

1. If `isPending` is true, return without invoking `onConfirm`.
2. Trim leading and trailing whitespace from `reason`.
3. Convert an empty trimmed value to `null`.
4. Cap non-empty text at `REASON_MAX_LENGTH`, which is 1,000 characters.
5. Add `handoffToTechnician` only when `showHandoffOption` is enabled.
6. Invoke `onConfirm` with the resulting selection.

```typescript
const trimmedReason = reason.trim();

onConfirm({
  reason: trimmedReason ? trimmedReason.slice(0, 1000) : null,
  ...(showHandoffOption ? { handoffToTechnician: handoff } : {}),
});
```

The textarea also receives `maxLength={1000}`, giving users immediate client-side feedback while the confirmation path provides a second defensive cap. The implementation comment notes that the backend trims and caps the reason as well; the client-side normalization keeps the UI contract consistent with that backend behavior.

## Pending-State Behavior

`isPending` represents an in-flight confirmation owned by the consumer. While pending:

- The reason textarea is disabled.
- The handoff checkbox is disabled when present.
- The Cancel button is disabled.
- The confirm button displays its loading state.
- The modal's `onClose` handler is replaced with a no-op, preventing dismissal through the modal shell.
- A second invocation of the internal confirm handler is ignored.

```mermaid
flowchart TD
    ConfirmClick["Confirm Click"] --> PendingCheck{{"Request Pending?"}}
    PendingCheck -->|"Yes"| Ignore["Ignore Duplicate Confirmation"]
    PendingCheck -->|"No"| Normalize["Normalize Selection"]
    Normalize --> Emit["Call onConfirm"]
    Emit --> Lock["Consumer Sets isPending"]
    Lock --> Disable["Disable Inputs and Dismissal"]
    Disable --> Complete["Consumer Completes Request"]
    Complete --> Unlock["Consumer Clears isPending"]
```

The modal does not decide whether the request succeeded. The consumer controls the pending lifecycle and determines when the dialog should close or display an error.

## UI Composition

The rendered structure is composed from shared frontend primitives:

1. `ModalV2` provides visibility, dismissal behavior, width, and the modal shell.
2. `ModalV2Header` and `ModalV2Title` render the **Reopen Ticket** heading.
3. A paragraph presents the destination-specific explanation.
4. `Textarea` captures the optional reason and exposes the 1,000-character limit.
5. `CheckboxBlock` conditionally renders the technician handoff choice.
6. `ModalV2Footer` groups the actions.
7. `Button` renders Cancel and Reopen Ticket, including the pending loading state.

```mermaid
flowchart TD
    Root["Reopen Ticket Request Modal"] --> Header["Modal Header and Title"]
    Root --> Message["Routing Explanation"]
    Root --> TextareaNode["Reason Textarea"]
    Root --> CheckboxNode["Optional Technician Checkbox"]
    Root --> Footer["Modal Footer"]
    Footer --> Cancel["Cancel Button"]
    Footer --> Reopen["Reopen Ticket Button"]
```

## Integration Contract

A consumer should provide the modal with the ticket's resolution context and connect `onConfirm` to the application-specific reopen command. A typical integration has these responsibilities:

- Set `isOpen` from feature state.
- Use `showHandoffOption` only when the ticket was resolved by the end user and the user may choose the destination.
- Set `defaultHandoff` when navigation to the modal originated from an explicit technician request.
- Set `isPending` while the backend request is in flight.
- Use the selection's `reason` and optional `handoffToTechnician` values to construct the backend input.
- Close the modal after success and decide how to present failures.

The modal's public API intentionally mirrors the backend routing distinction without exposing backend request mechanics. In particular, callers should preserve the omission of `handoffToTechnician` for the technician-closed variant rather than manufacturing a false value downstream.

## Edge Cases and Invariants

- **Blank reason**: whitespace-only input becomes `reason: null`.
- **Long reason**: the input is limited to 1,000 characters and the emitted value is capped again.
- **Stale session data**: reopening the modal clears the previous reason and resets handoff to the current `defaultHandoff`.
- **Handoff hidden**: the checkbox is not rendered and the selection omits `handoffToTechnician`.
- **Handoff shown but unchecked**: the selection explicitly contains `handoffToTechnician: false`.
- **Pending confirmation**: controls and dismissal are locked, and duplicate confirmation is ignored.
- **Cancel before confirmation**: the consumer receives no selection; only `onClose` is called.
- **Consumer-controlled completion**: the component does not close itself after confirmation.

## Testing Considerations

Tests for this module should verify behavior at the public contract rather than implementation details:

- The title and destination-specific message render for each routing variant.
- The handoff control appears only when `showHandoffOption` is true.
- `defaultHandoff` is applied on every new opening.
- A reason is trimmed before confirmation.
- Blank input produces `null`.
- Input longer than 1,000 characters produces a capped selection.
- The handoff property is omitted when the option is hidden.
- Pending state disables controls, prevents close, shows loading, and blocks duplicate confirmation.
- Cancel calls `onClose` without calling `onConfirm`.
- Closing and reopening does not retain the previous reason.

## Relationship to the UI Module Tree

The Reopen Ticket Request Modal belongs to the UI component area of the frontend core library, under the broader ticket-reopen components. Its sibling reopen-ticket modal serves a different administrative interaction with status and assignee controls; this module is specifically for an end user requesting that a closed ticket be reopened. Those responsibilities should remain separate so that end-user routing behavior is not conflated with administrative ticket reassignment.

## Summary

The Reopen Ticket Request Modal is a focused, reusable presentation layer for end-user ticket reopening. It combines destination-aware copy, optional technician handoff, reason normalization, fresh-session initialization, and pending-state protection while leaving ticket mutation to the integrating feature. Its most important contract is the distinction between an explicitly selected handoff value and an omitted handoff field when the ticket is already technician-routed.
