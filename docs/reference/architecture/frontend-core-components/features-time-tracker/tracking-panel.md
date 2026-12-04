# Tracking Panel

The Tracking Panel is the interactive time-entry surface for the frontend time-tracking feature. It lets a user start, pause, resume, cancel, and submit a tracking session, associate the session with a ticket and optionally a customer, add notes, review recent entries, and navigate to manual-entry or personal time views.

The panel is a controlled client component. It owns only presentation-level state for submit validation and delegates session state, searching, persistence, navigation, and formatting to its host through `TimeTrackerPanelProps`.

## Module Scope

The Tracking Panel is located at `openframe-frontend-core/src/components/features/time-tracker/time-tracker-panel.tsx`. It is the presentation layer for the time-tracker feature and consumes the shared time-tracking contracts defined by the sibling time-tracker types and clock utility.

The module does not directly call an API, write to storage, format dates, or calculate authoritative elapsed time. Those responsibilities remain with the host integration. The panel receives ready-to-render ticket, customer, and recent-entry data and emits user actions through callbacks.

## Responsibilities

- Render the current tracking status and elapsed-time display.
- Select a ticket and, when supported by the host, a customer.
- Forward ticket and customer search input to host-provided search handlers.
- Capture optional notes.
- Prevent submission when an active session has neither a ticket nor notes.
- Reset its validation message when the session returns to the ready state.
- Dispatch start, pause, resume, cancel, and submit actions.
- Display at most three recent time entries.
- Delegate manual-entry, personal-time, and recent-entry navigation.
- Provide responsive close controls for desktop and mobile layouts.

## Architecture Overview

The panel sits between the time-tracking context or page integration and the reusable design-system controls. The host owns the time-tracking state and side effects; the panel maps that state into controls and maps control events back into callbacks.

```mermaid
flowchart LR
    Host["Time Tracker Host"] -->|"TimeTrackerPanelProps"| Panel["Tracking Panel"]
    Panel -->|"Start, pause, resume, cancel, submit"| Host
    Panel -->|"Search and selection callbacks"| Host
    Panel --> Clock["Tracker Clock Hook"]
    Panel --> Controls["Autocomplete, Button, SplitButton, Textarea"]
    Panel --> Visuals["Status Tag and Recent Entry Rows"]
```

The broader feature can expose the same controlled data through the time-tracking context and open or close the panel from a header control. The panel itself receives `onClose`; it does not depend directly on context state.

## Public Contract

`TimeTrackerPanelProps` extends `TimeTrackerData` with the required `onClose` callback and an optional `className`. The inherited data contract consists of the following groups.

### Session State

- `status` is one of `ready`, `tracking`, or `paused`.
- `runningSince` is the epoch timestamp for the current running segment. It is meaningful while the status is `tracking`.
- `accumulatedMs` is the elapsed time accumulated before the current running segment, such as time recorded before a pause and resume.
- `isStarting` disables the start or resume control while a start-related operation is in progress.
- `isSubmitting` disables the finish-and-save control while submission is in progress.

The backend remains the source of truth for elapsed time. The panel uses the clock hook to present a locally ticking label while a session is running.

### Ticket Selection

- `ticketOptions` supplies selectable ticket records.
- `selectedTicketId` is the selected ticket identifier or `null`.
- `onSelectedTicketChange` receives the new ticket identifier.
- `onTicketSearch` optionally receives input text so the host can perform remote search.
- `ticketsLoading` displays loading state in the ticket autocomplete.

When `onTicketSearch` exists, client-side filtering is disabled and only input events are forwarded to the host.

### Customer Selection

Customer selection is opt-in. The customer autocomplete is rendered only when `onSelectedCustomerChange` is provided.

- `customerOptions` supplies customer records and optional image URLs.
- `selectedCustomerId` identifies the selected customer.
- `onSelectedCustomerChange` receives the new customer identifier.
- `onCustomerSearch` optionally forwards input text to the host.
- `customersLoading` displays customer search loading state.
- `customerLocked` prevents changes when the customer is derived from another selection, such as a ticket.

Customer options use square avatars and a selected-state check icon. When a customer is selected, its avatar is also shown as the autocomplete start adornment.

### Notes And Recent Entries

- `notes` and `onNotesChange` control the notes textarea.
- `lastEntries` contains host-formatted previous sessions.
- Each `TimeTrackerEntry` provides an `id`, `durationLabel`, `dateLabel`, `title`, and optional `description`.

The panel renders only the first three entries. Duration and date labels are supplied by the host, which keeps locale and business-formatting decisions outside the component.

### Action Callbacks

The panel emits the following actions:

- `onStart` starts a ready session.
- `onPause` pauses a tracking session.
- `onResume` resumes a paused session.
- `onCancel` discards an active session.
- `onSubmit` finishes and saves the session after local validation succeeds.
- `onManualEntry` opens manual-entry flow when supplied.
- `onOpenMyTime` opens the primary personal-time view.
- `onOpenMyTimeMenu` opens the alternate personal-time view, configured as a new-view action.
- `onEntryClick` opens a selected recent entry when supplied.
- `onClose` closes the panel.

Optional navigation callbacks are intentionally disabled when absent, rather than being replaced with no-op behavior that could imply an available feature.

## State Model

The session status determines the visible controls and available transitions.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Tracking: Start
    Tracking --> Paused: Pause
    Paused --> Tracking: Resume
    Tracking --> Ready: Cancel
    Paused --> Ready: Cancel
    Tracking --> Ready: Submit
    Paused --> Ready: Submit
```

The component derives three display predicates:

- `isRunning` is true only for `tracking`.
- `isActive` is true for both `tracking` and `paused`.
- `hasContent` is true when a ticket is selected or notes contain non-whitespace text.

In the ready state, the primary action starts tracking and the timer uses the inactive styling. In an active state, the primary action pauses or resumes tracking, a finish action is shown, and cancellation is available.

## Submission Validation

Submission requires at least one of the following:

1. A selected ticket.
2. Notes containing non-whitespace content.

If neither is present, `handleSubmit` sets `showValidationError` and returns without calling `onSubmit`. The ticket field then displays `Required if no notes added`, while the notes field displays `Required if no ticket assigned`.

Validation is deliberately local and does not replace host-side validation. It provides immediate feedback for the panel's basic content requirement while the host remains responsible for persistence and any additional business rules.

The validation flag is reset when the session transitions back to `ready`. The implementation tracks whether the previous render was active with `wasReady`; when the session ends, it clears the validation state so a new session starts without stale errors.

```mermaid
flowchart TD
    Submit["User selects Finish and Save"] --> Content{"Ticket or notes present?"}
    Content -->|"Yes"| HostSubmit["Call onSubmit"]
    Content -->|"No"| ShowError["Show field validation errors"]
    ShowError --> StayActive["Keep the active session unchanged"]
    HostSubmit --> Ready["Host transitions session to ready"]
    Ready --> Reset["Clear local validation state"]
```

## Timer Behavior

The panel calls `useTrackerClock` with `status`, `runningSince`, and `accumulatedMs` and renders its returned `elapsedLabel`.

The expected timing model is:

- In `ready`, no active segment is running and the timer is visually secondary.
- In `tracking`, elapsed time includes the previously accumulated duration plus the current interval from `runningSince`.
- In `paused`, the display retains the accumulated duration and does not continue advancing.

The hook supplies display behavior only. Starting, pausing, resuming, and persisting the authoritative duration are handled by the host callbacks.

```mermaid
sequenceDiagram
    participant User
    participant Panel as Tracking Panel
    participant Host as Time Tracker Host
    participant Clock as Tracker Clock
    User->>Panel: Select Start
    Panel->>Host: onStart()
    Host-->>Panel: status tracking, runningSince
    Panel->>Clock: Read timing inputs
    Clock-->>Panel: Update elapsed label locally
    User->>Panel: Select Pause
    Panel->>Host: onPause()
    Host-->>Panel: status paused, accumulatedMs
    Panel->>Clock: Read paused timing inputs
    Clock-->>Panel: Hold elapsed label
```

## Rendered Interface

### Header And Status

The panel renders a close button in the upper-right corner on medium and larger layouts. It shows a status tag with a distinct visual treatment:

- `tracking`: success tag, animated loader icon, and `Tracking` label.
- `paused`: warning tag, pause icon, and `Paused` label.
- `ready`: grey tag and `Ready to Track` label.

An active session also displays a `Cancel Entry` action beside the status tag.

### Timer Controls

The timer area contains the elapsed label and a state-dependent action button:

- Ready: accent play button calls `onStart`.
- Tracking: transparent pause button calls `onPause`.
- Paused: transparent play button calls `onResume`.

While active, a second accent button with a check-circle icon calls the locally validating submit handler. The start/resume button is disabled by `isStarting`, and the submit button is disabled by `isSubmitting`.

### Assignment Fields

The ticket autocomplete is always present. The customer autocomplete is placed beside it when customer selection is supported. Both fields can show host-provided loading state and can use remote search callbacks.

The customer field can be locked with `customerLocked`. Ticket selection has no equivalent local lock because ticket availability is controlled by its options and callback contract.

### Notes

The notes textarea is optional when a ticket is selected and required when no ticket is selected. It is limited visually to a maximum height of 280 pixels and remains controlled by `notes` and `onNotesChange`.

### Recent Entries

When `lastEntries` is empty, the panel shows an empty state with a clock-history icon and the messages `No time logged` and `Last entries will appear here`.

When entries exist, the panel shows the first three under `Last Entries`. Each row contains:

- A preformatted duration and date.
- The entry title.
- An optional description.
- A chevron action that invokes `onEntryClick` when supplied.

The row action is disabled when no entry callback is provided. Selecting an entry closes the panel before forwarding the entry to the host.

### Footer Actions

The footer provides two equal-width actions:

- `Manual Entry` calls `onManualEntry` after closing the panel. It is disabled when the callback is absent.
- `Open My Time` uses a split button. Its main action calls `onOpenMyTime`; its alternate action calls `onOpenMyTimeMenu` and is configured to open in a new view.

A separate full-width `Close` button appears on small layouts, while the icon-only close control is hidden there.

## Interaction Flow

```mermaid
flowchart TD
    Open["Panel is opened"] --> Load["Render host-provided state and options"]
    Load --> Choose["Choose ticket or customer"]
    Choose --> Search["Optional host-backed search"]
    Search --> Choose
    Choose --> Notes["Enter optional notes"]
    Notes --> Start["Start tracking"]
    Start --> Active["Tracking or paused session"]
    Active --> Pause["Pause or resume"]
    Pause --> Active
    Active --> Cancel["Cancel entry"]
    Active --> Finish["Finish and save"]
    Finish --> Validate{"Has ticket or notes?"}
    Validate -->|"No"| Error["Display validation errors"]
    Error --> Active
    Validate -->|"Yes"| Save["Invoke host submit callback"]
    Save --> Close["Host returns to ready and panel may close"]
    Cancel --> Close
```

## Dependency Boundaries

The Tracking Panel relies on these local boundaries:

- `TimeTrackerData` defines controlled session, selection, notes, entry, and action data.
- `TimeTrackerEntry` defines the host-formatted recent-entry presentation model.
- `TimeTrackerStatus` defines the three-state session model.
- `useTrackerClock` converts timing inputs into a display label.
- The icon, autocomplete, button, split-button, avatar, tag, and textarea components provide reusable visual and interaction primitives.
- `cn` combines the base panel classes with an optional host-provided `className`.

The panel should not absorb persistence, API calls, data fetching, date formatting, or navigation routing. Keeping those concerns in the host makes the component reusable in contexts with different ticket sources, customer models, and time-entry workflows.

## Integration Guidance

A host integrating the panel should:

1. Maintain the session status and timing values as the authoritative state.
2. Provide stable ticket options and selection callbacks.
3. Provide customer callbacks only when customer selection is meaningful.
4. Forward search input to the appropriate remote or local query mechanism.
5. Update `accumulatedMs` and `runningSince` after pause and resume transitions.
6. Set `isStarting` and `isSubmitting` during asynchronous operations.
7. Supply already formatted recent-entry labels.
8. Implement navigation callbacks when the corresponding destinations exist.
9. Reset or replace notes and selections when a session is submitted or cancelled.
10. Close the panel from the host when the workflow requires it; the panel only invokes `onClose` and does not assume a particular overlay implementation.

## Accessibility And Responsive Behavior

The panel supplies accessible labels for icon-only actions, including closing the tracker, pausing or resuming, finishing a session, and opening a recent entry. The customer and ticket controls use the shared autocomplete semantics, while the recent-entry action includes the entry title in its accessible label.

The panel is vertically scrollable and constrained by the viewport height. Desktop layouts use an icon close control, while mobile layouts expose a full-width text close button. The assignment fields switch to a two-column layout only when the customer field is present.

## Failure And Edge Cases

- A missing ticket and blank notes prevent submission without changing session state.
- Whitespace-only notes are treated as empty.
- Missing optional callbacks disable the associated navigation action.
- An empty recent-entry list produces an explicit empty state instead of an empty container.
- More than three recent entries are intentionally truncated for the panel view.
- A missing customer selection callback removes the customer field entirely.
- A locked customer remains visible but cannot be edited.
- A start or submit operation in progress prevents duplicate action dispatches through the corresponding disabled state.
- An entry click, manual-entry action, personal-time action, and cancel action close the panel before invoking the host callback, preventing the panel from remaining over the destination workflow.

## Maintenance Notes

When changing this module, preserve the controlled-component boundary. Changes to session transitions should be coordinated with the host implementation and the time-tracking data contract. Changes to timing calculations belong in the tracker clock utility rather than in the panel. Changes to ticket or customer data shape should be reflected in the shared time-tracker types and every host that constructs `TimeTrackerPanelProps`.
