# Features Ai Enrich

The Features Ai Enrich module provides reusable React components for exposing AI-assisted enrichment workflows in OpenFrame interfaces. It supplies the action controls, field-readiness cues, processing feedback, confidence presentation, and warning display needed to embed enrichment into forms and content editors.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. Its components are client-side components and are designed to be composed by a host application that owns the enrichment request, result data, cancellation behavior, and form state.

## Purpose and Scope

Features Ai Enrich deliberately separates presentation from enrichment execution:

- The host owns the `onEnrich` callback and decides how data is sent to an AI service.
- The host supplies lifecycle state such as `idle`, `loading`, `success`, or `error`.
- The host supplies confidence values and warnings returned by the enrichment workflow.
- The module renders consistent OpenFrame styling, accessibility-oriented labels, loading states, and result affordances.
- Required-field metadata lets a form explain why enrichment is unavailable without embedding form-specific validation logic in the component.

The module does not implement an AI provider, networking, persistence, prompt construction, or result merging. It is a UI contract for those capabilities.

## Architecture Overview

The module is a small presentation layer composed around one primary card and several focused primitives.

```mermaid
flowchart TD
    HostForm["Host form or editor"] --> EnrichSection["AIEnrichSection"]
    HostForm --> EnrichButton["AIEnrichButton"]
    EnrichSection --> EnrichButton
    EnrichSection --> Warnings["AIWarningsSection"]
    EnrichSection --> StatusContent["Status and result content"]
    HostForm --> RequiredBadge["AIRequiredBadge"]
    HostForm --> StatusIndicator["AIStatusIndicator"]
    HostForm --> ConfidenceBadge["ConfidenceBadge"]
    EnrichButton --> ButtonPrimitive["UI Button"]
    EnrichSection --> FormPrimitives["Label, Textarea, Badge, Button"]
    StatusIndicator --> ConfidenceHelpers["Confidence helpers"]
    ConfidenceBadge --> ConfidenceHelpers
```

## Component Inventory

| Component | Responsibility | Primary inputs |
| --- | --- | --- |
| `AIEnrichSection` | Composes the enrichment card, action, lifecycle states, settings, required-field feedback, warnings, and result content. | `onEnrich`, `status`, `loading`, `canEnrich`, `warnings`, `overallConfidence` |
| `AIEnrichButton` | Provides a standalone enrichment action with mapped size and visual variants. | `onClick`, `disabled`, `loading`, `label`, `variant`, `size` |
| `AIRequiredBadge` | Marks a field as required for AI enrichment. | `size`, `className` |
| `AIStatusIndicator` | Shows readiness, processing, success, or failure with optional confidence. | `status`, `confidence`, `message`, `showConfidence` |
| `AIWarningsSection` | Displays non-empty enrichment warnings in a warning panel. | `warnings`, `title`, `className` |
| `ConfidenceBadge` | Displays a confidence level and/or percentage using shared confidence semantics. | `confidence`, `showLabel`, `showPercentage`, `size` |

## Enrichment Lifecycle

`AIEnrichSection` accepts independent `loading`, `canEnrich`, `disabled`, and `status` values. This allows a host to distinguish form readiness from request execution and result state.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Loading: onEnrich
    Loading --> Success: result accepted
    Loading --> Error: request failed
    Loading --> Idle: cancelled or reset
    Success --> Idle: clear results
    Error --> Idle: clear results
    Success --> Loading: enrich again
    Error --> Loading: retry
```

### Readiness and Required Fields

The section computes `shouldDisable` as `disabled || !canEnrich`. When disabled and not loading, it renders `disabledMessage` and a pill for every `AIRequiredField` whose `isFilled` value is false. This keeps the component generic: the caller supplies field keys and display labels, while the section only presents the missing-field explanation.

`AIRequiredBadge` is an independent inline marker. It is useful beside labels in the surrounding form, while `AIRequiredField` is intended for the section-level readiness summary.

### Loading and Cancellation

When `loading` is true:

- `AIEnrichButton` disables itself and delegates the visual spinner to the shared button primitive.
- The section can show `statusMessage` in a loading panel.
- Optional custom instructions are disabled.
- An optional cancel button appears only when `showCancel`, `onCancel`, and `loading` are all present.
- `isCancelling` changes the cancel action to a spinner and `Cancelling...` label.

Cancellation is presentation-only. The host must abort or otherwise stop its request and then update the supplied state.

### Results, Confidence, and Warnings

A result panel is rendered when `status` is `success` or `error`. Success uses the OpenFrame success color and can show `overallConfidence`; errors use the error color. The section renders `AIWarningsSection` when the supplied warning list is non-empty and renders caller-provided `children` for domain-specific result content, such as created tags or generated fields.

`AIStatusIndicator` is useful outside the main card when a compact status summary is needed. For successful states, its icon, message, and confidence pill use the confidence helper functions when a confidence value is available.

## Detailed Component Behavior

### AIEnrichButton

`AIEnrichButton` is the lowest-level action component in this module. It accepts an `onClick` callback and maps module-facing values to the shared button API:

- `sm` maps to the legacy small button size.
- `md` and `lg` map to the default button size.
- `primary` maps to the accent button variant.
- `secondary` and `outline` map to the outline button variant.
- `loading` disables the button in addition to any caller-provided `disabled` value.
- The sparkles icon is shown only when the button is not loading.
- `label` defaults to `AI Enrich`, and `loadingLabel` defaults to `Enriching...`.

The `className` is merged with the module's default spacing through the shared `cn` utility.

### AIEnrichSection

`AIEnrichSection` is the orchestration component. Its `configSlot` is rendered after the title and description, making it suitable for feature-specific settings such as clip aspect ratio or highlight duration. `showCustomInstructions` adds a controlled textarea with configurable label, placeholder, helper text, and maximum length. The parent remains the source of truth through `customInstructions` and `onCustomInstructionsChange`.

The section also supports:

- Compact and default layout variants.
- Custom title, description, icon, and action labels.
- A clear-results action through `onClear` and `showClearButton`.
- Arbitrary result content through `children`.
- Optional overall confidence on successful results.
- A full-width action layout suitable for card-based forms.

The click handler currently logs diagnostic state before invoking `onEnrich`. Consumers should treat `onEnrich` as the actual integration boundary and should not rely on those console messages as an API.

### AIRequiredBadge

`AIRequiredBadge` is a presentational inline badge using the OpenFrame cyan palette and sparkles icon. The `sm` variant uses a smaller icon and tighter padding; `md` increases both. It does not validate or inspect a field and therefore can be rendered wherever the host determines that enrichment requires a value.

### AIStatusIndicator

`AIStatusIndicator` maps four statuses to labels and visual treatments:

| Status | Default label | Visual meaning |
| --- | --- | --- |
| `idle` | `Ready` | Enrichment can be initiated or is awaiting input. |
| `loading` | `Processing...` | Work is in progress; the icon receives the live pulse class. |
| `success` | `Enriched` | Enrichment completed successfully. |
| `error` | `Failed` | Enrichment did not complete successfully. |

A supplied `message` overrides the default label. Confidence text is shown only when `showConfidence` is true, a confidence value exists, and the status is `success`.

### ConfidenceBadge

`ConfidenceBadge` normalizes confidence display through shared helper functions. It returns no markup when the confidence level is `none`, which makes it safe to render conditionally without a separate guard. Otherwise it can display:

- A semantic confidence label.
- A percentage value.
- Small, medium, or large spacing and typography.
- Shared border, text, and background classes based on the confidence value.

### AIWarningsSection

`AIWarningsSection` returns nothing for an empty or missing warning list. For non-empty input it renders a titled warning panel with a list item for each warning. The default title is `AI Warnings`, and callers can override it for a more specific workflow.

## Data and Control Flow

```mermaid
sequenceDiagram
    participant Host as "Host form"
    participant Section as "AIEnrichSection"
    participant Service as "AI enrichment service"
    participant UI as "Result primitives"

    Host->>Section: Provide form state and callbacks
    Host->>Section: Set canEnrich and requiredFields
    Section-->>Host: Render action or missing-field guidance
    Host->>Section: User activates enrichment
    Section->>Host: Invoke onEnrich
    Host->>Section: Set loading and statusMessage
    Host->>Service: Submit enrichment request
    Service-->>Host: Return content, confidence, and warnings
    Host->>Section: Set success or error state
    Section->>UI: Render status, confidence, warnings, and children
    Host->>Section: Invoke clear or cancel when requested
```

## Integration Guidance

A typical host should follow this sequence:

1. Build `AIRequiredField` values from the host form state.
2. Set `canEnrich` only when the request has enough information to run.
3. Set `loading` before starting asynchronous work.
4. Update `statusMessage` while processing when progress text is useful.
5. On success, pass `status="success"`, any `overallConfidence`, warnings, and generated result content through `children`.
6. On failure, pass `status="error"` and an actionable `statusMessage`.
7. Implement `onClear` to remove or reset generated results.
8. If cancellation is supported, implement `onCancel` and synchronize `isCancelling` with the request lifecycle.

The components do not impose a transport format, so the host can use an HTTP request, a server action, a streaming operation, or another application-specific integration.

## Styling and Shared Dependencies

The module builds on shared frontend-core primitives and utilities:

- `cn` merges conditional class names.
- `Button`, `Badge`, `Label`, and `Textarea` provide shared controls and form styling.
- `SparklesIcon` supplies the enrichment affordance.
- `confidence-helpers` centralizes confidence level, label, border, text, and background semantics.
- `LIVE_PULSE_CLASS` gives loading indicators a consistent animated treatment.
- OpenFrame design tokens such as `ods-success`, `ods-error`, `ods-warning`, `ods-accent`, and `ods-flamingo-cyan` provide state colors.

Because the components use these shared dependencies, consumers should prefer the module's props and shared design tokens over replacing internal classes from the host application.

## Accessibility and Interaction Notes

- The primary action is an actual button with `type="button"`, so it does not submit an enclosing form accidentally.
- Loading and disabled states prevent duplicate enrichment actions.
- The custom-instructions textarea has a stable `id` and is paired with a `Label`.
- Status and warning text remain visible in the document flow rather than relying only on color or animation.
- The host should provide meaningful labels and status messages for the specific enrichment workflow.
- If the host renders generated content through `children`, it remains responsible for keyboard behavior, focus management, and any result-specific announcements.

## Source Files

The implementation is distributed across the following verified files in the OpenFrame frontend core source tree:

- [`AIEnrichButton.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ai-enrich/AIEnrichButton.tsx)
- [`AIEnrichSection.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ai-enrich/AIEnrichSection.tsx)
- [`AIRequiredBadge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ai-enrich/AIRequiredBadge.tsx)
- [`AIStatusIndicator.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ai-enrich/AIStatusIndicator.tsx)
- [`AIWarningsSection.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ai-enrich/AIWarningsSection.tsx)
- [`ConfidenceBadge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ai-enrich/ConfidenceBadge.tsx)

## Public Type Contracts

The module exports the following public prop and data contracts:

- `AIEnrichButtonProps`
- `AIEnrichSectionProps`
- `AIRequiredField`
- `ConfidenceField`
- `AIRequiredBadgeProps`
- `AIStatusIndicatorProps`
- `AIWarningsSectionProps`
- `ConfidenceBadgeProps`

`AIStatus` is also exported by the status indicator implementation as the shared four-state status union.
