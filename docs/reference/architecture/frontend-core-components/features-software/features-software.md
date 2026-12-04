# Features Software

The Features Software module provides the reusable frontend workflow for installing and updating managed software on selected devices. It is part of the `@flamingo-stack/openframe-frontend-core` package and is implemented under `openframe-frontend-core/src/components/features/software/`.

The module deliberately separates presentation from host-owned data access. It owns form state, validation presentation, action-specific wording, package-row editing, scheduling controls, and update-policy controls. The host supplies package search, device selection, scheduling rules, submission handling, and any software-specific summary content.

## Responsibilities

The Features Software module supports these user workflows:

- Install one or more catalog packages.
- Update one or more catalog packages.
- Update a selected software title across compatible devices without exposing package rows.
- Run an action immediately or schedule its start.
- Select a package manager and package from a host-provided catalog search control.
- Select compatible devices through a host-provided device picker.
- Configure how an update behaves when an application is open.
- Optionally enable recurring installation of later catalog versions.
- Present consistent copy for installation, update, scheduling, status, detail, and log views.

## Architecture Overview

The module is a controlled composition layer. `SoftwareActionForm` coordinates the workflow, while smaller components represent schedule fields, package rows, update policies, and action copy. Package and device data remain outside the module and enter through render slots.

```mermaid
flowchart LR
    Host["Host Application"] --> Form["SoftwareActionForm"]
    Form --> ActionCopy["Action Copy"]
    Form --> Rows["Software Row Fields"]
    Form --> Schedule["Schedule Fields"]
    Form --> Update["Update Settings Fields"]
    Form --> Picker["Host Device Picker"]
    Rows --> Search["Host Package Search"]
    Form --> Submit["Host Submit Handler"]
    Schedule --> Timing["Host Scheduling Rules"]
```

### Main Components

| Component | Responsibility |
| --- | --- |
| `SoftwareActionForm` | Coordinates action mode, package rows, scheduling, update settings, device scope, and submission. |
| `SoftwareScheduleFields` | Renders date, time, and timezone controls using host-provided timing rules. |
| `SoftwareRowFields` | Renders package-manager selection, package search, package metadata, and row removal. |
| `SoftwareUpdateSettingsFields` | Renders application-open behavior and optional auto-update policy settings. |
| `SOFTWARE_ACTION_COPY` | Centralizes the wording differences between installation and update flows. |
| `SoftwareRow` and `SelectedPackage` | Define the package-row and selected-catalog-package data shapes. |

## Detailed Component Documentation

- [Software Action Form](software_action_form.md) describes orchestration, form state, slots, and submission behavior.
- [Software Scheduling](software_scheduling.md) describes date, time, timezone, and host-owned timing rules.
- [Software Package Rows](software_package_rows.md) describes package-manager selection, catalog slots, and row metadata.
- [Software Update Settings](software_update_settings.md) describes application-open behavior and auto-update policies.
- [Software Action Copy](software_action_copy.md) describes install and update wording and unknown-action fallbacks.

## Request And State Flow

The form initializes its local state from `initialValues`. A package-manager change clears the selected package because package identities are catalog-specific. The device-picker scope is derived from the selected package managers, or from the target software title when the form is opened for one title.

```mermaid
flowchart TD
    Start["Form Initialization"] --> Values["Initial Form Values"]
    Values --> Rows["Package Rows"]
    Values --> Mode["Run Mode"]
    Values --> TimingState["Date, Time, and Timezone"]
    Values --> Policy["Update Policy"]
    Rows --> OsScope["Derived OS Scope"]
    OsScope --> Devices["Host Device Picker"]
    Mode --> ScheduleCheck{{"Scheduled mode?"}}
    ScheduleCheck -->|"Yes"| Schedule["Schedule Fields"]
    ScheduleCheck -->|"No"| Submit["Submit Action"]
    Schedule --> Submit
    Policy --> Submit
    Devices --> Submit
    Submit --> Host["Host onSubmit Callback"]
```

## Software Action Form

`SoftwareActionForm` is the module's primary orchestration component. It accepts an `action` of `INSTALL` or `UPDATE`, then uses the matching entry in `SOFTWARE_ACTION_COPY` for the page title, run button, schedule button, radio options, notifications, detail title, and log heading.

### Form Values

`SoftwareActionFormValues` contains:

- `rows`: selected package rows, or an empty array for a single-title action.
- `mode`: `now` or `schedule`.
- `date`, `time`, and `timeReference`: the schedule inputs.
- `updateSettings`: optional update behavior and auto-update policy settings.

The form does not own device selection. Instead, it calls `renderDevicePicker` with a `SoftwareDeviceScope` containing:

- `osTypes`: the unique operating systems supported by the selected package managers or target title.
- `osTypesKey`: a sorted, comma-separated key suitable for remounting or memoizing the host picker when the compatible operating systems change.

The submit callback receives the complete form state. The host can disable or show loading state on the submit action through `submitDisabled` and `submitting`.

### Multiple Packages And Single-Title Updates

By default, the form starts with one row and exposes `Add Software`. Additional rows receive generated keys and may be removed once more than one row exists. Set `addRows` to `false` for a one-package form.

The `software` prop supports a different flow: an action against one known software title. In this mode, the form renders the supplied title summary, submits an empty `rows` array, derives the device scope from `software.osTypes`, and does not render package-row controls.

### Layout Options

The run-mode controls can be rendered in either of two layouts:

- `stacked`: run mode followed by schedule fields.
- `inline`: run mode and schedule fields share a wide-screen row.

The `showHeader`, `showBack`, `showDeviceHeading`, `showUpdateSettings`, and `showAutoUpdate` options allow a host to embed the form inside a larger page while avoiding duplicate headings or controls.

## Package Selection

`SoftwareRow` represents one package operation. It contains a stable row key, a supported package manager, and an optional `SelectedPackage`.

`SelectedPackage` preserves the complete catalog selection needed by the surrounding row:

- `id` and `name` identify the package.
- `description` and `version` populate the read-only metadata cells.
- `packageType` distinguishes Homebrew formulas from casks when both can share a name.

`SoftwareRowFields` renders the package-manager selector and delegates package search to `renderPackageSearch`. The slot receives the selected package manager, current package, and an `onChange` callback. This keeps catalog querying and pagination in the host application, where the required API and tenant context are available.

Changing the package manager immediately clears the selected package. This prevents a package from one catalog from being submitted with a different manager.

## Scheduling

`SoftwareScheduleFields` exposes three controls:

1. Date.
2. Time.
3. Timezone or other time reference.

The host supplies a generic `SoftwareScheduleTiming` implementation. That implementation provides:

- Available time-reference options.
- Time options for a selected date and reference.
- The earliest selectable day.
- A start-error message when the chosen start cannot be scheduled.

The component uses the same timing contract for installation and update flows, allowing product-level scheduling rules to remain consistent with other scheduled operations. When the mode is `now`, the schedule fields are not rendered.

The action copy describes immediate execution as starting on online devices immediately and on offline devices when they reconnect. Scheduled work is described as running at the scheduled time, with offline devices receiving it on reconnect within the documented seven-day window. The delivery behavior is backend-owned; this module only presents the corresponding user-facing copy.

## Update Settings

Update settings are rendered only when `action` is `UPDATE` and `showUpdateSettings` is enabled. `SoftwareUpdateSettingsValues` contains the policy for the current update and optional settings for later auto-updates.

### Application-Open Policy

`SoftwareUpdatePolicy` describes behavior when the target application is running:

- `mode: 'FORCE'` forces the update immediately.
- `mode: 'WAIT'` waits for the application to close, optionally with a deadline.
- `deadlineEnabled` determines whether a wait has a deadline.
- `deadlineSeconds` specifies when a waiting update becomes forceful.
- `countdownSeconds` specifies the countdown before the application is closed when closing is required.

The UI presents these states as one deadline selector: force immediately, wait for a configured deadline, or update when the application closes. The countdown selector is shown only when the selected policy can close the application.

The supported deadline choices are one, three, seven, fourteen, and thirty days after the first attempt. Supported close countdowns are one, five, fifteen, and thirty minutes.

### Auto-Update Policy

When enabled, the form can submit a policy that causes later catalog versions to be installed on the selected devices. The user can either reuse the current update policy or configure a separate policy for auto-updates.

The default behavior depends on `updateUserNotifications`:

- When notifications are supported, the form defaults to wait mode with a seven-day deadline and a five-minute countdown.
- When notifications are not supported, the form defaults to force mode so the device is not unexpectedly closed after an unannounced deadline.

If `showAutoUpdate` is false, the form submits `autoUpdate: false` even if the internal default settings would otherwise enable it. This prevents hidden controls from changing server behavior.

The module's copy also makes an important distinction: leaving auto-update unchecked does not necessarily disable an existing auto-update policy. Disabling an already active policy is a separate host or backend operation.

## Action Copy And Unknown Actions

`SOFTWARE_ACTION_COPY` is the single source for wording shared by forms, run pages, status messages, and log headings. The `softwareActionCopy` helper safely maps a runtime action string to known copy and returns `undefined` for an action not recognized by this build.

`SOFTWARE_ACTION_DETAIL_TITLE` provides a safe fallback title while a run has not yet identified its action or contains an unknown action value.

This design prevents installation and update terminology from drifting between entry forms and result pages.

## Integration Contract

A host integrating the module must provide:

1. A `timeReference` in `initialValues` and a matching `SoftwareScheduleTiming` implementation.
2. A package-search renderer accepting `PackageSearchSlotProps`.
3. A device-picker renderer accepting `SoftwareDeviceScope`.
4. An `onSubmit` handler that translates `SoftwareActionFormValues` into the product's API request.
5. Optional initial rows, schedule values, and update settings.

A typical integration sequence is:

```text
1. Select INSTALL or UPDATE.
2. Render SoftwareActionForm with host package search and device picker slots.
3. Let the user choose package managers and catalog packages.
4. Derive the compatible operating-system scope for device selection.
5. If scheduled, validate date, time, and time reference through SoftwareScheduleTiming.
6. If updating, optionally collect application-open and auto-update policies.
7. Submit the controlled values to the host callback.
```

## Validation And Edge Cases

The module handles several consistency rules locally:

- A package selection is cleared when its package manager changes.
- A row cannot be removed when it is the only remaining row.
- The device scope contains unique, sorted operating systems.
- Single-title actions submit no package rows.
- Schedule errors are displayed on the date field and mark it invalid.
- The auto-update option is forced off when its controls are hidden.
- Update settings are omitted for installation actions or when the host does not enable the settings block.
- Unknown action strings receive the generic detail title rather than undefined display text.

The host remains responsible for server-side validation, authorization, catalog availability, device eligibility, scheduling conflicts, and translating the submitted values into backend commands.

## Source Layout

The module's implementation files are:

- `openframe-frontend-core/src/components/features/software/software-action-form.tsx`
- `openframe-frontend-core/src/components/features/software/software-action-copy.ts`
- `openframe-frontend-core/src/components/features/software/schedule-fields.tsx`
- `openframe-frontend-core/src/components/features/software/software-row.ts`
- `openframe-frontend-core/src/components/features/software/software-row-fields.tsx`
- `openframe-frontend-core/src/components/features/software/update-settings-fields.tsx`

These files are published as part of the `@flamingo-stack/openframe-frontend-core` artifact. The repository publishes that npm artifact at version `0.0.108` according to the repository ecosystem metadata.
