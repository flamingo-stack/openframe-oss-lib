# Schedule Form

The Features Scripts/Schedule Form module provides the reusable React form surface for creating and editing scheduled script runs. It defines the form contract, renders schedule metadata and timing controls, manages platform targeting, and presents an ordered collection of script cards with searchable script selection.

The module is intentionally host-driven: the surrounding product owns the `react-hook-form` instance, schema, initial record loading, submission, and script-library search. The module supplies the fields and interaction rules that operate on that form context.

## Module Scope

The module is part of the frontend component library's script-scheduling feature. Its principal responsibilities are:

- Describing schedule state with `ScheduleFormData` and related row and slot types.
- Rendering schedule name, note, trigger, platform, timing, offline behavior, and script-list fields.
- Preserving edit-mode values that are not currently visible, such as timing values hidden for an event-driven trigger.
- Supporting server-provided autocomplete results without applying client-side filtering.
- Maintaining script execution order through sortable cards.
- Handling duration input without disrupting partially typed values.
- Applying UI-level timing constraints while leaving final business validation to the host schema and backend.

The module does not perform persistence, fetch scripts, define the form schema, or submit schedules.

## Architecture Overview

```mermaid
flowchart TD
    Host["Schedule Page Host"] --> FormContext["React Hook Form Context"]
    FormContext --> Fields["ScheduleFormFields"]
    Fields --> Metadata["Name, Note, Trigger, Platforms"]
    Fields --> Timing["ScheduleTimingFields"]
    Fields --> Offline["ScheduleOfflineFields"]
    Fields --> Scripts["ScheduleScriptsField"]
    Timing --> Interval["ScheduleIntervalInput"]
    Scripts --> SearchSlot["Host Search Slot"]
    SearchSlot --> SearchField["ScheduleScriptSearchField"]
    Scripts --> Picker["Schedule Script Picker Cards"]
    Picker --> SearchSlot
    Picker --> Sortable["SortableList"]
    Fields --> UI["Shared UI Controls"]
    FormContext --> Submit["Host Schema and Submit"]
```

`ScheduleFormFields` is the composition root for the visible form. It reads and writes `ScheduleFormData` through `useFormContext`, while specialized child components isolate timing, offline behavior, script selection, and list management.

## Component Responsibilities

### Schedule Form Types

The types file defines the data exchanged by all form sections.

`ScheduleFormData` contains:

- `name` and `description`, where the latter is presented as the UI's Note field.
- `trigger`, which distinguishes a date-and-time schedule from a device-online schedule.
- `scheduledDate` and `scheduledTime`, which represent the user-facing start selection.
- `timeReference`, which identifies the account timezone or device-local timezone interpretation.
- Repeat state, including `repeatEnabled`, `repeatInterval`, `repeatUnit`, and the stored cadence used during editing.
- Reconnect state, including `offlineBehavior`, `reconnectInterval`, `reconnectUnit`, and the stored reconnect window.
- `supportedPlatforms`, containing UI platform identifiers.
- `scripts`, whose array order is the execution order.

`ScheduleFormScriptRow` carries both the selected script and the schedule-specific values passed to it. It also retains the script's defaults so an edit can distinguish an explicit override from a value inherited from the script definition.

`ScheduleFormEnvVar` represents a script environment variable. A secret has a `null` value because the server masks it when the schedule is read.

`ScheduleScriptSearchSlotProps` defines the host integration point for script lookup. The host receives the current card state and supplies `onPick`, while the module remains independent of the host's query mechanism.

`ScheduleTimeSlot` represents a selectable 24-hour `HH:mm` value and its display label.

### Default State

`DEFAULT_SCHEDULE_FORM_VALUES` establishes the new-schedule baseline:

- The trigger is date and time.
- The timezone interpretation defaults to the account or server timezone.
- Repetition is disabled, with a one-day default interval.
- Offline behavior defaults to skipping a missed run.
- Windows is the initial supported platform.
- The form starts with one empty script row.

`EMPTY_SCHEDULE_SCRIPT_ROW` uses an empty script identifier and a zero timeout. Zero keeps the timeout control locked until a script is selected.

### Schedule Form Fields

`ScheduleFormFields` renders the form in product order and exposes layout and feature gates for smaller or specialized hosts. Its main props are:

- `renderScriptSearch`, the required slot used by every script card.
- `showErrors`, which determines when validation messages are displayed.
- `disabled`, which locks the entire form during loading or saving.
- `timeReferenceGate`, which supports `on`, `off`, and `loading` states.
- `platforms` and `comingSoonPlatforms`, which control platform availability.
- `getTimeSlots`, which permits a host or fixture to provide deterministic time options.
- Visibility switches for the note, trigger, platforms, offline behavior, script heading, script parameters, and Add Script action.
- `nameLayout`, which can place the schedule name above timing controls or beside them on wide layouts.

The component uses `useWatch` for the selected platforms and updates them through `setValue`. A platform can be deselected even when it is the last selected platform; the minimum-platform rule is intentionally delegated to validation.

### Schedule Timing Fields

`ScheduleTimingFields` owns the date, time, timezone, and recurrence controls for date-and-time schedules.

The date and time are separate form fields. The host can combine them into the backend `startAt` representation during submission. The time options are generated from the selected date and time reference, and are constrained to the supported 30-minute schedule grid.

Important timing behavior includes:

- Device-online schedules keep timing fields mounted but collapse them visually. This preserves typed values if the user switches back to a date-and-time trigger.
- Collapsed timing controls are inert, removing them from keyboard navigation and the accessibility tree.
- The minimum selectable day is calculated by `earliestScheduleDay`.
- If changing the date makes the selected time invalid for that day, the time is cleared for server-time schedules.
- If changing the time reference makes the selected time fall off the applicable grid, the time is cleared.
- A stored past start may remain valid when the user has not changed it, using the stored-start comparison rules.
- Recurrence remains visible for device-local time, even though the backend may reject that combination until the corresponding server capability is available.
- The reconnect-window validation is rechecked after cadence changes, but not on every keystroke.

The timezone control is feature-gated. When the gate is loading, timing fields are disabled rather than guessing whether the control should be present.

### Schedule Interval Input

`ScheduleIntervalInput` is the reusable numeric half of the Repeat and reconnect duration pairs. It separates the displayed text from the parsed form value:

1. While focused, the local string remains exactly what the user is typing.
2. Every change updates the form with a parsed number or `null` for an empty or non-finite value.
3. The form value is copied back into the visible string only when the input is not focused.
4. On blur, the display is normalized, so values such as `007` settle to `7`.
5. The supplied `onBlur` callback is forwarded so the host form can run its blur-based validation.

This prevents an empty box, leading zero, or partially typed number from being overwritten by a minimum value while the user is editing.

### Schedule Scripts Field

`ScheduleScriptsField` manages the ordered `scripts` field array using `useFieldArray`.

Each row is rendered as a `ScheduleScriptPickerCard`. Rows are keyed by the field-array identifier rather than the selected script identifier, which permits the same script to appear more than once. Reordering calls the field-array `move` operation, so the resulting array order is the persisted run order.

The list uses the shared `SortableList` component. Desktop users can drag rows, while narrow or touch layouts can use the list's alternate movement controls. The list also provides accessible labels based on the current script name or a positional fallback.

The Add Script button appends `EMPTY_SCHEDULE_SCRIPT_ROW`. A row cannot be removed when it is the only row remaining.

### Schedule Script Search Field

`ScheduleScriptSearchField` adapts host-provided search results to the shared `Autocomplete` control.

The host supplies the current result page, loading state, input text, and callbacks. The field sets `disableClientFilter`, because filtering is expected to happen on the server or in the host query layer.

The selected script is prepended to the options when it is absent from the current result page. This keeps edit-mode selections and stale search results renderable. Platform icons are shown beside each result using the result's platform identifiers.

The field treats focus transitions within the autocomplete as internal. `onClose` fires only when focus leaves the complete widget, preventing premature closing during option navigation.

## Form Data Relationships

```mermaid
flowchart LR
    Data["ScheduleFormData"] --> Identity["name and description"]
    Data --> Trigger["trigger"]
    Trigger --> DateTime["scheduledDate and scheduledTime"]
    Trigger --> Online["device-online execution"]
    Data --> Clock["timeReference"]
    DateTime --> Clock
    Data --> Repeat["repeatEnabled, repeatInterval, repeatUnit"]
    Data --> Offline["offlineBehavior and reconnect window"]
    Data --> Platforms["supportedPlatforms"]
    Data --> Rows["scripts[]"]
    Rows --> Script["scriptId and name"]
    Rows --> Overrides["args and envVars"]
    Rows --> Defaults["defaultArgs and defaultEnvVars"]
```

The trigger controls whether the date-and-time section is active. Platform targeting applies to the schedule, while each script row retains its own supported-platform metadata for compatibility checks and display. Script rows are independent, so duplicates are valid and meaningful.

## User Interaction Flows

### Creating A Date-Time Schedule

```mermaid
sequenceDiagram
    participant User
    participant Form as ScheduleFormFields
    participant Timing as ScheduleTimingFields
    participant Scripts as ScheduleScriptsField
    participant Host as Host Form

    User->>Form: Enter schedule name and note
    User->>Form: Choose trigger and platforms
    User->>Timing: Pick date, time, timezone, and recurrence
    User->>Scripts: Search for a script
    Scripts->>Host: Request host-owned search results
    Host-->>Scripts: Return script options
    User->>Scripts: Select script and configure row
    User->>Scripts: Add or reorder script rows
    User->>Host: Submit schedule
    Host->>Host: Validate and persist form data
```

### Switching To A Device-Online Trigger

```mermaid
flowchart TD
    Select["User selects device-online trigger"] --> Collapse["Timing section collapses"]
    Collapse --> Preserve["Date, time, recurrence, and timezone remain mounted"]
    Preserve --> Disable["Timing controls become inert"]
    Disable --> OfflineHide["Offline behavior section follows the trigger"]
    OfflineHide --> Submit["Host validates event-driven schedule"]
    Submit --> Restore["User switches back and prior timing values reappear"]
```

The module preserves values rather than resetting them. This is important when a user temporarily switches trigger modes while completing a form.

### Selecting And Reordering Scripts

```mermaid
flowchart TD
    Card["Script card"] --> Search["Host-backed autocomplete"]
    Search --> Pick{{"Script selected?"}}
    Pick -->|"Yes"| Seed["Seed row defaults and script metadata"]
    Pick -->|"No"| Empty["Keep empty row"]
    Seed --> Params["Edit timeout, arguments, and environment values"]
    Empty --> Add["Select a script later"]
    Params --> Move["Drag or move card"]
    Add --> Move
    Move --> Order["Field-array order becomes run order"]
```

A script may appear multiple times. The card identity is the field-array key, not `scriptId`, so duplicate selections do not collide.

## Validation And Error Handling

The module separates immediate interaction safeguards from full schedule validation.

Immediate safeguards include:

- Clearing a time that is no longer on the selected date's valid grid.
- Clearing a time that is incompatible with a newly selected time reference.
- Showing a date error when no valid time slots remain for the current day.
- Showing past-start feedback when a changed start is in the past.
- Snapping minute-based repeat intervals to the supported minimum.
- Rechecking reconnect-window validity after cadence changes.

The host remains responsible for schema validation and final submission. In particular, the module does not enforce the minimum number of supported platforms itself, and it does not replace backend validation for combinations such as device-local recurrence.

Validation display is controlled by `showErrors`. Interval inputs additionally forward their form blur handler because blur is required for the host's revalidation mode to clear an error after the user fixes a value.

## Accessibility And Responsive Behavior

The module uses shared labels and form controls, including explicit labels for date, time, timezone, platform, and script selection. Error markers are placed on the relevant container when a section has no single native input, allowing first-invalid-field scrolling to locate the section.

Responsive behavior includes:

- Platform buttons changing from two columns to four columns at the content breakpoint.
- Timing controls using a grid so the timezone field can be added without changing the component structure.
- Sortable scripts supporting a non-drag interaction path for narrow and touch layouts.
- Shortening the Coming Soon tag on narrow screens.
- Preserving autocomplete labels through truncation and titles rather than allowing long names to wrap unpredictably.

## Integration Contract For Hosts

A host embedding this module should:

1. Create a `react-hook-form` provider whose form type is compatible with `ScheduleFormData`.
2. Supply the form schema, seeded record values, submission handler, and save-state disabling.
3. Implement `renderScriptSearch` using `ScheduleScriptSearchSlotProps`.
4. Translate selected script data into a complete `ScheduleFormScriptRow`, including defaults and platform metadata.
5. Provide server-backed search results to `ScheduleScriptSearchField` or render that field through the slot.
6. Convert the selected date, time, timezone, recurrence, offline behavior, and ordered rows into the backend request format.
7. Handle backend errors for unsupported combinations or stale data.

The host may hide sections for compact layouts, but it should preserve the form fields required by its schema and submission mapping.

## Source Structure

The implementation is organized around these source files:

- `openframe-frontend-core/src/components/features/scripts/schedule-form/schedule-form-types.ts` — form data, defaults, options, and render-slot contracts.
- `openframe-frontend-core/src/components/features/scripts/schedule-form/schedule-form-fields.tsx` — top-level field composition and platform selection.
- `openframe-frontend-core/src/components/features/scripts/schedule-form/schedule-timing-fields.tsx` — date, time, timezone, recurrence, and timing transitions.
- `openframe-frontend-core/src/components/features/scripts/schedule-form/schedule-interval-input.tsx` — controlled numeric duration input behavior.
- `openframe-frontend-core/src/components/features/scripts/schedule-form/schedule-scripts-field.tsx` — ordered field-array management and Add Script behavior.
- `openframe-frontend-core/src/components/features/scripts/schedule-form/schedule-script-search-field.tsx` — autocomplete presentation for host-owned search results.

The supplied component set also references the neighboring schedule-form components `ScheduleOfflineFields` and `ScheduleScriptPickerCard`, which complete offline-policy rendering and per-script card editing respectively.

## Operational Summary

Features Scripts/Schedule Form is a presentation and interaction layer rather than a scheduling engine. It keeps schedule state structured, preserves user intent during trigger and timezone changes, delegates data access to the host, and emits an ordered form model suitable for schema validation and persistence. Its most important invariant is that the visible form and the submitted `ScheduleFormData` remain synchronized without sacrificing natural text editing or edit-mode compatibility.
