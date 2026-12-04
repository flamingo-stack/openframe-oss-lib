# Software Action Copy

The Software Action Copy module is the single source of truth for user-facing wording and run-mode descriptions in the software installation and update flows. It distinguishes the two supported software actions—install and update—while keeping their shared behavior and presentation structure consistent.

The module is implemented in `openframe-frontend-core/src/components/features/software/software-action-copy.ts` and exports the `SoftwareActionCopy` contract, the `SOFTWARE_ACTION_COPY` catalog, a fallback detail-page title, and a lookup function for action names.

## Purpose and Scope

Software installation and update screens expose the same concepts:

- An action verb and form title.
- Immediate and scheduled execution choices.
- Success, scheduling, and failure messages.
- A detail-page title and per-device log heading.

The words differ by action, but the execution semantics do not. Software Action Copy centralizes those differences so that forms, notifications, run pages, and log views do not each maintain their own strings.

The module is a presentation-layer module. It does not submit software bundles, schedule runs, dispatch work to devices, persist records, or interpret device state. Those responsibilities belong to the surrounding software feature and backend services.

## Module Position

Software Action Copy belongs to the frontend software feature and is consumed by UI code that renders software actions. Its immediate conceptual collaborators are the software action form, scheduling fields, package-row controls, and update-settings controls. Those neighboring areas provide inputs and UI structure; this module supplies the action-specific language shown around them.

```mermaid
flowchart TD
    SoftwareFeature["Software Feature"] --> ActionForm["Software Action Form"]
    SoftwareFeature --> ScheduleFields["Software Scheduling"]
    SoftwareFeature --> PackageRows["Software Package Rows"]
    SoftwareFeature --> UpdateSettings["Software Update Settings"]
    ActionForm --> CopyCatalog["Software Action Copy"]
    ScheduleFields --> CopyCatalog
    CopyCatalog --> InstallCopy["Install Copy"]
    CopyCatalog --> UpdateCopy["Update Copy"]
    CopyCatalog --> ActionLookup["Action Lookup"]
```

## Public API

### SoftwareActionKind

`SoftwareActionKind` is the supported action discriminator:

| Value | Meaning |
| --- | --- |
| `INSTALL` | Install selected software packages on target devices. |
| `UPDATE` | Update selected software packages on target devices. |

The values are uppercase because they are also the keys in `SOFTWARE_ACTION_COPY`. Callers should use the exact values when selecting a catalog entry.

### SoftwareActionCopy

`SoftwareActionCopy` defines the complete copy set required by an install or update flow.

| Property | Type | Intended use |
| --- | --- | --- |
| `verb` | `string` | The action column value, the first word in a status, and the start of a schedule name. |
| `formTitle` | `string` | Title for the install or update software form. |
| `runLabel` | `string` | Label for running the action immediately. |
| `scheduleLabel` | `string` | Label for scheduling the action. |
| `modes` | `RadioGroupBlockOption[]` | Radio options describing immediate and scheduled execution. |
| `started` | `string` | Confirmation text when execution starts. |
| `scheduled` | `string` | Confirmation text when a run is scheduled. |
| `failed` | `string` | Error text when starting the action fails. |
| `detailTitle` | `string` | Title for a run's detail page. |
| `logsHeading` | `string` | Heading for per-device run logs. |

The `modes` property uses `RadioGroupBlockOption` from the shared UI layer. Each option has a `value`, a visible `label`, and a description suitable for a radio-group control.

### SOFTWARE_ACTION_COPY

`SOFTWARE_ACTION_COPY` is a `Record<SoftwareActionKind, SoftwareActionCopy>` containing the complete entries for `INSTALL` and `UPDATE`.

The entries intentionally have the same shape and differ only in action-specific wording:

| Concern | Install | Update |
| --- | --- | --- |
| Verb | `Install` | `Update` |
| Form title | `Install Software` | `Update Software` |
| Run label | `Run Installation` | `Run Update` |
| Schedule label | `Schedule Install` | `Schedule Update` |
| Immediate mode | `Install Now` | `Update Now` |
| Scheduled mode | `Schedule Install` | `Schedule Update` |
| Started message | `Installation started` | `Update started` |
| Scheduled message | `Installation scheduled` | `Update scheduled` |
| Failure message | `Failed to start the installation` | `Failed to start the update` |
| Detail title | `Software Install Details` | `Software Update Details` |
| Log heading | `Install Logs` | `Update Logs` |

The record type makes omissions visible to TypeScript when a new `SoftwareActionKind` is added. A new action must provide every field rather than relying on partially populated copy.

### SOFTWARE_ACTION_DETAIL_TITLE

`SOFTWARE_ACTION_DETAIL_TITLE` contains `Software Action Details`. It is the neutral detail-page title used when a run record does not identify a supported action, or when the action is not recognized by the current frontend build.

This fallback avoids displaying an empty heading while preserving the distinction between a known action-specific title and an unknown action.

### softwareActionCopy

`softwareActionCopy(action: string): SoftwareActionCopy | undefined` performs a safe lookup:

1. It checks whether the supplied string is a key in `SOFTWARE_ACTION_COPY`.
2. For a known key, it returns the corresponding complete copy object.
3. For any unknown string, it returns `undefined`.

The function accepts `string` rather than `SoftwareActionKind` because action values commonly arrive from payloads, URLs, or persisted run records. The return type makes the unknown-action branch explicit for callers.

```mermaid
flowchart TD
    Input["Action string"] --> Known{{"Known action key?"}}
    Known -->|"Yes"| Entry["Return SoftwareActionCopy"]
    Known -->|"No"| Unknown["Return undefined"]
    Entry --> Render["Render action-specific UI"]
    Unknown --> Fallback["Use neutral detail title or caller fallback"]
```

## Shared Run-Mode Semantics

Both action entries construct their mode descriptions with the same two helper functions: `nowDescription` and `scheduleDescription`. The helper functions vary only the noun, which keeps the execution explanation synchronized between installation and update.

### Immediate Mode

The immediate option is labeled `Install Now` or `Update Now`. Its description explains that the run starts immediately for online devices and starts for offline devices when they come online.

The label describes when the device receives and begins the work, not merely when the request is sent. Both forms submit a software bundle, and backend delivery is performed per device.

### Scheduled Mode

The scheduled option is labeled `Schedule Install` or `Schedule Update`. Its description explains that the run occurs at the scheduled time. A device that is offline at that time receives the run when it reconnects, within seven days.

The seven-day wording is coupled to the reconnect-window configuration described in the source comments: `openframe.rmm.software.bundle.schedule.reconnect-window-seconds`, configured as 604800 seconds. If that backend value changes, the user-facing description must be updated at the same time.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Form as "Software Form"
    participant API as "Software Bundle API"
    participant Device as "Target Device"

    User->>Form: Select install or update mode
    Form->>API: Submit software bundle
    alt Immediate mode
        API->>Device: Arm online dispatch
        Device-->>API: Start now or on reconnect
    else Scheduled mode
        API->>Device: Create scheduled delivery
        Device-->>API: Run at time or reconnect within seven days
    end
```

## Data and Rendering Flow

The module separates copy selection from rendering. A consumer first determines the action, obtains the corresponding entry, and then passes individual fields to the relevant UI controls.

```mermaid
flowchart LR
    RunRecord["Run record or form action"] --> Normalize["Read action string"]
    Normalize --> Lookup["softwareActionCopy"]
    Lookup --> Catalog["SOFTWARE_ACTION_COPY"]
    Catalog --> Copy["SoftwareActionCopy"]
    Copy --> FormText["Form titles and labels"]
    Copy --> Modes["Radio mode options"]
    Copy --> Feedback["Started, scheduled, and failed messages"]
    Copy --> Details["Detail title and log heading"]
```

This arrangement has several useful properties:

- A single action selection controls all visible wording on a page.
- The form and detail views cannot accidentally use different verbs for the same run.
- Unknown payload values do not silently select an unrelated action.
- Copy changes remain localized to one catalog rather than scattered across components.

## Component Interaction

The module is designed to be read by components rather than instantiated. The catalog is immutable by convention and contains plain data, so consumers can render it directly or derive smaller view models.

```mermaid
classDiagram
    class SoftwareActionCopy {
        +string verb
        +string formTitle
        +string runLabel
        +string scheduleLabel
        +RadioGroupBlockOption[] modes
        +string started
        +string scheduled
        +string failed
        +string detailTitle
        +string logsHeading
    }
    class SoftwareActionKind {
        <<union>>
        INSTALL
        UPDATE
    }
    class ActionCatalog {
        +SoftwareActionCopy INSTALL
        +SoftwareActionCopy UPDATE
    }
    class ActionLookup {
        +softwareActionCopy(action: string) SoftwareActionCopy
    }
    ActionCatalog --> SoftwareActionCopy : contains
    ActionLookup --> ActionCatalog : reads
    ActionLookup ..> SoftwareActionKind : validates keys against
```

## Error and Unknown-Action Handling

`softwareActionCopy` does not throw for an unknown action. It returns `undefined`, allowing each caller to choose an appropriate response. A detail page can use `SOFTWARE_ACTION_DETAIL_TITLE`; a form may reject the action, show a validation state, or avoid rendering until the action is known.

Callers should not cast an arbitrary string and immediately dereference the result. The intended pattern is to check the lookup result before using fields:

```typescript
const copy = softwareActionCopy(action);

if (!copy) {
  return SOFTWARE_ACTION_DETAIL_TITLE;
}

return copy.detailTitle;
```

The fallback title is only a presentation fallback. It does not convert an unknown action into `INSTALL` or `UPDATE`, and it does not change the server-side action.

## Extension Guidelines

To add another supported software action:

1. Add its uppercase identifier to `SoftwareActionKind`.
2. Add a complete entry to `SOFTWARE_ACTION_COPY`.
3. Provide both mode options with action-specific labels and descriptions.
4. Review every consumer that assumes only install and update exist.
5. Verify the backend delivery semantics before describing a new mode.
6. Update the action-specific tests and UI snapshots, if present.

Do not add a third action by copying only the visible title. Every field in `SoftwareActionCopy` is part of the cross-page consistency contract.

When changing the reconnect window, update the scheduled-mode description and the corresponding backend configuration documentation together. Avoid hard-coding a different duration in one action entry; both actions should describe the same delivery policy.

## Testing Considerations

Tests for this module should focus on contract completeness, exact copy, and lookup behavior:

- Assert that both catalog keys exist.
- Assert that each entry has both `now` and `schedule` mode values.
- Assert that install and update use their own labels, messages, titles, and log headings.
- Assert that known action strings return the expected object.
- Assert that unknown strings return `undefined`.
- Assert that the scheduled descriptions retain the seven-day reconnect wording while the backend policy remains seven days.
- Exercise callers with an unknown action to ensure they use a safe fallback rather than dereferencing `undefined`.

## Operational Summary

Software Action Copy is a small but high-leverage frontend contract. It does not control software execution; it makes the execution model understandable and keeps action terminology consistent across forms, run feedback, detail pages, and device logs. Its primary dependencies are the shared UI radio-option type and the surrounding software-feature consumers. Its primary external constraint is the backend per-device delivery policy represented in the mode descriptions.
