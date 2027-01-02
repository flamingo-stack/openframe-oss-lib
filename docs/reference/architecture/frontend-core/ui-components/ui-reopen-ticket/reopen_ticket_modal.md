# Reopen Ticket Modal

The Reopen Ticket Modal is a presentational React dialog in the OpenFrame frontend component library. It collects the target status, assigned technician, and an optional explanation before a resolved or archived ticket is reopened. The component owns the dialog form state and validation gates, while its consumer supplies option lists, default selections, asynchronous state, server-side assignee search, and the operation that performs the reopen.

Source: [Reopen Ticket Modal implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/reopen-ticket-modal.tsx)

## Purpose and Scope

The Reopen Ticket Modal provides a consistent confirmation flow for returning a ticket to the active board:

- Displays the ticket reference in the confirmation message.
- Requires a target status and an assignee before the primary action can be used.
- Supports a server-backed assignee picker without imposing local filtering.
- Captures an optional reason, trimming whitespace and enforcing the backend-compatible 1,000-character limit.
- Resets form selections and the reason whenever a new modal opening is seeded.
- Prevents dismissal and duplicate confirmation while the reopen request is in flight.
- Uses a desktop footer with the primary action and a mobile bottom-sheet footer with an additional Cancel action.

The component does not fetch statuses or users, choose business defaults, mutate a ticket, or display request errors. Those responsibilities remain with the consuming feature.

## Architectural Position

The module belongs to the frontend UI component layer. It composes shared modal, form, autocomplete, button, color, and ticket-assignee rendering primitives. The consumer sits above it and connects the selection emitted by `onConfirm` to the ticket-reopen use case.

```mermaid
flowchart TD
    Consumer["Ticket feature consumer"] -->|"props and defaults"| Modal["Reopen Ticket Modal"]
    Modal --> ModalPrimitive["ModalV2 primitives"]
    Modal --> StatusPicker["Status Autocomplete"]
    Modal --> AssigneePicker["Assigned Autocomplete"]
    Modal --> ReasonField["Reason Textarea"]
    StatusPicker --> StatusRenderer["Ticket status option renderer"]
    AssigneePicker --> AssigneeRenderer["Ticket assignee option renderer"]
    AssigneePicker --> AvatarHelper["Assignee avatar helper"]
    Modal -->|"ReopenTicketSelection"| Consumer
    Consumer -->|"reopen request"| Backend["Ticket backend"]
```

## Public API

### Reopen Ticket Selection

`ReopenTicketSelection` is the payload emitted after a valid confirmation:

| Property | Type | Description |
| --- | --- | --- |
| `statusId` | `string` | The selected target status identifier. |
| `assigneeId` | `string` | The selected technician or administrator identifier. |
| `reason` | `string | null` | The trimmed reason, capped at 1,000 characters, or `null` when blank. |

The reason is normalized at confirmation time. A user can type leading or trailing whitespace, but the consumer receives neither surrounding whitespace nor an empty string.

### Reopen Ticket Modal Props

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `isOpen` | `boolean` | Yes | Controls whether the dialog is visible. |
| `onClose` | `() => void` | Yes | Called when the user closes the dialog, except while a confirmation is pending. |
| `ticketRef` | `string` | Yes | Ticket reference shown in the explanatory copy. |
| `statusOptions` | `TakeOverStatusOption[]` | Yes | Allowed target statuses in display order. |
| `assigneeOptions` | `TakeOverAssigneeOption[]` | Yes | Assignable users in display order. The consumer controls ordering. |
| `assigneesLoading` | `boolean` | No | Indicates that the assignee search is loading. |
| `initialStatusId` | `string | null` | No | Status selected when the modal opens. If absent, the first status option is used as the effective selection. |
| `initialAssigneeId` | `string | null` | No | Assignee selected when the modal opens. There is no assignee fallback. |
| `isPending` | `boolean` | No | Locks dismissal and indicates that confirmation is in flight. Defaults to `false`. |
| `onAssigneeSearchChange` | `(query: string) => void` | No | Receives raw assignee search input and an empty string when the picker resets. |
| `initialAssigneeOption` | `TakeOverAssigneeOption` | No | Preserves the selected assignee's display data when server results omit that option. |
| `onConfirm` | `(selection: ReopenTicketSelection) => void` | Yes | Receives the normalized selection after validation. |

`TakeOverStatusOption` and `TakeOverAssigneeOption` are shared ticket-picker option shapes imported from the take-over ticket modal implementation. This module reuses their renderers so status colors, technician labels, and avatars remain visually consistent with the related ticket workflow.

## Rendered Interface

The dialog is composed in this order:

1. A `ModalV2` container with a maximum desktop width of 600 pixels.
2. A header containing the title `Reopen Ticket`.
3. A message explaining that the ticket returns to the selected status, appears on the board, and causes notifications to be sent.
4. A responsive row containing the Status and Assigned autocomplete fields.
5. An optional Reason textarea with a 1,000-character limit.
6. A footer containing the responsive close and confirmation controls.

The status field displays the selected status color through `ColorSwatch` and uses the shared ticket-status option renderer. The assigned field decorates options with avatars and uses the shared ticket-assignee option renderer.

```mermaid
flowchart LR
    Header["Reopen Ticket header"] --> Message["Ticket explanation"]
    Message --> Fields["Status and Assigned fields"]
    Fields --> Reason["Optional reason"]
    Reason --> Footer["Responsive footer"]
    Footer --> Reopen["Reopen Ticket action"]
```

## Selection and Validation Behavior

### Status Selection

The internal status state starts with `initialStatusId` when provided. The effective status is calculated as follows:

1. Use the currently selected status state.
2. Otherwise use the first item in `statusOptions`.
3. Otherwise treat the status as unselected.

This means a non-empty status list can make the status requirement valid even when no explicit initial status identifier was provided. The selected option is used to show its color swatch.

### Assignee Selection

The internal assignee state starts with `initialAssigneeId`. Unlike status, it has no fallback to the first option. The user must have an explicit assignee selection before confirmation is enabled.

The optional `initialAssigneeOption` is display-only support for server-backed search. It lets the autocomplete render the selected user's label and avatar even if the selected identifier is not present in the current `assigneeOptions` array. It does not change which identifier is selected.

### Confirmation Gate

The Reopen Ticket button is disabled unless both an effective status and an assignee are available. `handleConfirm` performs the same checks defensively and also exits when `isPending` is true.

When confirmation proceeds, the component:

1. Trims the reason.
2. Converts a blank trimmed reason to `null`.
3. Caps a non-blank reason at 1,000 characters.
4. Emits `statusId`, `assigneeId`, and the normalized reason through `onConfirm`.

```mermaid
flowchart TD
    Click["User selects Reopen Ticket"] --> CheckStatus{{"Status selected?"}}
    CheckStatus -->|"No"| Stop["Do nothing"]
    CheckStatus -->|"Yes"| CheckAssignee{{"Assignee selected?"}}
    CheckAssignee -->|"No"| Stop
    CheckAssignee -->|"Yes"| CheckPending{{"Confirmation pending?"}}
    CheckPending -->|"Yes"| Stop
    CheckPending -->|"No"| Normalize["Trim and cap reason"]
    Normalize --> Emit["Call onConfirm with selection"]
```

## Assignee Search Flow

The component delegates assignee search to the consumer. When `onAssigneeSearchChange` is supplied, the autocomplete reports the raw query on every keystroke; debouncing is explicitly a caller responsibility. The consumer should replace or update `assigneeOptions` with the server response.

The component is designed for asynchronous result continuity:

- `assigneesLoading` can show loading state while the previous rows remain available.
- A selected assignee can continue to display its name and avatar through `initialAssigneeOption`, even when the current server page does not contain it.
- The picker reports an empty query when it resets after a pick, close, or clear action.

```mermaid
sequenceDiagram
    participant User
    participant Picker as Assigned Picker
    participant Consumer
    participant Search as User Search Service
    User->>Picker: Type query
    Picker->>Consumer: onAssigneeSearchChange(raw query)
    Consumer->>Search: Request matching assignees
    Search-->>Consumer: Return option rows
    Consumer-->>Picker: Update assigneeOptions and loading state
    Picker-->>User: Render rows with avatars
    User->>Picker: Select assignee
    Picker->>Consumer: onAssigneeSearchChange(empty query)
```

## Opening and State Reset

The component remains mounted when the modal closes, so it cannot rely on unmounting to clear its local state. It tracks the opening and seed identifiers in `seededWith` and reseeds during rendering whenever one of these values changes:

- `isOpen`
- `initialStatusId`
- `initialAssigneeId`

When the modal transitions to open, it restores the supplied initial status and assignee and clears the reason. This avoids showing the previous session's values in the opening frame. On the initial mount, the state initializers provide the same seed behavior.

The reset is intentionally tied to the initial identifiers as well as the visibility flag. A consumer that wants a different default selection for a later opening must provide the new identifier values.

## Pending and Dismissal Behavior

When `isPending` is false:

- The modal delegates closing to `onClose`.
- The mobile Cancel button is enabled.
- The Reopen Ticket button can invoke confirmation when both required selections exist.

When `isPending` is true:

- The modal's close handler becomes a no-op.
- The mobile Cancel button is disabled.
- The reason textarea is disabled.
- The primary button shows its loading state.
- Confirmation is ignored by the handler even if invoked programmatically.

The status and assignee controls are not explicitly disabled by this component during the pending state. Their behavior is therefore determined by the underlying autocomplete primitive; the component's explicit request lock applies to dismissal, reason editing, and confirmation.

## Responsive Behavior

The layout adapts without changing the selection contract:

- On medium and larger screens, Status and Assigned are laid out side by side.
- On smaller screens, the fields stack vertically.
- On desktop, the footer reserves the left side and emphasizes the Reopen Ticket action.
- On mobile, a Cancel button is shown alongside the primary action.

The close icon supplied by `ModalV2` remains the desktop dismissal affordance, while the mobile footer provides an explicit Cancel action.

## Data Flow Summary

```mermaid
flowchart TD
    Defaults["Consumer defaults"] --> LocalState["Modal local selection state"]
    StatusOptions["Status option list"] --> StatusField["Status autocomplete"]
    AssigneeOptions["Assignee option list"] --> AssigneeField["Assigned autocomplete"]
    Query["Raw assignee query"] --> SearchCallback["onAssigneeSearchChange"]
    SearchCallback --> ConsumerSearch["Consumer search and debounce"]
    ConsumerSearch --> AssigneeOptions
    LocalState --> Validate["Required selection validation"]
    StatusField --> LocalState
    AssigneeField --> LocalState
    ReasonField["Reason input"] --> Normalize["Trim and cap"]
    Normalize --> Validate
    Validate --> Selection["ReopenTicketSelection"]
    Selection --> Confirm["onConfirm"]
```

## Consumer Integration Contract

A consumer integrating the component should:

1. Set `isOpen` from the feature's modal state.
2. Provide `ticketRef`, allowed statuses, and assignable users.
3. Supply `initialStatusId` and `initialAssigneeId` when restoring or applying ticket defaults.
4. Keep the assignee search callback connected to the server query mechanism, including any debounce policy.
5. Preserve the selected assignee as `initialAssigneeOption` when a search response may omit it.
6. Set `isPending` while the reopen request is running.
7. Handle `onConfirm` by applying the returned status, assignee, and nullable reason to the backend operation.
8. Close the modal after the operation succeeds, or keep it open and clear `isPending` if the operation fails.

The component does not prescribe how notifications, board updates, optimistic state, or error presentation are implemented.

## Invariants and Edge Cases

- An empty `statusOptions` array leaves the primary action locked because no effective status exists.
- A non-empty `statusOptions` array supplies the first option as the effective status when `initialStatusId` is absent.
- An `initialAssigneeId` that is not currently in `assigneeOptions` can still be submitted, provided the identifier is present and the consumer supplies suitable display data when needed.
- Whitespace-only reasons are emitted as `null`.
- Reasons longer than 1,000 characters are truncated after trimming.
- Reopening with changed initial identifiers reseeds the selection and clears the previous reason.
- Closing and reopening with the same initial identifiers still clears the reason because the `isOpen` transition is tracked.
- A pending request cannot be canceled through the component's close paths.
- `onConfirm` is never called when either required identifier is missing or when confirmation is pending.

## Maintenance Notes

The most important behavioral boundary is the presentational nature of the module. Changes to ticket mutation, notification delivery, status availability, assignee ordering, or server search belong to the consumer or its service layer. Changes inside this module should preserve the following stable contract:

- `onConfirm` receives normalized data.
- Status and assignee are both required.
- The reason remains optional and nullable.
- Opening a new session does not expose the prior session's reason or selections.
- Pending state prevents duplicate submission and dismissal.

The implementation currently shares ticket option types and renderers with the take-over ticket workflow. Any visual or type changes to those shared primitives can therefore affect both workflows and should be reviewed as a cross-component change.
