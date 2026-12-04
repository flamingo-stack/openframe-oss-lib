# Ui Date Device File

## Overview

The Ui Date Device File module is a collection of reusable React and TypeScript UI primitives from `openframe-frontend-core`. It groups date and time controls with common field infrastructure, device presentation, identity and department indicators, file-management contracts, file upload workflows, progressive disclosure, and feature-oriented content layouts.

The module is primarily presentational and controlled: consumers own selected dates, device records, files, sort state, and committed filter values, while the components provide interaction behavior, validation, accessibility wiring, responsive layout, loading states, and OpenFrame design-system styling.

The implementation is defined in the [date picker source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/date-picker.tsx), with adjacent primitives in the `openframe-frontend-core` package.

## Module Scope

The module contains the following functional areas:

| Area | Responsibility | Representative exports |
| --- | --- | --- |
| Date selection | Single dates, ranges, visible-month navigation, bounds, filtering, and optional time selection | `DatePickerCalendar`, `DatePicker`, `DatePickerInput`, `DatePickerInputSimple`, `DateFilterPanel`, `DateFilterMenu` |
| Form infrastructure | Labels, validation messages, required indicators, and render-prop accessibility metadata | `FieldWrapper`, `Field`, `FieldRenderProps` |
| Device presentation | Device cards, compact device rows, lifecycle state, operating-system context, and actions | `DeviceCard`, `DeviceCardCompact`, `Device`, `DeviceCardStatusLine` |
| Identity and taxonomy | Deleted-user placeholders and data-driven department badges | `DeletedUserAvatar`, `DepartmentBadge` |
| File management | File-system models, breadcrumbs, tables, actions, context menus, and upload state | `FileItem`, `FileManagerProps`, `FileManagerTableProps`, `FileUpload`, `ManagedFileEntry` |
| Content and disclosure | Feature grids, feature lists, fade-and-expand content, entity images | `FeatureCardGrid`, `FeatureList`, `FadePreview`, `EntityImage` |
| General controls | Split action menus and segmented duration input | `DropdownButton`, `DurationInput` |
| Legacy date-time control | A `react-datepicker` wrapper for date and time selection | `DateTimePicker` |

## Architecture Overview

The module is layered around shared primitives rather than independent widgets. Date controls reuse `DatePickerCalendar`; date inputs reuse `FieldWrapper`, Radix Popover, and Select; device cards reuse status and loading infrastructure; and file upload uses the same field wrapper as other form controls.

```mermaid
flowchart LR
    Consumer["Feature or page consumer"] --> DateControls["Date and filter controls"]
    Consumer --> DeviceViews["Device presentation"]
    Consumer --> FileViews["File management and upload"]
    Consumer --> ContentViews["Feature and content views"]

    DateControls --> Calendar["DatePickerCalendar"]
    DateControls --> FieldWrapper["FieldWrapper"]
    DateControls --> Popover["Radix Popover and Select"]

    DeviceViews --> DeviceStatus["Device status and OS helpers"]
    DeviceViews --> Loading["Loading scope and skeletons"]
    FileViews --> FieldWrapper
    FileViews --> Loading
    ContentViews --> Loading
    ContentViews --> DesignSystem["OpenFrame design tokens and Button"]
```

## Interaction And State Model

Most controls follow one of three state patterns:

1. **Controlled value**: the consumer passes a value and receives changes, as with `DatePicker`, `DatePickerInput`, `DurationInput`, and `FileUpload`.
2. **Draft then commit**: the component maintains temporary state and emits a committed result, as with `DateFilterMenu`.
3. **Display state derived from data**: the component receives records and renders status, layout, or fallback behavior, as with `DeviceCard`, `DepartmentBadge`, and `EntityImage`.

```mermaid
sequenceDiagram
    participant Consumer as "Consumer"
    participant Control as "UI control"
    participant Primitive as "Shared primitive"
    participant Backend as "Application data layer"

    Consumer->>Control: Pass value and configuration
    Control->>Primitive: Render calendar, field, menu, or skeleton
    Consumer->>Control: User changes selection
    Control-->>Consumer: Emit onChange or draft update
    Consumer->>Control: Apply or submit
    Control-->>Backend: Consumer performs query or mutation
    Backend-->>Consumer: New value or record state
    Consumer->>Control: Re-render with committed data
```

## Date And Time Controls

### DatePickerCalendar

`DatePickerCalendar` is the shared calendar surface used by the popover date pickers and filter controls. It supports `single` and `range` modes through a discriminated union:

- Single mode accepts a `Date` and emits `Date | undefined`.
- Range mode accepts a `DateRange` and emits `DateRange | undefined`.
- `fromDate` and `toDate` are translated into `react-day-picker` matchers, so dates outside the allowed window are disabled.
- `disabledDays` adds host-specific matchers on top of the bounds.
- `month` and `onMonthChange` allow a host to control visible-month changes when paging triggers data loading.
- Two months are shown on medium-and-larger viewports when requested; small viewports reduce the display to one month.
- Range selection is drafted internally so the first click can be propagated before the second click completes the range.
- Hovering after the first range click previews the possible interval.
- The component supports fluid and bare layouts for filter panels and host-owned cards.

Navigation is explicitly bounded by month ordinals rather than exact dates. This keeps a month containing a boundary date reachable while preventing navigation into months with no selectable dates.

### DatePicker

`DatePicker` wraps `DatePickerCalendar` in a Radix Popover. It provides:

- A calendar trigger with a configurable placeholder and formatter.
- Localized date formatting through `formatDateWithTimezone` and `VIEWER_TIMEZONE` by default.
- Automatic close after a single date is selected or a range is complete.
- `FieldWrapper` integration for labels and out-of-flow validation messages.
- `data-invalid` on the trigger when `invalid` or `error` is present.
- Collision-aware popover sizing and internal scrolling for short viewports.

### DatePickerInput And DatePickerInputSimple

Both input variants combine a single-date calendar with optional time selection.

`DatePickerInput` exposes separate hour, minute, and optional AM/PM selects. It preserves the current time when the user changes the calendar date. It supports 12-hour and 24-hour modes.

`DatePickerInputSimple` uses one time select generated at a configurable minute interval. Its default interval is 30 minutes, and the displayed label follows the selected 12-hour or 24-hour format.

```mermaid
flowchart TD
    Trigger["Date and time trigger"] --> CalendarStep["Choose calendar date"]
    CalendarStep --> Preserve["Preserve existing time when present"]
    Preserve --> TimeMode{{"Time selector enabled?"}}
    TimeMode -->|"No"| CommitDate["Emit date"]
    TimeMode -->|"Separate fields"| Separate["Change hour, minute, or period"]
    TimeMode -->|"Simple select"| Interval["Choose interval option"]
    Separate --> CommitTime["Emit updated date and time"]
    Interval --> CommitTime
```

### DateFilterPanel And DateFilterMenu

`DateFilterPanel` composes sort direction with a fluid calendar and owns no state. `DateFilterMenu` adds the draft lifecycle around that panel:

1. Opening resets the draft from the applied `sort`, `date`, or `range` props.
2. Calendar and sort changes update draft state only.
3. `Apply` emits a `DateFilterResult` and closes the popover.
4. `Reset` restores `defaultSort`, clears the selection, and emits an empty filter result.
5. `Close` dismisses without committing draft changes.

This separation lets the same panel work in both a popover and a mobile filter modal without duplicating calendar behavior.

### DateTimePicker

`DateTimePicker` is a separate compatibility wrapper around `react-datepicker`. It provides a conventional text input with optional time selection and configurable date format, time format, and interval. Newer OpenFrame date flows should generally prefer the shared `DatePicker` family when they need the design-system calendar, range selection, or filter behavior.

## Form Infrastructure

### FieldWrapper

`FieldWrapper` is the lightweight wrapper used by controls that accept a `label` prop. It:

- Connects a label to a control through `htmlFor`.
- Supports default and large label scales.
- Renders required marks consistently.
- Keeps error text absolutely positioned below the field so the field's own height does not change when validation arrives.
- Uses `errorSlot` to reserve wrapper geometry when an error may appear later.
- Supports error variants for error, warning, success, and muted messages.

Consumers that need generated IDs and fully wired `aria-invalid` and `aria-describedby` behavior should use `Field` instead.

### Field

`Field` is a render-prop form primitive. It generates an ID and passes `FieldRenderProps` to the control, including:

- `id`
- `aria-required` when required
- `aria-invalid` when an error exists
- `aria-describedby` pointing to the announced error message

It also supports inline label extras and right-aligned label content such as counters. The render-prop contract ensures the label always references a real control.

## Device And Identity Presentation

### DeviceCard

`DeviceCard` presents a device as a structured, actionable card. The `Device` model includes identity, device type, operating system, organization, lifecycle status, last-seen time, tags, and optional network or location metadata.

The card renders:

- A monitor or connectivity-aware icon.
- Operating-system icon, device name, and organization.
- More, details, and custom action affordances.
- Either a traditional status tag and last-seen line or a configurable `DeviceCardStatusLine`.
- Optional tags.
- A loading form that preserves the loaded card's geometry and replaces read values with skeletons.

Loading makes the card inert and uses `inert` and `aria-hidden` while the record is unavailable. Last-seen values are formatted in the viewer's local time and locale.

### DeviceCardCompact

`DeviceCardCompact` is intended for dense table cells. It stacks device name and organization, filters placeholder values such as `-` and `null`, and returns no visible content when both values are absent.

### DeletedUserAvatar

`DeletedUserAvatar` provides a dedicated accessible placeholder for deleted accounts. It uses size buckets matching the rest of the avatar system and exposes either a caller-provided accessible label or `Deleted user`.

### DepartmentBadge

`DepartmentBadge` maps a department reference to the shared `PaletteBadge`. The department's stored palette key supplies the color; missing departments use a configurable empty label and no department color.

## File Management And Uploads

### File Manager Contracts

`file-manager/types.ts` defines the data and callback contracts for a file browser without prescribing its implementation. The main models are:

- `FileItem`: identity, name, type, size, modification time, path, icon, and selection state.
- `BreadcrumbItem`: visible label and navigable path.
- `FileAction`: supported operations such as download, copy, rename, cut, zip, delete, paste, upload, and new folder.
- `FileManagerProps`: top-level navigation, selection, search, loading, and action callbacks.
- `FileManagerTableProps` and `FileManagerTableRowProps`: table sorting, selection, row actions, and loading behavior.
- `FileManagerContextMenuProps`: controlled context-menu visibility and action dispatch.
- `FileManagerEmptyProps`: empty-state copy and optional action.

The contracts distinguish file clicks from folder opening and keep selection callbacks separate from file actions.

### FileUpload

`FileUpload` supports both simple controlled file selection and asynchronous managed uploads.

In simple mode, `value` contains one or more browser files and `onChange` receives the updated selection. In managed mode, `managedFiles` supplies backend-tracked entries with `uploading`, `uploaded`, or `error` status, while `onChange` still delivers newly selected files for the host upload process.

Validation occurs before `onChange`:

- MIME types and extensions are checked against `accept`.
- Each file is checked against `maxSize`, defaulting to 10 MB.
- Multiple-file selection is capped by `maxFiles`, defaulting to 10.
- The component supports the browser picker, drag-and-drop, optional window-level drops, and a host-provided asynchronous `pickFiles` function.

Managed entries may expose download and remove actions. A single-file dropzone disappears after a file is selected; a multiple-file dropzone remains available for additional files.

```mermaid
flowchart TD
    Source["Browser input, drop, or host picker"] --> Candidate["File upload candidate"]
    Candidate --> TypeCheck{{"Accepted type?"}}
    TypeCheck -->|"No"| Error["Show validation error"]
    TypeCheck -->|"Yes"| SizeCheck{{"Within size limit?"}}
    SizeCheck -->|"No"| Error
    SizeCheck -->|"Yes"| CountCheck{{"Within file count?"}}
    CountCheck -->|"No"| Error
    CountCheck -->|"Yes"| Change["Call onChange"]
    Change --> Managed{{"Managed workflow?"}}
    Managed -->|"Yes"| Status["Consumer tracks upload status"]
    Managed -->|"No"| Selected["Consumer owns selected files"]
```

## Content And Disclosure Components

### EntityImage

`EntityImage` loads authenticated images when available, falls back to initials when no usable source exists, and renders a shared skeleton inside a loading scope. `sizeClassName` is intentionally separate from `className` so responsive image dimensions cannot be accidentally overridden by tailwind merge behavior.

### FadePreview

`FadePreview` is the shared progressive-disclosure primitive for long content. It supports:

- Counted hidden content through `hiddenCount`.
- Measured item previews through `visibleItems`.
- Fixed-height loading-safe layouts through `fixedHeight`.
- Grid-column fill behavior through `fill`.
- Configurable labels and an optional toggle.
- Resize-aware measurement using `ResizeObserver`.
- Inert hidden items so clipped rows do not remain in the tab order.

The component uses a CSS mask for the fade and measures expanded content before applying the animated height.

### FeatureCardGrid

`FeatureCardGrid` renders feature items in responsive rows with configurable columns, borders, backgrounds, media, badges, subtitles, and pinned footers. Its loading variant keeps the same grid geometry and draws skeletons for each configured content part.

### FeatureList

`FeatureList` supports two visual modes:

- `boxed`: a bordered card with icon boxes and descriptive rows.
- `numbered`: an ordered process list using `NumberedStep`, with optional active state and selectable rows.

Both modes have loading skeletons that preserve the expected row count and layout.

## General Input And Action Controls

### DurationInput

`DurationInput` is a segmented `HH:MM:SS` editor. Each segment has its own input, clamps minutes and seconds to 59, auto-advances after complete input, supports arrow increment/decrement, and handles colon, left, right, and backspace navigation. The external value remains a normalized string while the component preserves in-progress typing locally.

### DropdownButton

`DropdownButton` unifies a labeled action with alternative menu actions. It supports either a single menu-trigger surface or a two-target form where the main label performs an action and the chevron opens the menu. It delegates menu behavior to `ActionsMenuDropdown`, supports grouped items, loading and disabled states, full-width layout, alignment, side selection, and focus restoration control for modal-opening actions.

## Loading, Accessibility, And Responsive Behavior

The module consistently treats loading as a layout state rather than a blank state. Components such as `DeviceCard`, `EntityImage`, `FeatureCardGrid`, `FeatureList`, and file-manager rows retain their structural boxes and replace only data-dependent content with skeletons.

Accessibility patterns include:

- Explicit trigger labels and value descriptions for date controls.
- Label-to-control associations through `FieldWrapper` and `Field`.
- Announced validation errors in `Field`.
- Accessible names for icon-only controls and deleted-user placeholders.
- Disabled navigation and controls that communicate unavailable actions.
- Inert loading surfaces and hidden clipped preview items.

Responsive behavior is implemented inside the controls where it affects interaction: calendars collapse from two months to one, fluid grids allow cells to fit their host, and popovers use viewport collision padding and an available-height cap.

## Integration Guidance

1. Prefer `DatePickerCalendar` as the single calendar implementation rather than creating a second day grid.
2. Use the discriminated `mode` prop so TypeScript enforces the correct value and callback shape.
3. Use `Field` when a control needs generated accessibility metadata; use `FieldWrapper` when the control already owns its ID or is a composite.
4. Treat `DateFilterMenu` results as committed only after `onApply`; draft changes are intentionally local.
5. Pass `connectivity` to `DeviceCard` only when the lifecycle display should show live connectivity.
6. Use `managedFiles` for uploads whose status is tracked outside the component.
7. Pass stable placeholder item counts to loading-aware grids and lists to avoid layout shifts.
8. Use `visibleItems` with `FadePreview` when the preview should be based on rows rather than an arbitrary pixel height.
9. Keep file and device callbacks separate: selection changes represent UI selection, while `FileAction` and device actions represent operations.

## Published Package Context

The module is part of the published npm package `@flamingo-stack/openframe-frontend-core` at version `0.0.108`, as recorded for this repository. The broader repository also publishes Maven and Cargo artifacts, but the components documented here belong to the frontend core surface.

A downstream consumer is the [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend), which consumes the frontend core package through the repository's documented package-preview dependency edge.

## Source Reference

The primary implementation source is available in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components). The module tree supplied for this document identifies the component definitions and their neighboring UI primitives; no additional child documentation files are required for this module because the supplied tree marks `ui-date-device-file` as a leaf module.
