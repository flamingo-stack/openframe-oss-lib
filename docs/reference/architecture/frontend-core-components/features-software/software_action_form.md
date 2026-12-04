# Software Action Form

The Software Action Form is a reusable client-side React form for installing or updating software on selected devices. It combines package selection, execution timing, update policy, and device-scope coordination in one host-configurable surface.

The form deliberately does not own catalog search or device-selection data. Instead, it exposes render slots so the surrounding product can connect those controls to its own queries, permissions, and data sources.

## Purpose And Scope

The Software Action Form supports two related workflows:

- **Install software** by selecting one or more catalog packages.
- **Update software** either from selected catalog packages or from a known software title.

For either workflow, the user can run the action immediately or schedule a start time. The form owns the values needed to submit the action, while the host owns package search and device selection.

The implementation is in `openframe-frontend-core/src/components/features/software/software-action-form.tsx`. It depends on the adjacent software feature components for package rows, schedule fields, update settings, action copy, package-manager metadata, and shared UI primitives.

## Responsibilities

### Responsibilities Of The Form

The form:

1. Initializes and maintains package rows.
2. Tracks immediate versus scheduled execution.
3. Tracks the selected date, time, and host-defined time reference.
4. Calculates the operating-system scope implied by the selected packages or target title.
5. Renders update settings only when the action and configuration allow them.
6. Normalizes hidden auto-update behavior before submission.
7. Builds the page header, navigation actions, and submit action.
8. Emits a single `SoftwareActionFormValues` object through `onSubmit`.

### Responsibilities Of The Host

The host must:

- Provide `initialValues`, including the required `timeReference`.
- Render package search through `renderPackageSearch`.
- Render a device picker through `renderDevicePicker`.
- Provide schedule semantics through `timing`.
- Submit the emitted values to the appropriate API or command workflow.
- Decide whether update settings, auto-update, multiple rows, and the device heading are visible.

The form does not submit network requests itself, persist selected devices, or infer a default time reference.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host Feature"] --> Form["Software Action Form"]
    Form --> Rows["Software Row Fields"]
    Form --> Schedule["Software Schedule Fields"]
    Form --> Updates["Software Update Settings Fields"]
    Form --> UI["Page Layout and Shared UI"]
    Form --> PackageSlot["Package Search Slot"]
    Form --> DeviceSlot["Device Picker Slot"]
    Rows --> PackageSlot
    Form --> Submit["Software Action Form Values"]
    Submit --> Host
```

The form is an orchestration component. It composes adjacent presentation components and supplies them with state and callbacks, while the host supplies data-bound controls through render props.

## Component Relationships

### Software Action Form

`SoftwareActionForm` is generic over `TRef extends string`. The generic preserves the host's time-reference vocabulary across `timing`, `initialValues`, and the submitted result.

Its main configuration is represented by `SoftwareActionFormProps<TRef>`. The `action` property selects action-specific copy and determines whether update settings can be active. The optional `software` property switches the form from package-row mode to single-title mode.

### Package Rows

In package-row mode, the form starts with one row unless `initialValues.rows` is supplied. Each row is rendered by `SoftwareRowFields`, which receives:

- The current row.
- Whether the row may be removed.
- A change callback that replaces the matching row by key.
- A remove callback.
- The host's `renderPackageSearch` slot.

The Add Software button appends a new row with a generated key when `addRows` is enabled. Rows cannot be removed when only one row remains because the component passes `removable={rows.length > 1}`.

### Single-Title Mode

When `software` is supplied, the form renders the target's optional `summary` instead of package rows. Submission intentionally sends `rows: []`, signaling that the server or host should resolve the package that manages the named title on each device.

Single-title mode also disables the Add Software control because the action is scoped to one known title rather than a user-selected package list.

### Schedule Fields

`SoftwareScheduleFields` is rendered only when the run mode is `schedule`. The form passes the current date, time, time reference, and host-provided timing rules. Changes flow back into the form through the corresponding setters.

The `runModeLayout` property affects only layout:

- `stacked` places the run-mode choice above the schedule fields.
- `inline` places the two groups side by side on wide layouts and uses the `fill` schedule column mode.

### Update Settings

Update settings are active only when both conditions are true:

- `action === 'UPDATE'`.
- `showUpdateSettings` is true.

The initial value is taken from `initialValues.updateSettings`, or from `defaultSoftwareUpdateSettings(updateUserNotifications)` when no value is supplied. The `showAutoUpdate` property controls whether the auto-update choice is displayed and whether it can be submitted as enabled.

If auto-update is hidden, the form still emits update settings when the block is active, but forces `autoUpdate` to `false`. This prevents an invisible choice from remaining enabled in the submitted payload.

### Device Picker

The device picker is a host-owned slot. Before rendering it, the form computes a `SoftwareDeviceScope`:

- In package-row mode, it maps each row's package manager to its operating system through `PACKAGE_MANAGER_OS`.
- In single-title mode, it uses `software.osTypes`.
- It removes duplicate operating systems and sorts the result.
- It creates `osTypesKey` by joining the sorted values with commas.

The host can use `osTypesKey` as a stable remount key when a changed package selection requires rebuilding the device picker.

## Public Types

### SoftwareRunMode

`SoftwareRunMode` is the execution mode union:

```typescript
type SoftwareRunMode = 'now' | 'schedule';
```

### SoftwareActionFormValues

`SoftwareActionFormValues<TRef>` is the complete form-owned submission state:

```typescript
interface SoftwareActionFormValues<TRef extends string = string> {
  rows: SoftwareRow[];
  mode: SoftwareRunMode;
  date: Date | null;
  time: string;
  timeReference: TRef;
  updateSettings?: SoftwareUpdateSettingsValues;
}
```

`updateSettings` is present only for an update action when update settings are enabled. It is undefined for install actions and for update forms that hide the settings block.

### SoftwareActionTarget

`SoftwareActionTarget` describes a known software title:

```typescript
interface SoftwareActionTarget {
  name: string;
  osTypes: readonly string[];
  summary?: ReactNode;
}
```

`name` is used in the page title, `osTypes` drives device scope, and `summary` replaces package rows in single-title mode.

### SoftwareDeviceScope

`SoftwareDeviceScope` is the contract passed to the device-picker slot:

```typescript
interface SoftwareDeviceScope {
  osTypes: string[];
  osTypesKey: string;
}
```

The two properties represent the same scope in collection and key form. The key is deterministic for a given set of operating systems.

## State Model

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> EditingPackages: "Change package row"
    EditingPackages --> Ready: "Package row updated"
    Ready --> Scheduling: "Choose schedule"
    Scheduling --> Ready: "Choose run now"
    Scheduling --> Scheduling: "Change date or time"
    Ready --> UpdatingPolicy: "Open update settings"
    UpdatingPolicy --> Ready: "Update policy changed"
    Ready --> Submitted: "Submit action"
    Submitted --> [*]
```

The component uses local React state for rows, mode, date, time, time reference, and update settings. State is initialized once from `initialValues`; subsequent changes are driven by user interaction. Changes to `initialValues` after mounting do not reset the form automatically.

## Data Flow

```mermaid
flowchart TD
    Initial["Initial Values"] --> State["Local Form State"]
    PackageChanges["Package Selection Changes"] --> State
    ModeChanges["Run Mode Changes"] --> State
    ScheduleChanges["Schedule Changes"] --> State
    PolicyChanges["Update Policy Changes"] --> State
    State --> Scope["Derived Operating System Scope"]
    Scope --> Picker["Device Picker Slot"]
    State --> Payload["Submission Payload"]
    Payload --> SubmitHandler["Host onSubmit Callback"]
```

The device picker is not part of the payload produced by this component. The host's picker is expected to manage selected devices in the surrounding workflow or in the host's own state.

## Submission Process

```mermaid
sequenceDiagram
    participant User
    participant Form as Software Action Form
    participant Host
    participant Service as Host Action Service
    User->>Form: Select packages or open a software target
    Form->>Host: Render package search and device picker slots
    User->>Form: Choose run mode and optional schedule
    Form->>Form: Derive operating system scope
    User->>Form: Activate primary action
    Form->>Host: onSubmit(values)
    Host->>Service: Validate and execute or schedule action
    Service-->>Host: Action result
```

The primary action label is action-specific and mode-specific. It uses the run label for immediate execution and the schedule label for scheduled execution. The host controls whether the action is disabled and whether a loading state is shown through `submitDisabled` and `submitting`.

## Execution Modes

### Run Now

The default mode is `now` unless `initialValues.mode` specifies otherwise. In this mode:

- Schedule fields are not rendered.
- The primary action uses the action's run label.
- The submitted `date`, `time`, and `timeReference` values remain available but are not interpreted as an active schedule by this component.

### Schedule

When the user selects `schedule`:

- `SoftwareScheduleFields` becomes visible.
- The host's `timing` configuration governs schedule input behavior.
- The primary action uses the action's schedule label.
- The selected date, time, and time reference are included in the submission.

The form does not validate or execute the schedule itself; those responsibilities remain with the schedule fields and the host's action service.

## Device Scope Derivation

The device scope is recalculated during rendering from the current package rows or target title.

```text
Package rows -> package manager values -> PACKAGE_MANAGER_OS -> unique sorted OS list
Software target -> target osTypes --------------------------> unique sorted OS list
```

For package rows, every row contributes an operating system value, including rows that are not yet fully configured. The host should therefore ensure that its device picker can handle the scope produced while a row is being edited.

`osTypesKey` is constructed after deduplication and sorting. Consequently, equivalent scopes such as `['WINDOWS', 'MAC_OS']` and `['MAC_OS', 'WINDOWS']` produce the same key: `MAC_OS,WINDOWS`.

## Configuration Reference

| Property | Default | Effect |
|---|---:|---|
| `action` | Required | Selects install or update copy and behavior. |
| `onBack` | None | Adds Back and mobile Cancel actions when supplied. |
| `showHeader` | `true` | Shows the form's page header and actions. |
| `onSubmit` | Required | Receives normalized form values. |
| `submitDisabled` | `false` | Disables the primary action. |
| `submitting` | `false` | Shows the primary action loading state. |
| `timing` | Required | Defines schedule input semantics. |
| `initialValues` | Required | Seeds form state; `timeReference` is always required. |
| `renderPackageSearch` | Required | Renders the package-search control for each row. |
| `renderDevicePicker` | Required | Renders devices for the derived operating-system scope. |
| `addRows` | `true` | Enables adding multiple software rows. |
| `runModeLayout` | `stacked` | Selects stacked or wide inline timing layout. |
| `showUpdateSettings` | `false` | Enables the update settings block for UPDATE actions. |
| `updateUserNotifications` | `false` | Selects the notification-oriented default update policy. |
| `showAutoUpdate` | `true` | Shows auto-update and permits it to remain enabled. |
| `software` | None | Switches to single-title mode. |
| `showDeviceHeading` | `true` | Shows the Device Selection heading. |
| `className` | Spacing class string | Controls the outer page layout class. |

## Back Navigation And Actions

When `onBack` is supplied, the form provides:

- A desktop Back control through `PageLayout`.
- A mobile-only Cancel action in the page action list.

The primary action is always present and invokes `onSubmit` with the current form state unless disabled by `submitDisabled`. The component does not prevent submission based on incomplete rows, missing schedule details, or device selection because validation belongs to the host and its field implementations.

## Usage Pattern

A host typically follows this integration pattern:

```typescript
<SoftwareActionForm
  action="UPDATE"
  timing={timing}
  initialValues={{ timeReference: 'LOCAL' }}
  renderPackageSearch={field => renderCatalogSearch(field)}
  renderDevicePicker={scope => renderDevicePicker(scope)}
  onSubmit={values => submitSoftwareAction(values)}
/>
```

The example illustrates the ownership boundary: the form coordinates values and presentation, while the host supplies catalog search, device selection, schedule configuration, and the final submission operation.

## Operational Considerations

### Package Manager And Operating System Compatibility

The package manager of every selected row influences the device scope. A host should treat a scope change as a signal to refresh or remount its device picker, particularly when the picker has already loaded devices for another operating system.

### Single-Title Updates

For a target-title update, do not expect selected package rows in the callback. The callback intentionally receives an empty `rows` array. Use the host's target context and the target name or server-side resolution path to identify the software being updated.

### Hidden Auto-Update

When `showAutoUpdate` is false, the submitted update settings force `autoUpdate` off even if the initial settings contained it as enabled. Hosts should not infer that a hidden setting was accepted from the initial state.

### Initial State

`timeReference` is required because the form cannot safely infer the host's time-zone or scheduling reference. Other initial values have defaults: one package row, immediate execution, no date, an empty time, and default update settings when applicable.

### Loading And Duplicate Submissions

The form exposes `submitting` and `submitDisabled`, but it does not manage either value internally. The host should set them while the action is being validated, submitted, or scheduled to prevent duplicate operations.

## Testing Guidance

Tests or fixtures for this component should cover:

- Default creation of one package row.
- Initialization from complete and partial values.
- Add and remove row behavior.
- Single-title mode producing an empty `rows` array.
- Immediate and scheduled primary action labels.
- Schedule fields appearing only in scheduled mode.
- Stacked and inline layout configuration.
- Update settings appearing only for UPDATE actions when enabled.
- Auto-update being forced off when hidden.
- Deduplication and sorting of device operating-system scope.
- Stable `osTypesKey` values for equivalent scopes.
- Back and Cancel controls when `onBack` is supplied.
- Disabled and loading submit states.

## Design Summary

The Software Action Form provides a consistent user experience for software actions without coupling the shared component to a particular catalog, device query, or transport layer. Its key design decisions are:

- Keep action state local and submission explicit.
- Delegate data-bound controls through render slots.
- Derive device compatibility from package-manager metadata.
- Support both package-driven actions and server-resolved title updates.
- Make update-policy visibility and auto-update submission explicit.
- Preserve host-specific time-reference types through a generic interface.

This separation allows the same form to be used in product screens, embedded workflows, and fixtures while preserving the host's authority over data fetching, device selection, validation, and execution.
