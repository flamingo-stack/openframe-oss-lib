# Data Contract And Clock

The Data Contract And Clock module defines the host-to-UI contract for the time-tracking experience and provides the display-only clock used by that experience. It is intentionally presentation-oriented: the host owns API calls, persistence, search, authorization, and business state, while the time-tracker UI renders the supplied state and emits user actions through callbacks.

The module contains two source files:

- [`types.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/time-tracker/types.ts) defines the status, selection, history, and callback contracts.
- [`use-tracker-clock.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/time-tracker/use-tracker-clock.ts) derives a formatted elapsed-time label from the host-provided timestamps.

The module is part of the broader [Features Time Tracker](features-time-tracker.md) area. This page focuses on the contract and clock primitives rather than the panel, context, or layout integration that consumes them.

## Purpose And Boundaries

### Responsibilities

The module is responsible for:

- Describing the three supported UI states: `ready`, `tracking`, and `paused`.
- Describing ticket and optional customer choices.
- Carrying notes, previously tracked entries, loading flags, and in-progress operation flags.
- Exposing callbacks for selection, search, lifecycle actions, submission, navigation, and entry activation.
- Rendering elapsed time as `HH:MM:SS` from an accumulated duration and, while tracking, the current running segment.
- Updating the display once per second while a session is actively tracking.

### Non-Responsibilities

The module does not:

- Call an API or database.
- Search tickets or customers itself.
- Start, pause, resume, cancel, or submit a backend session.
- Persist the timer or make the browser clock authoritative.
- Resolve ticket-to-customer relationships.
- Format historical entry data; the host supplies display-ready labels.

## Architecture Overview

The host supplies a `TimeTrackerData` object to the UI. The UI consumes its values and invokes callbacks when the user interacts with the tracker. The clock hook is a separate derivation layer: it observes status and timestamps, subscribes to the browser wall clock only while tracking, and returns a string.

```mermaid
flowchart LR
    Host["Host application"] -->|"TimeTrackerData"| Contract["Data contract"]
    Contract --> Panel["Time-tracker UI"]
    Panel -->|"User callbacks"| Host
    Contract --> Clock["useTrackerClock"]
    Clock -->|"HH:MM:SS"| Panel
    Clock --> WallClock["Browser wall clock"]
```

### Component Relationship

```mermaid
classDiagram
    class TimeTrackerData {
        +TimeTrackerStatus status
        +number runningSince
        +number accumulatedMs
        +TimeTrackerTicketOption[] ticketOptions
        +string selectedTicketId
        +TimeTrackerCustomerOption[] customerOptions
        +string selectedCustomerId
        +string notes
        +TimeTrackerEntry[] lastEntries
        +callbacks lifecycle and selection
    }
    class TimeTrackerTicketOption {
        +string id
        +string label
    }
    class TimeTrackerCustomerOption {
        +string id
        +string label
        +string imageUrl
    }
    class TimeTrackerEntry {
        +string id
        +string durationLabel
        +string dateLabel
        +string title
        +string description
    }
    class UseTrackerClockArgs {
        +TimeTrackerStatus status
        +number runningSince
        +number accumulatedMs
    }
    TimeTrackerData --> TimeTrackerTicketOption
    TimeTrackerData --> TimeTrackerCustomerOption
    TimeTrackerData --> TimeTrackerEntry
    UseTrackerClockArgs --> TimeTrackerData
```

## Data Contract

### Tracker Status

`TimeTrackerStatus` is a string union:

- `ready`: no active in-progress timer is being displayed.
- `tracking`: a running segment is active. The clock uses `runningSince` and refreshes once per second.
- `paused`: the session retains its accumulated duration, but the current running segment is not counted as live time.

The status is supplied by the host. The UI does not transition status by itself; lifecycle callbacks communicate the requested transition back to the host.

### Ticket Options

`TimeTrackerTicketOption` is the minimal option model for ticket selection:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable ticket identifier returned to `onSelectedTicketChange`. |
| `label` | `string` | Text displayed in the ticket selector. |

`ticketOptions` is always present, although it may be empty while a search is pending or when no results are available. `selectedTicketId` is nullable so the host can represent an unselected state.

### Customer Options

`TimeTrackerCustomerOption` has the same identifier and display-label shape as a ticket option, with an optional `imageUrl`:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable customer or organization identifier. |
| `label` | `string` | Text displayed in the customer selector. |
| `imageUrl` | `string` | Optional fully resolved avatar URL supplied by the host. |

Customer selection is opt-in. The UI should render the customer autocomplete only when `onSelectedCustomerChange` is supplied. `customerLocked` allows the host to prevent edits when the customer was derived from another selection, such as a ticket.

### Historical Entries

`TimeTrackerEntry` represents a previously tracked session using display-ready strings:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable entry identifier used by `onEntryClick`. |
| `durationLabel` | `string` | Pre-formatted duration, such as `00:08:17`. |
| `dateLabel` | `string` | Pre-formatted date, such as `07/12/25`. |
| `title` | `string` | Entry title shown in the history list. |
| `description` | `string` | Optional entry description. |

The host may provide more than three entries, but the UI renders at most three according to the contract.

## Session Timing Model

The timer separates time accumulated before the current segment from the current segment:

- `accumulatedMs` is elapsed time from completed running segments. It is optional and defaults to zero.
- `runningSince` is an epoch-millisecond timestamp for the beginning of the current running segment. It is meaningful only when `status` is `tracking`.
- While tracking, displayed milliseconds are `accumulatedMs + (now - runningSince)`.
- While ready or paused, displayed milliseconds are `accumulatedMs`.

```mermaid
flowchart TD
    Start["Receive status and timing inputs"] --> State{"Status is tracking?"}
    State -->|"Yes"| Running["Compute now minus runningSince"]
    State -->|"No"| Static["Use accumulatedMs only"]
    Running --> Add["Add accumulatedMs"]
    Static --> Format["Clamp at zero and format"]
    Add --> Format
    Format --> Label["Return HH:MM:SS"]
```

This model lets the host pause and resume without asking the UI to retain business state. On resume, the host can update `accumulatedMs` and provide a new `runningSince` for the new segment.

## Clock Hook Behavior

`useTrackerClock` accepts `UseTrackerClockArgs` and returns a formatted string. Its behavior is deterministic for a given status, timestamp, accumulated duration, and current wall-clock reading.

### Initialization

The hook initializes its local `now` state from `Date.now()`. This value is only a display input; it is not persisted and does not replace the backend's timing state.

### Tracking Subscription

When `status` is `tracking`, the hook:

1. Reads the current wall clock immediately through the interval callback.
2. Stores the current epoch time in local state.
3. Starts a one-second interval.
4. Repeats the wall-clock read once per second.
5. Clears the interval when the effect is cleaned up.

The effect depends on `status` and `runningSince`, so a new running segment causes the subscription to be recreated and the display to refresh immediately. When the status is not `tracking`, no interval is installed.

### Formatting

The formatter converts milliseconds to whole seconds with floor rounding and clamps negative elapsed time to zero. It then formats hours, minutes, and seconds as two-digit fields:

```text
HH:MM:SS
```

Hours are not capped at 23, so durations longer than one day continue as an hour count rather than wrapping into a clock-of-day value. For example, 90 minutes is represented as `01:30:00`.

### Clock Changes And Rendering

Because the hook reads the wall clock, system-clock adjustments can affect the displayed live segment. The display is intentionally not a monotonic stopwatch. The host remains responsible for authoritative elapsed time and should reconcile the session with backend state when starting, pausing, resuming, or submitting.

## Interaction And Event Flow

The contract uses callbacks to keep the UI independent from transport and business logic.

```mermaid
sequenceDiagram
    participant User
    participant UI as "Time-tracker UI"
    participant Host
    participant Backend
    User->>UI: Select ticket or customer
    UI->>Host: onSelectedTicketChange or onSelectedCustomerChange
    Host->>Backend: Search or validate selection
    Backend-->>Host: Authoritative options or state
    Host-->>UI: Updated TimeTrackerData
    User->>UI: Start, pause, resume, cancel, or submit
    UI->>Host: Lifecycle callback
    Host->>Backend: Apply session transition
    Backend-->>Host: Updated timing state
    Host-->>UI: New status and timestamps
```

### Selection And Search

- `onSelectedTicketChange` receives a ticket ID or `null`.
- `onTicketSearch` receives the current query as the user types; the host performs the search.
- `onSelectedCustomerChange` and `onCustomerSearch` provide the equivalent optional customer flow.
- `ticketsLoading` and `customersLoading` allow the host to expose pending search state.
- The UI should not infer customer identity from a ticket unless the host sends the resulting customer selection and lock state.

### Session Lifecycle

- `onStart` requests a new running session.
- `onPause` requests suspension of the current running segment.
- `onResume` requests a new running segment.
- `onCancel` discards the in-progress session and returns the host to an idle or ready state.
- `onSubmit` finishes the session. The UI only enables this action once at least one relevant field is filled, but the host remains responsible for final validation and persistence.

`isStarting` and `isSubmitting` communicate operation progress so the UI can prevent duplicate actions or show pending feedback.

### Navigation And History

The optional callbacks support host-specific navigation:

- `onManualEntry` opens manual time-entry flow.
- `onOpenMyTime` opens the user's time history.
- `onOpenMyTimeMenu` opens an associated menu.
- `onEntryClick` receives the selected `TimeTrackerEntry` for detail or edit behavior.

These callbacks are optional because not every host exposes the same surrounding navigation.

## State And Data-Flow Scenarios

### Ready To Tracking

1. The host sets `status` to `ready` and supplies current selections and notes.
2. The user activates start.
3. The UI calls `onStart`.
4. The host starts or validates the backend session.
5. The host returns `status: 'tracking'`, a new `runningSince`, and the applicable `accumulatedMs`.
6. The hook installs its interval and displays the live duration.

### Tracking To Paused

1. The host receives `onPause`.
2. The host calculates and persists the completed segment.
3. The host returns `status: 'paused'` with the updated `accumulatedMs`.
4. The hook removes its interval and displays the static accumulated duration.

### Paused To Tracking

1. The host receives `onResume`.
2. The host starts a new segment and returns a new `runningSince`.
3. The hook begins a new interval and adds the live segment to the existing `accumulatedMs`.

### Cancel Or Submit

Cancel and submit are host-controlled outcomes:

- Cancel should cause the host to clear the in-progress state and return a ready representation.
- Submit should cause the host to persist the completed entry and then return refreshed history and an appropriate status.

The UI does not assume either operation succeeded merely because it emitted the callback.

## Integration Guidance

### Supplying Authoritative Timing

The host should treat `runningSince` and `accumulatedMs` as a serialized view of backend state. A typical payload shape is:

```typescript
const data: TimeTrackerData = {
  status: 'tracking',
  runningSince: session.runningSinceEpochMs,
  accumulatedMs: session.accumulatedMilliseconds,
  ticketOptions,
  selectedTicketId,
  onSelectedTicketChange: setSelectedTicketId,
  notes,
  onNotesChange: setNotes,
  lastEntries,
  onStart: startSession,
  onPause: pauseSession,
  onResume: resumeSession,
  onCancel: cancelSession,
  onSubmit: submitSession,
};
```

The example illustrates the contract shape; the host must provide real implementations for callbacks and real values for session state.

### Keeping Display Concerns At The Boundary

The contract deliberately accepts `durationLabel` and `dateLabel` for historical entries rather than raw date values. Hosts should apply locale, timezone, and product-specific formatting before passing those values to the UI. Likewise, customer avatar URLs should be fully resolved before they reach the component.

### Avoiding Duplicate Business State

Do not use the UI interval as the source of truth for persistence. The interval exists only to repaint the display. A host should update authoritative state after each lifecycle operation and pass the updated timing values back through `TimeTrackerData`.

## Invariants And Edge Cases

- `runningSince` is relevant only for `tracking`; it may be absent or `null` in other states.
- Missing `accumulatedMs` is treated as zero by the clock hook.
- A live calculation below zero formats as zero because elapsed milliseconds are clamped before formatting.
- The hook updates at one-second resolution, so the label is not intended to represent sub-second precision.
- Historical entries are display data and are limited to three rendered items by the UI contract.
- Customer controls are optional and must not be required by hosts that have no customer concept.
- `customerLocked` expresses a UI restriction; it does not itself authorize or persist a customer relationship.
- Callback completion does not imply backend success. Loading and refreshed props should reflect actual host state.
- The clock's wall-clock subscription is cleaned up when tracking stops or the component unmounts.

## Public Surface Summary

| Symbol | Kind | Role |
| --- | --- | --- |
| `TimeTrackerStatus` | Type | Allowed tracker states. |
| `TimeTrackerTicketOption` | Interface | Ticket selector option. |
| `TimeTrackerCustomerOption` | Interface | Optional customer selector option. |
| `TimeTrackerEntry` | Interface | Display model for previous sessions. |
| `TimeTrackerData` | Interface | Complete host-to-UI contract. |
| `UseTrackerClockArgs` | Interface | Inputs to the display clock hook. |
| `useTrackerClock` | Hook | Returns the formatted live or accumulated duration. |

## Maintenance Notes

Changes to this module can affect every host that constructs `TimeTrackerData` or consumes `useTrackerClock`. When extending the contract, preserve optionality for host-specific features where possible, document whether a field is authoritative or display-only, and keep lifecycle behavior callback-driven. When changing timing behavior, verify transitions among ready, tracking, and paused states, interval cleanup, immediate refresh on a new `runningSince`, and formatting for durations longer than one hour.
