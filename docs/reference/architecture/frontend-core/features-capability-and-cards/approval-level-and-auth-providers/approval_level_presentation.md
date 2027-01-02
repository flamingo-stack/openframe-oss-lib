# Approval Level Presentation

## Overview

The Approval Level Presentation module provides the shared presentation model and React view for tool-execution approval guardrails. It represents four ordered approval levels, gives each level a consistent label, explanation, icon, and semantic colour, and renders the current level in either a read-only or editable form.

The module is intentionally self-contained around presentation concerns. It does not persist settings, perform authorization, or decide whether an operation is safe. Callers provide the current `ApprovalLevel`, optionally provide an `onChange` callback, and decide how the resulting selection is stored or submitted.

Source: [approval-level.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/approval-level.tsx)

## Responsibilities

The module has four primary responsibilities:

- Define the canonical order of approval levels.
- Define the shared metadata used by every approval-level surface.
- Render a read-only level indicator with optional labelling and tooltip behaviour.
- Render an editable, compact four-option selector with loading and disabled states.

It also owns the loading placeholder for this specific control, ensuring that the skeleton follows the same layout dimensions as the final view.

## Module Architecture

`ApprovalLevelMeta` is the presentation contract for one level. `APPROVAL_LEVEL_META` supplies the canonical content, while `ApprovalLevelView` consumes that content in both display modes. `ApprovalLevelView` delegates the editable interaction to `TabSelector` and the loading appearance to `ApprovalLevelSkeleton`.

```mermaid
flowchart TD
    ApprovalType["ApprovalLevel type"] --> ApprovalOrder["APPROVAL_LEVELS"]
    ApprovalOrder --> LevelMeta["APPROVAL_LEVEL_META"]
    LevelMeta --> ApprovalView["ApprovalLevelView"]
    ApprovalView --> ReadOnly["Read-only presentation"]
    ApprovalView --> Editable["Editable presentation"]
    ApprovalView --> Skeleton["ApprovalLevelSkeleton"]
    Editable --> TabSelector["TabSelector"]
    ReadOnly --> Tooltip["TouchFriendlyTooltip"]
    Skeleton --> UnifiedSkeleton["UnifiedSkeleton and TextHold"]
```

## Approval Level Model

The levels are ordered from the least restrictive to the most restrictive:

| Value | Display label | Meaning | Semantic tone |
| --- | --- | --- | --- |
| `ALLOW` | Allow | Runs on its own and provides a summary afterward. | Success |
| `ASK_USER` | Ask User | Asks the person at the computer before running. | Warning |
| `ASK_TECHNICIAN` | Ask Technician | Requires technician approval before running. | Warning |
| `DENY` | Restrict | Never runs. | Error |

`APPROVAL_LEVELS` is a readonly array, so consumers can use it as the canonical sequence without accidentally changing the ordering. That order is used by the editable selector and should remain aligned with the guardrails settings design.

`APPROVAL_LEVEL_META` is keyed by the imported `ApprovalLevel` type. Each entry contains:

- `label`: the user-facing name used across read-only and editable views.
- `hint`: a concise explanation used by the read-only icon tooltip when the visible label is hidden.
- `Icon`: the icon component representing the level.
- `toneClassName`: the semantic text-colour class applied when the level is active in its context.

Keeping these values in one map prevents label, icon, and colour drift between settings controls and compact summaries.

## Rendering Modes

### Read-Only Presentation

When editing is disabled, `ApprovalLevelView` renders only the current level:

1. The current metadata entry is selected from `APPROVAL_LEVEL_META`.
2. The level icon is rendered at 24 pixels.
3. The icon uses the level's semantic tone.
4. When `showLabel` is `true`, the display label follows the icon.
5. When `showLabel` is `false`, the icon receives a touch-friendly tooltip containing the label and hint, while the label remains available to assistive technology through visually hidden text.

The read-only row uses a non-wrapping inline layout. Its icon box responds to the `content-md` breakpoint, using a smaller icon box on phones and a larger one on wider content layouts.

### Editable Presentation

The component enters editable mode when `editable` is `true`, or implicitly when `onChange` is supplied and `editable` is omitted. The editable view contains:

- An optional current-level label.
- A compact `TabSelector` containing all four levels.
- One icon per level.
- A primary-colour treatment for the level currently in force.
- Secondary-colour treatment for the remaining levels.

The name appears after the selector on narrow layouts and before it from the `content-md` breakpoint onward. The selector is wrapped in a group with the caller's optional `aria-labelledby` value so the rule or setting being changed can name the group.

```mermaid
flowchart LR
    CurrentValue["Current ApprovalLevel"] --> Metadata["Read label, hint, icon, and tone"]
    Metadata --> EditableCheck{{"Editable?"}}
    EditableCheck -->|"No"| ReadOnlyView["Icon and optional label"]
    EditableCheck -->|"Yes"| Items["Build four selector items"]
    Items --> SelectedState["Highlight current level"]
    SelectedState --> UserChoice["User chooses a level"]
    UserChoice --> ChangeGuard{{"Choice differs from current?"}}
    ChangeGuard -->|"No"| NoOp["Do nothing"]
    ChangeGuard -->|"Yes"| Callback["Invoke onChange"]
```

## Loading Behaviour

Loading is controlled by either the explicit `loading` prop or the surrounding `useLoadingScope()` result. If either condition is active, the normal view is replaced by `ApprovalLevelSkeleton` before the current metadata is read.

The skeleton has two variants:

- **Read-only skeleton:** an icon-sized `UnifiedSkeleton` and, when labels are enabled, a `TextHold` sized using the longest approval-level label.
- **Editable skeleton:** a `TextHold` for the label and an inert, disabled `TabSelector` with no selected value.

The editable skeleton deliberately has no active level. This avoids implying that a value has been loaded while preserving the selector's final geometry. The `inert` attribute and `aria-hidden` keep the placeholder out of interaction and accessibility flows.

```mermaid
flowchart TD
    Render["Render ApprovalLevelView"] --> LoadingCheck{{"Loading scope or loading prop?"}}
    LoadingCheck -->|"Yes"| SkeletonMode["Render ApprovalLevelSkeleton"]
    LoadingCheck -->|"No"| ModeCheck{{"Editable?"}}
    ModeCheck -->|"No"| ReadMode["Render current level"]
    ModeCheck -->|"Yes"| EditMode["Render selector"]
    SkeletonMode --> SkeletonModeCheck{{"Editable skeleton?"}}
    SkeletonModeCheck -->|"No"| ReadSkeleton["Icon and label placeholders"]
    SkeletonModeCheck -->|"Yes"| EditSkeleton["Inert disabled selector"]
```

## Interaction Contract

`ApprovalLevelViewProps` defines the public interface:

| Prop | Type | Purpose |
| --- | --- | --- |
| `value` | `ApprovalLevel` | The level currently in force. |
| `editable` | `boolean` | Explicitly selects editable or read-only mode. |
| `onChange` | `(level: ApprovalLevel) => void` | Receives a newly selected level. |
| `disabled` | `boolean` | Locks the editable selector while keeping it visible. |
| `showLabel` | `boolean` | Shows the level name in the row; defaults to `true`. |
| `aria-labelledby` | `string` | Associates the editable group with its external label. |
| `loading` | `boolean` | Forces the component's local skeleton. |
| `className` | `string` | Adds caller-provided layout or styling classes. |

The effective editability rule is:

```typescript
const canEdit = editable ?? onChange !== undefined;
```

This provides a convenient controlled usage pattern while allowing callers to explicitly render a read-only view even if they have a callback available. Selection is controlled by `value`; the component does not maintain its own approval-level state.

When `TabSelector` reports a new value, the component compares it with `value`. `onChange` is called only when the value differs, preventing redundant updates. The selector item value is narrowed back to `ApprovalLevel` at the boundary because the generic selector reports a broader value type.

## Accessibility

The module addresses accessibility in several ways:

- Read-only icons are marked `aria-hidden` when the visible label supplies the row's meaning.
- When `showLabel` is `false`, visually hidden text preserves the current level's accessible name.
- A `TouchFriendlyTooltip` exposes both the level name and its one-line meaning for icon-only read-only presentation.
- Editable options receive each level's display name through `ariaLabel`.
- The editable selector is placed in a group that can reference an external rule label with `aria-labelledby`.
- Disabled editable controls remain visible, communicating that the rule exists but cannot be changed.
- Loading placeholders are hidden from assistive technology and are inert.

The component does not generate an accessible group label itself. Callers rendering an editable control should provide a visible or programmatic label and pass its identifier through `aria-labelledby` when the surrounding context does not already name the control.

## Styling And Layout

The layout constants are shared between the live view and its skeleton:

- `READ_ONLY_ROW_CLASS` defines the compact inline read-only row.
- `EDITABLE_ROW_CLASS` defines the responsive editable row and its breakpoint-specific gap.
- `EDITABLE_NAME_ORDER_CLASS` changes label order between phone and wider layouts.
- `READ_ONLY_ICON_BOX_CLASS` controls responsive icon sizing.
- `READ_ONLY_NAME_CLASS` styles the read-only value as primary text.
- `LEVEL_NAME_CLASS` styles the editable caption.

The component uses `cn` to merge these fixed classes with a caller's `className`. Semantic colour classes come from the metadata rather than from mode-specific conditionals, so the same level keeps the same visual meaning wherever it is shown.

The editable selector uses `variant="secondary"`, `size="compact"`, and `w-auto`. The individual icons are 20 pixels in the selector, while read-only icons are 24 pixels before responsive box sizing is applied.

## Dependencies

The module imports the following local contracts and UI primitives:

| Dependency | Role in this module |
| --- | --- |
| `ApprovalLevel` from permissions types | Restricts values and metadata keys to the supported levels. |
| `cn` | Combines layout, tone, and caller classes. |
| Security and status icons | Supplies the visual representation for each level. |
| `UnifiedSkeleton` | Renders the read-only loading placeholder. |
| `TextHold` | Preserves label geometry while text is loading. |
| `useLoadingScope` | Allows a parent loading scope to replace the view with its skeleton. |
| `TabSelector` | Provides the compact single-choice editable control. |
| `TouchFriendlyTooltip` | Explains icon-only read-only values, including on touch devices. |

These dependencies are presentation primitives. Persistence, API calls, policy evaluation, and authorization remain outside this module.

## Component Interaction

```mermaid
sequenceDiagram
    participant Parent as "Parent settings surface"
    participant View as "ApprovalLevelView"
    participant Scope as "Loading scope"
    participant Selector as "TabSelector"
    participant Callback as "Parent change handler"

    Parent->>View: Pass value and presentation props
    View->>Scope: Read loading state
    alt loading
        Scope-->>View: Loading is active
        View-->>Parent: Render inert skeleton
    else ready
        View-->>Parent: Render read-only view or selector
        opt editable selection
            Selector->>View: Report selected value
            View->>View: Compare with current value
            View->>Callback: Call onChange for a different level
            Callback-->>Parent: Update controlled value
            Parent->>View: Render updated selection
        end
    end
```

## Usage Patterns

### Read-Only Value

Use read-only mode when the level is a summary or status value and must not be changed in the current surface.

```tsx
<ApprovalLevelView value="ASK_TECHNICIAN" />
```

For a compact icon-only presentation, retain an accessible name and tooltip by hiding the visible label:

```tsx
<ApprovalLevelView value="DENY" showLabel={false} />
```

### Controlled Editable Value

Use a controlled value and callback when the parent owns the setting state:

```tsx
<ApprovalLevelView
  value={approvalLevel}
  editable
  onChange={setApprovalLevel}
  aria-labelledby="guardrail-label"
/>
```

The parent should persist or submit the new value after receiving the callback. The component itself only reports the selection.

### Locked Or Loading Value

Use `disabled` for a visible but temporarily locked setting, and `loading` when the value is not yet available:

```tsx
<ApprovalLevelView value="ALLOW" editable onChange={setApprovalLevel} disabled />
<ApprovalLevelView value="ALLOW" loading />
```

The loading example does not expose the supplied value until loading completes; the rendered skeleton intentionally represents an unknown current state.

## State And Process Rules

The following rules are important for maintainers:

1. Keep `APPROVAL_LEVELS` ordered from `ALLOW` through `DENY` unless the product guardrail order changes.
2. Add or rename a level in `ApprovalLevel`, `APPROVAL_LEVELS`, and `APPROVAL_LEVEL_META` together.
3. Keep labels and hints in metadata so read-only and editable surfaces remain consistent.
4. Do not add persistence or policy decisions to this presentation component.
5. Preserve the no-op guard that avoids calling `onChange` for the already selected value.
6. Keep the skeleton dimensions coupled to the live layout constants.
7. When changing icon-only behaviour, verify both screen-reader naming and touch tooltip behaviour.
8. When changing selector semantics, verify that the external `aria-labelledby` relationship remains intact.

## Failure And Edge Considerations

The component assumes that `value` is a valid `ApprovalLevel`, as guaranteed by the TypeScript contract. An invalid runtime value would produce an undefined metadata entry and cannot be rendered safely; boundary code should validate untyped data before passing it to the component.

If `editable` is explicitly `false`, the component remains read-only even when `onChange` is present. If `editable` is `true` without `onChange`, the selector remains visible, but selections cannot update the parent because the callback is optional. Callers should provide `onChange` for a genuinely editable control.

A disabled selector still receives its current value and displays the current level. This distinguishes a locked rule from a loading rule, where no level is visually selected.

## Testing Guidance

Tests for this module should cover:

- All four metadata entries expose the expected label, hint, icon, and tone.
- `APPROVAL_LEVELS` preserves the least-to-most restrictive order.
- Read-only mode displays the current label and icon.
- Icon-only mode provides hidden accessible text and a tooltip containing the label and hint.
- `editable` takes precedence over callback inference when explicitly set.
- Selecting a different level calls `onChange` with the selected `ApprovalLevel`.
- Selecting the current level does not call `onChange`.
- `disabled` prevents interaction while keeping the selector visible.
- Explicit loading and loading-scope loading render the correct skeleton variant.
- Editable skeletons are inert and have no selected level.
- The supplied `aria-labelledby` value reaches the editable group.
- Responsive label ordering and shared skeleton dimensions remain intact after layout changes.

## Summary

Approval Level Presentation is the canonical frontend presentation layer for approval guardrail levels. Its metadata map defines the shared language and visual semantics, while `ApprovalLevelView` offers a controlled read-only or editable experience with responsive layout, accessible naming, disabled handling, and local loading placeholders. The module reports user choices but leaves policy enforcement and persistence to its callers.
