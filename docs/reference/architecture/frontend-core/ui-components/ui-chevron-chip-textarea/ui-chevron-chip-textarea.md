# Ui Chevron Chip Textarea

## Overview

The Ui Chevron Chip Textarea module provides two focused, client-side React controls for interactive text entry:

- `ChevronButton`, a compact expand and collapse toggle that exposes accessible state and uses directional chevron icons.
- `ChipTextarea`, a controlled rich-text-like editor that combines ordinary text with atomic, non-editable chips.

The module is part of the published OpenFrame frontend core package. Its public contract is intentionally small: hosts own the value grammar and chip semantics, while the module owns editing behavior, caret preservation, rendering, accessibility attributes, and loading presentation.

## Module Boundaries

The module contains two source files:

| Source file | Responsibility | Public components and types |
| --- | --- | --- |
| `openframe-frontend-core/src/components/ui/chevron-button.tsx` | Expand and collapse action button | `ChevronButtonProps`, `ChevronButton` |
| `openframe-frontend-core/src/components/ui/chip-textarea.tsx` | Content-editable text box with atomic chips | `TextChip`, `ChipTextareaRef`, `ChipTextareaProps`, `ChipTextarea`, `readChipText` |

`ChevronButton` is a standalone control. `ChipTextarea` composes the shared `Textarea`, `FieldWrapper`, loading scope, class-name utility, and textarea sizing primitives from the surrounding UI component library.

## Architecture Overview

```mermaid
flowchart LR
    Host["Host component"] --> Chevron["ChevronButton"]
    Host --> Chip["ChipTextarea"]
    Chevron --> Button["Shared Button"]
    Chevron --> Icons["ChevronUp or ChevronDown"]
    Chip --> Field["FieldWrapper"]
    Chip --> Loading["Loading scope"]
    Chip --> Editor["Content editable editor"]
    Chip --> Textarea["Textarea loading fallback"]
    Host --> Grammar["parse and write functions"]
    Grammar --> Editor
    Editor --> Value["Controlled string value"]
    Value --> Host
```

The module follows a controlled-component model. The host supplies the current string and receives updates through `onChange`. For `ChipTextarea`, the host also supplies a grammar adapter:

- `parse(value)` converts the stored string into text segments and `TextChip` objects.
- `write(token)` converts a chip token back into the exact string representation stored in the value.

This keeps storage syntax outside the UI component. A token can therefore represent an entity, a deferred answer, a mention, or another host-defined record without coupling the editor to a particular domain model.

## Component Interaction

```mermaid
sequenceDiagram
    participant Host as "Host component"
    participant Editor as "ChipTextarea"
    participant DOM as "Content editable DOM"
    participant Parser as "Host parse and write"

    Host->>Editor: Provide value and grammar functions
    Editor->>Parser: parse(value)
    Parser-->>Editor: Text and chip segments
    Editor->>DOM: Draw text nodes and atomic chip spans
    DOM-->>Editor: Input, paste, key events
    Editor->>DOM: Preserve chip and caret behavior
    Editor->>Parser: write(token) for each rendered chip
    Editor-->>Host: onChange(serialized value)
    Host->>Editor: Render controlled value
```

## Chevron Button

`ChevronButton` is a `forwardRef` button wrapper designed for low-visual-weight expand and collapse actions. It renders the shared `Button` with a transparent variant and selects an icon from `lucide-react`.

### Direction and Expansion State

The `direction` prop describes the default direction of the chevron. The optional `isExpanded` prop takes precedence when supplied:

- `isExpanded: true` renders `ChevronUp` and labels the control `Collapse`.
- `isExpanded: false` renders `ChevronDown` and labels the control `Expand`.
- When `isExpanded` is omitted, `direction` determines the icon direction.

The component always sets `type="button"`, preventing accidental form submission when it is placed inside a form. It also forwards standard button attributes, class names, and the ref to the underlying button.

### Props

| Prop | Type | Behavior |
| --- | --- | --- |
| `direction` | `'up' \| 'down'` | Default chevron direction. Defaults to `'down'`. |
| `size` | `'sm' \| 'md' \| 'lg'` | Uses the shared small icon button for `sm` and `md`, and the larger icon button for `lg`. Defaults to `'md'`. |
| `isExpanded` | `boolean` | Controls the icon, accessible label, and `aria-expanded` value when present. |
| Button attributes | `ButtonHTMLAttributes<HTMLButtonElement>` | Supports native button behavior such as `onClick`, `disabled`, and `className`. |

### Accessibility Behavior

The button exposes `aria-expanded` using the supplied `isExpanded` value and chooses an `aria-label` of `Expand` or `Collapse`. Consumers should provide the state value when the button controls a real expandable region so assistive technology receives an accurate state.

## Chip Textarea

`ChipTextarea` is a controlled, multiline editor implemented with a `contentEditable` element rather than a native textarea. It displays ordinary text alongside atomic chip spans. Chips are non-editable and are represented in the stored value through the host's `write` function.

The component does not attempt to recognize arbitrary text as a chip while the user is typing. This deliberate boundary prevents a redraw from moving the caret. The host can parse the new value and provide chip segments on a subsequent controlled render.

### Public Types

#### TextChip

`TextChip` contains the two values needed to render and serialize a chip:

| Field | Type | Purpose |
| --- | --- | --- |
| `token` | `string` | Stable identifier passed to `write` and stored in the chip's DOM data attribute. |
| `label` | `string` | Human-readable text displayed inside the chip. |

#### ChipTextareaProps

| Prop | Type | Purpose |
| --- | --- | --- |
| `value` | `string` | Controlled serialized editor value. |
| `onChange` | `(value: string) => void` | Receives the serialized value after user edits or imperative insertion. |
| `parse` | `(value: string) => ReadonlyArray<string \| TextChip>` | Splits the serialized value into text and chip segments. |
| `write` | `(token: string) => string` | Converts a chip token to its serialized value representation. |
| `label` | `string` | Optional field label passed to `FieldWrapper`. |
| `error` | `string` | Optional validation message and error styling. |
| `id` | `string` | Identifier applied to the editable region. |
| `aria-label` | `string` | Accessible name for the textbox when a visible label is not sufficient. |
| `required` | `boolean` | Sets `aria-required`. |
| `disabled` | `boolean` | Prevents editing and imperative chip insertion. |
| `placeholder` | `string` | Visual placeholder shown while the serialized value is empty. |
| `rows` | `number` | Initial height passed to the textarea sizing helpers. |
| `className` | `string` | Additional styling applied to the editor and loading fallback. |

#### ChipTextareaRef

The forwarded ref exposes one imperative operation:

```typescript
insert: (chip: TextChip) => void
```

`insert` places a chip at the most recently recorded caret position when that position remains inside the editor. If no usable caret exists, it appends the chip to the end, adding a separating space when the existing serialized text does not already end in whitespace.

## Editing and Serialization Flow

```mermaid
flowchart TD
    Start["Controlled value changes"] --> Parse["parse(value)"]
    Parse --> Compare["Compare serialized DOM with value"]
    Compare -->|"Already matches"| Keep["Keep DOM and caret"]
    Compare -->|"Changed externally"| Draw["Draw text nodes and chip spans"]
    Draw --> EndCaret["Keep editor end editable"]
    Input["User input"] --> Read["readChipText"]
    Read --> Change["onChange(serialized value)"]
    Change --> Start
    Insert["Imperative chip insertion"] --> Caret["Restore last caret when available"]
    Caret --> Read
```

### Rendering Without Caret Jumps

A layout effect reads the current DOM using `readChipText` and compares it with `value`. If the DOM already represents the value and chip labels are unchanged, it is left intact. This is important because replacing content in a `contentEditable` element would normally destroy the user's selection and move the caret.

The DOM is redrawn only when the external value or chip presentation has changed. Each text segment becomes a text node, and each `TextChip` becomes a `span` with these characteristics:

- `contentEditable` is set to `false`.
- The token is stored in a `data-token` attribute.
- The label is displayed as the span's text content.
- Shared chip styling is applied through the module's chip class.

### Reading the Editor

`readChipText` traverses the editor DOM and reconstructs the controlled value:

1. A span with `data-token` contributes `write(token)`.
2. Text nodes contribute their text, with the internal zero-width caret marker removed and non-breaking spaces normalized to ordinary spaces.
3. Line breaks contribute newlines, except for the browser-generated terminal break used to keep an empty editor open.
4. Block wrappers contribute a newline before their nested content when they follow existing text.

This traversal makes browser DOM details an implementation concern rather than part of the host's value format.

## Caret and Chip Insertion

The editor records the latest selection whenever the document selection changes and the selection anchor remains within the editor. This allows a toolbar button or another control to take focus and still insert a chip where the user was editing.

When inserting at a saved range, the component:

1. Deletes the selected contents.
2. Inserts a new non-editable chip span.
3. Moves the range immediately after that chip.
4. Collapses the range to establish the next caret location.
5. Serializes the editor and calls `onChange`.

If the saved range is stale or outside the editor, insertion falls back to the end of the current content. The operation is ignored while the editor is disabled.

### End-of-Editor Caret Marker

A zero-width character is appended after a terminal chip when necessary. Without it, browsers can place the caret inside the non-editable chip and discard keyboard input. The marker is an editor-only implementation detail and is removed during serialization.

When Backspace is pressed at that marker, the marker is removed first. The browser then handles the following edit, allowing a chip at the end of the editor to be deleted with expected keyboard behavior.

## Keyboard, Paste, and Undo Behavior

- **Enter:** Prevents the browser's default handling and inserts a line break with `document.execCommand('insertLineBreak')`.
- **Paste:** Prevents rich clipboard content from entering the editor and inserts plain text through `document.execCommand('insertText')`.
- **Backspace after a terminal chip:** Removes the invisible caret marker so the chip can be deleted naturally.
- **Undo:** Browser editing commands are used for paste and line breaks because they preserve the content-editable element's native undo history. Hand-building those edits would make undo behavior inconsistent.

## Loading, Errors, and Accessibility

`ChipTextarea` wraps its field in `FieldWrapper`. When the surrounding loading scope is active, it renders the shared `Textarea` as a loading-shaped fallback and hides the content-editable editor. Once loading ends, the editor is shown.

The editable region provides:

- `role="textbox"` for textbox semantics.
- `aria-multiline="true"` for multiline behavior.
- `aria-label` when supplied by the host.
- `aria-required` when `required` is set.
- `aria-disabled` when disabled.
- `aria-invalid` when an error is present.

The optional placeholder is a visual, non-interactive span positioned over the empty editor and marked `aria-hidden`. Validation errors are passed to `FieldWrapper` and also change the editor border styling.

## Styling and Layout

The editor reuses the shared textarea box class and `textareaBoxHeight(rows)` helper. It is styled as a block with preserved whitespace, word breaking, card background, focus border, disabled appearance, and error states. The `rows` prop controls the initial minimum height; content can grow as the user adds text and line breaks.

`ChevronButton` delegates sizing and base visual treatment to the shared `Button`, so it remains consistent with other OpenFrame UI controls. Its own class name is merged with the shared button styling rather than replacing it.

## Integration Guidance

A host integrating `ChipTextarea` should:

1. Keep the serialized value in state.
2. Implement `parse` as the inverse view operation for the chosen value grammar.
3. Implement `write` so every rendered chip can be reconstructed exactly.
4. Pass a stable ref when a separate picker or toolbar needs to call `insert`.
5. Treat `TextChip.token` as the serialization identity and `TextChip.label` as presentation text.
6. Supply an accessible label through `label` or `aria-label`.
7. Pass `disabled` through consistently if chip insertion controls are also available outside the editor.

A minimal usage shape is:

```tsx
const editorRef = useRef<ChipTextareaRef>(null);
const [value, setValue] = useState('Notify {{owner}}');

<ChipTextarea
  ref={editorRef}
  value={value}
  onChange={setValue}
  parse={parseTemplate}
  write={(token) => `{{${token}}}`}
  label="Message"
/>
```

The example illustrates the contract only. The host must provide the domain-specific `parseTemplate` implementation and should ensure it returns `TextChip` values whose tokens match the serialization accepted by `write`.

## Design Considerations

### Why `contentEditable` Instead of `textarea`

A native textarea cannot render atomic visual chips inside its text flow. The content-editable implementation supports ordinary text, line breaks, and styled non-editable spans while retaining a single serialized value for form and application state.

### Why Parsing Belongs to the Host

Token syntax varies by feature. Keeping parsing and writing injectable lets the same editor support templates, mentions, records, or deferred answers without embedding domain assumptions in the UI layer.

### Why Redrawing Is Conservative

Caret position is part of the editing experience. The component avoids unnecessary DOM replacement and redraws only for external changes or changed chip labels. This trade-off gives the host controlled state while preserving natural typing behavior.

## Package and Dependency Context

The module is distributed as part of the `@flamingo-stack/openframe-frontend-core` package published by OpenFrame OSS Library. It depends on local shared UI primitives and the external `lucide-react` icon package. It has no direct runtime dependency on backend modules; backend services consume separate published artifacts from the same library repository.

## Maintenance Notes

Changes to `ChipTextareaProps`, `ChipTextareaRef`, `TextChip`, or `ChevronButtonProps` are public API changes because these types are exported by the frontend core package. Preserve the following invariants when modifying the implementation:

- Chip spans remain non-editable and retain their token identity.
- `readChipText` continues to omit the internal caret marker.
- External redraws do not occur when the current DOM already represents the controlled value.
- Plain-text paste and browser undo behavior remain intact.
- Disabled editors do not accept direct edits or imperative chip insertion.
- Accessible state remains synchronized with the actual expansion and editor state.
