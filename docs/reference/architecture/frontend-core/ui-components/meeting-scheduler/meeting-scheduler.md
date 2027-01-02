# Meeting Scheduler

The Meeting Scheduler module provides a white-label meeting-booking experience for OpenFrame frontend consumers. It contains a reusable directory of scheduling links, a two-step or details-first booking flow, a calendar and time-slot picker, dynamic attendee forms, consent and bot-protection handling, confirmation states, and a modal entry point.

The module is implemented in the published `@flamingo-stack/openframe-frontend-core` package. Its public component surface is centered on `HubSpotMeetingScheduler`, `MeetingSchedulerDirectory`, `BookingForm`, `SlotPicker`, `SchedulerContextPanel`, `SchedulerModalHeader`, and `Confirmation`.

## Purpose and Scope

Meeting Scheduler separates presentation from the scheduling provider. The browser does not embed HubSpot, load HubSpot scripts, or receive provider secrets. Instead, the host application supplies or proxies the scheduling data through HTTP endpoints:

- `GET {apiBaseUrl}/api/meetings` for the directory.
- `GET {apiBaseUrl}/api/meetings/availability` for a meeting link's availability.
- `POST {apiBaseUrl}/api/meetings/book` for booking.

The module owns the visitor experience and client-side state machine. The host owns the proxy implementation, authentication or embed adapter, provider credentials, rate limiting, and the surrounding page or modal chrome.

## Architecture Overview

```mermaid
flowchart LR
    HostPage["Host Page or Embed"] --> Directory["Meeting Scheduler Directory"]
    HostPage --> Scheduler["HubSpot Meeting Scheduler"]
    Directory --> MeetingsApi["Meetings Directory Proxy"]
    Scheduler --> AvailabilityApi["Availability Proxy"]
    Scheduler --> BookingApi["Booking Proxy"]
    AvailabilityApi --> Provider["Scheduling Provider"]
    BookingApi --> Provider
    Scheduler --> Context["Context Panel or Modal Header"]
    Scheduler --> Picker["Calendar and Slot Picker"]
    Scheduler --> Form["Booking Form"]
    Scheduler --> Confirmation["Confirmation"]
```

### Core Responsibilities

| Area | Responsibility |
| --- | --- |
| Directory | Fetches or accepts scheduling-link data, groups links by purpose, paginates rows, and routes visitors to booking URLs. |
| Scheduler orchestration | Coordinates availability, timezone resolution, duration selection, step transitions, booking, errors, retries, and confirmation. |
| Context presentation | Shows hosts, meeting metadata, duration choices, timezone selection, and the single back edge. |
| Slot picker | Presents a bounded calendar and available times, using epoch milliseconds internally and an IANA timezone for labels. |
| Booking form | Renders built-in attendee fields, provider-declared questions, consent, validation, form rescue, honeypot data, and humanity signals. |
| Confirmation | Shows the booked meeting in the visitor's resolved timezone and states that an invitation was sent. |

## Public Component Surface

### HubSpot Meeting Scheduler

`HubSpotMeetingScheduler` is the main orchestrator. Its default `slot-first` state machine is:

1. Load availability.
2. Select a duration in the context panel, defaulting to the first offered duration.
3. Show the current month and automatically select the first available day in that month.
4. Select a time slot.
5. Collect attendee details.
6. Submit the booking and show confirmation.

The component also supports `flow="details-first"`. In that mode, the form is shown first, validated answers and humanity signals are stashed, and selecting a time submits the frozen form data together with the current slot, duration, timezone, and booking context.

Important props include:

- `meetingId` and `apiBaseUrl` identify the host proxy resource.
- `initialAvailability` enables SSR or host-seeded rendering. The seed is scaffolding; availability is refetched after mount because slots are volatile.
- `title`, `description`, and `hosts` control context presentation.
- `displayTimezone` pins display only. It is not sent upstream and is not a cache key.
- `flow` chooses `slot-first` or `details-first`.
- `layout` chooses the standard `card` or the slot-first `modal` arrangement.
- `detailsForm` and `detailsFormProps` allow a host to wrap or rearrange the built-in form without replacing its validation and protection contract.
- `fallbackUrl` provides an “Open in HubSpot” escape hatch for degraded or unsupported links.
- `onBack`, `onBooked`, and `onStageChange` integrate the scheduler with surrounding page state.

The component fails closed when availability cannot be loaded, when a required provider question cannot be represented natively, or when the consent payload is malformed. It does not render a form that could silently discard required data.

### Meeting Scheduler Directory

`MeetingSchedulerDirectory` renders a paginated list of scheduling links. It can use host-fetched `initialData` or fetch through `contentFetch` from `/api/meetings`. Each row contains the meeting title, description, durations, audience label, host avatars, next availability, and a chevron. Rows route to `${bookingBasePath}/${slug}`.

The default page size is exported as `MEETING_DIRECTORY_PAGE_SIZE` and is six rows. The component reserves the full rows area and a pagination slot so loading, page changes, and short final pages do not move content below the directory. It exposes distinct empty and error states and optionally provides a `contactHref` call to action.

`includeAll` adds `scope=all` to the directory request, allowing a full-portal view to include links without a conforming audience grouping.

### Booking Form

`BookingForm` renders the attendee details and provider-declared questions. It uses React Hook Form and a Zod resolver built from the normalized availability metadata. The supported control registry covers text, textarea, number, phone, date, select, radio, multiselect, and checkbox fields.

Built-in fields are `email`, `firstName`, and `lastName`. Declared questions register under `formFields.<name>`. The renderer preserves a question's wire name, validation, and schema messages even when a host supplies display-only overrides through `fieldCopy`.

The form supports:

- `fieldRows` for host-defined responsive layouts.
- `optionalFields` to limit which optional provider questions are shown.
- `fieldCopy` for labels, placeholders, and small choice sets rendered as chips.
- `consent` for host-owned consent text, distinct from provider `legalConsent` metadata.
- Provider legal consent rendered in provider order and with provider copy intact.
- `deniedEmailDomains` for custom email-domain rejection and an explanatory toast.
- `initialValues` and form rescue for back navigation and error recovery.
- `answers` for choices made elsewhere on the host page, without overwriting visitor input.
- `context` and `contextSlot` for displaying and transporting page-level context beside the form fields.
- `hideSubmit`, `formId`, and `onValidityChange` for host-owned actions, including modal footers.

The form sends honeypot and elapsed-time humanity signals through the booking payload. In deferred mode it hands validated details to the parent rather than booking immediately; the parent later adds the authoritative slot and live context.

### Scheduler Context Panel

`SchedulerContextPanel` is the persistent “who, what, and how long” side of the card. It renders:

- Host identity from `MeetingHost[]`.
- Meeting title and optional description.
- One or more duration buttons, or a static duration line after slot selection.
- A searchable timezone selector.
- One optional back action at the top of the panel.

Duration and timezone controls remain mounted but disabled while a booking request is in flight. After a slot is selected, duration is locked and the timezone control is retained on wide layouts when it still governs visible summaries.

### Scheduler Modal Header

`SchedulerModalHeader` provides the same context facts in the modal arrangement. It places host identity and duration in a compact header strip, followed by the timezone selector. Duration choices become a static duration line after a slot is selected, and the timezone row is hidden on confirmation.

### Slot Picker

`SlotPicker` combines a controlled `DatePickerCalendar` with time buttons. Availability is represented as epoch milliseconds; `dayKeyInZone` groups instants by the selected IANA timezone. The calendar is bounded to the current month through `MAX_MONTH_OFFSET`, disables days without slots, and delegates month changes to the parent so a new availability request can be made.

The picker deliberately uses different loading strategies:

- The calendar remains mounted while a month request is pending because its date grid is already derivable.
- The time column shows skeleton chips until the response identifies the available times.
- A booking request keeps the selected time visible and shows a spinner on that chip.
- Fully booked months expose an action to inspect the next month when available.

The exported `SLOT_PICKER_HEADING` and `dayKeyInZone` helpers let host integrations stay aligned with the component's labels and day grouping.

### Confirmation

`Confirmation` is the terminal success state. It formats the booked start instant in the resolved timezone, displays the meeting title and compact duration, and tells the visitor that a calendar invite is being sent. It intentionally has no “book another” action; the parent state machine owns reset behavior.

### Meeting Scheduler Modal

`MeetingSchedulerModal` wraps the scheduler in a `ModalV2` window. It accepts a resolved `SchedulingLink`, renders the scheduler with `layout="modal"`, provides a mobile Cancel action through `onBack`, and closes itself after a successful booking. It also emits a success toast containing the booked time.

## Booking State Machine

```mermaid
stateDiagram-v2
    [*] --> Loading
    Loading --> Slot: availability loaded
    Loading --> Unavailable: load failed or unsupported link
    Slot --> Details: slot selected
    Details --> Slot: back or slot taken
    Details --> Confirmed: booking accepted
    Slot --> DetailsFirst: details-first form submitted
    DetailsFirst --> Slot: details stashed
    Slot --> Confirmed: details-first slot accepted
    Slot --> Slot: month changed or slot taken
    Details --> Details: validation or provider error
    Confirmed --> Slot: book another reset
    Unavailable --> [*]
    Confirmed --> [*]
```

In `details-first`, a details error such as `VALIDATION` or `INVALID_EMAIL` returns to the repopulated form. A `SLOT_TAKEN` response refreshes availability and returns to the calendar. Other booking errors are surfaced through the host-mounted toast system without duplicating the message inline.

## Data and Request Flow

```mermaid
sequenceDiagram
    participant Visitor
    participant Scheduler as "Meeting Scheduler"
    participant Proxy as "Host Proxy"
    participant Provider as "Scheduling Provider"

    Visitor->>Scheduler: Open directory or booking link
    Scheduler->>Proxy: GET meetings or availability
    Proxy->>Provider: Read links or availability
    Provider-->>Proxy: Scheduling data
    Proxy-->>Scheduler: Normalized availability
    Scheduler-->>Visitor: Calendar, duration, timezone, and form
    Visitor->>Scheduler: Submit details or choose a slot
    Scheduler->>Proxy: POST booking payload
    Proxy->>Provider: Create booking
    Provider-->>Proxy: Confirmation or booking error
    Proxy-->>Scheduler: Result
    Scheduler-->>Visitor: Confirmation, retry state, or toast
```

### Payload Rules

- Meeting identifiers, selected slot, duration, and timezone are assembled by the parent at submission time.
- Slot and duration values are epoch milliseconds; timezone is an IANA display and booking value.
- Provider questions are nested under `formFields` and use the provider-declared names.
- Provider legal consent responses remain separate from host-owned `hostConsent`.
- Host booking context is added beside form answers and is stripped by the host route when it is not a provider field.
- Humanity signals and honeypot values are included in the final booking request.
- In `details-first`, the form captures signals while mounted; the calendar click later combines those signals with live slot, duration, timezone, and context values.

## Loading, Hydration, and Layout Stability

The module is designed for SSR and embedding. Availability, host data, and provider questions are data-dependent, while timezone resolution depends on the browser. `useIsHydrated` gates browser timezone resolution so server and client first paints remain deterministic. A host can pin `displayTimezone` when deterministic display is required.

Each major surface renders its own same-footprint loading state:

- The directory reserves a complete page of skeleton rows and pagination space.
- The context panel preserves host, title, duration, and timezone geometry.
- The booking form reuses its field-row and control geometry for its skeleton.
- The slot picker keeps the calendar mounted and skeletonizes only unresolved time data.
- The scheduler uses fixed responsive card heights for the slot-first flow and a taller calendar/confirmation box for details-first.

These choices prevent hydration mismatches, content jumps, and accidental unmounts while a booking or availability request is active.

## Error and Recovery Behavior

| Condition | Behavior |
| --- | --- |
| Availability request fails | Render the degraded card and optional provider escape hatch. |
| Link has unsupported required field or malformed consent | Fail closed and direct the visitor to the provider link when available. |
| Invalid email or validation response | Show a toast; details-first returns to the restored form. |
| Temporary unavailability | Show a booking-failed toast without changing the visitor's current step. |
| Slot taken | Clear the selected slot, refresh availability, and return to the calendar. Slot-first resets timing signals for a legitimate retry. |
| No published durations | Show the no-call-times state and optional escape hatch. |
| Empty directory | Show the empty state and optional contact action. |
| Directory fetch error | Show the error state and optional contact action. |

## Integration Guidance

1. Serve the three proxy contracts expected by the component and keep provider credentials server-side.
2. Mount the shared toast provider when using booking errors, denied-domain errors, or modal success notifications.
3. Pass `initialAvailability` or `initialData` when the host already fetched data during SSR; the client still refreshes volatile availability after mount.
4. Use `detailsForm` as a thin wrapper around the exported `BookingForm` when custom layout is needed. Do not reimplement the form contract without also reproducing consent, bot protection, and rescue behavior.
5. Supply `onBack` only when the host has a real exit destination. The scheduler intentionally keeps one visible back edge rather than adding competing navigation controls.
6. Treat `displayTimezone` as presentation configuration. The visitor's timezone selector takes precedence unless the host deliberately controls the surrounding experience.
7. Provide `fallbackUrl` for links that may degrade or be booked directly through the provider.
8. For modal use, pass a `SchedulingLink` to `MeetingSchedulerModal`; it avoids rereading the directory and closes after confirmation.

## Public Component Inventory

| Component or export | Role |
| --- | --- |
| `HubSpotMeetingScheduler` | Main card or modal booking state machine. |
| `MeetingSchedulerModal` | Modal wrapper with title, cancel, success toast, and close behavior. |
| `MeetingSchedulerDirectory` | Paginated scheduling-link directory. |
| `BookingForm` | Dynamic attendee and consent form. |
| `SchedulerContextPanel` | Card context, duration, timezone, and back edge. |
| `SchedulerModalHeader` | Modal context header and timezone row. |
| `SlotPicker` | Controlled calendar and time-slot selection. |
| `Confirmation` | Successful booking presentation. |
| `SchedulerDegradedCard` | Stable fallback frame for load or capability failures. |
| `SCHEDULER_FLOW_PRESETS` | Shared flow defaults, height, submit copy, and footer copy. |
| `MEETING_SCHEDULER_H` | Exported standard card height classes. |
| `MEETING_SCHEDULER_DETAILS_FIRST_H` | Exported details-first calendar and confirmation height classes. |
| `SLOT_PICKER_HEADING` | Shared slot-picker heading text. |
| `dayKeyInZone` | Stable timezone-aware day grouping helper. |
| `MEETING_DIRECTORY_PAGE_SIZE` | Default directory page size. |

## Module Boundaries

Meeting Scheduler consumes shared frontend-core concerns for schemas, formatting, loading scopes, UI primitives, timezone selection, fetch adapters, form rescue, and humanity signals. It does not define provider API routes, provider credentials, or the provider's server-side booking implementation. Those responsibilities belong to the host proxy and the scheduling provider integration.

The module publishes its reusable frontend components through `@flamingo-stack/openframe-frontend-core` version `0.0.108`. Consumers should treat the exported component and type names as public API and coordinate changes with downstream frontend integrations before removing or renaming them.
