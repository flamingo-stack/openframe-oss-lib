# Types Fix Disruption

The Types Fix Disruption module defines the frontend contract for describing the operational impact of applying a fix. It turns qualitative change-risk information into a small, type-safe model that can be displayed before an owner authorizes or schedules remediation.

The module is intentionally declarative. It does not execute fixes, calculate downtime, contact devices, or persist records. Instead, it supplies the shared vocabulary and object shape that fix-related stories, views, and integrations can use consistently.

## Module Scope

The Types Fix Disruption module contains one public interface and three related literal unions:

- `FixDisruption` is the complete disruption description.
- `DisruptionLevel` classifies the expected downside as `low`, `medium`, or `high`.
- `FixRestart` describes whether no restart, an application restart, or a computer restart is required.
- `FixUndo` states whether the applied fix can be rolled back or uninstalled.

The source is `openframe-frontend-core/src/types/fix-disruption.ts` in the published `@flamingo-stack/openframe-frontend-core` package ([view the source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/fix-disruption.ts)).

## Architectural Role

The module belongs to the frontend core type layer. It acts as a boundary object between evidence-producing content and user-facing remediation decisions. A fix story or patch description can populate the contract, while a consuming screen can render the same fields without needing to understand the original evidence format.

```mermaid
flowchart LR
    SourceEvidence["Fix Story Sources"] -->|"Evidence and judgment"| DisruptionModel["FixDisruption Model"]
    DisruptionModel -->|"Typed data"| OwnerView["Owner Decision View"]
    DisruptionModel -->|"Typed data"| SchedulingFlow["Maintenance Scheduling"]
    DisruptionModel -->|"Typed data"| RemediationFlow["Fix Execution Flow"]
```

This separation keeps the module focused on the contract. Execution services and presentation components remain responsible for their own behavior.

## Public API

### `DISRUPTION_LEVELS`

`DISRUPTION_LEVELS` is a readonly tuple containing the supported disruption values:

- `low`: the fix is expected to have limited operational impact.
- `medium`: the fix may interrupt service or produce meaningful change risk.
- `high`: the fix has substantial interruption, compatibility, or recovery risk.

The tuple is the runtime source of truth for the `DisruptionLevel` type. Because it is declared with `as const`, consumers receive literal values rather than a general string array.

### `DisruptionLevel`

`DisruptionLevel` is derived from `DISRUPTION_LEVELS`. It accepts only one of the supported levels and prevents arbitrary strings from entering the disruption model at compile time.

### `FIX_RESTARTS`

`FIX_RESTARTS` is a readonly tuple containing the supported restart requirements:

- `none`: applying the fix does not require a restart.
- `app`: an application or service must restart.
- `computer`: the computer must restart.

The values correspond to the type-level `FixRestart` union.

### `FixRestart`

`FixRestart` is derived from `FIX_RESTARTS` and restricts restart metadata to the three supported values. The model deliberately uses `app` rather than a more implementation-specific service name so it can describe both application and service restarts across products.

### `FIX_UNDOS`

`FIX_UNDOS` is a readonly tuple containing the rollback capability values:

- `yes`: the fix can be removed or rolled back.
- `no`: the fix cannot be removed or rolled back through the supported mechanism.

The corresponding `FixUndo` type is derived from this tuple.

### `FixDisruption`

`FixDisruption` is the primary interface:

| Property | Type | Meaning |
| --- | --- | --- |
| `level` | `DisruptionLevel` | Expected operational downside of applying the fix. |
| `restart` | `FixRestart` | What must restart when the fix is applied. |
| `downtime` | `string` | Plain-language description of how long things are down during remediation. |
| `mayStopWorking` | `string` | Plain-language description of functionality that may stop working or change afterward. |
| `undo` | `FixUndo` | Whether rollback or uninstall is available. |
| `bestTime` | `string` | Recommended timing, such as outside working hours or immediately. |
| `refs` | `number[]` | One-based evidence positions supporting the values. Empty when the values are solely the writer's judgment. |

The interface intentionally keeps `downtime`, `mayStopWorking`, and `bestTime` as strings. These fields are written for owners and may contain contextual language that cannot be represented safely by a fixed enum.

## Data Flow

The model supports a simple path from evidence to owner-facing decision support. Evidence references remain attached to the result so a consuming experience can explain why a disruption assessment was made.

```mermaid
flowchart TD
    Evidence["Story Sources"] --> Assessment["Assess Disruption"]
    Assessment --> Level["Choose Level"]
    Assessment --> Restart["Choose Restart"]
    Assessment --> Undo["Choose Rollback Capability"]
    Assessment --> Narrative["Write Downtime, Impact, and Timing"]
    Evidence --> References["Record One-Based References"]
    Level --> Model["Build FixDisruption"]
    Restart --> Model
    Undo --> Model
    Narrative --> Model
    References --> Model
    Model --> Decision["Present Before Fix Approval"]
```

The `refs` field is especially important when values come from a story's sources. An empty array is meaningful: it records that the assessment is the writer's judgment rather than a claim directly supported by a cited position.

## Component Interaction

`FixDisruption` is a passive data contract. A typical consumer reads the object and combines its fields with a remediation action, while an evidence or content layer creates the object.

```mermaid
sequenceDiagram
    participant Story as Story Content
    participant Builder as Assessment Builder
    participant Contract as FixDisruption
    participant Owner as Owner View
    participant Action as Remediation Action
    Story->>Builder: Provide fix details and source positions
    Builder->>Contract: Create typed disruption assessment
    Contract-->>Owner: Supply level, restart, impact, timing, and undo
    Owner->>Action: Approve or schedule the fix
    Action-->>Owner: Report execution outcome separately
```

The final outcome is outside this module. `FixDisruption` describes expected disruption before execution; it does not represent whether the fix succeeded or what actually happened.

## Design Decisions

### Runtime Values and Compile-Time Types Share One Source

Each controlled vocabulary is declared once as a readonly tuple and then used to derive its TypeScript union. This prevents the runtime list and compile-time type from drifting apart.

### Human-Readable Narrative Fields

Operational impact is often conditional or contextual. For example, downtime may depend on device state, and known issues may vary by operating system. Free-form strings preserve that context while the categorical fields provide stable filtering and rendering hooks.

### Evidence Is Positional

`refs` contains one-based positions rather than source text. This keeps the contract compact and lets the owning story or document layer resolve the positions to citations. Consumers should treat the values as references into the associated story, not as global identifiers.

### Risk Is Descriptive, Not Computed

The module does not define a scoring formula for `level`. The comments specify that the level can come from sources or from the writer's judgment. Any policy for choosing a level belongs to the assessment workflow that creates the object.

## Process Flow

The following flow describes how a consumer should interpret an assessment, not how the module performs work internally.

```mermaid
flowchart TD
    Start["Receive FixDisruption"] --> Review["Review Disruption Level"]
    Review --> RiskGate{{"High Impact?"}}
    RiskGate -->|"Yes"| Window["Require Careful Maintenance Window"]
    RiskGate -->|"No"| Timing["Use Recommended Timing"]
    Window --> RestartGate{{"Computer Restart?"}}
    Timing --> RestartGate
    RestartGate -->|"Yes"| Notify["Warn About Computer Interruption"]
    RestartGate -->|"No"| Impact["Review Known Impact"]
    Notify --> Impact
    Impact --> UndoGate{{"Undo Available?"}}
    UndoGate -->|"Yes"| Plan["Keep Rollback Plan"]
    UndoGate -->|"No"| Confirm["Require Explicit Confirmation"]
    Plan --> Confirm
    Confirm --> EndState["Proceed or Defer Fix"]
```

## Usage Example

The following example demonstrates a valid object and keeps the controlled values aligned with the exported unions.

```typescript
import type { FixDisruption } from './fix-disruption';

const disruption: FixDisruption = {
  level: 'medium',
  restart: 'app',
  downtime: 'The service may be unavailable for several minutes while it restarts.',
  mayStopWorking: 'Active sessions may disconnect and need to be re-established.',
  undo: 'yes',
  bestTime: 'During the next maintenance window or outside working hours.',
  refs: [2, 4],
};
```

Invalid categorical values are rejected by TypeScript:

```typescript
import type { FixDisruption } from './fix-disruption';

const invalidDisruption: FixDisruption = {
  level: 'critical',
  restart: 'machine',
  downtime: 'Unknown',
  mayStopWorking: 'Unknown',
  undo: 'maybe',
  bestTime: 'Unknown',
  refs: [],
};
```

The second example is intentionally invalid because `critical`, `machine`, and `maybe` are not members of the module's supported unions.

## Consumer Guidance

- Render `level`, `restart`, and `undo` as controlled values rather than accepting arbitrary labels.
- Preserve `downtime`, `mayStopWorking`, and `bestTime` as owner-facing prose; do not assume they contain machine-readable durations or schedules.
- Display or resolve `refs` against the story that produced the assessment.
- Treat an empty `refs` array as an explicit absence of source positions, not as a missing object.
- Do not infer execution success from this object. Record actual results in the remediation workflow's own model.
- If a consumer needs additional categories, update the tuple, derived type, and all affected presentations together so the public contract remains coherent.

## Relationship to the Frontend Core Package

The Types Fix Disruption module is part of the frontend core package published as `@flamingo-stack/openframe-frontend-core` version `0.0.108`. It provides shared TypeScript types for package consumers, including frontend applications that present remediation guidance or integrate fix-related stories.

Because the module exports a public type and controlled runtime constants, changing a union member can affect downstream compilation and UI behavior. Additive changes should be reviewed alongside consumers that render or validate the corresponding values; removing or renaming a member is a compatibility change.

## Summary

Types Fix Disruption provides a compact, evidence-aware contract for communicating the downside of applying a fix. Its readonly vocabularies standardize disruption level, restart requirement, and rollback capability, while its narrative fields preserve operational context. The module does not perform remediation itself; it equips the surrounding frontend workflows to make safer, better-informed decisions before a fix is run.
