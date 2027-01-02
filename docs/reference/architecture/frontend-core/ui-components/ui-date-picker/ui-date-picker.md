# Ui Date Picker

The Ui Date Picker module provides reusable date, date-range, date-time, and date-filter controls for the OpenFrame frontend design system. It centralizes calendar rendering, date bounds, locale-aware formatting, responsive month display, popover placement, accessibility metadata, and filter apply/reset behavior around `react-day-picker` and Radix Popover.

The module is implemented in `openframe-frontend-core/src/components/ui/date-picker.tsx` and is published as part of the frontend core package. Its public surface is controlled through typed props and callbacks, so consuming screens can keep date and filter state in their own stores or forms.

## Module Responsibilities

Ui Date Picker is responsible for:

- Rendering a consistent calendar surface for single-date and date-range selection.
- Exposing controlled selection APIs through `value` and `onChange` or `selected` and `onSelect`.
- Formatting dates in the viewer's timezone and locale by default.
- Enforcing minimum and maximum dates, including disabled visual states and bounded month navigation.
- Supporting one or two visible months on larger screens and one month on smaller screens.
- Providing optional time selection in either segmented or interval-based controls.
- Combining sorting and date selection into an apply/reset filter workflow.
- Keeping popovers within the viewport and allowing their content to scroll in short windows.
- Preserving form labeling and validation conventions used by the surrounding UI controls.

## Exported Surface

### Date Selection Types

| Export | Purpose |
| --- | --- |
| `DatePickerMode` | Union of `single` and `range`. |
| `DatePickerBaseProps` | Shared placeholder, formatting, disabled, bounds, locale, labeling, validation, and layout options. |
| `SingleDatePickerProps` | Single-date value and callback contract. |
| `RangeDatePickerProps` | Date-range value and callback contract. |
| `DatePickerProps` | Discriminated union of the single and range contracts. |
| `DatePickerCalendarProps` | Props for rendering the calendar without a trigger or popover. |
| `DatePickerInputProps` | Single-date picker with optional hour, minute, and AM/PM selectors. |
| `DatePickerInputSimpleProps` | Single-date picker with an optional interval-based time selector. |
| `DateFilterPanelProps` | Controlled sort selector plus fluid calendar. |
| `DateFilterResult` | Applied sort and date or range result. |
| `DateFilterMenuProps` | Popover filter configuration and apply/reset callbacks. |

### Components

| Component | Role |
| --- | --- |
| `DatePickerCalendar` | Shared calendar surface used by all date controls and available for always-visible calendars. |
| `DatePicker` | Popover date picker for single dates or ranges. |
| `DatePickerInput` | Date picker with independent hour, minute, and optional period selectors. |
| `DatePickerInputSimple` | Date picker with one time selector generated at a configurable interval. |
| `DateFilterPanel` | Stateless sort-and-calendar block for embedding in filter surfaces. |
| `DateFilterMenu` | Calendar-triggered filter popover with draft state, reset, close, and apply actions. |

## Architecture Overview

The module uses a shared calendar core and several presentation layers. `DatePickerCalendar` owns calendar-specific behavior such as range drafting, month navigation, disabled matchers, responsive month count, and day-state styling. The higher-level components add a trigger, time controls, or filter actions without duplicating the calendar implementation.

```mermaid
flowchart TD
    Consumer["Screen or Form"] --> DatePicker["DatePicker"]
    Consumer --> DateInput["DatePickerInput"]
    Consumer --> SimpleInput["DatePickerInputSimple"]
    Consumer --> FilterMenu["DateFilterMenu"]
    FilterMenu --> FilterPanel["DateFilterPanel"]
    DatePicker --> Calendar["DatePickerCalendar"]
    DateInput --> Calendar
    SimpleInput --> Calendar
    FilterPanel --> Calendar
    Calendar --> DayPicker["react-day-picker"]
    DatePicker --> Radix["Radix Popover"]
    DateInput --> Radix
    SimpleInput --> Radix
    FilterMenu --> Radix
    DateInput --> Select["Select controls"]
    SimpleInput --> Select
    Calendar --> Format["Date formatting utilities"]
    DatePicker --> Field["FieldWrapper and Button"]
    DateInput --> Field
    SimpleInput --> Field
```

## Component Relationships

### DatePickerCalendar

`DatePickerCalendar` is the shared rendering and interaction primitive. It can be used by a parent popover or rendered directly in an always-visible panel. It delegates the day grid to `react-day-picker` while supplying a design-system class map, custom navigation, selection behavior, and date-bound translation.

Important behaviors include:

- `mode="single"` forwards the selected date and emits a date through `onSelect`.
- `mode="range"` maintains a draft range so the first click can be propagated immediately and the second click completes an ordered range.
- A hovered date previews the not-yet-completed range.
- A controlled `month` can be paired with `onMonthChange`; otherwise the calendar owns its visible month.
- Two-month layouts are reduced to one month when `useMdUp` reports a narrow viewport.
- `fromDate`, `toDate`, and `disabledDays` are converted into `react-day-picker` matcher objects.
- Navigation is independently bounded by the month containing the date limit, so a partial boundary month remains reachable.
- `bare` and `fluid` alter layout geometry without changing selection semantics or day colors.

### DatePicker

`DatePicker` wraps the calendar in a Radix Popover and exposes a form-friendly trigger. The trigger displays a placeholder until a value exists, then uses either the supplied `formatDate` callback or the module's viewer-locale formatter.

Single-date selection closes the popover immediately. Range selection keeps the popover open after the first endpoint and closes it only after both endpoints exist. `error` or `invalid` causes the trigger to expose `data-invalid`, while `FieldWrapper` supplies the visible label and error presentation.

### DatePickerInput

`DatePickerInput` composes the standard date popover with three optional time selectors:

- Hour: `00` through `23` in 24-hour mode, or `01` through `12` in 12-hour mode.
- Minute: every value from `00` through `59`.
- Period: `AM` or `PM` when 12-hour mode is enabled.

Changing the date preserves the existing hour and minute when a value already exists. Changing a time selector clones the current date, updates the time, and calls `onChange`.

### DatePickerInputSimple

`DatePickerInputSimple` uses one time selector instead of separate hour and minute fields. `timeInterval` controls the generated options and defaults to 30 minutes. Values are stored as `HH:MM`, while labels are rendered in either 24-hour or 12-hour form.

Selecting a new date also preserves the current time. Selecting a time creates a date from the existing value or the current date when no date has been selected yet.

### DateFilterPanel and DateFilterMenu

`DateFilterPanel` is a controlled composition of a sort-direction `Select` and a fluid `DatePickerCalendar`. It owns no state and is therefore suitable for desktop and mobile filter shells.

`DateFilterMenu` adds the interaction policy around that panel:

- Opening initializes draft sort and selection from the applied props.
- Closing without applying calls `onClose` and discards the draft.
- Apply emits a `DateFilterResult` and closes the menu.
- Reset restores `defaultSort`, clears the date selection, emits an empty result, and leaves the menu open.
- The action button says `Reset` when a date selection or non-default sort exists; otherwise it says `Close`.

## Selection And Data Flow

All higher-level controls use controlled values. The calendar may keep transient state for range completion and visible-month navigation, but the consumer remains the source of truth for committed values.

```mermaid
sequenceDiagram
    participant User
    participant Trigger as "Picker trigger"
    participant Calendar as "DatePickerCalendar"
    participant Consumer as "Consumer state"
    participant Popover as "Radix Popover"

    User->>Trigger: Open picker
    Trigger->>Popover: Set open true
    Popover->>Calendar: Render selected value
    User->>Calendar: Click day
    Calendar->>Calendar: Update range draft or selected day
    Calendar->>Consumer: Call onSelect or onChange
    Consumer-->>Calendar: Re-render with committed value
    Calendar->>Popover: Close after valid completion
```

For a range, the first click produces `{ from: selectedDay, to: undefined }`. The second click produces an ordered range regardless of click direction. This permits filter consumers to react to a partial range while still giving users a predictable final range.

## Calendar Layout And Responsive Behavior

The calendar supports three layout modes:

- Standard mode uses fixed 40-pixel day cells and a bordered card surface.
- `fluid` mode lets columns expand to fill the host width and is used by filter panels.
- `bare` mode removes the card surface and outer inset for hosts that already provide panel chrome. Its header remains fixed and its day buttons remain square inside flexible columns.

On medium and larger viewports, `numberOfMonths` may render one or two months. On smaller viewports, the calendar always renders one month. The second month in a two-month range view shares the same selection and disabled matchers as the first month, with navigation controls positioned at the outer edges.

```mermaid
flowchart TD
    Layout["Calendar request"] --> Viewport{{"Medium viewport?"}}
    Viewport -->|"No"| OneMonth["Render one month"]
    Viewport -->|"Yes"| Requested{{"Requested two months?"}}
    Requested -->|"No"| OneMonth
    Requested -->|"Yes"| TwoMonths["Render adjacent months"]
    OneMonth --> Geometry["Apply standard, fluid, or bare geometry"]
    TwoMonths --> Geometry
    Geometry --> States["Paint selection, today, disabled, and range states"]
```

## Date Bounds And Disabled Days

`fromDate` and `toDate` are public boundary props. The module translates them into disabled matchers rather than forwarding deprecated calendar-library props. Additional `disabledDays` matchers are appended, allowing consumers to disable unavailable dates within an otherwise valid window.

Bounds affect both day interaction and navigation:

- Dates before `fromDate` or after `toDate` remain visible but are disabled and visually muted.
- Previous-month navigation stops at the month containing `fromDate`.
- Next-month navigation stops at the month containing `toDate`.
- The boundary month itself remains reachable, even when the boundary falls in the middle of that month.
- A disabled day does not receive the today tint, preventing the disabled text from disappearing against the same background token.

The distinction between a date being within the allowed window and being actually available is intentional. `disabledDays` is the extension point for application-specific availability, such as scheduler slots.

## Date And Time Semantics

The default date formatter uses `formatDateWithTimezone` with `VIEWER_TIMEZONE`, numeric formatting, and viewer-locale behavior. Calendar dates are treated as local calendar selections, avoiding an unintended day shift that can occur when a date-only value is interpreted as UTC.

Consumers can replace the display format with `formatDate`. The callback affects the text shown in the trigger but does not change the underlying `Date` value or calendar selection behavior.

Time controls update the local `Date` object through `getHours`, `getMinutes`, `setHours`, and `setMinutes`. Selecting another day preserves the existing time when a value is already present. The callbacks receive the resulting `Date`, so consumers should apply their own persistence and timezone policy when serializing values for APIs.

## Popover Placement And Accessibility

Every popover uses the same placement strategy:

- Radix Popover renders content in the configured portal container.
- Content is aligned to the trigger with an 8-pixel side offset.
- Collision padding is based on a 16-pixel baseline and can grow for viewport-specific constraints.
- Available height is capped with Radix's measured available-height variable.
- Overflow scrolls inside the popover so actions remain reachable in short windows.

The trigger is a button and carries the supplied `id`. When an `id` exists, the displayed value receives an `id` derived by appending `-value`, and the trigger references it with `aria-describedby`. `FieldWrapper` connects the external label to the trigger through `htmlFor`. The filter trigger has an explicit accessible label by default, and calendar navigation buttons expose `Previous month` and `Next month` labels.

Validation follows the surrounding form-control convention: `invalid` or a non-empty `error` sets `data-invalid` on the trigger, while `FieldWrapper` renders the associated error slot.

## Process Flows

### Single-Date Selection

1. The consumer supplies an optional `value` and `onChange` callback.
2. The user opens the popover through the trigger button.
3. `DatePickerCalendar` renders the selected day and current month.
4. The user selects an enabled day.
5. The calendar calls the selection handler with the new date.
6. The wrapper calls `onChange` and closes the popover when a date exists.
7. The consumer re-renders the trigger using the new formatted value.

### Range Selection

1. The first click creates a partial range and calls `onChange` or `onSelect` immediately.
2. Hovering another day paints a temporary preview between the first day and hovered day.
3. The second click completes the range and orders the endpoints chronologically.
4. The completed range is emitted to the consumer.
5. `DatePicker` closes after both `from` and `to` are present.

### Date Filter Application

```mermaid
stateDiagram-v2
    [*] --> Closed
    Closed --> Drafting: Open menu
    Drafting --> Drafting: Change sort or date
    Drafting --> Applied: Apply
    Drafting --> Resetting: Reset
    Resetting --> Drafting: Clear selection and emit empty result
    Drafting --> Closed: Close or outside dismissal
    Applied --> Closed
```

`DateFilterMenu` drafts values locally so users can make multiple changes before the data query is updated. `onApply` is the commit boundary. Reset is also a commit action: it emits an empty date result so the consumer can remove the filter and refetch unfiltered data.

## Styling And Day States

The calendar class map distinguishes the following states:

- Selected single days use the accent background, card text, bold weight, and rounded corners.
- Range starts and ends use the accent background with rounded outer edges.
- Range middle days use the lighter open-yellow background and medium text weight.
- Today receives a surface tint only when it is not selected.
- Outside-month days are muted and remain visible because the calendar uses fixed weeks and outside days.
- Disabled days are muted, non-interactive, and transparent rather than highlighted.
- Hidden days are invisible while the grid keeps its structure.

Range-specific CSS reinforces the start, middle, and end paint targets and adds row-edge radius behavior. The styling intentionally uses the same state vocabulary for popover, filter, and bare calendar placements.

## Integration Guidance

Use `DatePicker` when a single trigger should open a calendar and the consumer needs either a single date or a completed range. Use `DatePickerCalendar` directly when the surrounding layout already owns the surface or when a host needs controlled month paging.

Use `DatePickerInput` when users need independent hour, minute, and period controls. Use `DatePickerInputSimple` when a fixed interval list is easier to scan or when a compact date-and-time pair is preferred.

Use `DateFilterPanel` when the parent owns draft and commit state. Use `DateFilterMenu` when the module should provide the trigger, draft lifecycle, reset behavior, and Apply/Close actions.

For all variants:

- Keep `mode` aligned with the value shape and callback signature.
- Pass `fromDate` and `toDate` for hard date boundaries rather than relying on consumer-side validation alone.
- Use `disabledDays` on `DatePickerCalendar` when availability is more specific than a simple date window.
- Provide an `id` and `label` for form fields that need explicit labeling.
- Treat `onChange` and `onApply` as state boundaries and avoid mutating the supplied value in consumer code.
- Supply a stable `formatDate` when the screen has a display convention different from the viewer locale.

## Operational Considerations

The module is client-side because popover state, viewport hooks, hover previews, and calendar interactions require browser APIs and React state. The calendar's internal range draft is synchronized during rendering when the external selection changes, which allows actions such as filter reset to update the highlighted range without an extra stale paint.

The component currently uses explicit inline CSS for range state corrections inside the calendar. That CSS is scoped by the `date-picker-calendar` class and is intentionally colocated with the calendar behavior so all consumers receive identical range styling.

The implementation relies on the surrounding frontend core primitives for buttons, fields, selects, portal containers, viewport breakpoint detection, viewport collision padding, class-name composition, date formatting, and sorting direction types. Those primitives are integration dependencies of the frontend core package; this module does not duplicate their behavior.

## Summary

Ui Date Picker is a layered date-control system built around one reusable calendar surface. Its controlled APIs support ordinary date fields, date-time entry, always-visible calendars, and transactional sort/date filters. Shared bounds, formatting, accessibility, responsive layout, and popover behavior keep these use cases visually and behaviorally consistent while allowing each consumer to own persistence and application state.
