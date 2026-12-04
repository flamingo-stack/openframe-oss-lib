# Software Update Settings

The Software Update Settings module defines the frontend state model and form controls for deciding how a software update behaves when its application is running. It supports immediate enforcement, deferred enforcement, configurable countdowns, and optional automatic installation of later releases.

The module is implemented in `openframe-frontend-core/src/components/features/software/update-settings-fields.tsx`. It is a reusable React and TypeScript component: callers provide the current settings and receive immutable settings updates through `onChange`.

## Module Responsibilities

The module has four primary responsibilities:

- Model one update policy with a mode, optional deadline, and closing countdown.
- Model the settings for the selected update and any later automatic updates.
- Convert user-facing dropdown choices into the policy representation expected by callers.
- Render a conditional form that prevents contradictory settings, such as a countdown when the application is allowed to remain open indefinitely.

The module does not perform an update, call a backend endpoint, persist settings, or select target devices. Those responsibilities remain with the host feature that consumes the emitted `SoftwareUpdateSettingsValues` object.

## Architecture Overview

```mermaid
flowchart TD
    Host["Software action or auto-update host"] --> Settings["SoftwareUpdateSettingsFields"]
    Settings --> Policy["SoftwareUpdatePolicyFields"]
    Settings --> Auto["Auto-update controls"]
    Policy --> Deadline["Deadline selection"]
    Policy --> Countdown["Countdown selection"]
    Settings --> Change["Immutable onChange value"]
    Change --> Host
```

`SoftwareUpdateSettingsFields` is the composition root. It renders one policy for the selected update and, when enabled, a second policy for subsequent releases. `SoftwareUpdatePolicyFields` owns the policy-specific controls and can be reused for both policy instances.

## Data Model

### Software Update Policy

`SoftwareUpdatePolicy` describes what happens when the application is running:

| Field | Type | Meaning |
| --- | --- | --- |
| `mode` | `WAIT` or `FORCE` | Whether the update waits or eventually forces the application to close. |
| `deadlineEnabled` | boolean | Whether a finite deadline is enabled while waiting. |
| `deadlineSeconds` | number | Delay after the first attempt before the waiting policy becomes forceful. |
| `countdownSeconds` | number | Time shown before the application is closed when closure is required. |

The representation deliberately keeps `deadlineSeconds` even when `deadlineEnabled` is false. This allows the form to preserve a previously selected deadline while the user chooses `Update when app closes` or `Force update right away`.

### Software Update Settings Values

`SoftwareUpdateSettingsValues` contains three policy-level choices:

| Field | Type | Meaning |
| --- | --- | --- |
| `policy` | `SoftwareUpdatePolicy` | Behaviour for the update currently being submitted. |
| `autoUpdate` | boolean | Whether later catalog releases should be installed on the selected devices. |
| `sameForAutoUpdate` | boolean | Whether later releases reuse `policy`. |
| `autoUpdatePolicy` | `SoftwareUpdatePolicy` | Separate behaviour for later releases when reuse is disabled. |

The `autoUpdatePolicy` field remains part of the value even when `autoUpdate` is false or `sameForAutoUpdate` is true. This gives callers a stable value shape and lets the form preserve a separately configured policy if the user toggles the options.

## Policy State Machine

The dropdown choices map to a small set of meaningful policy states. The UI exposes these states through one `Deadline if app is open` selection and conditionally exposes the countdown only for states that close the application.

```mermaid
stateDiagram-v2
    [*] --> WaitingDeadline
    WaitingDeadline --> ForceNow: "Force update right away"
    WaitingDeadline --> WaitingDeadline: "1, 3, 7, 14, or 30 days"
    WaitingDeadline --> WaitForClose: "Update when app closes"
    ForceNow --> ForceNow: "Countdown can be changed"
    WaitForClose --> WaitForClose: "No countdown is rendered"
    ForceNow --> WaitingDeadline: "Select a finite deadline"
    WaitForClose --> WaitingDeadline: "Select a finite deadline"
```

The internal representation for each state is:

- **Force update right away**: `mode: 'FORCE'`, `deadlineEnabled: false`.
- **Finite deadline**: `mode: 'WAIT'`, `deadlineEnabled: true`, with `deadlineSeconds` set to the selected value.
- **Update when app closes**: `mode: 'WAIT'`, `deadlineEnabled: false`.

A countdown is rendered when `mode` is `FORCE` or `deadlineEnabled` is true. Waiting indefinitely for the application to close does not render a countdown because the policy never closes the application.

## Defaults and Timing Options

### Default Policy

`DEFAULT_SOFTWARE_UPDATE_POLICY` represents a deferred update with these values:

- Wait mode.
- A seven-day deadline after the first attempt.
- A five-minute countdown before closing the application after the deadline.

`DEFAULT_SOFTWARE_UPDATE_SETTINGS` uses that policy for both the current update and automatic updates, enables automatic updates, and reuses the same policy for later releases.

### Notification-Aware Defaults

`defaultSoftwareUpdateSettings(userNotifications)` selects the initial form value based on whether user notifications are available:

```mermaid
flowchart TD
    Start["Open update settings"] --> Notifications{{"User notifications available?"}}
    Notifications -->|"Yes"| Standard["Wait, seven-day deadline, five-minute countdown"]
    Notifications -->|"No"| Force["Force update, no finite deadline"]
    Standard --> Result["Return complete settings value"]
    Force --> Result
```

When notifications are available, the function returns `DEFAULT_SOFTWARE_UPDATE_SETTINGS`. When they are unavailable, both the current-update policy and the auto-update policy use the internal force policy. This avoids presenting a delayed promise that cannot be communicated to the user. The force policy keeps the seven-day deadline value in memory for when the user switches back to a waiting mode, but disables that deadline while force mode is selected.

### Available Choices

The module exports two option lists:

- `SOFTWARE_UPDATE_DEADLINE_OPTIONS`: one, three, seven, fourteen, or thirty days after the first attempt.
- `SOFTWARE_UPDATE_COUNTDOWN_OPTIONS`: one, five, fifteen, or thirty minutes.

The UI adds two non-deadline choices around the deadline options: force immediately and wait until the application closes.

## Component Interaction

```mermaid
sequenceDiagram
    participant Host as Host form
    participant Settings as Settings fields
    participant Policy as Policy fields
    participant User as User

    Host->>Settings: Pass value and onChange
    Settings->>Policy: Pass current policy and field name
    User->>Policy: Select deadline
    Policy->>Policy: Convert choice to policy state
    Policy-->>Settings: Return updated policy
    Settings-->>Host: Return updated settings value
    User->>Settings: Enable auto-update
    Settings->>Settings: Render reuse or separate-policy controls
    Settings-->>Host: Return auto-update settings
```

Both components use controlled inputs. The parent owns the source of truth, and every change creates a new object with object spread rather than mutating the existing value.

## `SoftwareUpdatePolicyFields`

`SoftwareUpdatePolicyFields` accepts:

- `name`: a prefix used to generate unique field IDs.
- `policy`: the current `SoftwareUpdatePolicy`.
- `onChange`: a callback receiving the next policy.

The `name` prop is important when two policies appear on one page. The current-update policy uses `updatePolicy`; the separate later-release policy uses `autoUpdatePolicy`. This prevents duplicate IDs for the deadline and countdown controls.

The component renders:

1. A `Deadline if app is open` select.
2. A `Countdown before closing` select when the selected policy closes the application.

The component uses `deadlineValue` to flatten the policy into a select value and `withDeadline` to expand a select value back into a policy. This keeps UI-only sentinel values out of the public policy type:

- `FORCE` represents force immediately.
- `WHEN_APP_CLOSES` represents waiting for the application to close.
- Numeric strings represent finite deadlines in seconds.

When the countdown changes, the selected string is converted to a number before it is emitted.

## `SoftwareUpdateSettingsFields`

`SoftwareUpdateSettingsFields` accepts the controlled `value`, an `onChange` callback, and an optional `showAutoUpdate` flag.

### Current Update Policy

The component always renders `SoftwareUpdatePolicyFields` for `value.policy`.

### Auto-Update Controls

When `showAutoUpdate` is true, the component renders:

- **Keep it auto-updated**: controls `autoUpdate`.
- **Same settings for auto-update**: controls `sameForAutoUpdate` and is visible only when automatic updates are enabled.
- A nested **For auto-updates** policy editor: visible only when automatic updates are enabled and separate settings are selected.

When `showAutoUpdate` is false, the entire auto-update control group is omitted. This supports hosts that manage auto-update settings on a separate page while still reusing the current-update policy fields.

The description for the same-settings checkbox depends on the current policy mode. In wait mode it explains that auto-updates follow the deadline selection. In force mode it explains that later releases will also be force-updated.

## Auto-Update Semantics

The component text documents an important distinction between the form value and backend execution:

- Turning `autoUpdate` on enables a package policy per device, allowing later Winget or Brew catalog versions to be ordered on those devices.
- Turning the checkbox off does not necessarily disable an auto-update policy that was already enabled on a device.
- Explicit backend removal or the package leaving the device is what turns an existing policy off.

Consequently, consumers should not interpret `autoUpdate: false` as a destructive command to disable all previously configured automatic updates. It represents the choice made by this form submission and should be translated by the host and backend according to their update-operation contract.

## Data Flow

```mermaid
flowchart LR
    Input["Controlled settings value"] --> Current["Current update policy"]
    Input --> AutoEnabled{{"Auto-update enabled?"}}
    AutoEnabled -->|"No"| Submit["Submit value"]
    AutoEnabled -->|"Yes"| Reuse{{"Reuse current policy?"}}
    Reuse -->|"Yes"| Current
    Reuse -->|"No"| Later["Separate auto-update policy"]
    Current --> Submit
    Later --> Submit
    Submit --> Host["Host operation"]
```

The module only transforms form state. The host decides how to serialize the value, associate it with selected devices and software, and submit the resulting operation.

## Invariants and Edge Cases

- A policy with `mode: 'FORCE'` always maps to the force-immediately deadline choice, regardless of its stored `deadlineSeconds`.
- A waiting policy with `deadlineEnabled: false` maps to the application-closes choice.
- A finite waiting policy maps to the numeric deadline value.
- Countdown controls are not rendered for indefinite waiting, so users cannot configure a countdown that has no closing event.
- Selecting a finite deadline changes the mode back to `WAIT` and enables the deadline.
- Selecting force immediately changes the mode to `FORCE` and disables the deadline.
- Selecting application close changes the mode to `WAIT` and disables the deadline.
- `Number(value)` is used for option values, so the option lists must continue to contain numeric-second values.
- The default form value is notification-aware; callers should use `defaultSoftwareUpdateSettings` rather than assuming the exported constant is always appropriate.
- The component does not reinstall software that was installed manually. The source comments describe package-manager adoption as a separate backend capability, not a behavior of this form.

## Accessibility and Presentation

The form uses the shared UI primitives imported from the local UI module:

- `Label` associates visible labels with select controls.
- `Select`, `SelectTrigger`, `SelectValue`, `SelectContent`, and `SelectItem` provide the dropdown interaction.
- `CheckboxBlock` provides labeled boolean controls with descriptions.
- The outer section exposes `aria-label="Update Settings"`.

The two policy instances use distinct ID prefixes, and the countdown field is conditionally mounted only when it is relevant to the selected policy.

## Integration Guidance

A host integrating this module should:

1. Initialize state with `defaultSoftwareUpdateSettings` when the notification capability is known.
2. Pass the state as `value` and replace it from `onChange`.
3. Use a distinct `name` for each `SoftwareUpdatePolicyFields` instance.
4. Preserve both nested policies when serializing the form, even if one is not currently visible.
5. Treat `autoUpdate` as a desired setting for this operation, not as proof that an existing device policy has been removed.
6. Keep device selection, package selection, validation, persistence, and update execution outside this presentation module.

## Related Software Feature Modules

The following sibling documentation files are present in this documentation set:

- [Software Action Form](software_action_form.md) — action-level form state and target selection.
- [Software Scheduling](software_scheduling.md) — scheduling fields used by software operations.
- [Software Package Rows](software_package_rows.md) — package selection and row-level software data.
- [Features Software](features-software.md) — broader software feature composition.

## Source Reference

The documented definitions are in `openframe-frontend-core/src/components/features/software/update-settings-fields.tsx`. The module exports the policy types, default values, timing options, defaulting function, and controlled React field components described above.
