# Features Time Tracker

The Features Time Tracker module is a host-controlled React feature for recording work against tickets and, optionally, customers. It provides the shared UI contract, session controls, elapsed-time display, recent-entry navigation, and responsive header affordances. It deliberately does not perform API calls or own persistence: the host supplies state and callbacks through `TimeTrackerProvider`.

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. Its implementation is in the OpenFrame frontend core library under `src/components/features/time-tracker`.

## Responsibilities

- Expose a context-based integration point that can be mounted without conditionally adding or removing the provider.
- Render a header trigger and Radix popover that work in both the application header and navigation sidebar.
- Display ready, tracking, and paused states with start, pause, resume, cancel, and submit actions.
- Provide ticket and optional customer autocomplete fields whose search work is delegated to the host.
- Maintain only transient UI state, such as whether the panel is open and whether the required-content validation message is visible.
- Derive a display-only `HH:MM:SS` clock from host-provided timestamps while leaving the backend as the source of truth.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host application"] --> Provider["TimeTrackerProvider"]
    Provider --> Context["Time tracker context"]
    Context --> Header["TimeTrackerHeaderButton"]
    Header --> Panel["TimeTrackerPanel"]
    Panel --> Clock["useTrackerClock"]
    Panel --> Callbacks["Host callbacks"]
    Callbacks --> Backend["Host services and persistence"]
    Panel --> UI["Shared UI primitives"]
```

`TimeTrackerProvider` receives the complete `TimeTrackerData` contract and adds open, close, toggle, and visibility state. `TimeTrackerHeaderButton` consumes the optional context, owns popover placement and layout coordination, and passes the context data to `TimeTrackerPanel`. The panel renders the workflow and emits actions back to the host. `useTrackerClock` is used independently by the header and panel so a once-per-second tick does not update the provider or the host's business state.

## Module Components

### Data Contract and Clock

The [Data Contract And Clock](data-contract-and-clock.md) documentation describes the `TimeTrackerData` integration boundary, option and entry models, status semantics, and elapsed-time calculation.

### Context and Layout Integration

The [Context And Layout Integration](context-and-layout-integration.md) documentation explains provider enablement, optional consumption, header variants, popover portals, viewport collision handling, and application-layout drawer coordination.

### Tracking Panel

The [Tracking Panel](tracking-panel.md) documentation covers validation, session actions, ticket and customer selection, recent entries, and navigation callbacks.

## Runtime Flow

```mermaid
sequenceDiagram
    participant Host as "Host application"
    participant Provider as "TimeTrackerProvider"
    participant Header as "Header button"
    participant Panel as "Tracker panel"
    participant Clock as "Display clock"

    Host->>Provider: Supply TimeTrackerData and enabled state
    Provider-->>Header: Context value or null
    Header->>Clock: Read status and timestamps
    Header->>Panel: Render context data and close handler
    Panel->>Host: Emit selection and note changes
    Panel->>Host: Emit start, pause, resume, cancel, or submit
    Host->>Provider: Re-render with authoritative session state
    Clock-->>Header: Refresh formatted elapsed label each second while tracking
```

## State Model

The host owns the session state. The UI interprets it as follows:

| Status | Clock | Primary control | Secondary behavior |
| --- | --- | --- | --- |
| `ready` | Static `accumulatedMs`, normally zero | Start | Submit is unavailable because no active session exists |
| `tracking` | `accumulatedMs` plus time since `runningSince` | Pause | Cancel and finish are available |
| `paused` | Static `accumulatedMs` | Resume | Cancel and finish are available |

A session may be submitted only when it has a ticket or non-blank notes. The panel enforces this presentation-level rule before invoking `onSubmit`; the host must still validate and persist the operation authoritatively.

## Integration Contract

Mount the provider at a stable position in the application tree. Set `enabled` to `false` when the feature is unavailable rather than conditionally mounting a different provider tree. With the feature disabled, the provider supplies no context value, allowing optional surfaces such as the header button to render nothing.

The host should provide:

- Ticket options and a selected ticket identifier.
- Optional customer options and selection callbacks when customer tracking is supported.
- Form notes and change callbacks.
- The current status, segment start time, and accumulated duration.
- Action callbacks and loading flags for asynchronous start and submit operations.
- Recent entries and optional navigation callbacks for manual entry, personal time, and entry details.

Search callbacks are intentionally asynchronous boundaries owned by the host. The panel disables client-side filtering when a search callback is supplied and reports input changes only for actual user input.

## Data and Ownership Boundaries

```mermaid
flowchart TD
    State["Host-owned session state"] --> Props["TimeTrackerData props"]
    Props --> Render["Pure UI rendering"]
    Render --> Events["User action callbacks"]
    Events --> State
    Tick["Local wall-clock interval"] --> Display["Formatted display only"]
    Display -.-> Props
```

The module does not define API routes, persistence schemas, or a timer service. `runningSince` and `accumulatedMs` are inputs; the local interval only updates the displayed label. This permits the host to reconcile server responses, pause and resume segments, and recover from navigation or reloads without the UI becoming a second source of truth.

## Responsive and Accessibility Behavior

The header trigger supports `cell` and `compact` variants. A cell trigger can widen to show the live clock at medium breakpoints and above; a compact trigger remains icon-sized and exposes the clock through its tooltip. The panel is constrained by viewport collision padding and has a mobile close action in addition to the desktop close icon.

Interactive controls expose labels for opening the tracker, pausing or resuming, finishing, closing, and opening individual entries. Customer options can render resolved host-provided avatar URLs, while the ticket and customer controls preserve loading and invalid states supplied by the panel.

## Failure and Edge Cases

- If the provider is absent or disabled, `TimeTrackerHeaderButton` returns no UI; `useTimeTracker` instead throws a configuration error to identify incorrect required usage.
- If `runningSince` is missing while tracking, the clock safely contributes no live segment and still formats accumulated time.
- Negative elapsed values are clamped to zero before formatting.
- A submit attempt with neither a ticket nor non-whitespace notes shows field-level guidance and does not call `onSubmit`.
- A customer field is rendered only when its selection callback exists, preserving compatibility with hosts that do not model customers.
- The recent-entry list is intentionally limited to three entries in the panel; deeper history belongs to the host's personal-time view.

## Related Source

The implementation source is in the [OpenFrame frontend core repository](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/features/time-tracker).