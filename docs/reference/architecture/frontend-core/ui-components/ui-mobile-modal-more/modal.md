# Modal

The Modal module provides a compact, legacy dialog primitive for the OpenFrame frontend. It renders an open dialog into `document.body`, prevents background scrolling, closes in response to an overlay click or the Escape key, and exposes composable content, header, title, and footer helpers.

The implementation lives in [`openframe-frontend-core/src/components/ui/modal.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/modal.tsx). The module is part of the `frontend-core` package and sits beneath the `ui-mobile-modal-more` area of the frontend component tree.

> **Status:** `Modal`, `ModalContent`, `ModalHeader`, `ModalTitle`, and `ModalFooter` are deprecated in favor of the `ModalV2` family. Existing confirm dialogs still use this compact implementation, so its behavior remains important for compatibility.

## Responsibilities

The Modal module owns the following concerns:

- **Visibility:** It renders nothing while `isOpen` is false or before a browser portal target is available.
- **Layering:** It portals the dialog to `document.body` so fixed positioning and stacking are not constrained by transformed or independently stacked ancestors.
- **Background interaction:** It locks document scrolling while the dialog is open and closes when the backdrop is clicked.
- **Keyboard interaction:** It listens at the document level for Escape and invokes the caller's `onClose` callback.
- **Dialog semantics:** It marks the dialog with `role="dialog"` and `aria-modal="true"`.
- **Layout composition:** It provides scrollable content and fixed-size header and footer regions around caller-supplied children.

## Public API

### `ModalProps`

`ModalProps` defines the root dialog contract:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `isOpen` | `boolean` | Yes | Controls whether the dialog is rendered. |
| `onClose` | `() => void` | Yes | Callback invoked by Escape or a backdrop click. |
| `children` | `ReactNode` | Yes | Dialog content, commonly composed from the helper components. |
| `className` | `string` | No | Additional classes merged onto the dialog panel. |

The root component forwards an `HTMLDivElement` ref to the dialog panel rather than to the outer viewport layer.

### `ModalContentProps`

`ModalContent` accepts `children` and an optional `className`. It renders a flexible region with `min-h-0`, `flex-1`, and vertical overflow enabled. This makes the body scroll independently when the dialog reaches its maximum height.

### `ModalTitleProps`

`ModalTitle` accepts `children` and an optional `className`. It renders an `h2` with the default primary text styling and forwards an `HTMLHeadingElement` ref.

### `ModalFooterProps`

`ModalFooter` accepts `children` and an optional `className`. It renders a non-shrinking, right-aligned action row with a default gap and horizontal padding. It forwards an `HTMLDivElement` ref.

### Additional Export: `ModalHeader`

The source also exports `ModalHeader`, which accepts `children` and an optional `className`. It renders a non-shrinking header with a bottom border and padding, and forwards an `HTMLDivElement` ref. Its corresponding `ModalHeaderProps` interface is local to the source file and is not one of the separately indexed core component identities.

## Component Structure

The root component creates three visual layers:

```mermaid
flowchart TD
    Caller["Caller renders Modal"] --> State{"isOpen?"}
    State -->|"No"| Empty["Render nothing"]
    State -->|"Yes"| Target{"Portal target ready?"}
    Target -->|"No"| Empty
    Target -->|"Yes"| Portal["Portal into document.body"]
    Portal --> Layer["Fixed viewport layer"]
    Layer --> Backdrop["Backdrop closes on click"]
    Layer --> Panel["Dialog panel"]
    Panel --> Breakpoints["ViewportBreakpoints wrapper"]
    Breakpoints --> Header["Optional ModalHeader"]
    Breakpoints --> Content["Optional ModalContent"]
    Breakpoints --> Footer["Optional ModalFooter"]
```

The helper components do not manage state themselves. They are presentational wrappers intended to be placed inside `Modal`.

## Rendering Lifecycle

### Initial Mount

`Modal` is a client component. On its first client render, `portalTarget` is `null`, so the component returns `null`. A layout effect then stores `document.body` as the portal target. This avoids trying to access `document` during server rendering and ensures the body exists before the portal is created.

When `isOpen` is true after the target is available, the component calls `createPortal` and places the entire viewport layer under `document.body`.

### Open and Close Transitions

The component does not animate visibility. Rendering is binary:

1. `isOpen` becomes true.
2. Scroll prevention is enabled.
3. The Escape listener is registered.
4. The dialog is portaled to the body.
5. A backdrop click or Escape invokes `onClose`.
6. `isOpen` becomes false in the parent.
7. The listener is removed, scroll prevention is released, and the portal returns `null`.

```mermaid
sequenceDiagram
    participant Parent
    participant Modal
    participant Document
    participant Body

    Parent->>Modal: Set isOpen to true
    Modal->>Document: Register Escape listener
    Modal->>Body: Resolve document.body
    Modal->>Body: Create portal
    Modal->>Document: Enable ref-counted scroll prevention
    Document-->>Modal: Escape or backdrop click
    Modal->>Parent: Call onClose()
    Parent->>Modal: Set isOpen to false
    Modal->>Document: Remove Escape listener
    Modal->>Document: Restore prior scroll styles
```

## Layout and Styling

The default root panel is:

- centered inside a fixed, full-viewport layer;
- constrained to `90vh` in height and `max-w-md` in width;
- horizontally inset with `mx-4`;
- vertically arranged as a flex column;
- clipped with `overflow-hidden`;
- styled with the OpenFrame border, card, overlay, and shadow tokens.

The layout helpers establish the scroll model:

| Helper | Default behavior | Layout role |
| --- | --- | --- |
| `ModalHeader` | `shrink-0`, bottom border, padded | Keeps heading content outside the scrolling body. |
| `ModalContent` | `min-h-0`, `flex-1`, `overflow-y-auto` | Allows long content to scroll within the panel. |
| `ModalFooter` | `shrink-0`, right-aligned actions, padded | Keeps actions visible below the scrolling body. |
| `ModalTitle` | Styled `h2` | Supplies the conventional dialog heading element. |

Each helper merges caller classes with its defaults using the shared `cn` utility. The caller can therefore customize spacing or appearance without replacing the component structure.

## Interaction and Accessibility

### Escape Handling

While open, `Modal` registers a `keydown` listener on `document`. Any Escape event calls `onClose`. The listener is recreated when either `isOpen` or `onClose` changes and is removed during cleanup.

Because the listener is document-level, the implementation is intended to participate in top-level modal behavior rather than relying on a key event reaching a particular child element. The component itself does not maintain a modal stack or explicitly stop propagation.

### Backdrop Handling

The backdrop is an absolutely positioned sibling of the dialog panel. It has `aria-hidden="true"` and invokes `onClose` when clicked. The panel is positioned above it with a higher local stacking order, so clicks inside the panel are not backdrop clicks.

### Scroll Prevention

`usePreventScroll` from `@react-aria/overlays` is enabled whenever the modal is open. The source specifically relies on the hook's shared, ref-counted behavior so closing one dialog does not incorrectly remove scroll prevention owned by another open overlay. The hook also restores prior document styles rather than unconditionally assigning a new value.

### Semantics and Limitations

The panel uses `role="dialog"` and `aria-modal="true"`. The module does not assign an `aria-labelledby` relationship automatically, and it does not implement focus trapping, initial focus, focus restoration, or explicit nested-dialog stacking. Consumers needing those behaviors should use the newer modal implementation referenced by the deprecation annotations.

## Data and Control Flow

The following flow shows the decisions made before a dialog reaches the DOM:

```mermaid
flowchart LR
    Props["isOpen, onClose, children"] --> Scroll["usePreventScroll"]
    Props --> Escape["Escape effect"]
    Props --> Visibility["Visibility check"]
    Visibility -->|"Closed"| Null["Return null"]
    Visibility -->|"Open"| Target["portalTarget"]
    Target -->|"Unavailable"| Null
    Target -->|"document.body"| Portal["createPortal"]
    Portal --> Viewport["Fixed viewport layer"]
    Viewport --> Panel["Dialog panel"]
    Panel --> Children["ViewportBreakpoints and children"]
```

`usePreventScroll` and the Escape effect run independently of portal creation. In particular, the scroll hook receives `isDisabled: !isOpen`, while the Escape effect exits immediately when the dialog is closed.

## Usage Pattern

A typical confirm dialog composes the root and layout helpers as follows:

```tsx
import {
  Modal,
  ModalContent,
  ModalFooter,
  ModalHeader,
  ModalTitle,
} from '.../components/ui/modal';

function ConfirmDialog({ isOpen, onClose, onConfirm }: Props) {
  return (
    <Modal isOpen={isOpen} onClose={onClose}>
      <ModalHeader>
        <ModalTitle>Confirm action</ModalTitle>
      </ModalHeader>
      <ModalContent>
        <p className="p-6">This action cannot be undone.</p>
      </ModalContent>
      <ModalFooter>
        <button type="button" onClick={onClose}>Cancel</button>
        <button type="button" onClick={onConfirm}>Confirm</button>
      </ModalFooter>
    </Modal>
  );
}
```

The import path above is illustrative because package export configuration is not part of the provided component source. Consumers should use the public export path configured by the frontend package rather than copying an internal path without verification.

## Integration Boundaries

The Modal module depends on four shared frontend concerns:

- **React:** `forwardRef`, effects, state, portals, and `ReactNode` provide the component and lifecycle primitives.
- **React Aria overlays:** `usePreventScroll` provides coordinated document scroll locking.
- **Content breakpoints:** `ViewportBreakpoints` supplies the responsive rendering context around dialog children.
- **Class composition:** `cn` merges default and caller-provided class names.

It has no direct data, network, persistence, or server-side dependencies. Its observable integration surface is the parent-controlled `isOpen` state and `onClose` callback.

## Operational Considerations

- **Server rendering:** The component is marked as a client component and does not render an open dialog until the body portal target has been established on the client.
- **Ancestor stacking contexts:** Portaling to the body prevents transforms, filters, containment, or stacking contexts on caller ancestors from clipping or painting over the dialog.
- **Long content:** Place substantial content in `ModalContent` so it can scroll while the header and footer remain fixed.
- **Callback identity:** Changes to `onClose` cause the Escape listener to be detached and reattached. Parents should provide a stable callback when avoiding unnecessary effect churn matters.
- **Deprecation:** New dialog work should follow the repository's `ModalV2` implementation, particularly when it requires sizing, focus management, Escape stacking, keyboard-inset handling, or a two-column editor layout.

## Related Modules

The following sibling documentation files are present in this documentation tree:

- [Modal Guarded Close](modal_guarded_close.md) describes guarded close behavior for unsaved changes.
- [Mobile App QR](mobile_app_qr.md) documents the adjacent mobile application QR-code component.

These modules are related by their placement under the frontend mobile and modal UI area, but the provided Modal source does not establish a runtime dependency on either one.

## Source Reference

- [Modal source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/modal.tsx)
