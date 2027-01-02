# Ui Color Preset Swatch

## Overview

The Ui Color Preset Swatch module provides reusable React controls for selecting, previewing, and editing colors in the OpenFrame frontend. It combines named color presets with a custom color picker and a compact swatch renderer that can participate in the shared loading-state system.

The module is implemented in two UI files:

- `color-preset-select.tsx` defines the color model, preset selector, custom picker, and color-format input logic.
- `color-swatch.tsx` defines the shared square preview and its loading-state behavior.

The components are part of the published `@flamingo-stack/openframe-frontend-core` package. The module is presentation-oriented: the host owns the selected color and receives updates through callbacks.

## Responsibilities

The module has four primary responsibilities:

1. Represent named colors through the `ColorPreset` contract.
2. Present a preset menu with a visual swatch for each option.
3. Present a custom color picker that edits a hex color through a canvas, hue control, or HEX, RGB, and HSL fields.
4. Render consistent color previews and replace them with skeletons while loading data.

## Architecture Overview

The module separates selection behavior from the visual preview. `ColorPresetSelect` and `ColorPickerInput` manage interaction and conversion, while `ColorSwatch` is a small reusable view used by triggers and menu items.

```mermaid
flowchart LR
    Host["Host component"] -->|"value and callbacks"| PresetSelect["ColorPresetSelect"]
    Host -->|"value and callbacks"| PickerInput["ColorPickerInput"]
    PresetSelect -->|"renders"| Swatch["ColorSwatch"]
    PickerInput -->|"renders"| Swatch
    PresetSelect -->|"preset or custom selection"| Host
    PickerInput -->|"normalized hex color"| Host
    Swatch -->|"loading scope"| Skeleton["UnifiedSkeleton"]
```

## Component Inventory

### ColorPreset

`ColorPreset` is the data contract for a named color option:

- `key`: stable identifier used to identify the preset.
- `label`: user-facing label shown in the selector.
- `color`: color value used for the swatch and emitted on selection.

The file exports `TICKET_STATUS_COLOR_PRESETS`, a readonly palette containing twelve ticket-status colors: green, lime, teal, sky, periwinkle, lavender, yellow, sand, peach, red, pink, and neutral.

The module also exports `CUSTOM_PRESET_KEY`, whose value is `custom`, and `DEFAULT_CUSTOM_STATUS_COLOR`, whose value is `#888888`. The default custom color is used only for the Custom menu icon when the current value is a named preset.

### ColorPresetSelect

`ColorPresetSelect` is a menu-backed selector for named colors and a custom option. Its public props are represented by `ColorPresetSelectProps`:

- `value`: current color value.
- `presetKey`: optional key for the selected named preset.
- `onChange`: callback receiving `{ color, preset }`.
- `presets`: optional readonly replacement palette, defaulting to `TICKET_STATUS_COLOR_PRESETS`.
- `disabled`: disables the trigger.
- `className`: additional trigger classes.

The selector resolves a preset by `presetKey`. If no matching preset exists, it treats the selection as custom, displays the current `value`, and labels the trigger `Custom`. Selecting a named preset emits both its color and key. Selecting Custom emits the current color with `preset` left undefined.

The trigger uses `InputTrigger`, includes a `ColorSwatch`, and uses a rotating chevron to communicate whether the menu is open. The menu is rendered through `ActionsMenuDropdown`, so menu grouping, alignment, and interaction remain consistent with the rest of the UI library.

### ColorPickerInput

`ColorPickerInput` is the custom color editing control exported from `color-preset-select.tsx`. Its public props are:

- `value`: current color, expected to be a hex value.
- `onChange`: callback receiving the next color.
- `disabled`: disables the trigger.
- `className`: additional trigger classes.
- `loading`: optional local loading flag.

The control opens a popover containing `HexColorPicker`. It keeps the external color as the source of truth and emits changes from the picker or from committed channel input values. The format selector switches between three input modes:

- **HEX**: a text input accepts a three- or six-digit pattern after normalizing a missing `#` and lowercasing the candidate.
- **RGB**: three bounded channels use ranges from 0 through 255.
- **HSL**: hue uses 0 through 360, while saturation and lightness use 0 through 100.

The component converts all RGB and HSL edits back to hex through the color utility functions imported from `utils/ods-color-utils`. The public update contract therefore remains a single color string even though the user can edit in several formats.

### ColorSwatch

`ColorSwatch` is the shared 16 by 16 pixel square preview represented by the classes `inline-block size-4 shrink-0 rounded-sm`. Its public props are represented by `ColorSwatchProps`:

- `color`: CSS color value used as the background.
- `className`: optional additional classes.

The swatch is marked `aria-hidden` because it is decorative and the surrounding trigger supplies the accessible label. When `useLoadingScope()` reports loading, the component renders `UnifiedSkeleton` instead of applying the color. This prevents stale or incomplete color data from appearing during a loading state.

## Interaction Flows

### Preset Selection

```mermaid
sequenceDiagram
    participant User
    participant Select as "ColorPresetSelect"
    participant Menu as "ActionsMenuDropdown"
    participant Host as "Host component"

    User->>Select: Open color menu
    Select->>Menu: Render named presets and Custom
    User->>Menu: Choose named preset
    Menu->>Host: onChange with color and preset key
    Host->>Select: Render updated value and presetKey
```

### Custom Color Editing

```mermaid
flowchart TD
    Open["Open custom color popover"] --> Choose["Choose HEX, RGB, or HSL"]
    Choose --> Edit["Edit picker or channel fields"]
    Edit --> Validate{{"Valid committed value?"}}
    Validate -->|"Yes"| Convert["Convert to normalized hex"]
    Validate -->|"No"| Restore["Restore current external value"]
    Convert --> Notify["Call onChange"]
    Notify --> Host["Host updates value"]
    Host --> Render["Picker and swatch re-render"]
    Restore --> Render
```

## State and Data Contracts

### Controlled Value

Both selectors are controlled components. The host supplies the current `value`; the components do not persist the chosen color as the authoritative application state. A host should update its value in response to `onChange` so the trigger, picker, and swatches stay synchronized.

`ColorPresetSelect` can additionally receive `presetKey`. The color and preset key are intentionally separate because a custom color has a value but no named preset identity.

### Draft Input State

HEX and channel fields maintain local draft text while the user types. They commit on blur or Enter. When the external color changes, each field synchronizes its draft during rendering so picker-driven changes are reflected without displaying one frame of stale input during dragging.

Channel edits are clamped to their declared ranges. Invalid numeric input falls back to the current channel. HEX edits are accepted only when they match `HEX_PATTERN`; otherwise the draft returns to the current value.

### Loading State

`ColorPickerInput` combines its explicit `loading` prop with `useLoadingScope()`. During loading it returns an inert trigger wrapped in `LoadingWhen`, preventing the control from opening while preserving the same field shape. `ColorSwatch` independently observes the loading scope and displays `UnifiedSkeleton` in place of the color.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Open: trigger activated
    Open --> Ready: popover closed
    Ready --> Loading: loading prop or scope enabled
    Open --> Loading: loading begins
    Loading --> Ready: loading ends
    Loading --> Loading: swatch renders skeleton and trigger is inert
```

## Accessibility and Styling

- Preset and picker triggers provide explicit `aria-label` values, including the current preset label or color format.
- HEX, RGB, and HSL fields have labels such as `Hex color value`, `Red`, `Green`, `Blue`, `Hue`, `Saturation`, and `Lightness`.
- `ColorSwatch` is decorative and uses `aria-hidden`; accessible meaning comes from the trigger label and selected text.
- Disabled triggers are passed through to `InputTrigger`.
- Loading controls are marked inert and hidden from assistive technology while their loading representation is shown.
- The popover constrains the picker to a 320-pixel-wide panel and uses the shared spacing, border, card, and text design tokens.

## Dependencies and Integration Boundaries

The module composes shared frontend-core primitives rather than implementing menu, popover, input, or loading infrastructure itself:

- `react-colorful` supplies the saturation/value and hue picker.
- `ods-color-utils` supplies HEX validation and HEX, RGB, and HSL conversion helpers.
- `ActionsMenuDropdown` supplies preset and format menus.
- `InputTrigger` supplies the compact trigger presentation.
- `Input` supplies editable text and channel fields.
- `Popover` supplies the custom picker overlay.
- `LoadingWhen`, `useLoadingScope`, and `UnifiedSkeleton` supply loading behavior.
- `cn` combines conditional and caller-provided classes.

The module does not fetch data, write storage, or call a backend. Preset definitions and persistence decisions belong to the consuming feature.

## Usage Considerations

1. Pass a valid hex value to `ColorPickerInput` because the picker and conversion helpers use hex as their canonical representation.
2. Treat `onChange` as controlled state synchronization rather than an imperative setter.
3. Provide `presetKey` to `ColorPresetSelect` when the current value corresponds to a named preset. Omit it for custom values.
4. Supply a replacement `presets` array when a feature needs a palette other than the ticket-status defaults.
5. Preserve the callback shape from `ColorPresetSelect`: named selections include `preset`, while Custom deliberately leaves it undefined.
6. Keep loading scope usage consistent with the host page so swatches and picker triggers transition together.

## Module Boundaries

This module is a focused part of the larger `frontend-core` UI component library. Its three documented public contracts are `ColorPreset`, `ColorPresetSelectProps`, and `ColorSwatchProps`; `ColorPickerInputProps` is also exported by the implementation for the custom picker. Broader form state, persistence, feature-specific palettes, and server integration remain outside this module.
