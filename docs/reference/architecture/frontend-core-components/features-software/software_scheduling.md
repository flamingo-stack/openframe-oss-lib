# Software Scheduling

The Software Scheduling module provides the reusable scheduling fields used when a software action must start at a selected date, time, and timezone. It is a controlled client-side React component that renders the scheduling form while delegating calendar rules, time-slot generation, and validation to its host.

The module is intentionally presentation-focused. It does not persist schedules, call an API, select devices, or decide which scheduling rules apply. Instead, it gives the host a consistent interface for supplying timing policy and receiving user changes.

## Module Scope

The module contains one component and three TypeScript contracts from `openframe-frontend-core/src/components/features/software/schedule-fields.tsx`:

| Symbol | Role |
| --- | --- |
| `SoftwareScheduleFields` | Renders the date, time, and timezone controls. |
| `SoftwareScheduleFieldsProps` | Defines controlled values, timing policy, callbacks, and layout options. |
| `SoftwareScheduleTiming` | Defines the host-provided options and scheduling rules. |
| `SoftwareScheduleOption` | Represents a selectable value and its display label. |

The component is designed to share the same scheduling semantics as script schedules. The host owns those shared rules, including the earliest selectable day and whether a selected start is valid.

## Architecture Overview

`SoftwareScheduleFields` is the boundary between a scheduling policy and the design-system controls used to edit that policy's current values.

```mermaid
flowchart LR
    Host["Software Action Host"] -->|"values and callbacks"| Fields["Software Schedule Fields"]
    Host -->|"timing policy"| Timing["Software Schedule Timing"]
    Timing -->|"time options and validation"| Fields
    Fields -->|"date input"| DatePicker["Date Picker Input"]
    Fields -->|"time choices"| TimeSelect["Time Select"]
    Fields -->|"timezone choices"| ZoneSelect["Timezone Select"]
    Fields -->|"change notifications"| Host
```

### Responsibilities

**The component is responsible for:**

- Rendering Date, Time, and Timezone fields.
- Computing time options for the current date and timezone.
- Computing the current start error.
- Preventing dates earlier than the host-provided earliest day from being selected.
- Marking the date control invalid when the host reports a start error.
- Preserving controlled-component behavior through callbacks.
- Adapting the layout to the `page` or `fill` column mode.

**The host is responsible for:**

- Storing `date`, `time`, and `timeReference`.
- Supplying timezone options and generated time options.
- Applying product-specific scheduling rules.
- Returning a user-facing validation message when the start is invalid.
- Persisting or submitting the completed software action.
- Coordinating scheduling with device scope, package selection, update policy, or action execution.

## Public Contracts

### Software Schedule Option

`SoftwareScheduleOption<V>` is the common option shape used by time and timezone controls:

- `value: V` is the machine-readable value.
- `label: string` is the text displayed to the user.

The generic `V` defaults to `string`, but callers can provide a narrower string union for compile-time safety.

### Software Schedule Timing

`SoftwareScheduleTiming<TRef>` supplies all policy decisions needed by the fields:

| Member | Input | Output | Purpose |
| --- | --- | --- | --- |
| `timeReferenceOptions` | None | Read-only option array | Lists available timezone or time-reference values. |
| `getTimeOptions` | Date and time reference | Option array | Produces valid time choices for the selected context. |
| `getEarliestDay` | Time reference | Date or `undefined` | Sets the lower bound for date selection. |
| `getStartError` | Date, time, and time reference | String or `undefined` | Reports why the selected start cannot be scheduled. |

The `TRef` generic connects the timing policy to the selected `timeReference`. This lets a host use a domain-specific union such as a set of supported timezone identifiers without changing the component.

### Software Schedule Fields Props

`SoftwareScheduleFieldsProps<TRef>` contains the controlled state and integration points:

| Prop | Type | Description |
| --- | --- | --- |
| `date` | `Date \| null` | Current selected date. `null` means no date is selected. |
| `time` | `string` | Current selected time value. |
| `timeReference` | `TRef` | Current timezone or time-reference value. |
| `timing` | `SoftwareScheduleTiming<TRef>` | Host-owned options and scheduling rules. |
| `onDateChange` | `(date: Date \| null) => void` | Receives the next date, or `null` when cleared. |
| `onTimeChange` | `(time: string) => void` | Receives the selected time value. |
| `onTimeReferenceChange` | `(reference: TRef) => void` | Receives the selected timezone or time reference. |
| `columns` | `'page' \| 'fill'` | Selects the responsive grid layout. Defaults to `page`. |

## Rendering Behavior

The component derives two values during rendering:

1. `timeOptions` comes from `timing.getTimeOptions(date, timeReference)`.
2. `startError` comes from `timing.getStartError(date, time, timeReference)`.

The date field uses `timing.getEarliestDay(timeReference)` as its lower bound. If `startError` is defined, the date picker receives both the error message and an invalid state. This makes the host's validation result visible without duplicating validation logic inside the component.

The time select renders the generated options. The timezone select renders `timing.timeReferenceOptions`. Both selects use their controlled values and notify the host when the user makes a selection.

```mermaid
flowchart TD
    Inputs["Controlled values and timing policy"] --> Derive["Derive time options and start error"]
    Derive --> DateRules["Get earliest selectable day"]
    DateRules --> DateField["Render date field"]
    Derive --> TimeField["Render generated time choices"]
    Inputs --> ZoneField["Render timezone choices"]
    DateField --> Events["Emit change callbacks"]
    TimeField --> Events
    ZoneField --> Events
    Events --> HostState["Host updates state"]
    HostState --> Inputs
```

## User Interaction Flow

The component follows a controlled feedback loop. A user action does not mutate internal scheduling state; it invokes the corresponding callback. The host then supplies the new value on the next render.

```mermaid
sequenceDiagram
    participant User
    participant Fields as Software Schedule Fields
    participant Policy as Timing Policy
    participant Host
    User->>Fields: Select date, time, or timezone
    Fields->>Host: Invoke matching change callback
    Host->>Fields: Render updated controlled value
    Fields->>Policy: Recompute options and start validation
    Policy-->>Fields: Return options, earliest day, or error
    Fields-->>User: Render current controls and validation state
```

## Layout Modes

The `columns` prop controls the responsive layout at the content-medium breakpoint:

- `page` is the default and uses a four-column grid. The three scheduling fields occupy the first three columns, leaving room for another control on the row.
- `fill` uses a three-column grid so the date, time, and timezone fields share the available width.
- Below the content-medium breakpoint, both modes collapse to one column.

This layout behavior allows the same scheduling fields to be embedded in a full-page form or placed beside another action control without changing scheduling logic.

## Validation Model

Validation is intentionally host-owned and is evaluated from the complete scheduling tuple:

```text
(date, time, timeReference)
```

A host can use `getStartError` to enforce rules such as:

- A start must be in the future.
- A selected time must exist for the selected timezone and date.
- A minimum lead time must be respected.
- A date must remain available after timezone conversion.

The component does not infer the meaning of the error string. It treats `undefined` as valid and any returned string as an invalid start. When invalid, it passes the string to the date picker and sets its invalid flag.

The earliest-day rule is separate from the start-error rule. `getEarliestDay` provides a calendar-level lower bound, while `getStartError` communicates whether the full date, time, and timezone combination can be scheduled.

## Data And Dependency Boundaries

The module imports:

- `cn` from the shared frontend utility layer for conditional class-name composition.
- `DatePickerInputSimple`, `Label`, `Select`, `SelectContent`, `SelectItem`, `SelectTrigger`, and `SelectValue` from the shared UI layer.

These dependencies provide rendering primitives only. The scheduling module does not import a data client, persistence repository, event publisher, or backend service.

```mermaid
flowchart TD
    Schedule["Software Scheduling"] --> Utility["Class Name Utility"]
    Schedule --> DateControl["Date Picker Input"]
    Schedule --> LabelControl["Label"]
    Schedule --> SelectControls["Select Controls"]
    Host["Feature Host"] --> Schedule
    Host --> State["Feature State"]
    Host --> Persistence["Action Submission"]
```

## Integration Pattern

A host should keep the three values together and provide a timing object whose generic type matches the time-reference state. The following example illustrates the contract without prescribing how the host stores or submits the values:

```tsx
const timing: SoftwareScheduleTiming<MyTimeReference> = {
  timeReferenceOptions,
  getTimeOptions: (date, reference) => getAvailableTimes(date, reference),
  getEarliestDay: reference => getEarliestStartDay(reference),
  getStartError: (date, time, reference) => validateStart(date, time, reference),
};

<SoftwareScheduleFields
  date={date}
  time={time}
  timeReference={timeReference}
  timing={timing}
  onDateChange={setDate}
  onTimeChange={setTime}
  onTimeReferenceChange={setTimeReference}
  columns="fill"
/>
```

The host should ensure that a changed timezone causes the available times and validation result to be recalculated. It should also decide how to handle a previously selected time that is no longer valid after the date or timezone changes.

## State And Event Lifecycle

1. The host initializes `date`, `time`, and `timeReference`.
2. The component asks the timing policy for time options and the current start error.
3. The component renders the date picker with the policy's earliest day.
4. The component renders time and timezone options.
5. The user changes one field.
6. The component invokes only the callback associated with that field.
7. The host updates its state and re-renders the component.
8. The component recalculates dependent options and validation.
9. The host can submit the resulting values after its broader form validation succeeds.

## Edge Cases

- **No date selected:** `date` is `null`; the date picker receives no value, while the timing policy still receives `null` for time-option and validation calculations.
- **No earliest-day restriction:** `getEarliestDay` may return `undefined`, leaving the date picker without a lower bound.
- **Invalid start:** A string returned by `getStartError` marks the date input invalid and displays the message through the date picker.
- **Empty time options:** The time select remains rendered but has no generated items. The host should provide an appropriate state or validation message if this is not expected.
- **Timezone changes:** The component forwards the selected value as `TRef`; the host owns any dependent state cleanup or time conversion.
- **Cleared date:** The date picker converts an absent next value to `null` before invoking `onDateChange`.
- **Narrow layout:** The grid becomes single-column on smaller screens, preserving field order as Date, Time, then Timezone.

## Testing Considerations

Tests for the module should focus on observable contract behavior:

- Verify that all three labels and controls render.
- Verify that `getTimeOptions` receives the current date and time reference.
- Verify that the returned time options become selectable items.
- Verify that timezone options come from `timeReferenceOptions`.
- Verify that date changes normalize an empty picker value to `null`.
- Verify that time and timezone changes invoke their corresponding callbacks.
- Verify that `getEarliestDay` is passed to the date picker.
- Verify that a start error produces an invalid date field and visible error text.
- Verify the default `page` layout and explicit `fill` layout classes or equivalent responsive behavior.
- Verify that a valid start does not mark the date field invalid.

## Maintainability Notes

Keep scheduling policy outside `SoftwareScheduleFields`. Adding a new rule should normally change the host's `SoftwareScheduleTiming` implementation rather than introduce feature-specific branching into the shared field component.

When changing the public contracts, consider all software-action hosts and any script-scheduling implementation that shares the timing rules. In particular, preserve the distinction between:

- selectable calendar bounds from `getEarliestDay`,
- generated choices from `getTimeOptions`, and
- complete-start validation from `getStartError`.

The source component is located at [`schedule-fields.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/software/schedule-fields.tsx).
