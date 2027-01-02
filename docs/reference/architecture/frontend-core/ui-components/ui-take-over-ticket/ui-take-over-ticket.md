# Ui Take Over Ticket

The Ui Take Over Ticket module provides the reusable confirmation dialog used when a technician takes a ticket over from the AI assistant. It is a presentational React component: the consumer supplies ticket context, status and technician choices, defaults, loading state, and the confirmation callback, while the module manages the dialog's temporary selections and interaction states.

The module is part of the `frontend-core` library and is implemented in `src/components/ui/take-over-ticket-modal.tsx`. It contains the modal, its public prop and option types, and shared rendering helpers for ticket lifecycle status and assignee options.

## Purpose and Responsibilities

The Ui Take Over Ticket module coordinates the user-facing portion of a ticket handoff without owning ticket persistence or business mutations. Its responsibilities are to:

- Present a confirmation dialog titled **Take Over Ticket**.
- Explain that the ticket will move to the selected status, be assigned to a technician, start a direct chat, and stop AI work.
- Allow the user to choose a ticket status and technician through autocomplete controls.
- Display status colors and technician avatars consistently in option rows and selected fields.
- Preserve the selected technician's label and avatar during server-backed assignee searches.
- Seed selections when the modal opens or when its initial selections change.
- Prevent closing or duplicate confirmation while a confirmation is pending.
- Emit a validated `{ statusId, assigneeId }` selection through `onConfirm`.

It deliberately does not decide which statuses or technicians are allowed, how they are ordered, how server search is debounced, or how the take-over operation is sent to a backend.

## Module Architecture

The module is composed of one stateful modal and three supporting public types/helpers. The visual controls are delegated to shared UI primitives from the same frontend library.

```mermaid
flowchart TD
    Consumer["Ticket feature consumer"] --> Modal["TakeOverTicketModal"]
    Consumer --> Options["Status and assignee options"]
    Consumer --> Callbacks["Close, search, and confirm callbacks"]
    Modal --> StatusPicker["Status Autocomplete"]
    Modal --> AssigneePicker["Assigned Autocomplete"]
    Modal --> Dialog["ModalV2 dialog and footer"]
    StatusPicker --> StatusRenderer["renderTicketStatusOption"]
    AssigneePicker --> AssigneeRenderer["renderTicketAssigneeOption"]
    AssigneePicker --> AvatarMapper["withTicketAssigneeAvatars"]
    StatusRenderer --> Swatch["ColorSwatch and TruncateText"]
    AssigneeRenderer --> Avatar["SquareAvatar and TruncateText"]
    Dialog --> ButtonControl["Button actions"]
```

### Core Exports

| Export | Kind | Responsibility |
| --- | --- | --- |
| `TakeOverStatusOption` | Interface | Extends the shared autocomplete option with a required `color`. |
| `TakeOverAssigneeOption` | Interface | Extends the shared autocomplete option with an optional resolved `imageUrl`. |
| `TakeOverTicketSelection` | Interface | Represents the status and technician identifiers returned on confirmation. |
| `TakeOverTicketModalProps` | Interface | Defines the modal's controlled visibility, inputs, defaults, loading state, callbacks, and search behavior. |
| `renderTicketStatusOption` | Function | Renders a status option with a color swatch, truncated label, and selected indicator. |
| `renderTicketAssigneeOption` | Function | Renders a technician option with a round avatar, truncated label, and selected indicator. |
| `withTicketAssigneeAvatars` | Function | Adds an avatar icon to every assignee option for use by the autocomplete field. |
| `TakeOverTicketModal` | Component | Presents the take-over workflow and emits a valid selection. |

## Component Inputs

### Visibility and Ticket Context

- `isOpen: boolean` controls whether the dialog is shown.
- `onClose: () => void` closes the dialog when the operation is not pending.
- `ticketRef: string` identifies the highlighted ticket in the explanatory text. The consumer should provide a display-ready reference, such as a ticket number and subject.

### Status Options

`statusOptions` is an ordered array of `TakeOverStatusOption` values. Each option inherits the autocomplete option shape and adds a `color` string used by `ColorSwatch`.

The consumer controls:

- Which statuses are allowed.
- The order in which statuses appear.
- Whether statuses are grouped or prioritized.
- The option `value` used as the submitted `statusId`.
- The display `label` and color.

When no explicit `initialStatusId` is present, the first status option becomes the effective selection. The component does not mutate `statusOptions`.

### Assignee Options

`assigneeOptions` is an ordered array of `TakeOverAssigneeOption` values. The consumer controls eligibility and ordering, while each option can provide an already resolved `imageUrl` for its avatar.

`initialAssigneeOption` can supply the selected technician's complete display data even when that technician is absent from the current server-search page. This prevents the field from displaying only a raw identifier after a search result refresh.

### Defaults and Pending State

- `initialStatusId?: string | null` seeds the status selection. If it is absent, the first status option is used at render time.
- `initialAssigneeId?: string | null` seeds the technician selection. There is no automatic first-assignee fallback.
- `isPending?: boolean` defaults to `false`. While true, confirmation is in flight, the dialog cannot close, the confirmation button shows loading, and the mobile cancel button is disabled.
- `assigneesLoading?: boolean` shows loading state in the Assigned autocomplete while retaining the previous option rows.

### Callbacks

- `onAssigneeSearchChange?: (query: string) => void` receives the raw assignee query on every keystroke. The caller is responsible for debouncing and fetching results. The component also expects the caller to handle the empty query sent when the picker resets.
- `onConfirm: (selection: TakeOverTicketSelection) => void` receives the selected status and technician identifiers. The consumer performs the actual ticket transition, assignment, chat-mode switch, or atomic backend mutation.

## Selection State and Re-Seeding

The component keeps `statusId` and `assigneeId` in local state. These values represent the current editing session rather than a server-owned ticket state.

The effective status is calculated as follows:

1. Use the local status selection when one exists.
2. Otherwise use the first `statusOptions` value.
3. Otherwise leave the status unset.

The assignee has no equivalent first-option fallback. It remains unset until `initialAssigneeId` or a user selection supplies a value.

When the modal opens, or when any of `isOpen`, `initialStatusId`, or `initialAssigneeId` changes, the component re-seeds the local selections for the opening session. This update is performed during rendering rather than in an effect so the first opening frame does not briefly display the previous session's selections when the modal remains mounted while closed.

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Opened: isOpen becomes true
    Opened --> Editing: seed initial selections
    Editing --> Editing: choose status or technician
    Editing --> Searching: type assignee query
    Searching --> Editing: receive options or clear query
    Editing --> Pending: confirm valid selection
    Pending --> Completed: consumer resolves operation
    Pending --> Pending: ignore close and duplicate confirm
    Completed --> Closed: consumer closes or reopens workflow
    Editing --> Closed: close or cancel
```

## Rendering and Interaction Flow

The dialog renders a responsive two-field form. On medium and larger layouts, the Status and Assigned fields are displayed side by side. On smaller layouts, they stack vertically.

```mermaid
sequenceDiagram
    participant Consumer
    participant Modal as TakeOverTicketModal
    participant User
    participant Search as Assignee Search
    participant Backend as Consumer Mutation

    Consumer->>Modal: Set isOpen and initial selections
    Modal->>Modal: Seed local status and assignee state
    Modal-->>User: Render ticket explanation and pickers
    User->>Modal: Select status
    Modal->>Modal: Update statusId
    User->>Modal: Type technician query
    Modal->>Search: Call onAssigneeSearchChange with raw query
    Search-->>Consumer: Return or retain server options
    Consumer->>Modal: Update assigneeOptions and loading state
    User->>Modal: Select technician
    Modal->>Modal: Update assigneeId
    User->>Modal: Click Take Over
    Modal->>Modal: Validate statusId, assigneeId, and isPending
    Modal->>Backend: Call onConfirm with selected identifiers
    Backend-->>Consumer: Resolve ticket handoff
    Consumer->>Modal: Clear isPending and close or retain dialog
```

### Status Picker

The status picker uses `Autocomplete` with:

- `statusOptions` as its option list.
- The effective selected status value.
- A `ColorSwatch` start adornment for the selected status.
- `renderTicketStatusOption` for option rows.
- The placeholder **Select Status**.

Each status row contains the status color, a truncated label, and a check icon when selected.

### Assigned Picker

The Assigned picker uses `Autocomplete` with:

- Assignee options transformed by `withTicketAssigneeAvatars`.
- The local `assigneeId` as its selected value.
- A **Select Technician** placeholder.
- `assigneesLoading` as its loading indicator.
- `onAssigneeSearchChange` for server-backed search.
- `initialAssigneeOption`, when provided, as `selectedOptions`.
- `renderTicketAssigneeOption` for option rows.

The avatar transformation puts each assignee's `SquareAvatar` in the option's `icon`. This is important because the autocomplete can continue to resolve the selected option's icon even after a server search replaces the current option list and omits the selected technician.

### Footer Actions

The footer is responsive:

- Desktop shows a spacer and the accent **Take Over** button. The dialog close control remains available unless pending.
- Mobile adds an outline **Cancel** button alongside the accent **Take Over** button.

The Take Over button is disabled when there is no effective status or no selected technician. Its click handler additionally returns without calling `onConfirm` when the operation is already pending. This provides a second guard against duplicate submissions.

## Confirmation Contract

Confirmation only proceeds when all of the following are true:

- At least one status is available or a valid selected status exists.
- An assignee has been selected.
- `isPending` is false.

The callback receives only identifiers:

```typescript
onConfirm({
  statusId: selectedStatusId,
  assigneeId,
});
```

The component does not infer the backend operation from these identifiers. A typical consumer may use them to perform a status transition, update assignment, begin direct technician-to-user chat, and stop the AI assistant. Those effects belong outside this presentational module.

## Server-Assisted Assignee Search

The Assigned picker supports a consumer-managed remote search flow:

1. The user types into the picker.
2. `Autocomplete` calls `onAssigneeSearchChange` with the raw query.
3. The consumer debounces the query and fetches matching technicians.
4. The consumer replaces `assigneeOptions` with the server response and sets `assigneesLoading` while the request is active.
5. The component retains the selected identifier locally.
6. If the selected technician is missing from the response, `initialAssigneeOption` can preserve the selected label and avatar for the field.
7. When the picker is selected, closed, or cleared, the consumer should handle the empty query used to reset the search.

During loading, the previous rows remain visible according to the autocomplete contract rather than being replaced by an empty list. This reduces visual instability and keeps the current selection understandable while the next result set is loading.

## Responsive and Accessibility Considerations

The component delegates dialog semantics, focus management, and close behavior to `ModalV2`. Labels are supplied directly to both autocomplete fields, and the avatar renderer uses the technician label as the avatar alternative text and fallback content.

Status and technician names are wrapped with `TruncateText` inside min-width-constrained flex containers. Long labels therefore remain within the picker without breaking the dialog layout. The selected state is communicated visually through a check icon and through the autocomplete's selected value.

The mobile and desktop footer layouts intentionally differ to match the product interaction design: mobile provides an explicit Cancel action, while desktop relies on the dialog close control and emphasizes the primary handoff action.

## Lifecycle and Edge Cases

### Empty Status List

If `statusOptions` is empty and no `initialStatusId` is supplied, no status is selected and the Take Over button remains disabled.

### Missing Initial Assignee

If `initialAssigneeId` is null or undefined, the user must select a technician before confirming. The component does not silently select the first assignee.

### Selected Assignee Missing from Search Results

Provide `initialAssigneeOption` when the selected technician may not appear in the current server response. The option is used for rendering the selected value, while `initialAssigneeId` remains the source of the selected identifier.

### Reopening the Modal

When the modal is reopened with new initial values, local state is reset to those values. This avoids carrying an earlier editing session into a new take-over attempt.

### Pending Confirmation

While pending, the modal's close handler is replaced with a no-op, the Cancel button is disabled, and the primary button displays loading. The component still renders its current selection, allowing the user to see what is being submitted.

### Changing Inputs While Open

Changes to `initialStatusId` or `initialAssigneeId` while the modal is open trigger re-seeding. Consumers should therefore treat these props as authoritative session defaults and avoid changing them incidentally while the user is editing unless a reset is intended.

## Integration Guidance

A consumer should provide the complete interaction boundary around the module:

1. Resolve allowed status options and their colors.
2. Resolve assignable technicians and avatar URLs.
3. Choose the default status and technician for the ticket context.
4. Debounce remote assignee search outside the modal.
5. Set `isPending` while the take-over mutation is running.
6. Implement `onConfirm` to perform the domain operation.
7. Close the dialog after success, or retain it and surface an error according to the surrounding feature's error-handling policy.

The module is intentionally reusable with either a future atomic backend mutation or a consumer that coordinates several existing operations. It should not be coupled to a particular API client, cache, ticket repository, or authentication implementation.

## Dependency Summary

| Dependency | Use in the module |
| --- | --- |
| `Autocomplete` | Status and technician selection, loading state, and optional server search. |
| `ModalV2` family | Dialog shell, title, header, and footer layout. |
| `Button` | Cancel and Take Over actions. |
| `ColorSwatch` | Status color presentation. |
| `SquareAvatar` | Technician avatar presentation and autocomplete icons. |
| `TruncateText` | Safe display of long status and technician names. |
| `CheckIcon` | Selected-option indicator. |
| React `useState` | Local selection state and render-time re-seeding. |

## Maintenance Notes

- Keep option rendering shared with other ticket lifecycle dialogs so Status and Assigned fields have consistent visuals.
- Preserve the distinction between `initialAssigneeId` and `initialAssigneeOption`: the former controls selection, while the latter supplies display data when search results are incomplete.
- Keep remote search concerns in the consumer. The modal should continue to receive plain options and callbacks rather than owning a data-fetching strategy.
- Retain the pending guards on both the dialog close path and confirmation path to avoid abandoning or duplicating an in-flight handoff.
- When changing the prop contract, consider the behavior of consumers that use server pagination and consumers that provide static option lists.
