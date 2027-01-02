# Ui Mobile Modal More

The Ui Mobile Modal More module is a focused group of reusable frontend UI contracts in `openframe-frontend-core`. It brings together four related capabilities: rendering a server-provided mobile-app QR code, presenting a legacy modal shell, protecting modal forms from accidental dismissal, and exposing secondary actions through a compact menu.

The module is presentational. It does not own product data, persistence, authorization, QR generation, or business mutations. Callers provide the data and callbacks, while the components standardize rendering, accessibility metadata, dismissal behavior, and interaction boundaries.

## Module Scope

The module contains the following documented areas:

- [Mobile App Qr](mobile_app_qr.md) renders a `MobileAppInstallLink` as an inline, accessible SVG QR code.
- [Modal Guarded Close](modal_guarded_close.md) supplies promise-based confirmation, dirty-form close protection, and an unsaved-changes status chip.
- [Modal](modal.md) provides the deprecated compact modal and its header, content, title, and footer helpers.
- [More Actions Menu](more_actions_menu.md) maps action descriptors to a dropdown with callback and link variants.

These areas are colocated in the UI component tree but remain independently composable. For example, a form can combine the modal shell with the guarded-close hook, while a mobile installation surface can place the QR component inside a modal or card supplied by its caller.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> MobileQr["Mobile App Qr"]
    Consumer --> ModalShell["Modal Shell"]
    Consumer --> GuardedClose["Modal Guarded Close"]
    Consumer --> MoreMenu["More Actions Menu"]
    MobileQr --> InstallData["MobileAppInstallLink"]
    ModalShell --> Portal["Body Portal and Scroll Lock"]
    GuardedClose --> ModalV2["ModalV2 Confirmation Dialog"]
    MoreMenu --> Dropdown["Dropdown Menu Primitives"]
    MoreMenu --> Actions["Callbacks or Links"]
```

At a high level, the components divide responsibilities as follows:

| Area | Primary responsibility | Caller-owned responsibility |
| --- | --- | --- |
| Mobile App Qr | Render supplied QR path data with a square viewBox and accessible label | Produce matching URL, path, and viewBox data, and choose a contrasting surface |
| Modal | Portal an open dialog, lock background scrolling, and handle Escape or backdrop dismissal | Control `isOpen`, implement `onClose`, and compose dialog content |
| Modal Guarded Close | Coordinate confirmation state and prevent dirty-form dismissal | Calculate dirty state, render the returned dialog, and perform the final close |
| More Actions Menu | Render action items as menu buttons or real links | Supply labels, callbacks, destinations, permissions, loading, and error behavior |

## Component Relationships

The most direct relationship is between the legacy modal and the guarded-close pattern. The guarded-close hook renders its confirmation UI with `ModalV2`, which is the recommended modal implementation in the source comments, rather than composing the deprecated `Modal` helper directly.

```mermaid
flowchart LR
    FormState["Form Dirty State"] --> Guard["useGuardedClose"]
    Guard --> Confirm["useConfirm"]
    Confirm --> ConfirmDialog["ModalV2 Confirmation"]
    Guard --> Close["Host onClose"]
    FormState --> Chip["UnsavedChangesChip"]
    Install["MobileAppInstallLink"] --> Qr["MobileAppQr"]
    Qr --> Surface["Card, Page, or Modal Surface"]
    Items["MoreActionsItem Array"] --> Menu["MoreActionsMenu"]
    Menu --> Callback["Callback Item"]
    Menu --> Link["Link Item"]
```

## Shared Design Principles

### Caller-Owned State

The module keeps application state at the boundary. Modal visibility, dirty-state calculation, action results, and installation-link production remain with the consumer. The components receive props or callbacks and expose predictable rendering and interaction behavior.

### Accessible Defaults

The components add semantics where they own the relevant element:

- `MobileAppQr` exposes the SVG as an image with a URL-specific accessible label.
- `Modal` uses dialog semantics and marks the backdrop as hidden from assistive technology.
- `UnsavedChangesChip` uses `role="status"` to announce the dirty-state indicator.
- The default more-actions trigger receives an accessible label.

Consumers remain responsible for meaningful labels on custom triggers, dialog relationships where required, and descriptive action text.

### Explicit Dismissal Semantics

Modal dismissal can occur through Escape, a backdrop click, a Cancel button, or a programmatic close. Dirty forms should route all of those paths through `guardedClose`; otherwise one unguarded path can discard edits silently. The more-actions menu similarly distinguishes disabled items from enabled callbacks and links.

### Deprecated Surface Awareness

Both the legacy `Modal` and `MoreActionsMenu` are marked deprecated in their source files. New modal work should prefer the `ModalV2` family, and new action menus should prefer the `ActionsMenu*` family. The legacy components remain documented because existing consumers may depend on their behavior.

## Typical Interaction Flows

### Dirty Form Close

```mermaid
sequenceDiagram
    participant User
    participant Host as Form Modal
    participant Guard as useGuardedClose
    participant Dialog as Confirmation Dialog
    User->>Host: Click Cancel or press Escape
    Host->>Guard: Invoke guardedClose
    Guard->>Dialog: Open only when form is dirty
    User->>Dialog: Choose Cancel or Confirm
    Dialog-->>Guard: Resolve boolean decision
    alt Confirmed
        Guard->>Host: Invoke onClose
    else Cancelled
        Guard-->>Host: Keep modal open
    end
```

### Secondary Action Selection

```mermaid
flowchart TD
    Start["User Activates More Actions Trigger"] --> Menu["Dropdown Opens"]
    Menu --> Item["Select Action Item"]
    Item --> Kind{{"Has href?"}}
    Kind -->|"Yes"| Navigate["Navigate Through Real Link"]
    Kind -->|"No"| Invoke["Invoke onClick Callback"]
    Kind -->|"Disabled"| Block["Prevent Activation"]
```

## Integration Guidance

- Use [Mobile App Qr](mobile_app_qr.md) when the installation service already supplies the encoded artwork. Do not regenerate or reinterpret the QR path in the view component.
- Use [Modal Guarded Close](modal_guarded_close.md) for forms that can become dirty. Render its returned `dialog` and use `guardedClose` for every dismissal path.
- Treat [Modal](modal.md) as a compatibility primitive. New dialog requirements involving focus management, sizing, keyboard insets, or nested stacking should use the newer modal family.
- Treat [More Actions Menu](more_actions_menu.md) as a compatibility adapter. Prefer the replacement actions-menu family for new grouped, checkbox, submenu, or richer action requirements.

## Maintenance Invariants

When changing this module, preserve these boundaries:

1. Components must not silently take ownership of caller state or business mutations.
2. Confirmation promises must settle exactly once, including cancellation and host unmount.
3. Dirty forms must not invoke their final close callback before confirmation succeeds.
4. QR artwork, URL, viewBox, and quiet-zone geometry must remain a producer-owned contract.
5. Disabled menu items must be blocked behaviorally, not only styled as disabled.
6. Deprecated components should not be extended when the documented replacement already provides the required behavior.

## Source Locations

The implementation files are in the repository's Frontend Core package:

- [Mobile App Qr source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/mobile-app-qr.tsx)
- [Modal Guarded Close source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/modal-guarded-close.tsx)
- [Modal source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/modal.tsx)
- [More Actions Menu source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/more-actions-menu.tsx)
