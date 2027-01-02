# Ui Autocomplete

The Ui Autocomplete module provides a reusable React autocomplete control for the OpenFrame frontend. It supports single selection, multiple selection, local filtering, server-backed search, free-form values, creatable options, loading states, validation, keyboard navigation, and responsive tag presentation.

The implementation is published as part of the `@flamingo-stack/openframe-frontend-core` package. Its source is [`autocomplete.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/autocomplete.tsx).

## Purpose and Scope

Ui Autocomplete combines a text input, a popover listbox, and optional selected-value tags into one controlled form field. It is intended for entity pickers and searchable selection fields where a plain select is insufficient.

The component is deliberately generic over the option value type. An option can carry a display label, a typed value, an icon, and a secondary description. Consumers control the selected value and receive selection changes through `onChange`.

## Architecture Overview

The module is implemented by `Autocomplete`, a ref-forwarding component backed by `AutocompleteInner`. The implementation normalizes single and multiple selection into one internal path, then delegates presentation and supporting behavior to shared frontend primitives.

```mermaid
flowchart TD
    Consumer["Consumer Form"] --> Autocomplete["Autocomplete"]
    Autocomplete --> FieldWrapper["Field Wrapper"]
    Autocomplete --> Anchor["Input Anchor"]
    Autocomplete --> Popover["Radix Popover"]
    Popover --> ScrollArea["Radix Scroll Area"]
    ScrollArea --> OptionList["Option Listbox"]
    Autocomplete --> Selection["Selected Value Resolution"]
    Selection --> Options["Options and Selected Options"]
    Autocomplete --> Search["Local or Server Search"]
    Autocomplete --> Tags["Multiple-Selection Tags"]
    Tags --> HiddenPopup["Hidden Tags Popup"]
    Autocomplete --> Loading["Loading and Skeleton States"]
```

### Main Responsibilities

- **Value management:** Supports `T | null` for single selection and `T[]` for multiple selection.
- **Input management:** Supports controlled and uncontrolled input text through `inputValue` and internal state.
- **Option presentation:** Renders default rows or caller-defined content through `renderOption`.
- **Search:** Filters locally by default or reports raw queries through `onSearchChange` for server search.
- **Selection recovery:** Preserves labels and icons for selected values that are absent from the current server response.
- **Layout:** Uses a Radix popover anchored to the field and adapts its list position to viewport and keyboard collision constraints.
- **Form integration:** Uses `FieldWrapper`, field control props, invalid markers, labels, and error rendering.

## Public Types

### `AutocompleteOption<T>`

`AutocompleteOption<T>` describes one selectable entry.

| Property | Type | Description |
| --- | --- | --- |
| `label` | `string` | Primary text displayed in the option row and, for single selection, in the closed field. |
| `value` | `T` | Application-defined identity used by `value` and `onChange`. |
| `icon` | `ReactNode` | Optional leading glyph, image, flag, logo, or avatar. The selected option icon can also become the single-select start adornment. |
| `description` | `ReactNode` | Optional secondary content. Strings are truncated with secondary styling; nodes are rendered as supplied. |

### `AutocompleteSingleProps<T>`

Single-select mode is selected when `multiple` is omitted or `false`.

| Property | Type | Description |
| --- | --- | --- |
| `multiple` | `false` | Selects single mode. |
| `value` | `T \| null` | Current selected value. |
| `onChange` | `(value: T \| null) => void` | Receives the selected value or `null` when cleared. |

### `AutocompleteMultipleProps<T>`

Multiple-select mode is selected with `multiple: true`.

| Property | Type | Description |
| --- | --- | --- |
| `multiple` | `true` | Enables multiple selection. |
| `value` | `T[]` | Current selected values. |
| `onChange` | `(value: T[]) => void` | Receives the complete updated selection. |
| `closeOnSelect` | `boolean` | Closes the list after a pick when enabled. Multiple mode otherwise remains open. |
| `maxItems` | `number` | Prevents adding values after the limit is reached. |
| `renderTag` | `(option) => ReactNode` | Customizes tag content. |
| `limitTags` | `number \| 'auto'` | Controls visible tags. The default is automatic width-based calculation. |
| `getLimitTagsText` | `(more: number) => ReactNode` | Customizes the overflow chip content. |
| `wrapTags` | `boolean` | Shows all tags on wrapped lines instead of collapsing overflow into a count. |

### `AutocompleteInputChangeReason`

Input callbacks identify why the text changed:

- `input`: the user typed a query.
- `reset`: the component reset the query after selection, closing, opening, or Escape.
- `clear`: the clear button removed the current selection and query.

## Base Configuration

Both selection modes share the following configuration.

| Property | Type | Behavior |
| --- | --- | --- |
| `options` | `AutocompleteOption<T>[]` | Available options. |
| `placeholder` | `string` | Placeholder text. Defaults to `Select...` in single mode and `Add More...` in multiple mode. |
| `disabled` | `boolean` | Disables the field and interaction. |
| `startAdornment` | `ReactNode` | Overrides the selected option icon in single mode or supplies a static leading adornment. |
| `showClearAll` | `boolean` | Shows the clear button when there is a value or query. Defaults to enabled. |
| `className` | `string` | Class name for the field wrapper. |
| `dropdownClassName` | `string` | Class name for the popover content. |
| `label` | `string` | Field label. |
| `labelVariant` | `'default' \| 'large'` | Label scale forwarded to the field wrapper. |
| `error` | `string` | Error text rendered below the field and treated as invalid. |
| `invalid` | `boolean` | Applies invalid styling without requiring an error string. |
| `showChevron` | `boolean` | Controls the trailing toggle icon. Defaults to enabled. |
| `clearOnOpen` | `boolean` | In single mode, clears the selected label when opening. Defaults to enabled. |
| `renderOption` | `(option, isSelected) => ReactNode` | Replaces the default option-row contents. |
| `noOptionsText` | `string` | Empty-result text. Defaults to `No options`. |
| `freeSolo` | `boolean` | Allows pressing Enter to select the typed text when no option is highlighted. |
| `inputValue` | `string` | Controlled input text. |
| `onInputChange` | `(value, reason) => void` | Receives input changes in both controlled and uncontrolled modes. |

## Search and Option Resolution

### Local Filtering

Without `onSearchChange`, the component computes its list as follows:

1. If `disableClientFilter` is enabled, it uses `options` unchanged.
2. Otherwise, if `filterOptions` is supplied, it delegates filtering to that function.
3. Otherwise, an empty query returns all options.
4. A non-empty query is matched case-insensitively against each option's `label`.

The `disableClientFilter` switch is useful when a caller has already prepared the option list externally but does not need the server-search state behavior.

### Server Search

When `onSearchChange` is provided, the component treats `options` as the server's current answer rather than a source to filter locally. It reports the raw query for each distinct typed value and reports an empty query when the field resets.

`useSettledOptions` keeps the last settled list visible while a search is loading when possible. `useRememberedSelection` preserves the last known metadata for selected values that disappear from a later server response. `selectedOptions` provides an explicit fallback for preselected values that have not appeared in the current result set; these fallback values are rendered as selections but are never added to the option list.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Field as "Autocomplete"
    participant Host as "Search Host"
    participant Server as "Server"

    User->>Field: "Type query"
    Field->>Host: "onSearchChange(query)"
    Host->>Server: "Fetch matching options"
    Server-->>Host: "Options for query"
    Host-->>Field: "Update options and loading"
    Field-->>User: "Render settled or new options"
    User->>Field: "Select or close"
    Field->>Host: "onSearchChange("")"
```

## Selection Behavior

### Single Selection

A single selection calls `onChange(option.value)` and closes the popover. Clearing calls `onChange(null)`. When the popover is closed, the selected option label is displayed in the input. The selected option's icon is used as the start adornment unless `startAdornment` is supplied.

With `clearOnOpen: true`, opening prepares an empty query. With `clearOnOpen: false`, opening pre-fills the input with the selected label, and closing or pressing Escape restores that label.

### Multiple Selection

Multiple selection toggles the clicked option:

- Selecting an unselected option appends its value.
- Selecting an already-selected option removes its value.
- `maxItems` prevents additions once the limit is reached.
- The input is reset after each selection and focus returns to the input.
- The popover remains open unless `closeOnSelect` is enabled.
- Each visible selection is rendered as a removable `Tag` unless the field is disabled.

The component normalizes the selected value to an internal array, which allows shared option-resolution and rendering logic across both modes.

## Tag Layout and Overflow

Multiple mode uses `useAutoLimitTags` to calculate how many tags fit in the available field width. The behavior is:

- `limitTags: 'auto'`: calculate the visible count from measured tag and placeholder widths.
- Numeric `limitTags`: use that limit, subject to the available layout.
- `wrapTags: true`: show all selected tags across multiple lines and ignore `limitTags`.
- Hidden tags: replace overflow with a configurable `+N`-style button.
- Hidden tags popup: expose all hidden selections and allow removal through `HiddenTagsPopup`.

The component renders off-screen measurement content to keep automatic tag sizing independent from the visible layout.

```mermaid
flowchart LR
    Selected["Selected Options"] --> Measure["Measure Tags and Placeholder"]
    Measure --> Visible["Visible Tags"]
    Measure --> Overflow["Overflow Count"]
    Overflow --> Badge["Overflow Chip"]
    Badge --> Popup["Hidden Tags Popup"]
    Popup --> Remove["Remove Hidden Value"]
    Remove --> Selected
```

## Creatable and Free-Form Values

These features have different purposes:

- `freeSolo` allows Enter to accept the typed text when there is no highlighted option. The typed value is passed through the normal selection path.
- `creatable` displays a `+ Create` row only when the query is non-empty and there are no matches. Activating it calls `onChange` with the trimmed query and then calls `onCreateOption` for persistence or side effects.
- `maxCreateLength` prevents creation beyond the configured length and replaces the create row with a validation message.

In multiple mode, creatable values are blocked when `maxItems` has already been reached.

## Loading and Skeleton States

The component distinguishes between loading the option list and loading the field itself.

### Option Loading

When `loading` is true, the dropdown shows `loadingRows` skeleton rows, using five rows by default. In server-search mode, existing settled options remain visible while a new answer is loading; skeleton rows appear when there is no list to show. `loadingText` supplies the accessible loading-region label.

### Field Loading

When `fieldLoading` is true, or when the component is inside a loading scope, the complete field is replaced by `AutocompleteSkeleton`. The skeleton preserves the configured label and the control's minimum height so surrounding layouts do not shift unexpectedly.

## Keyboard and Pointer Interaction

| Interaction | Result |
| --- | --- |
| Focus or click field | Opens the popover and focuses the input. |
| Arrow Down | Opens the list if necessary and moves the highlight forward, wrapping to the first option. |
| Arrow Up | Moves the highlight backward, wrapping to the last option. |
| Enter | Creates a value, selects the highlighted option, or accepts a free-form value depending on state. |
| Escape | Resets the query, restores the selected label when applicable, and closes the list. |
| Option click | Selects or toggles the option. |
| Clear button | Clears the selected value or values and the query. |
| Overflow chip | Opens the hidden-tags popup and closes the option list if necessary. |
| Delete option button | Calls `onDeleteOption` for an unselected option without selecting it. |

The highlighted index is reset synchronously when the filtered option count changes. This avoids a stale highlighted row being selected during the render between a result update and an effect commit.

## Accessibility and Validation

The implementation uses the following accessibility structure and conventions:

- The result container uses `role="listbox"` when it is displaying options.
- Each option uses `role="option"` and exposes `aria-selected`.
- Loading content is rendered through `LoadingRegion` rather than being presented as an option list.
- The clear button has the accessible name `Clear all`.
- Delete controls identify the option by label, for example `Delete Example`.
- The field anchor exposes `data-invalid` when `invalid` or `error` is present.
- `FieldWrapper` associates the label with the generated or supplied input ID and displays the error slot.
- Disabled state prevents opening and dims the field without removing selected values from the display.

The component forwards a ref to the outer field container, allowing parent code to locate or scroll to the control. Its input receives an automatically generated ID unless the caller provides `id` through the inherited field-control props.

## Layout and Viewport Behavior

The options are rendered in a Radix popover aligned to the field width. The list is constrained to the available viewport height and uses a scroll area with a maximum viewport height of 240 pixels.

`useViewportCollisionPadding` supplies collision padding to account for the viewport and software keyboard. The popover uses `updatePositionStrategy="always"`, allowing the list to follow the anchor while mobile layout changes move the field. Interaction outside the popover is ignored when the event originated inside the anchor container, preventing clicks within the field from closing it unexpectedly.

## Deletion Behavior

When `onDeleteOption` is supplied, every unselected option displays a delete button. Selected options do not display that button, so deletion cannot be confused with selection removal. Activating the control stops propagation and calls `onDeleteOption(option.value)`.

`isDeletingOption` disables delete buttons during an in-flight deletion operation. The component does not mutate `options`; the caller is responsible for removing the deleted option from the next options update.

## Data and Event Flow

```mermaid
flowchart TD
    Props["Props and Current Value"] --> Normalize["Normalize Single or Multiple Value"]
    Options["Options"] --> Resolve["Resolve Listed and Selected Options"]
    Query["Input Query"] --> Filter["Filter or Server Result"]
    Resolve --> Filter
    Filter --> Rows["Render Rows"]
    Rows --> Select["Select or Toggle"]
    Select --> Change["onChange"]
    Query --> InputEvent["onInputChange and onSearchChange"]
    Change --> HostState["Consumer Updates Value"]
    HostState --> Props
```

## Integration Guidance

1. Keep `value` controlled by the parent and update it from `onChange`.
2. Use stable option values so selection checks and React row keys remain consistent.
3. Use `selectedOptions` for server-backed forms whose initial values are not guaranteed to appear in the first result page.
4. Debounce `onSearchChange` in the caller when querying a remote service. The component reports each distinct raw query but does not implement a debounce itself.
5. Use `loading` for an in-flight option query and `fieldLoading` when the complete field value and option set have not arrived.
6. Use `renderOption` only when the default icon, label, description, check mark, and delete affordances do not fit the required presentation.
7. Use `wrapTags` for short fields where every selected value must remain readable, and use automatic limits for dense forms.
8. Provide `error` or `invalid` consistently with the surrounding form controls so validation styling and field discovery work as expected.

## Package and Ownership Context

Ui Autocomplete is a child module of the frontend `ui-components` area in OpenFrame OSS Library. It is distributed through `@flamingo-stack/openframe-frontend-core`, published at version `0.0.108` in the repository's package metadata snapshot. The component itself has no direct network or persistence responsibility; consumers supply options, perform server search, persist created values, and reconcile deletions.

## Source Reference

- [Autocomplete source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/autocomplete.tsx)
