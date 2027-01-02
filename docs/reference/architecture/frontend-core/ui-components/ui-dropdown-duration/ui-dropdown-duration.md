# Ui Dropdown Duration

The Ui Dropdown Duration module contains two reusable TypeScript and React UI primitives from the `@flamingo-stack/openframe-frontend-core` package:

- `DropdownButton`, a labeled action trigger with an attached alternatives menu.
- `DurationInput`, a segmented `HH:MM:SS` editor with keyboard navigation and bounded values.

Together, these components support compact action selection and reliable duration entry in OpenFrame frontend surfaces. The module is part of the published `@flamingo-stack/openframe-frontend-core` artifact, currently listed at version `0.0.108` in this repository's ecosystem metadata.

## Architecture Overview

The module is intentionally small and focused. `DropdownButton` composes existing button and menu primitives, while `DurationInput` owns the interaction model for three numeric time segments and exposes a normalized string value to its parent.

```mermaid
flowchart LR
    Consumer["Feature or form consumer"]
    Dropdown["DropdownButton"]
    Duration["DurationInput"]
    Button["Button primitive"]
    Menu["ActionsMenuDropdown"]
    Icon["Chevron02DownIcon"]
    State["Local segment and open state"]
    Callback["onChange callbacks"]

    Consumer --> Dropdown
    Consumer --> Duration
    Dropdown --> Button
    Dropdown --> Menu
    Dropdown --> Icon
    Duration --> State
    Duration --> Callback
    Menu --> Button
```

## Component Responsibilities

| Component | Responsibility | Main boundary |
| --- | --- | --- |
| `DropdownButton` | Presents a primary label and a menu of alternative actions, with optional split primary action behavior. | Receives menu items and trigger state, then delegates menu behavior to `ActionsMenuDropdown`. |
| `DurationInput` | Edits and emits a bounded duration in `HH:MM:SS` form. | Receives a string value and emits normalized values through `onChange`. |

## Dropdown Button

Source: `openframe-frontend-core/src/components/ui/dropdown-button.tsx`

### Purpose

`DropdownButton` standardizes a multi-action button surface. It keeps the label, chevron, trigger styling, menu placement, loading state, disabled state, and focus behavior in one component so different product surfaces do not implement divergent dropdown controls.

It supports two interaction modes:

1. **Menu-only mode**: the whole trigger opens the alternatives menu.
2. **Primary-action mode**: the label performs its own action and the chevron opens the alternatives menu.

### Public Types

#### `DropdownButtonAction`

`DropdownButtonAction` describes the optional action attached to the label portion of the control:

- `href` navigates to a destination.
- `download` marks the destination as a download and can carry a string download name.
- `openInNewTab` requests a new browsing context.
- `onClick` handles a button or anchor click.

When this object is provided, the component renders two adjacent button targets inside one accessible group.

#### `DropdownButtonProps`

The main configuration areas are:

- **Content**: `label`, optional `icon`, and optional `ariaLabel`.
- **Menu data**: either flat `items` or grouped `groups`. Grouped data takes precedence.
- **Primary action**: optional `action` for the label half.
- **Presentation**: `variant`, `size`, `fullWidth`, and `className`.
- **State**: `loading` and `disabled`.
- **Placement**: `align` defaults to `end`, and `side` defaults to `bottom`.
- **Accessibility**: `menuAriaLabel` defaults to `More options`, and the label is used as a fallback accessible name when it is a string.
- **Focus management**: `onCloseAutoFocus` is forwarded to the dropdown content, which allows modal-opening menu actions to prevent focus from returning to the trigger after the menu closes.

### Trigger Modes

```mermaid
flowchart TD
    Start["Render DropdownButton"] --> HasAction{{"Primary action configured?"}}
    HasAction -->|"Yes"| Split["Render label Button and chevron menu trigger"]
    HasAction -->|"No"| HasVariant{{"Button variant configured?"}}
    HasVariant -->|"Yes"| Standard["Render standard Button with right chevron"]
    HasVariant -->|"No"| Seam["Render outline Button with split chevron slot"]
    Split --> Menu["Open ActionsMenuDropdown from chevron"]
    Standard --> Menu
    Seam --> Menu
```

#### Primary-Action Mode

When `action` is present:

- The label is rendered through `Button` and receives the action's navigation and click properties.
- The adjacent chevron is a separate `Button` supplied as the custom trigger for `ActionsMenuDropdown`.
- The two buttons are joined with `attach="start"` and `attach="end"` styling.
- The chevron rotates while the menu is open.
- `fullWidth` allows the label half to expand while keeping the chevron flush to the trailing edge.

#### Menu-Only Mode

Without `action`, the component uses one trigger:

- With `variant`, it renders a standard `Button` with the chevron in the right-icon slot.
- Without `variant`, it uses the outline button's split-icon slot to create the default seam appearance.
- In both cases, `ActionsMenuDropdown` owns the menu content and item selection behavior.

### State and Interaction Behavior

`DropdownButton` stores whether the menu is open in local React state. The `handleOpenChange` callback blocks attempts to open the menu while `disabled` or `loading` is true, but still permits an already-open menu to close through Escape or outside interaction.

If the trigger becomes disabled or loading while open, the component closes the menu during rendering. This prevents a menu from remaining attached to a control that can no longer be used.

Menu item selection closes the menu according to `ActionsMenuDropdown` defaults. Individual menu items may opt out through their own `closeOnSelect` configuration.

### Integration Notes

- Pass `groups` when separators or multiple menu groups are needed; otherwise pass `items`.
- Use `onCloseAutoFocus` with `event.preventDefault()` when a menu action opens a modal and the modal must retain focus.
- Prefer `fullWidth` over a width-only class when the trigger must fill its container. The component can then allocate the extra width to the label portion correctly.
- Use `variant` when the dropdown belongs beside ordinary buttons and should match their visual treatment.

## Duration Input

Source: `openframe-frontend-core/src/components/ui/duration-input.tsx`

### Purpose

`DurationInput` provides a three-field editor for durations represented as `HH:MM:SS`. Each unit is independently focusable, and the component constrains hours to `0–99` and minutes and seconds to `0–59`.

The component exposes a controlled-value boundary through `value` and `onChange`, while retaining local segment state to support immediate editing and focus transitions.

### Public Contract

`DurationInputProps` contains:

- `value`: the duration string supplied by the parent.
- `onChange`: called with the composed `HH:MM:SS` value after an edit.
- `invalid`: applies error styling to the container and focus border.
- `className`: adds consumer styling to the outer field.

The input renders accessible labels for each segment: `Hours`, `Minutes`, and `Seconds`.

### Value Model

Internally, the component represents the value as a three-element tuple:

```text
Segments = [hours, minutes, seconds]
External value = HH:MM:SS
```

The parser splits on colons and supplies `00` for missing positions. The composer pads each segment to two characters and joins the segments with colons. This means parent consumers receive a stable three-part representation after each committed edit.

When the parent changes `value` externally, such as during form reset or edit pre-fill, the component synchronizes its local segments without using an effect. The synchronization is edge-triggered so an in-progress edit is not repeatedly overwritten by a caller that has not yet adopted the emitted value.

### Input and Keyboard Flow

```mermaid
flowchart TD
    Focus["Focus a duration segment"] --> Select["Select current segment"]
    Select --> Type["Type numeric characters"]
    Type --> Digits{{"Two valid digits or high leading digit?"}}
    Digits -->|"Yes"| Commit["Clamp, compose, and emit value"]
    Digits -->|"No"| Update["Update current segment and emit value"]
    Commit --> Advance["Move to next segment when applicable"]
    Update --> Continue["Keep focus in current segment"]
    Focus --> Arrow["Press arrow, colon, or Backspace"]
    Arrow --> Navigate["Increment, decrement, or move between segments"]
    Navigate --> Commit
    Blur["Blur a segment"] --> Pad["Pad segment to two characters"]
```

#### Typing

- Non-digit characters are removed.
- Input is limited to the last two digits.
- Two-digit values are clamped to the segment maximum.
- A one-digit minute or second greater than `5` commits immediately and advances because it cannot begin a valid two-digit value.
- Completing a two-digit segment advances focus to the next segment when one exists.

#### Arrow Keys

- `ArrowUp` increments the focused segment.
- `ArrowDown` decrements the focused segment.
- Increment and decrement wrap within the segment range.
- The edited segment is selected again on the next animation frame.

#### Navigation Keys

- `ArrowLeft` moves to the previous segment at the start of the current field.
- `ArrowRight` moves to the next segment at the end of the current field.
- `Backspace` on an empty segment moves to the previous segment.
- `:` moves to the next segment.
- Focusing a segment selects its complete current value.

#### Blur and Container Focus

On blur, the current segment is padded to two characters for consistent display. Clicking empty space in the outer field focuses and selects the hours segment, preserving a simple left-to-right entry flow.

### Validation and Styling

The component prevents invalid minute and second ranges through clamping and bounded arrow-key arithmetic. The `invalid` prop does not change parsing behavior; it adds error-border styling so validation ownership remains with the parent form.

The outer field provides:

- Numeric input mode for mobile keyboards.
- A monospace, tabular-number presentation for aligned segments.
- A visible colon separator between units.
- Focus-within accent styling.
- Error styling when `invalid` is true.

## Component Interaction and Data Flow

The two components do not directly depend on one another. They share the same UI package and follow a common design principle: keep interaction state local while exposing small, predictable props and callbacks to consumers.

```mermaid
sequenceDiagram
    participant Consumer as "Feature consumer"
    participant Dropdown as "DropdownButton"
    participant Menu as "ActionsMenuDropdown"
    participant Duration as "DurationInput"

    Consumer->>Dropdown: Provide label, items, and state
    Consumer->>Duration: Provide value and onChange
    Dropdown->>Menu: Open with groups and placement
    Menu-->>Dropdown: Report open or close state
    Menu-->>Consumer: Invoke selected action
    Duration-->>Consumer: Emit composed HH:MM:SS value
    Consumer->>Duration: Update value after form state changes
```

## Usage Considerations

- Treat `DropdownButton` as a composition boundary rather than recreating a button-plus-menu pair in feature code.
- Keep menu item definitions close to the feature that owns their actions, and use grouped items when visual separators communicate action categories.
- Treat `DurationInput` values as strings at the component boundary. Convert to seconds or another domain representation in the consuming form or service layer.
- Validate business-specific duration rules outside the component. The component guarantees segment ranges, but it does not decide whether a duration is required, whether zero is allowed, or whether a maximum overall duration applies.
- Preserve the `HH:MM:SS` contract when initializing or resetting the field so external synchronization remains predictable.

## Package and Repository Context

These components are exported as part of the OpenFrame frontend core library published by this repository. The ecosystem metadata identifies the package as `@flamingo-stack/openframe-frontend-core` and lists the repository's published version as `0.0.108`.

The implementation files are:

- `openframe-frontend-core/src/components/ui/dropdown-button.tsx`
- `openframe-frontend-core/src/components/ui/duration-input.tsx`

No backend service, persistence layer, or network request is implemented by this module. Consumers provide the menu actions, own form state, and decide how selected actions or emitted durations are applied.