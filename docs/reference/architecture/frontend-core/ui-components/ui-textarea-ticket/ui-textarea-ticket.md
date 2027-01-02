# Ui Textarea Ticket

## Overview

The Ui Textarea Ticket module provides reusable React and TypeScript primitives for ticket-oriented user interfaces in the OpenFrame frontend library. It combines a general-purpose textarea with ticket detail presentation, attachment management, note authoring, note editing, and ticket-status configuration controls.

The module is intentionally presentational. Its components own local interaction state where that improves usability, such as note editing and draft-note entry, while parent components remain responsible for persistence, authorization, asynchronous requests, and domain data loading.

The module is part of the `openframe-frontend-core` package and is implemented under `src/components/ui`.

## Module Responsibilities

The module covers five related UI concerns:

- **Text entry:** `Textarea` supports labels, validation, loading skeletons, adornments, submit-style icon buttons, and native content-sized growth.
- **Ticket evidence:** `TicketAttachmentsList` renders downloadable and optionally deletable attachments with compact and default layouts.
- **Ticket metadata:** `TicketDetailSection` and `TicketInfoSection` organize ticket identity, assignment, device, status, description, tags, attachments, and notes.
- **Internal notes:** `TicketNoteCard` and `TicketNotesSection` support note display, creation, editing, deletion, keyboard shortcuts, and pending-state handling.
- **Status administration:** `TicketStatusConfigRow` renders editable custom statuses, read-only system statuses, color controls, drag-and-drop affordances, and loading states.

## Architecture Overview

The module is composed of small leaf components and two orchestration components. `TicketInfoSection` coordinates the expanded ticket view, while `TicketNotesSection` coordinates note cards and note creation. Shared design-system primitives such as `Button`, `Input`, `Label`, `FieldWrapper`, `TicketStatusTag`, `AssigneeDropdown`, `SimpleMarkdownRenderer`, and `ColorPresetSelect` are consumed rather than reimplemented.

```mermaid
flowchart TD
    TicketModule["Ui Textarea Ticket"] --> TextEntry["Text Entry"]
    TicketModule --> TicketDetails["Ticket Details"]
    TicketModule --> Evidence["Attachments"]
    TicketModule --> Notes["Notes"]
    TicketModule --> StatusAdmin["Status Configuration"]

    TextEntry --> Textarea["Textarea"]
    Textarea --> FieldWrapper["Field Wrapper"]
    Textarea --> LoadingScope["Loading Scope"]
    Textarea --> ButtonPrimitive["Button"]

    TicketDetails --> TicketInfo["Ticket Info Section"]
    TicketInfo --> DetailSection["Ticket Detail Section"]
    TicketInfo --> Attachments["Ticket Attachments List"]
    TicketInfo --> NotesSection["Ticket Notes Section"]
    TicketInfo --> StatusTag["Ticket Status Tag"]
    TicketInfo --> Assignee["Assignee Dropdown"]

    NotesSection --> NoteCard["Ticket Note Card"]
    NotesSection --> InputPrimitive["Input"]
    NoteCard --> Avatar["Square Avatar"]

    StatusAdmin --> StatusRow["Ticket Status Config Row"]
    StatusRow --> ColorSelect["Color Preset Select"]
    StatusRow --> DragControls["Reorder Controls"]
```

## Component Relationships

```mermaid
flowchart LR
    Parent["Ticket Page"] --> Info["Ticket Info Section"]
    Parent --> Composer["Textarea"]
    Info --> Header["Organization, Assignment, Device, Status"]
    Info --> Expanded["Expanded Ticket Content"]
    Expanded --> Description["Markdown Description"]
    Expanded --> AttachmentList["Ticket Attachments List"]
    Expanded --> Tags["Tag Components"]
    Expanded --> TicketNotes["Ticket Notes Section"]
    TicketNotes --> Cards["Ticket Note Card"]
    TicketNotes --> Draft["Note Draft Input"]
    Parent --> StatusConfig["Ticket Status Config Row"]
    StatusConfig --> StatusCallbacks["Name, Color, Delete, Reorder Callbacks"]
```

## Textarea

The `Textarea` component is defined in `src/components/ui/textarea.tsx` and exposes the `TextareaProps` contract. It extends the native textarea attributes, so standard properties such as `value`, `defaultValue`, `rows`, `disabled`, `placeholder`, `id`, and event handlers remain available.

### Textarea Features

- **Field integration:** `label`, `labelVariant`, and `error` are passed to `FieldWrapper`.
- **Validation:** `invalid` or a non-empty `error` activates the error border treatment. Supplying an `error` property also reserves the error slot even when its value is undefined.
- **Adornment layouts:** `startIcon` and `endIcon` move the control into a bordered surface layout. Without adornments, the textarea owns its own border and background.
- **Action adornment:** `endIconAsButton` wraps the end icon in a design-system `Button`; `endIconButtonProps` supplies attributes such as `onClick`, `disabled`, and `aria-label`.
- **Outer-container mode:** `hideBorder` removes the adorned field's border, background, and radius so a surrounding composer or card can own the visual chrome.
- **Loading state:** `useLoadingScope` keeps the textarea mounted but hidden and displays `TextareaSkeleton` with a matching box size.
- **Content growth:** adorned textareas use native `field-sizing: content`, start at one row, and stop growing at 160 pixels before scrolling internally.
- **Ref forwarding:** the forwarded ref points to the actual textarea element in both plain and adorned layouts.

### Textarea Layout Modes

The component has two distinct rendering paths:

1. **Plain mode:** no start or end adornment is present. `FieldWrapper` surrounds a textarea using `TEXTAREA_BOX_CLASS`. The textarea supplies border, background, hover, focus, invalid, disabled, and resize behavior.
2. **Adorned mode:** one or both adornments are present. A surface `Label` owns the border and background, while the textarea becomes a transparent flex child. The label is explicitly associated with the textarea so a start control does not accidentally become the label's implicit target.

The end icon is aligned with the first text line in a growing field. When a start icon is present, focus styling is restricted to textarea focus so an embedded context-picker input does not incorrectly activate the outer composer chrome.

### Textarea Sizing

`TEXTAREA_BOX_CLASS` is shared by the regular field and its skeleton. `textareaBoxHeight` calculates the plain field height from the requested row count:

```typescript
textareaBoxHeight(rows?: number): string
```

The calculation uses the textarea line-height unit plus 26 pixels of padding and border chrome. When no row count is supplied, the browser-compatible default of two rows is used. If a caller supplies a sizing class without `rows`, the skeleton lets that class determine its height.

### Textarea Accessibility And Interaction

- The component generates an identifier with `useId` when the caller does not supply `id`.
- An adorned surface label references the textarea explicitly through `htmlFor`.
- Button adornments receive a default `Submit` accessible name unless overridden.
- Invalid state is represented by border styling and by the `data-invalid` attribute on the adorned label.
- Disabled state changes cursor, text, placeholder, icon, and background styling without removing the control from the DOM.

## Ticket Attachments List

`TicketAttachmentsList` renders a collection of ticket files. It returns no UI when `attachments` is empty, which lets callers include the component conditionally without adding an extra visibility branch.

Each attachment supports:

- `id` for stable React identity.
- `fileName` and `fileSize` for the primary and secondary labels.
- Optional `thumbnailSrc` for image-like previews.
- Optional `sourceLabel`, displayed beside the size with a centered separator.
- Optional `onDownload`, which adds a download action.
- Optional `onDelete`, which adds a destructive delete action before download.

The `size` property selects either the roomier default layout or the compact layout intended for conversation-feed rendering. Both layouts preserve truncated file names, stable action targets, and a border between adjacent rows.

## Ticket Detail Section

`TicketDetailSection` is a small structural primitive for labeled content. It renders a secondary-text section label followed by arbitrary React content. It is used by `TicketInfoSection` for attachments, tags, and notes, but it can also group other ticket-specific content.

Its contract is deliberately minimal:

- `label` is the visible section heading.
- `children` is the section content.
- `className` extends the section layout.

## Ticket Info Section

`TicketInfoSection` is the module's primary ticket-detail composition component. It renders a bordered ticket card with a header row and an optional expanded content area.

### Header Content

The header can display:

- Organization name and image, with an `Org` fallback when no organization is supplied.
- Current assignee through `AssigneeDropdown`, including loading, pending, and server-search states.
- Device information with an optional icon and click handler.
- A status tag, including custom label and color support, inline status selection, pending state, disabled state, and a disabled-reason tooltip.
- An expand or collapse button with `aria-expanded` and a rotating chevron.

The header uses a responsive grid. Narrow layouts use two columns, while wider layouts place organization, assignee, device, and status controls into separate areas.

### Expanded Content

When `expanded` is true, the component can add:

1. A created-date row.
2. A markdown-rendered description.
3. A labeled attachment section.
4. A wrapped tag list.
5. A labeled notes section with add, edit, and delete callbacks.

The component does not fetch, mutate, or normalize ticket data. It forwards event callbacks to the relevant child controls so the hosting feature can connect them to API or state-management operations.

### Ticket Info Data Flow

```mermaid
sequenceDiagram
    participant Host as "Ticket Feature"
    participant Info as "Ticket Info Section"
    participant Status as "Status Tag"
    participant Assignee as "Assignee Dropdown"
    participant Notes as "Ticket Notes Section"

    Host->>Info: Provide ticket data and callbacks
    Info->>Status: Provide status options and pending state
    Info->>Assignee: Provide assignee options and assignment callback
    Info->>Notes: Provide notes and note callbacks
    Status-->>Host: Return selected status id
    Assignee-->>Host: Return selected user id
    Notes-->>Host: Return add, edit, or delete event
    Host->>Info: Re-render with updated ticket state
```

## Ticket Notes

### Ticket Note Data

`TicketNote` defines the data displayed by `TicketNoteCard`:

- `id` identifies the note.
- `text` contains the note body.
- `authorName` and optional `authorAvatar` identify the author.
- `createdAt` is the display timestamp.
- `isOwn` controls whether edit and delete actions are shown.

### Ticket Note Card

`TicketNoteCard` renders an avatar, note text, author metadata, and actions for notes owned by the current user. Its edit state is local to the card.

When editing:

- The note text is copied into local state.
- Enter without Shift saves the trimmed value.
- Escape restores the original value and cancels editing.
- Empty values cannot be saved.
- The save callback is invoked as `onEdit(note.id, trimmedText)`.

Delete and edit buttons are only displayed when `note.isOwn` is true and the corresponding callback exists. This keeps ownership policy visible in the UI while leaving authorization decisions to the host.

### Ticket Notes Section

`TicketNotesSection` displays note cards and optionally renders an add-note row. Its local draft is cleared immediately after a valid add callback is invoked. The input and send button are disabled while `isAddingNote` is true, and the send action is also disabled for blank text.

The add-note interaction supports the same keyboard convention as note editing: Enter submits, while Shift plus Enter remains available for multiline input behavior supplied by the underlying input control.

## Ticket Status Config Row

`TicketStatusConfigRow` is a responsive row for configuring system and custom ticket statuses. It combines status identity, editable fields, visual preview, reordering controls, deletion, and loading behavior.

### System Status Rows

System rows:

- Use a read-only status-name input.
- Render a status chip using the configured system variant.
- Show an information action with an optional tooltip.
- Do not expose custom color editing or deletion.
- Can display a dragger icon when the surrounding reorder mode exposes a drag rail.

### Custom Status Rows

Custom rows can:

- Edit the status name up to 50 characters.
- Edit a preset color through `ColorPresetSelect`.
- Edit a custom hex color through `ColorPickerInput` when no preset is selected.
- Display a status preview chip.
- Show touch move buttons or a drag handle.
- Delete the status unless deletion is disabled.

The component does not reorder or delete data itself. It forwards drag-handle properties and invokes `onDelete` only when deletion is enabled.

### Status Loading Behavior

Loading can come from the component's `loading` prop or the ambient loading scope. During loading, the row preserves its layout and renders loading forms for readable fields and the status chip. The delete control remains visually present but is made inert through `InertWhileLoading`, preventing layout shifts and accidental interaction.

### Responsive Layout

The row uses different arrangements at mobile, tablet, and desktop widths. Custom rows use a two-column mobile layout, a wrapping tablet layout, and aligned desktop columns. System rows keep the status chip beside the name. The drag rail, chip, color field, and trailing controls are independently positioned so rows remain aligned when some fields are not applicable.

## State And Callback Boundaries

The module follows a controlled-component boundary for persisted data:

| Component | Local State | Host-Controlled Behavior |
| --- | --- | --- |
| `Textarea` | Loading-scope rendering decision | Value, validation, disabled state, adornment actions |
| `TicketAttachmentsList` | None | Download and delete operations |
| `TicketDetailSection` | None | Section content |
| `TicketInfoSection` | None | Expansion, status, assignment, notes, and ticket data |
| `TicketNoteCard` | Editing mode and draft text | Edit and delete persistence |
| `TicketNotesSection` | New-note draft text | Add-note persistence and pending state |
| `TicketStatusConfigRow` | Loading interpretation and generated field id | Name, color, delete, and reorder operations |

This boundary makes the components usable with different data-fetching and state-management approaches without embedding a service client in the UI library.

## Styling And Design-System Integration

The components use the OpenFrame design tokens and shared primitives rather than hard-coded application-specific colors. Important styling conventions include:

- `ods-border`, `ods-card`, `ods-bg`, and text tokens for surfaces and hierarchy.
- Shared `Button`, `Input`, `Label`, and `FieldWrapper` behavior for consistent focus and disabled states.
- `cn` for conditional class composition.
- `SquareAvatar` for organization, author, and attachment imagery.
- Shared icons from the generated icon set for actions and status affordances.
- Responsive `content-md` and `content-lg` breakpoints for ticket metadata and status configuration layouts.

The components are client components because they use React hooks, event handlers, forwarded refs, or interactive controls.

## Integration Guidance

A host feature should:

1. Supply stable identifiers for attachments, notes, statuses, and field controls.
2. Keep ticket data and persisted status or note values outside the components.
3. Pass pending flags while asynchronous mutations are in flight.
4. Use `aria-label` overrides when an icon action needs a more specific accessible name.
5. Provide `onDownload`, `onDelete`, `onAddNote`, `onEditNote`, and `onDeleteNote` callbacks only when the corresponding operation is available.
6. Use `hideBorder` for a textarea placed inside a parent composer that already owns border and background styling.
7. Use the compact attachment size when rendering files inside a dense conversation or message surface.

## Error And Empty-State Behavior

The module uses explicit, predictable empty behavior:

- Empty attachment arrays render nothing.
- Missing organization, assignee, or device values display an unassigned fallback where appropriate.
- Notes can be displayed without an add-note control when `onAddNote` is omitted.
- A note cannot be submitted when its trimmed value is empty.
- A status delete action can remain visible but disabled with an explanatory tooltip.
- Textarea errors are represented through the `error` and `invalid` props rather than internal validation logic.

## Source Components

The module's documented core components originate from these source files:

- `openframe-frontend-core/src/components/ui/textarea.tsx`
- `openframe-frontend-core/src/components/ui/ticket-attachments-list.tsx`
- `openframe-frontend-core/src/components/ui/ticket-detail-section.tsx`
- `openframe-frontend-core/src/components/ui/ticket-info-section.tsx`
- `openframe-frontend-core/src/components/ui/ticket-note-card.tsx`
- `openframe-frontend-core/src/components/ui/ticket-notes-section.tsx`
- `openframe-frontend-core/src/components/ui/ticket-status-config-row.tsx`

## Summary

Ui Textarea Ticket is a composable frontend module for ticket input and ticket administration surfaces. Its controls provide consistent design-system behavior, keyboard-friendly interactions, responsive layouts, and stable loading states while leaving data ownership and persistence with the consuming feature.