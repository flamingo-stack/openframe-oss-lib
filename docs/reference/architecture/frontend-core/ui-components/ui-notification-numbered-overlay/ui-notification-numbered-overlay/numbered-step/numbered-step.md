# Numbered Step

Numbered Step provides a consistent visual head for a counted sequence. It combines a circular step number with a title and optional description, supports current-step accenting, and can render a loading skeleton while preserving the step's numeric position. The implementation is located at `openframe-frontend-core/src/components/ui/numbered-step.tsx`.

## Public Contracts

### Step Number Props

`StepNumberProps` contains:

- `number`: the one-based number displayed in the ring.
- `current`: whether the step is active. The default is `false`.
- `accent`: an optional CSS color used for the current ring and number.
- `className`: optional additional classes.

### Numbered Step Props

`NumberedStepProps` extends `StepNumberProps` with:

- `title`: the step title.
- `description`: optional supporting text.
- `titleAs`: the title element, restricted to `h3`, `h4`, or `p`, with `h3` as the default.
- `loading`: either `false` or a loading configuration. `true` shows both title and description skeletons; an object controls whether the description skeleton is present.

## Visual States

At rest, the ring and number use secondary text styling and the title uses primary text styling. A current step changes the ring and title to the platform accent or the supplied custom accent. Its description becomes primary text while non-current descriptions remain secondary.

```mermaid
flowchart LR
    Number["Step Number"] --> Current["Current Accent State"]
    Number --> Rest["Resting Secondary State"]
    Current --> Title["Title and Description"]
    Rest --> Title
    Loading["Loading Configuration"] --> Skeleton["Number Plus Text Skeletons"]
```

## Layout

The component uses two shared class constants:

- `STEP_CLASS` creates an aligned row with a small spacing-system gap.
- `STEP_TEXT_CLASS` creates a minimum-width text column with a smaller vertical gap.

`StepNumber` is a non-growing six-by-six circular element. The title and description column can shrink within its parent, which helps the component remain usable in narrow layouts.

## Loading Behavior

Loading does not replace the number. `NumberedStepSkeleton` renders the real `StepNumber` and replaces textual content with `TextLineSkeleton` bars. The title skeleton uses the `h3` type and half-width styling. When requested, the description skeleton uses the `h4` type and three-quarter-width styling.

The loading flag is passed by the host because the component is designed to remain server-renderable and does not read a loading scope itself. This keeps loading ownership explicit at the integration boundary.

## Accessibility and Semantics

The host selects the title element through `titleAs`, allowing the same visual component to fit an existing document outline. The skeleton wrapper is marked `aria-hidden` because it is a visual loading treatment, while the step number remains available as the stable positional cue.

## Integration Notes

Use one-based numbers and keep numbering stable while data loads. Use `current` to identify the step being presented now. Supply `accent` when the host has a tenant, agent, or brand color; otherwise rely on the platform accent token. Pass `description` only when supporting text adds value, and set the loading description option to match the eventual loaded content.