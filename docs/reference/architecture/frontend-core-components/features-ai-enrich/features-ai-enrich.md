# Features Ai Enrich

## Overview

The Features Ai Enrich module is a reusable React and TypeScript UI toolkit for initiating, monitoring, and presenting AI-assisted enrichment of form or editor content. It provides a consistent interaction model for enrichment actions, required-field guidance, processing feedback, confidence presentation, warnings, cancellation, and result clearing.

The module is part of the `@flamingo-stack/openframe-frontend-core` frontend library. Its components are client-side components and are intended to be composed by feature screens that own the enrichment request, backend integration, and form state.

The module deliberately stops at presentation and interaction orchestration. It does not call an AI provider, persist enrichment results, calculate confidence values, or decide which fields are required. Those responsibilities remain with the consuming feature.

## Module Boundaries

The module contains six source files and exposes nine documented TypeScript contracts:

| Source file | Public contracts | Responsibility |
|---|---|---|
| `AIEnrichButton.tsx` | `AIEnrichButtonProps` | Reusable enrichment action button with loading and visual-variant mapping. |
| `AIEnrichSection.tsx` | `AIEnrichSectionProps`, `AIRequiredField`, `ConfidenceField` | Main enrichment card, including prerequisites, configuration slots, action states, results, and cancellation. |
| `AIRequiredBadge.tsx` | `AIRequiredBadgeProps` | Field-level badge identifying inputs needed by an enrichment workflow. |
| `AIStatusIndicator.tsx` | `AIStatusIndicatorProps` | Compact status and confidence indicator. |
| `AIWarningsSection.tsx` | `AIWarningsSectionProps` | Warning panel for non-fatal enrichment concerns. |
| `ConfidenceBadge.tsx` | `ConfidenceBadgeProps` | Confidence-level badge backed by shared confidence helpers. |

## Architecture Overview

The module uses a presentational-component architecture. A parent feature owns data and callbacks, while the components render a stable state model and emit user actions upward.

```mermaid
flowchart LR
    Consumer["Feature screen"] --> Section["AI Enrich Section"]
    Consumer --> Status["AI Status Indicator"]
    Consumer --> Confidence["Confidence Badge"]
    Consumer --> Required["AI Required Badge"]
    Section --> Action["AI Enrich Button"]
    Section --> Warnings["AI Warnings Section"]
    Section --> UI["Shared UI primitives"]
    Status --> Helpers["Confidence helpers"]
    Confidence --> Helpers
    Consumer --> Backend["Enrichment service"]
    Backend --> Consumer
```

### Responsibilities by Layer

- **Consumer layer:** Supplies form values, prerequisite state, status, confidence, warnings, configuration content, and callbacks such as `onEnrich`, `onCancel`, and `onClear`.
- **Composition layer:** `AIEnrichSection` combines the action, prerequisite messaging, loading feedback, result status, warnings, custom content, and optional configuration or instruction controls.
- **Presentation layer:** `AIEnrichButton`, `AIRequiredBadge`, `AIStatusIndicator`, `AIWarningsSection`, and `ConfidenceBadge` provide focused visual primitives.
- **Shared foundation:** The module reuses `Button`, `Badge`, `Label`, `Textarea`, `SparklesIcon`, `cn`, `LIVE_PULSE_CLASS`, and confidence helper functions from the frontend core library.

## Core Concepts

### Enrichment State

`AIEnrichSection` recognizes four status values: `idle`, `loading`, `success`, and `error`. The `status` prop describes the externally managed state; the separate `loading` prop controls action availability and loading presentation.

The section considers results present only when status is `success` or `error`. This distinction allows a consumer to show an idle or loading card without rendering result controls.

### Prerequisites

The `canEnrich` and `disabled` props are combined into `shouldDisable`:

```text
shouldDisable = disabled OR NOT canEnrich
```

When the section is disabled and not loading, it renders `disabledMessage`. If `requiredFields` is supplied, every field with `isFilled` equal to `false` is rendered as a compact missing-field chip. The component does not mutate field state or validate field values itself.

### Confidence

Confidence is represented as an optional numeric value. The module delegates classification, labels, colors, borders, and backgrounds to shared confidence helpers. `ConfidenceBadge` hides itself when the helper classifies the value as `none`; `AIStatusIndicator` displays confidence only for successful states when `showConfidence` is enabled.

The section's `overallConfidence` is displayed as a percentage badge in its successful result banner. It does not classify or validate that value locally.

### Warnings

Warnings are non-fatal messages supplied as a string array. `AIWarningsSection` returns no output for an empty or missing array. When warnings exist, it renders a warning-colored panel with a configurable title and one list item per message.

## Component Reference

### AI Enrich Button

`AIEnrichButton` is the smallest action primitive. It accepts a required `onClick` callback and optional labels, size, visual variant, loading state, disabled state, and custom class name.

Behavior:

- Defaults to the label `AI Enrich` and loading label `Enriching...`.
- Disables the underlying button when either `disabled` or `loading` is true.
- Passes `loading` to the shared button so the shared loading treatment is used.
- Shows the sparkles icon only when it is not loading.
- Maps module sizes to shared button sizes: `sm` becomes `small-legacy`, while `md` and `lg` use `default`.
- Maps `primary` to the shared `accent` variant and both `secondary` and `outline` to the shared `outline` variant.

The component does not debounce clicks or track requests. The parent should make `loading` authoritative while a request is active.

### AI Enrich Section

`AIEnrichSection` is the primary composition component. Its layout is a bordered card with these areas, in order:

1. Header containing an icon, title, and optional description.
2. Optional `configSlot`, intended for settings that belong to the section.
3. Optional controlled custom-instructions textarea.
4. Full-width enrichment action.
5. Optional cancel action while loading.
6. Disabled message and missing-field chips.
7. Loading status message.
8. Success or error result area containing status, warnings, custom children, and an optional clear action.

Important props:

| Prop group | Props | Purpose |
|---|---|---|
| Action | `onEnrich`, `loading`, `disabled`, `canEnrich` | Starts enrichment and controls action availability. |
| Status | `status`, `statusMessage`, `overallConfidence` | Describes processing and completed results. |
| Prerequisites | `requiredFields`, `disabledMessage` | Explains why enrichment cannot start. |
| Configuration | `configSlot`, `showCustomInstructions`, `customInstructions`, `onCustomInstructionsChange` | Adds feature-specific configuration without coupling the section to a particular workflow. |
| Cancellation | `showCancel`, `onCancel`, `isCancelling` | Provides an optional cancellation path during processing. |
| Results | `warnings`, `children`, `onClear`, `showClearButton` | Presents warnings, custom result content, and reset controls. |
| Presentation | `title`, `description`, `buttonLabel`, `loadingLabel`, `variant`, `icon`, `className` | Adjusts copy, density, iconography, and styling. |

The custom-instructions editor is fully controlled by the consumer. The section renders the textarea and character counter but does not retain or submit the value. The default maximum length is 5,000 characters, and the field is disabled while loading.

### AI Required Badge

`AIRequiredBadge` is a small inline affordance for field labels. It uses the shared sparkles icon and ODS cyan styling. The `sm` and `md` sizes change icon dimensions and padding while preserving the same meaning: the associated field is needed for AI enrichment.

The badge is informational only. It does not enforce a required value and should be paired with the consumer's `AIRequiredField` state or form validation.

### AI Status Indicator

`AIStatusIndicator` provides a compact status presentation for areas that do not need the full enrichment card. Its default labels are:

| Status | Default label | Visual treatment |
|---|---|---|
| `idle` | `Ready` | Secondary text with transparent background. |
| `loading` | `Processing...` | Cyan text and background with a live pulse on the icon. |
| `success` | `Enriched` | Success text and background. |
| `error` | `Failed` | Error text and background. |

A custom `message` replaces the default label. If confidence is supplied for a successful state, the indicator uses confidence-derived styling and renders a confidence label with percentage unless `showConfidence` is false.

### AI Warnings Section

`AIWarningsSection` renders a warning panel with a title, warning icon, and bulleted messages. The default title is `AI Warnings`; consumers can replace it for a more specific context. Empty arrays render nothing, making it safe to include conditionally without additional checks in the parent.

### Confidence Badge

`ConfidenceBadge` renders a rounded confidence badge for a value recognized by the shared confidence helpers. It supports `sm`, `md`, and `lg` sizing, and independently controls the confidence label and percentage.

When `confidence` is absent or classified as `none`, the component returns no output. This makes it suitable for optional result rows and prevents an empty badge from occupying layout space.

## State and Interaction Flow

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Blocked: prerequisites missing
    Blocked --> Idle: required values supplied
    Idle --> Loading: onEnrich
    Loading --> Success: request completed
    Loading --> Error: request failed
    Loading --> Idle: cancelled and reset
    Success --> Idle: clear results
    Error --> Idle: clear results
    Success --> Loading: start again
    Error --> Loading: retry
```

The state transitions are conceptual; the components do not implement a reducer. The consumer performs the request and updates props in response to events.

## Detailed Request Flow

```mermaid
sequenceDiagram
    participant User
    participant Section as "AI Enrich Section"
    participant Consumer as "Feature Controller"
    participant Service as "Enrichment Service"

    User->>Section: Click enrichment action
    Section->>Consumer: Invoke onEnrich
    Consumer->>Section: Set loading true and status loading
    Consumer->>Service: Submit source data and instructions
    Service-->>Consumer: Result, confidence, and warnings
    Consumer->>Section: Set status success or error
    Section-->>User: Render result, confidence, and warnings
    User->>Section: Clear results or cancel processing
    Section->>Consumer: Invoke onClear or onCancel
```

## Composition Guidance

### Recommended Parent Responsibilities

A consuming feature should:

1. Derive `requiredFields` from the current form or editor model.
2. Set `canEnrich` only when the backend request can safely be made.
3. Set `loading` for the complete request lifetime, including any polling or streaming phase.
4. Pass backend-provided confidence and warnings without silently changing their meaning.
5. Render domain-specific result content through `children`.
6. Use `configSlot` for settings that affect the request and keep those settings above the action.
7. Implement `onClear` to remove or reset enrichment output.
8. Implement `onCancel` only when the backend or request layer supports cancellation.

### Example Composition

```tsx
<AIEnrichSection
  title="AI Enrichment"
  description="Generate structured content from the current record."
  onEnrich={startEnrichment}
  loading={isLoading}
  canEnrich={requiredValuesPresent}
  requiredFields={requiredFields}
  status={status}
  statusMessage={statusMessage}
  overallConfidence={overallConfidence}
  warnings={warnings}
  showCustomInstructions
  customInstructions={instructions}
  onCustomInstructionsChange={setInstructions}
  onCancel={cancelEnrichment}
  showCancel
  onClear={clearEnrichment}
>
  <ConfidenceBadge confidence={overallConfidence} size="md" />
</AIEnrichSection>
```

The example shows the contract shape only. Request implementation, result schema, and domain-specific children remain outside the module.

## Accessibility and UX Considerations

- The action is a real button with `type="button"`, preventing accidental form submission.
- Loading disables the enrichment action and the custom-instructions textarea.
- The cancellation action is separately disabled while cancellation is in progress.
- Required-field chips expose the human-readable `label`, while their React keys use the stable field `key`.
- Status, success, error, and warning states use both color and text or icons, rather than color alone.
- Consumers should provide meaningful `title`, `description`, `statusMessage`, and field labels because the components render supplied copy directly.
- Consumers should ensure that custom children and configuration controls have their own labels and keyboard behavior.

## Styling and Shared Dependencies

The components use ODS design tokens through utility classes such as `ods-success`, `ods-error`, `ods-warning`, `ods-accent`, and `ods-flamingo-cyan`. They compose shared primitives instead of introducing a separate design system:

- `Button` supplies button variants, sizes, loading behavior, and icon slots.
- `Badge` supplies the successful overall-confidence presentation.
- `Label` and `Textarea` support controlled custom instructions.
- `SparklesIcon` establishes the enrichment visual identity.
- `cn` merges conditional and consumer-supplied class names.
- Confidence helpers centralize confidence thresholds and visual semantics.
- `LIVE_PULSE_CLASS` provides the loading animation used by the compact status indicator.

Because class names encode design tokens, visual changes should generally be made in the shared primitives or token definitions rather than duplicated in each enrichment component.

## Error Handling and Reset Semantics

The module presents an error state but does not catch exceptions. The parent must catch or normalize service failures and then provide `status="error"` plus an optional `statusMessage`.

`onClear` is also consumer-owned. The section only renders the clear button when both `showClearButton` and `onClear` permit it. Clearing should reset the result status, warnings, confidence, and any domain-specific result content in the parent.

Cancellation is similarly advisory: the section invokes `onCancel`, shows `Cancelling...` when `isCancelling` is true, and does not terminate a request itself.

## Packaging and Consumers

The components are published as part of the `@flamingo-stack/openframe-frontend-core` npm artifact from OpenFrame OSS Library. The artifact version recorded for this repository is `0.0.108`. The module is therefore a library surface: changes to these prop interfaces or exported component behavior can affect downstream frontend consumers and should be treated as public API changes.

## Maintenance Notes

- Keep enrichment state externally controlled so the section remains usable with requests, jobs, polling, and streaming workflows.
- Preserve the distinction between `disabled` and `canEnrich`: the former represents an external lock or policy, while the latter represents prerequisites.
- Keep confidence formatting in the shared confidence helpers so badges and indicators remain consistent.
- Add new result-specific UI through `children` or `configSlot` before adding domain-specific props to the core section.
- Avoid placing request, provider, persistence, or validation logic in these presentational components.
- When changing labels or defaults, consider consumers that rely on the existing user-facing copy.
