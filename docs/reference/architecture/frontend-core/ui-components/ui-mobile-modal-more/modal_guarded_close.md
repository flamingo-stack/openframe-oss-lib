# Modal Guarded Close

The Modal Guarded Close module provides a shared dirty-state pattern for React modal forms. It combines a promise-based confirmation dialog, a close guard for unsaved edits, and a footer status chip so modal shells can prevent accidental data loss without reimplementing the same interaction in every form.

The module is implemented in `openframe-frontend-core/src/components/ui/modal-guarded-close.tsx` and is designed for client-side React usage.

## Purpose

Modal Guarded Close addresses three related requirements:

- Present a house-styled confirmation dialog instead of using the browser's `window.confirm`.
- Intercept every modal dismissal path when a form contains unsaved edits.
- Show a persistent, accessible visual signal that the form is dirty.

The module owns confirmation-dialog state and promise settlement. The consuming form owns the dirty-state calculation and the final close action.

## Module Architecture

```mermaid
flowchart TD
    FormModal["Form modal"] --> Guard["useGuardedClose"]
    Guard --> Confirm["useConfirm"]
    Confirm --> Dialog["ModalV2 confirmation dialog"]
    Dialog --> Buttons["Cancel or Confirm buttons"]
    Guard --> Close["Consumer onClose callback"]
    FormModal --> Chip["UnsavedChangesChip"]
    Chip --> Status["Unsaved changes status"]
    Confirm --> Button["Button controls"]
    Confirm --> Style["cn class composition"]
```

The module has three public runtime exports:

- `useConfirm` creates a reusable asynchronous confirmation mechanism and its dialog element.
- `useGuardedClose` composes `useConfirm` with a dirty flag and an `onClose` callback.
- `UnsavedChangesChip` renders the standing dirty-state indicator.

It also exports two TypeScript contracts:

- `UseGuardedCloseOptions` configures the confirmation title and body.
- `UnsavedChangesChipProps` configures the chip's optional detail tooltip and CSS class name.

## Core Components

### `useConfirm`

`useConfirm` is a React hook that returns an `ask` function and a `dialog` element:

```typescript
const { ask, dialog } = useConfirm();
```

`ask(title, body)` returns `Promise<boolean>`:

- `true` means the user selected **Confirm**.
- `false` means the user selected **Cancel**, closed the dialog, or the request was rejected because another confirmation is already active.

The returned `dialog` must be rendered by the host component. It can be rendered inside the host modal because `ModalV2` supports the required stacking behavior.

### `useGuardedClose`

`useGuardedClose` is the form-oriented adapter. It accepts:

| Argument | Type | Description |
| --- | --- | --- |
| `dirty` | `boolean` | Whether closing would discard unsaved edits. |
| `onClose` | `() => void` | The final close operation supplied by the host. |
| `options` | `UseGuardedCloseOptions` | Optional title and body for the confirmation dialog. |

It returns:

| Property | Type | Description |
| --- | --- | --- |
| `guardedClose` | `() => Promise<void>` | Close directly when clean, or confirm before closing when dirty. |
| `dialog` | `ReactNode` | The confirmation UI that must be rendered by the host. |

The default copy is:

- Title: `Discard unsaved changes?`
- Body: `Your edits have not been saved. Close and discard them?`

### `UnsavedChangesChip`

`UnsavedChangesChip` renders the text **Unsaved changes** as a status element. Its props are:

| Prop | Type | Description |
| --- | --- | --- |
| `detail` | `string` | Optional tooltip text describing what is dirty. It is assigned to the title attribute. |
| `className` | `string` | Optional additional class name composed through `cn`. |

The component uses the warning text style and the `text-h6` typography style. Its `role="status"` makes the standing state available to assistive technologies.

## Data and Control Flow

```mermaid
sequenceDiagram
    participant Host as Host modal
    participant Guard as useGuardedClose
    participant Confirm as useConfirm
    participant Dialog as Confirmation dialog
    participant User as User

    Host->>Guard: Invoke guardedClose
    alt Form is clean
        Guard->>Host: Invoke onClose
    else Form is dirty
        Guard->>Confirm: ask(title, body)
        Confirm-->>Host: Set dialog open
        Host->>Dialog: Render dialog
        User->>Dialog: Choose Cancel or Confirm
        Dialog->>Confirm: decide(false or true)
        Confirm-->>Guard: Resolve Promise<boolean>
        alt User confirmed
            Guard->>Host: Invoke onClose
        else User cancelled
            Guard-->>Host: Keep modal open
        end
    end
```

The important boundary is the promise returned by `ask`. `useGuardedClose` awaits that promise before deciding whether to invoke `onClose`, so the final close action remains in the consumer's control.

## Confirmation State Model

`useConfirm` maintains three pieces of state:

- `open`: controls whether the `ModalV2` dialog is open.
- `pending`: stores the current title, body, and promise resolver used by the rendered dialog.
- `askingRef`: synchronously records whether a request is already in flight.

A separate `pendingRef` mirrors the active resolver. This ref is deliberately used for unmount cleanup because an effect cleanup can observe state that was captured before the latest render. The ref lets cleanup settle the currently active request reliably.

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Asking: ask(title, body)
    Asking --> Asking: second ask resolves false immediately
    Asking --> Confirmed: decide(true)
    Asking --> Cancelled: decide(false)
    Asking --> Cancelled: host unmounts
    Confirmed --> Idle: clear pending and close dialog
    Cancelled --> Idle: clear pending and close dialog
```

## Close-Guard Behavior

The close guard follows this decision process:

```mermaid
flowchart TD
    Start["guardedClose called"] --> DirtyCheck{{"Is the form dirty?"}}
    DirtyCheck -->|"No"| Direct["Invoke onClose directly"]
    DirtyCheck -->|"Yes"| Ask["Ask for confirmation"]
    Ask --> Choice{{"Did the user confirm?"}}
    Choice -->|"No"| KeepOpen["Keep modal open"]
    Choice -->|"Yes"| Discard["Invoke onClose and discard edits"]
```

A consumer should use `guardedClose` for both the modal's close callback and its Cancel button. Guarding only one path leaves another dismissal route capable of silently discarding edits.

## Recommended Integration

A form modal should calculate its own dirty state, obtain the guarded close callback, render the returned dialog, and include the status chip in its footer.

```tsx
const { guardedClose, dialog } = useGuardedClose(isDirty, onClose, {
  title: 'Discard profile changes?',
  body: 'Your profile edits will be lost if you close this modal.',
});

return (
  <ModalV2 isOpen={isOpen} onClose={guardedClose}>
    <ModalV2Content>
      {/* Form fields */}
    </ModalV2Content>
    <ModalV2Footer>
      {isDirty ? <UnsavedChangesChip detail="Profile fields" /> : null}
      <Button variant="outline" onClick={guardedClose}>
        Cancel
      </Button>
    </ModalV2Footer>
    {dialog}
  </ModalV2>
);
```

The example demonstrates the intended responsibilities:

1. The host determines `isDirty`.
2. The host supplies the actual `onClose` implementation.
3. `useGuardedClose` decides whether confirmation is required.
4. The host renders `dialog` so the confirmation UI exists in the React tree.
5. The host routes every dismissal path through `guardedClose`.
6. `UnsavedChangesChip` communicates the current dirty state.

## Concurrency and Promise Safety

The implementation explicitly handles confirmation concurrency:

- The first `ask` marks the request as active before scheduling React state updates.
- A second `ask` while the first dialog is open resolves `false` immediately.
- The ref-based in-flight flag also handles two synchronous calls in the same render tick, where a state-only guard could race.
- `decide` clears `pendingRef` before resolving the current promise. This prevents a later unmount cleanup from resolving the same request a second time.
- If the host component unmounts while confirmation is open, cleanup resolves the pending promise as `false` and resets the refs. Callers therefore do not remain suspended indefinitely after their decision UI disappears.

These rules make cancellation the safe fallback for ambiguous or unavailable confirmation states.

## Confirmation Dialog Interaction

The generated dialog uses `ModalV2` and contains:

- `ModalV2Header` with the pending title.
- `ModalV2Content` with the pending body.
- `ModalV2Footer` with an outline **Cancel** button and a destructive **Confirm** button.
- The modal `onClose` callback mapped to `decide(false)`, so backdrop, escape, or equivalent modal dismissal is treated as cancellation.

The destructive styling of **Confirm** communicates that the action may discard user edits. All dialog exit paths settle the promise through the same `decide` callback.

## Accessibility and UX Considerations

- Use a specific `detail` value when the form contains several independently editable areas. The value is exposed as the chip's tooltip text.
- Keep the chip visible while the form is dirty so the state does not depend only on the user's attempt to close the modal.
- Preserve the default cancellation behavior unless the product interaction has a clearly documented alternative.
- Do not call the consumer's `onClose` before the guarded promise resolves.
- Route keyboard, backdrop, explicit Cancel, and programmatic close actions through the guarded callback where the host modal API permits it.

## Dependency Relationships

```mermaid
flowchart LR
    Hook["React hooks"] --> Module["Modal Guarded Close"]
    Module --> Modal["ModalV2 primitives"]
    Module --> Button["Button"]
    Module --> Cn["cn utility"]
    Module --> Host["Form modal host"]
    Host --> Dirty["Dirty-state calculation"]
    Host --> CloseAction["Final close action"]
```

The module is intentionally narrow. It does not own form values, persistence, validation, navigation, or dirty-state computation. It coordinates those concerns at the modal boundary and supplies a consistent confirmation experience.

## Failure and Edge-Case Semantics

| Situation | Result |
| --- | --- |
| Clean form closes | `onClose` runs without opening a confirmation dialog. |
| Dirty form chooses Cancel | The promise resolves `false`; `onClose` is not called. |
| Dirty form chooses Confirm | The promise resolves `true`; `onClose` runs. |
| User closes the confirmation dialog | Treated as cancellation. |
| A second confirmation is requested while one is open | The second request resolves `false`. |
| Host unmounts during confirmation | The active request resolves `false`, and refs are reset. |
| `dialog` is not rendered | Confirmation state can be created, but the user has no decision UI; hosts must always render it. |

## Maintenance Guidance

When modifying this module, preserve the following invariants:

1. Every accepted confirmation request must eventually resolve exactly once.
2. Cancellation must never invoke the host's `onClose` through `useGuardedClose`.
3. The active resolver must be cleared before a resolved request can be observed by unmount cleanup.
4. The synchronous in-flight guard must remain separate from asynchronous React state.
5. The confirmation element must remain renderable by the host rather than being hidden inside an unmounted component.
6. Dirty modal consumers should continue to have one guarded callback for all dismissal paths.

## Source Scope

This documentation covers the Modal Guarded Close implementation in `openframe-frontend-core/src/components/ui/modal-guarded-close.tsx`, including `useConfirm`, `useGuardedClose`, `UnsavedChangesChip`, `UseGuardedCloseOptions`, and `UnsavedChangesChipProps`.
