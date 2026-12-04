# Meeting Scheduler

The Meeting Scheduler module provides a reusable, white-label booking experience for OpenFrame. It supports a directory of scheduling links, an interactive availability calendar, attendee details and consent collection, HubSpot-backed booking through a host proxy, confirmation states, and an optional modal presentation.

The module is implemented in the frontend core package and is designed to run without an iframe, HubSpot client scripts, or HubSpot credentials in the browser. Its public UI contracts are React components and TypeScript prop types, while the booking protocol is handled by the surrounding meeting-booking schema and booking hook.

## Module Scope

The Meeting Scheduler contains six primary component files:

| Component | Responsibility |
| --- | --- |
| `booking-form.tsx` | Dynamic attendee and custom-question form, consent handling, validation, bot signals, and form rescue. |
| `confirmation.tsx` | Terminal success state with localized booking time and duration. |
| `context-panel.tsx` | Host identity, meeting metadata, duration selection, timezone selection, and navigation. |
| `directory.tsx` | Paginated directory of scheduling links with loading, empty, and error states. |
| `index.tsx` | Booking state machine, availability and booking orchestration, card and modal layouts, and public exports. |
| `modal-header.tsx` | Compact host, duration, and timezone header for modal presentation. |
| `slot-picker.tsx` | Controlled calendar and available-time selection UI. |

The module also consumes shared frontend schemas, formatting utilities, loading primitives, UI controls, form hooks, and embed-fetch helpers. Those dependencies are treated as platform services rather than reimplemented inside the scheduler.

## Architecture Overview

The module has two entry experiences. The directory discovers links, while the scheduler executes one selected link's booking flow.

```mermaid
flowchart LR
    Directory["Meeting Scheduler Directory"] -->|"selects a link"| Scheduler["HubSpot Meeting Scheduler"]
    Scheduler --> Context["Context Panel or Modal Header"]
    Scheduler --> Slots["Slot Picker"]
    Scheduler --> Form["Booking Form"]
    Scheduler --> Confirmation["Confirmation"]
    Scheduler --> Proxy["Host Meeting Proxy"]
    Proxy --> Availability["Availability Endpoint"]
    Proxy --> Booking["Booking Endpoint"]
    Form --> Schema["Meeting Booking Schema"]
    Slots --> Schema
    Confirmation --> Format["Timezone and Duration Formatting"]
```

### Runtime Boundaries

The browser communicates with a host-owned API prefix:

- `GET {apiBaseUrl}/api/meetings` returns directory data.
- `GET {apiBaseUrl}/api/meetings/availability` supplies availability for a meeting link and month.
- `POST {apiBaseUrl}/api/meetings/book` submits an attendee, consent, selected slot, and bot-protection payload.

The components do not directly call HubSpot. The host proxy is responsible for authentication to the upstream scheduling provider, rate limiting, bot verification, validation, and translating provider responses into the meeting-booking schema.

## Booking State Machine

The default `slot-first` flow starts on the calendar, then collects details, and ends in confirmation. The opt-in `details-first` flow collects details before displaying the calendar and submits when a slot is selected.

```mermaid
stateDiagram-v2
    [*] --> Slot
    Slot --> Details: slot-first selects a time
    Details --> Slot: back or slot taken
    Details --> Confirmed: booking accepted
    Slot --> Confirmed: details-first slot submits frozen details
    Slot --> Details: modal Continue
    Details --> Details: validation error in details-first
    Confirmed --> Slot: book another
    Slot --> Unavailable: load or capability failure
    Details --> Unavailable: unrecoverable flow failure
    Unavailable --> [*]
```

### Flow Presets

`SCHEDULER_FLOW_PRESETS` keeps flow-dependent presentation and copy together:

- `slot-first` uses `MEETING_SCHEDULER_H` and the `Confirm Booking` label.
- `details-first` uses `MEETING_SCHEDULER_DETAILS_FIRST_H`, the `Continue` label, and a note explaining that the next step is choosing a slot.

Behavior remains in the state machine rather than being hidden in styling. In particular, details-first freezes form answers and humanity signals before unmounting the form, then adds the live slot, duration, timezone, and booking context when the slot is submitted.

## Directory Experience

`MeetingSchedulerDirectory` is the discovery surface for multiple scheduling links.

### Data Loading

The directory supports two loading modes:

1. `initialData` is supplied by a host, commonly during server rendering. The client fetch is skipped.
2. `initialData` is omitted. The directory fetches through `contentFetch`, which preserves embed authentication behavior.

The optional `includeAll` prop adds `scope=all` to the directory request. Returned purposes are flattened into rows, retaining each purpose label as the audience label.

### Row Presentation

Each row provides:

- Meeting title and optional description.
- Available durations.
- Team indication for team links.
- Audience badge when the link belongs to a purpose.
- Host avatar stack.
- Zone-aware next-available time after hydration.
- A link to `{bookingBasePath}/{slug}`.

The default page size is `MEETING_DIRECTORY_PAGE_SIZE`, currently six. The rows area reserves space for a complete page, and the pagination slot reserves 72 pixels even when pagination is hidden. This prevents layout shifts during initial loading, refetches, and short final pages.

### Directory States

The directory renders a same-shell skeleton while loading, an `EmptyState` when no links are published, and an error `EmptyState` when fetching fails. An optional `contactHref` adds a contact call to action to the latter two states.

## Scheduler Shell and Layouts

`HubSpotMeetingScheduler` is the orchestration component. It obtains availability and booking operations from `useMeetingBooking`, resolves the display timezone after hydration, and coordinates the child components.

### Card Layout

The card is a two-panel layout:

- The context panel contains host identity, title, description, duration, timezone, and the single back edge.
- The action panel contains the slot picker, details form, or confirmation.

At desktop widths the panels sit beside one another. At smaller widths the context panel becomes a strip above the action panel. Fixed heights at tablet and desktop widths keep month changes, loading transitions, validation messages, and stage changes from moving surrounding page content.

### Modal Layout

The optional `layout="modal"` arrangement is available for slot-first flows. It uses:

- `SchedulerModalHeader` for host, duration, and timezone information.
- `SlotPicker` inside the modal card.
- A footer-level `Continue` action after a slot is selected.
- A form submit button outside the form, connected with the form's `formId`.

`MeetingSchedulerModal` wraps this arrangement in `ModalV2`, resolves the selected link, displays a booked toast, invokes `onBooked`, and closes after successful booking.

### Degraded State

The scheduler fails closed when availability cannot be loaded or when the meeting metadata contains a required form field or consent structure that the native form cannot faithfully represent. `SchedulerDegradedCard` preserves the flow-specific footprint and optionally exposes the provider fallback URL through an `Open in HubSpot` action.

## Context Panel

`SchedulerContextPanel` is the persistent context side of the card. It is intentionally the home for the single back edge so the navigation affordance does not move when the action side changes from calendar to form to confirmation.

It displays:

- One or more `MeetingHost` identities.
- Meeting title and description.
- Duration choices as buttons when multiple durations are available.
- A static duration line when only one duration exists or the duration is locked.
- A searchable timezone selector.

Duration selection clears the selected day and slot. Once a slot is selected, duration controls are locked or hidden according to the flow. The timezone is presentation state: slot values remain epoch milliseconds, while all labels and confirmation text are rendered in the selected IANA timezone.

`SchedulerModalHeader` provides the same facts in the modal's narrower vertical arrangement. Both components render loading skeletons that retain labels and structural footprint while data is pending.

## Slot Picker

`SlotPicker` is a controlled day-and-time selector.

### Calendar Layer

The calendar uses the shared `DatePickerCalendar` in its bare variant. The parent owns `monthOffset`, allowing a month change to trigger an availability refetch. Navigation is bounded by `MAX_MONTH_OFFSET` and starts at the current month.

The calendar distinguishes two conditions:

- Date bounds determine which calendar dates can be navigated to.
- Availability determines which dates are enabled for booking.

During a month request, the calendar remains mounted and becomes busy with all days disabled. This avoids flashing away a grid that is already derivable from the current date.

### Time Layer

Slot instants are grouped by `dayKeyInZone`. The selected day determines the time-chip list, and each chip formats its epoch value in the resolved timezone. The time list scrolls within a bounded region on dense days so a large set of slots does not make the complete card excessively tall.

The first available day in the visible month is derived automatically. A selected day remains selected only while it is still represented in the visible month's slots. When a month has no times, the picker explains the empty month and offers a next-month action when navigation remains available.

In details-first mode, selecting a time is the booking submission action. The selected chip remains mounted and shows its loading state while the request is in flight. A synchronous ref prevents a second click from starting a concurrent booking before React renders the submitting state.

## Booking Form

`BookingForm` collects built-in attendee fields, link-declared questions, consent responses, optional host context, and bot-protection signals.

### Field Model

Built-in fields include email, first name, and last name. Link-declared fields are normalized from `MeetingAvailability.formFields` and rendered according to their supported type:

- Text and textarea fields.
- Decimal number fields with canonical wire formatting.
- Phone fields with trimming.
- Native date fields.
- Select and radio choices.
- Multi-select checkboxes joined with the schema's separator.
- Boolean checkboxes.

The `FIELD_CONTROLS` registry is keyed by `SupportedFormFieldType`, ensuring the renderer and schema remain aligned. Unknown provider field types are normalized to the nearest supported control rather than silently removed, while fields that cannot be represented safely cause the parent scheduler to use its degraded fallback.

### Layout and Customization

Hosts can provide `fieldRows` to arrange fields into responsive rows. `BookingFieldSlot.span` controls the desktop column span. Duplicate or unresolved slots are removed, and unplaced built-ins or declared fields are appended so required data cannot become invisible.

`fieldCopy` changes visible labels, placeholders, or the display mode for eligible choice fields without changing field names, validation, or submitted values. Choice fields can render as chips when they have no more than `CHIP_MAX_OPTIONS` options; larger lists retain their native control.

`optionalFields` narrows optional questions for a page. Required questions remain present regardless of that filter. `answers` can seed a question selected elsewhere on the page, but visitor-entered values take precedence over later host updates.

### Validation and Consent

The form builds a deferred Zod schema from the normalized questions and legal-consent metadata. It applies optional denied-email-domain rules and uses the same schema for submit validation and `onValidityChange`, preventing host-owned submit buttons from disagreeing with the built-in submit button.

There are two consent surfaces:

- Host consent is a local UI gate. Its `hostConsent` value is included for the parent and stripped server-side rather than being treated as a provider consent record.
- Provider legal consent is rendered verbatim from `legalConsent`, including processing text, communication checkboxes, and privacy text. Communication consent responses are reconciled by identifier when availability refreshes, preserving visitor choices while defaulting newly introduced requirements to false.

### Bot Protection and Form Rescue

The form merges the honeypot and elapsed-time humanity signals into the booking payload. The parent owns the signal instance so it can reset timing after a `SLOT_TAKEN` response. Form rescue can persist built-in and declared answers between remounts; the parent completes the rescue attempt only after the booking commits.

The form also supports `deferSlot`. In this mode it validates and returns attendee data without sending a booking request. The parent later attaches the authoritative slot, duration, timezone, current booking context, and captured signals.

## Booking and Error Handling

The scheduler submits through `useMeetingBooking` and guards against duplicate submissions. Successful responses produce a `BookingConfirmation`, transition to `confirmed`, complete any form-rescue attempt, and invoke `onBooked`.

`SLOT_TAKEN` is handled differently from other errors:

1. The selected slot is cleared.
2. The visitor returns to the calendar.
3. Availability is refetched so the unavailable time disappears.
4. Slot-first resets humanity timing for a legitimate retry.
5. An inline warning appears above the picker.

Other known errors are converted into visitor-facing toast messages. Validation and invalid-email errors return details-first visitors to the repopulated form. Unknown error codes fall back to validation copy rather than leaving the visitor without an explanation.

## Confirmation

`Confirmation` is the terminal success state. It formats the booked start time in the resolved viewer zone, displays the meeting title and compact duration, and tells the visitor that a calendar invite is being sent. It intentionally does not include a secondary booking CTA; the scheduler's job is complete once the booking succeeds.

## Public Contracts

The module exports the primary scheduler components and the types needed to embed and customize them:

- `HubSpotMeetingScheduler` and `HubSpotMeetingSchedulerProps`.
- `MeetingSchedulerModal` and `MeetingSchedulerModalProps`.
- `MeetingSchedulerDirectory` and `MeetingSchedulerDirectoryProps`.
- `BookingForm`, `BookingFormProps`, `BookingFieldRow`, `BookingFieldSlot`, `BookingFieldCopy`, and `BookingFormConsent`.
- `SchedulerDegradedCard`, `SchedulerFlow`, `SchedulerStage`, and flow sizing constants.
- `SlotPicker`, `SlotPickerProps`, `SlotPickerLayout`, and `SLOT_PICKER_HEADING`.
- Meeting availability, confirmation, host, scheduling-link, booking-error, denied-domain, and booking-context types.

## Integration Guidance

A host integrating the module should:

1. Provide a stable `meetingId` from the scheduling-link directory.
2. Implement the availability and booking proxy endpoints under the selected `apiBaseUrl`.
3. Mount the application's toast provider, especially when embedding the scheduler outside the main application shell.
4. Pass `initialAvailability` when server-side data fetching is available, while allowing the client refetch because availability is volatile.
5. Keep `displayTimezone` presentation-only; provider payloads should continue to use epoch milliseconds.
6. Use `detailsFormProps` for serializable form customization and `detailsForm` only for a component-level form wrapper.
7. Render fallback content using `SchedulerDegradedCard` when surrounding host logic needs to replace the native flow without changing page geometry.

## Source Files

The implementation is located in the OpenFrame OSS Library repository:

- [Booking Form](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/meeting-scheduler/booking-form.tsx)
- [Confirmation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/meeting-scheduler/confirmation.tsx)
- [Context Panel](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/meeting-scheduler/context-panel.tsx)
- [Directory](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/meeting-scheduler/directory.tsx)
- [Scheduler Entry Point](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/meeting-scheduler/index.tsx)
- [Modal Header](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/meeting-scheduler/modal-header.tsx)
- [Slot Picker](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/meeting-scheduler/slot-picker.tsx)
