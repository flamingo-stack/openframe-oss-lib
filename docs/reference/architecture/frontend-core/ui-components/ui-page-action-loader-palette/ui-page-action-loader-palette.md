# Ui Page Action Loader Palette

## Overview

The Ui Page Action Loader Palette module provides three focused UI contracts for the OpenFrame frontend:

- **Page action requirements**: applies unmet access or state requirements to action models and preserves an accessible explanation for disabled actions.
- **Page loading states**: renders full-page and compact loading surfaces with consistent OpenFrame branding and animation.
- **Palette badges**: renders data-driven badge colors through the approved OpenFrame Design System palette.

The module is intentionally small and compositional. It does not own application state, perform data fetching, decide whether a requirement is met, or define arbitrary colors. Instead, it adapts those concerns into reusable presentation primitives.

## Module Boundaries

The module contains three source files in the `openframe-frontend-core` package:

| Source file | Primary contract | Responsibility |
| --- | --- | --- |
| [`page-action-requirement.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/page-action-requirement.tsx) | `RequirableAction`, `applyActionRequirement`, `pageActionTooltipTrigger` | Applies requirement results to actions and keeps disabled-action explanations discoverable. |
| [`page-loader.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/page-loader.tsx) | `PageLoaderProps`, `PageLoader`, `CompactPageLoader` | Displays full-page or container-scoped loading feedback. |
| [`palette-badge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/palette-badge.tsx) | `PaletteBadgeProps`, `PaletteBadge` | Normalizes a data-provided palette key before delegating to `StatusBadge`. |

## Architecture Overview

The module has three independent presentation paths. The page action path depends on the shared action-requirement evaluation contract, the loader path depends on the generated OpenFrame logo and skeleton animation token, and the badge path depends on palette-key validation and the shared status badge component.

```mermaid
flowchart TD
    Consumer["Frontend consumer"]

    subgraph action_path["Page action requirement path"]
        Action["Requirable action"]
        Evaluate["Evaluate action requirement"]
        Applied["Requirement-aware action"]
        Trigger["Accessible tooltip trigger"]
        Action --> Evaluate
        Evaluate --> Applied
        Applied --> Trigger
    end

    subgraph loader_path["Page loading path"]
        LoaderProps["Page loader properties"]
        FullLoader["Full page loader"]
        CompactLoader["Compact page loader"]
        LoaderMark["Pulsing OpenFrame mark"]
        LoaderProps --> FullLoader
        LoaderProps --> CompactLoader
        FullLoader --> LoaderMark
        CompactLoader --> LoaderMark
    end

    subgraph badge_path["Palette badge path"]
        BadgeProps["Palette badge properties"]
        Validate["Validate palette key"]
        Status["Status badge"]
        BadgeProps --> Validate
        Validate --> Status
    end

    Consumer --> Action
    Consumer --> LoaderProps
    Consumer --> BadgeProps
```

## Core Functionality

### Requirement-Aware Page Actions

`RequirableAction` describes the optional fields that an action button or menu item can expose:

- `label` and `ariaLabel` identify the action.
- `disabled` preserves the action's existing disabled state.
- `tooltip` holds the explanation shown to a user.
- `requires` carries an `ActionRequirement` evaluated by the shared requirement utility.

`applyActionRequirement` is a pure transformation. It evaluates `requires` with `unmetRequirement` and returns:

- the original action when no requirement exists or the requirement is satisfied;
- a shallow copy with `disabled: true` and `tooltip` set to the unmet requirement's reason when the requirement is not satisfied.

The generic signature preserves the concrete action type. Consumers can therefore pass an extended action object and receive the same shape back while gaining the requirement behavior.

```typescript
const action = applyActionRequirement({
  label: 'Deploy agent',
  requires: deploymentRequirement,
  onClick: deployAgent,
});
```

The helper does not mutate the input and does not remove an existing tooltip when the requirement is met. This makes it suitable for building action arrays before rendering them.

### Accessible Tooltip Triggering

`pageActionTooltipTrigger` solves a browser interaction problem: a disabled button generally cannot receive pointer or keyboard focus, so attaching the requirement explanation directly to that button would make the explanation unreachable.

Its behavior is:

1. Evaluate the action requirement.
2. Return the supplied `button` node unchanged when the requirement is met or absent.
3. Otherwise, wrap the button in a focusable `span` with `role="group"`.
4. Use `ariaLabel` first, falling back to `label`, to identify the action group.
5. Apply `inline-flex`, and optionally `flex-1`, to preserve the expected layout.

The wrapper becomes the tooltip trigger and tab stop while the nested button remains disabled. This allows assistive technology users to reach the action name and discover why the action is unavailable.

```mermaid
flowchart TD
    Start["Receive action and button"] --> Check{{"Requirement unmet?"}}
    Check -->|"No"| Direct["Return button"]
    Check -->|"Yes"| Wrap["Create focusable group wrapper"]
    Wrap --> Label["Set accessible action label"]
    Label --> Result["Return wrapper containing disabled button"]
```

### Full-Page and Compact Loading

`PageLoaderProps` defines the common loader API:

| Property | Type | Default | Purpose |
| --- | --- | --- | --- |
| `title` | `string` | `Loading` | Primary loading message. |
| `description` | `string` | `Getting your data ready` for `PageLoader` | Secondary loading context. |
| `className` | `string` | None | Additional classes for the outer container. |
| `showIcon` | `boolean` | `true` | Shows or hides the animated OpenFrame mark. |

`PageLoader` is intended for states that occupy the viewport. Its outer container uses a minimum screen height, full width, centered content, and the OpenFrame background token. The title and description are centered beneath the optional mark.

`CompactPageLoader` uses the same content hierarchy but omits viewport sizing and uses container padding. It is appropriate for a panel, card, or a section whose loading state should not take over the entire screen. Its description is optional and is rendered only when supplied.

Both components share the private `LoaderMark` implementation. The mark combines the generated OpenFrame logo with the `LIVE_PULSE_CLASS` animation and uses design-system text colors rather than hard-coded color values.

```mermaid
flowchart LR
    Props["PageLoaderProps"] --> Full["PageLoader"]
    Props --> Compact["CompactPageLoader"]
    Full --> Mark["LoaderMark"]
    Compact --> Mark
    Mark --> Logo["Generated OpenFrame logo"]
    Mark --> Pulse["Live pulse animation"]
```

### Palette-Constrained Badges

`PaletteBadgeProps` represents a badge whose color arrives as data, such as a department or category color:

- `text` is the displayed badge content.
- `color` is an optional palette key or unknown value.
- `className` adds consumer styling.
- `variant` selects a `StatusBadge` size or presentation variant and defaults to `button`.

`PaletteBadge` calls `isBadgePaletteKey` before passing a color to `StatusBadge`. A valid key is forwarded as `colorScheme`; an unknown, missing, or hexadecimal value becomes the standard `default` scheme. This prevents arbitrary data from bypassing the OpenFrame Design System palette.

The component delegates rendering to `StatusBadge`, so badge sizing, casing, weight, height, and palette token usage remain consistent with other status badges.

```mermaid
flowchart TD
    Input["PaletteBadge properties"] --> KeyCheck{{"Recognized palette key?"}}
    KeyCheck -->|"Yes"| Approved["Use supplied palette key"]
    KeyCheck -->|"No"| Fallback["Use default palette scheme"]
    Approved --> Badge["Render StatusBadge"]
    Fallback --> Badge
```

## Component Interaction Model

The three paths share a presentation philosophy but do not share runtime state:

- Requirement handling is evaluated at action preparation and again at tooltip-trigger preparation. This keeps the disabled state and the explanation aligned at render time.
- Loading components consume display properties only. They do not fetch data or track progress.
- Palette badges sanitize the color input at the component boundary and delegate visual rendering to the common badge primitive.

```mermaid
sequenceDiagram
    participant Consumer as "UI consumer"
    participant Requirement as "Action requirement helper"
    participant Loader as "Page loader"
    participant Palette as "Palette badge"
    participant Shared as "Shared UI primitives"

    Consumer->>Requirement: Prepare action
    Requirement->>Requirement: Evaluate requirement
    Requirement-->>Consumer: Action with disabled state and reason
    Consumer->>Loader: Render loading properties
    Loader->>Shared: Render logo and pulse styling
    Consumer->>Palette: Render text and data color
    Palette->>Palette: Validate palette key
    Palette->>Shared: Render StatusBadge with safe scheme
```

## Usage Guidance

### Choosing a Loader

Use `PageLoader` when the loading state replaces or blocks the full application view. Use `CompactPageLoader` when the loading state belongs inside an existing layout. Keep the title specific to the operation when the default loading copy does not provide enough context.

### Preparing Actions

Apply `applyActionRequirement` before passing actions to buttons, menus, or action registries. Then pass the rendered button through `pageActionTooltipTrigger` when the requirement reason should be available for disabled actions. Provide `ariaLabel` for actions whose visible label is abbreviated or icon-only.

### Handling Badge Colors

Treat `color` as untrusted presentation data. Pass the data value to `PaletteBadge` rather than mapping it to CSS or supplying a raw hexadecimal color. The component's fallback behavior ensures that unknown values remain visually valid and within the approved palette.

## Accessibility and Design-System Considerations

- Disabled required actions retain a discoverable explanation through a focusable group wrapper.
- The wrapper's accessible name identifies which action the requirement describes.
- Loader copy is rendered as text and remains available when the icon is hidden.
- The loader mark uses the generated OpenFrame logo and shared animation styling for brand consistency.
- Badge colors are restricted to recognized palette keys and fall back safely instead of accepting arbitrary colors.
- Styling is composed with `cn`, allowing consumers to add classes without replacing the component's baseline layout.

## Extension and Maintenance Notes

- Keep requirement evaluation in the shared `ActionRequirement` utilities. `applyActionRequirement` should remain a presentation adapter rather than becoming an authorization engine.
- Preserve the wrapper behavior in `pageActionTooltipTrigger`; moving the tooltip trigger back to a disabled button would regress keyboard and assistive technology access.
- Add loader variants by reusing `LoaderMark` so all loading surfaces retain the same visual language.
- Extend badge colors by updating the approved badge-palette contract, not by allowing arbitrary values in `PaletteBadge`.
- When changing the action shape, retain the generic return type of `applyActionRequirement` so downstream action-specific fields remain available.

## Source Reference

The implementation is part of the published `@flamingo-stack/openframe-frontend-core` artifact. The corresponding source files are:

- [`page-action-requirement.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/page-action-requirement.tsx)
- [`page-loader.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/page-loader.tsx)
- [`palette-badge.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/palette-badge.tsx)
