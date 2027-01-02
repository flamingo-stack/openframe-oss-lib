# Ui Admin Form

The Ui Admin Form module provides a reusable right-side administration drawer for editing records in OpenFrame's frontend. It combines a resizable drawer, semantic form submission, loading placeholders, save-state controls, error presentation, footer actions, and an in-place unsaved-changes confirmation flow.

The module currently exposes one public contract: `AdminFormDrawerProps`. The implementation is the `AdminFormDrawer` component in the Frontend Core library's UI components.

## Module Scope

Ui Admin Form is a presentation and interaction component. It does not fetch records, validate domain fields, persist data, or decide whether a user is authorized to save. The consuming feature supplies the form fields as `children`, controls the open state, and implements the save and close callbacks.

The component is designed for dense or lengthy administrative editors where the list or page behind the editor should remain visible. It uses a right-side drawer rather than a modal and allows the administrator to resize the panel on larger screens.

## Architecture Overview

The component coordinates four groups of responsibilities:

- **Drawer shell:** Opens and closes the right-side panel, renders the title area, and manages the resizable content surface.
- **Form surface:** Provides a real form, prevents the browser's default submission, and routes valid submissions to `onSave`.
- **Async feedback:** Replaces the form body with skeleton fields while data is loading and disables saving during loading or persistence.
- **Editing safeguards:** Tracks the local confirmation state and asks whether to keep editing or discard changes when a dirty form is closed.

```mermaid
flowchart TD
    Consumer["Administrative feature"] --> Props["AdminFormDrawerProps"]
    Props --> DrawerShell["Right-side Drawer"]
    DrawerShell --> Header["Title and subtitle"]
    DrawerShell --> Body["Drawer body"]
    Body --> Loading["LoadingRegion and UnifiedSkeleton"]
    Body --> FormSurface["Form and supplied children"]
    DrawerShell --> Footer["Footer actions and status"]
    Footer --> Save["Save button"]
    Footer --> Cancel["Cancel button"]
    Footer --> Guard["Unsaved changes confirmation"]
    Save --> Consumer
    Cancel --> Consumer
    Guard --> Consumer
```

## Component Location and Dependencies

Ui Admin Form belongs to the `frontend-core` library under the UI components area. Its implementation imports the following internal UI primitives:

| Dependency | Role in Ui Admin Form |
| --- | --- |
| `Drawer`, `DrawerBody`, `DrawerContent`, `DrawerDescription`, `DrawerHeader`, `DrawerTitle` | Provide the panel, accessible heading structure, right-side placement, and resize behavior. |
| `Form` | Hosts the editor fields and supplies the form submission boundary. |
| `Button` | Renders Cancel, Discard, Keep editing, and Save actions. |
| `LoadingRegion` | Announces the loading state around the placeholder fields. |
| `UnifiedSkeleton` | Renders label and input-shaped loading placeholders. |
| `UnsavedChangesChip` | Shows that edits exist and optionally describes what changed. |
| React `useId` | Creates a stable identifier that associates the footer Save button with the form. |
| React `useState` | Stores whether the discard confirmation is active. |

These dependencies are composed locally. The module does not introduce a data-access layer, global store, or network client.

## Public Contract

### `AdminFormDrawerProps`

`AdminFormDrawerProps` defines the data, callbacks, content, and state required by the drawer.

| Property | Type | Default | Description |
| --- | --- | --- | --- |
| `title` | `ReactNode` | Required | Primary drawer heading. |
| `subtitle` | `ReactNode` | None | Secondary context below the heading, such as the record name or purpose of the editor. |
| `isOpen` | `boolean` | Required | Determines whether the drawer is open. |
| `onClose` | `() => void` | Required | Called after a direct close or after the user confirms discarding dirty edits. |
| `onSave` | `() => void` | Required | Called for an accepted form submission. Persistence is implemented by the consumer. |
| `saveLabel` | `string` | Required | Visible label for the primary Save button. |
| `canSave` | `boolean` | `true` | Controls whether saving is permitted. It also gates submit handling and disables Save. |
| `saving` | `boolean` | `false` | Indicates that save work is in progress. It blocks close requests and displays the Save loading state. |
| `loading` | `boolean` | `false` | Indicates that the record or editor data is still being fetched. It replaces children with loading placeholders. |
| `error` | `string \\| null` | `null` | Error text rendered in an alert region above the footer. |
| `footerExtras` | `ReactNode` | None | Secondary actions aligned to the left side of the footer, such as Delete or Preview. |
| `footerActions` | `ReactNode` | None | Additional primary or contextual actions placed beside Save. |
| `footerStatus` | `ReactNode` | None | Status content shown before the dirty indicator and action buttons. |
| `dirty` | `boolean` | `false` | Indicates unsaved edits and enables the guarded-close flow. |
| `dirtyDetail` | `string` | None | Optional description passed to the unsaved-changes chip. |
| `defaultWidth` | `number` | `760` | Initial drawer width in pixels. |
| `storageKey` | `string` | None | Key used by the drawer to remember the user's resized width. |
| `children` | `ReactNode` | Required | The administrative form fields rendered inside the form when not loading. |

## Rendering Structure

The rendered structure follows a stable order so that the title, form content, error state, and actions remain predictable for both users and feature code.

```mermaid
flowchart TD
    Root["Drawer"] --> Content["DrawerContent: right side"]
    Content --> DrawerHeaderNode["DrawerHeader"]
    DrawerHeaderNode --> DrawerTitleNode["DrawerTitle"]
    DrawerHeaderNode --> DrawerDescriptionNode["Optional subtitle"]
    Content --> DrawerBodyNode["DrawerBody"]
    DrawerBodyNode --> FormNode["Form"]
    FormNode --> BodyState{{"Loading?"}}
    BodyState -->|"Yes"| Skeletons["LoadingRegion with six skeleton rows"]
    BodyState -->|"No"| Children["Consumer-provided children"]
    Content --> ErrorNode["Optional alert error"]
    Content --> FooterNode["Footer"]
    FooterNode --> Confirming{{"Confirming discard?"}}
    Confirming -->|"Yes"| ConfirmFooter["Keep editing and Discard"]
    Confirming -->|"No"| ActionFooter["Extras, status, dirty chip, actions, Cancel, Save"]
```

## Form Submission Behavior

The component creates a unique `formId` with `useId`. The form is rendered in the drawer body, while the Save button is rendered in the footer. The Save button uses the generated identifier through its `form` property and has `type="submit"`, making the form association the single activation path for saving.

On submit, the component:

1. Prevents the browser's default submission behavior.
2. Checks `canSave`.
3. Checks that `saving` is false.
4. Calls `onSave` only when both checks pass.

This means a consumer can keep the Save button visible while disabling submission during validation, permission checks, incomplete required fields, or another domain-specific condition.

```typescript
<AdminFormDrawer
  title="Edit organization"
  subtitle={organizationName}
  isOpen={isOpen}
  onClose={closeEditor}
  onSave={saveOrganization}
  saveLabel="Save organization"
  canSave={isValid}
  saving={isSaving}
  loading={isLoading}
  error={saveError}
  dirty={hasChanges}
  dirtyDetail="Organization settings"
>
  <OrganizationFields />
</AdminFormDrawer>
```

The component also intercepts Enter key handling for controls that carry `data-no-submit-on-enter="true"`. For those controls, Enter is prevented so an interaction such as a multiline editor command or custom selection action does not unintentionally submit the entire form.

## Loading State

When `loading` is true, the component does not render `children`. Instead, it renders a `LoadingRegion` containing six field-shaped placeholder rows. Each row has a short label skeleton and a full-width input skeleton.

The placeholder label widths cycle through a fixed set of values to avoid making every row appear identical. The loading state also disables Save through the footer button, so a partially initialized record cannot be submitted.

Loading is independent from `saving`:

- `loading` means the editor's initial data is not ready.
- `saving` means a submitted change is being persisted.
- Both states prevent an effective save action, but only `saving` prevents close requests.

## Save and Close State Flow

```mermaid
stateDiagram-v2
    [*] --> Open
    Open --> Open: "Edit fields"
    Open --> Saving: "Submit when canSave"
    Open --> Closing: "Close when clean"
    Open --> Confirming: "Close when dirty"
    Saving --> Open: "saving becomes false"
    Saving --> Saving: "Close request ignored"
    Confirming --> Open: "Keep editing"
    Confirming --> Closed: "Discard"
    Closing --> Closed: "onClose callback"
    Closed --> [*]
```

### Save State

The Save button is disabled when any of the following is true:

- `saving` is true.
- `loading` is true.
- `canSave` is false.

While `saving` is true, the button also receives its loading presentation. The submit handler repeats the `canSave` and `saving` checks, so the behavior is protected even if submission is triggered through keyboard interaction rather than a direct button click.

### Close State

Close requests can originate from the drawer's open-state change or from the Cancel button. Both routes use the same `requestClose` logic:

1. If `saving` is true, do nothing.
2. If `dirty` is true, show the inline footer confirmation.
3. Otherwise, call `onClose` immediately.

The unsaved-changes confirmation stays inside the drawer footer. It presents Keep editing and Discard actions rather than opening a second confirmation dialog beneath the drawer. This preserves the drawer's visual priority and avoids a layered modal interaction.

## Footer Composition

In its normal state, the footer has two flex groups:

- The left group renders `footerExtras`.
- The right group renders `footerStatus`, the dirty chip when applicable, `footerActions`, Cancel, and Save.

When `dirty` is true, `UnsavedChangesChip` receives `dirtyDetail`. The component does not calculate whether the form is dirty; the consuming feature owns that state and supplies the result.

When confirmation is active, the normal footer actions are replaced by:

- A Discard unsaved changes message.
- Keep editing, which clears the local confirmation state.
- Discard, which clears the confirmation state and calls `onClose`.

## Responsive and Resizable Behavior

The drawer is configured with:

- Right-side placement.
- Resizing enabled.
- A default width of `760` pixels.
- A minimum width of `480` pixels.
- Optional persisted width through `storageKey`.

Below the medium breakpoint, the resize handle is effectively removed and the panel uses nearly the full viewport width through the `max-md:w-[calc(100vw-1rem)]` class. This gives mobile users a focused full-width editing surface while preserving a resizable split-panel experience on larger screens.

```mermaid
flowchart LR
    Viewport["Viewport"] --> Breakpoint{{"Below medium breakpoint?"}}
    Breakpoint -->|"Yes"| FullWidth["Nearly full-width drawer"]
    Breakpoint -->|"No"| DesktopPanel["Right-side resizable drawer"]
    DesktopPanel --> Width["Default 760px, minimum 480px"]
    Width --> Persistence["Optional remembered width via storageKey"]
```

## Accessibility and Interaction Semantics

The component supports accessible interaction through the primitives it composes:

- `DrawerTitle` supplies the drawer heading.
- `DrawerDescription` supplies an optional secondary description.
- `LoadingRegion` labels the loading content as `Loading`.
- The error message uses `role="alert"` so assistive technologies can announce it.
- The Save action is associated with the actual form, even though it is placed in the footer.
- The dirty confirmation uses explicit Keep editing and Discard labels.
- The Cancel action is disabled during saving to prevent closing while persistence is in flight.

The component does not provide field labels, validation messages, focus management for individual controls, or keyboard semantics for custom children. Those responsibilities remain with the form fields and the consuming feature.

## Data and Event Flow

```mermaid
sequenceDiagram
    participant Feature as "Admin feature"
    participant Drawer as "AdminFormDrawer"
    participant Form as "Form surface"
    participant User as "Administrator"

    Feature->>Drawer: "Provide record state and callbacks"
    Drawer->>User: "Render title, fields, and footer"
    User->>Form: "Edit fields"
    User->>Drawer: "Activate Save"
    Drawer->>Form: "Submit associated form"
    Form->>Drawer: "Check canSave and saving"
    Drawer->>Feature: "Call onSave"
    Feature->>Drawer: "Update saving or error state"
    User->>Drawer: "Request close"
    alt "Dirty edits"
        Drawer->>User: "Show Keep editing and Discard"
        User->>Drawer: "Choose Discard"
        Drawer->>Feature: "Call onClose"
    else "Clean editor"
        Drawer->>Feature: "Call onClose immediately"
    end
```

## Integration Guidance

A consuming feature should:

1. Keep `isOpen` controlled by its own state.
2. Provide a stable `onClose` callback that clears or resets the editor state as appropriate.
3. Set `loading` while the record being edited is being fetched.
4. Set `saving` for the complete persistence interval, including any required error handling.
5. Compute `canSave` from validation and authorization conditions.
6. Compute `dirty` from the editor's initial values and current values.
7. Put fields and field-level validation inside `children`.
8. Use `footerExtras`, `footerActions`, and `footerStatus` only for actions or status relevant to the current editor.
9. Pass a stable `storageKey` when the drawer width should be remembered for the same editing context.

The consumer should not rely on `AdminFormDrawer` to persist data or reset field values. `onSave` and `onClose` are intentionally callback-only contracts so the component can be reused for different administrative records and workflows.

## Failure and Edge Cases

- **Save while loading:** The footer disables Save, and the submit handler will not call `onSave` if the consumer triggers submission through another route while the loading state remains active.
- **Save while already saving:** The button is disabled and the submit handler ignores the duplicate submission.
- **Close while saving:** `requestClose` returns without calling `onClose`, keeping the editor open until persistence finishes.
- **Close with dirty edits:** The component stays open and replaces the normal footer with the discard confirmation.
- **Close without dirty edits:** `onClose` is called immediately.
- **Save error:** The consumer supplies `error`; the component renders it in an alert region but does not automatically close or clear the form.
- **No `storageKey`:** The drawer can still be resized for the current interaction, but width persistence is delegated to the drawer primitive and is not configured by Ui Admin Form.
- **Enter in a protected control:** A child control with `data-no-submit-on-enter="true"` prevents that Enter event from submitting the form.

## Testing Considerations

Tests for a feature using Ui Admin Form should verify the public behavior rather than the implementation details of the drawer primitives. Important cases include:

- The title and optional subtitle are rendered.
- Children render after loading completes.
- Loading displays the labeled loading region and prevents saving.
- Save invokes `onSave` only when `canSave` is true and `saving` is false.
- Save is disabled during loading and saving.
- Cancel closes a clean editor.
- Cancel on a dirty editor shows Keep editing and Discard.
- Keep editing returns to the normal footer without closing.
- Discard calls `onClose`.
- Close requests from the drawer shell follow the same dirty and saving guards as Cancel.
- Errors render with alert semantics.
- A control marked with `data-no-submit-on-enter="true"` does not submit on Enter.
- The generated form identifier correctly associates the footer Save button with the form.

## Design Boundaries

Ui Admin Form intentionally stops at the reusable editor frame. It does not define:

- A domain model or field schema.
- Form validation rules.
- A loading or saving data source.
- Dirty-state calculation.
- Authorization or permission checks.
- Toasts, navigation, or cache invalidation after save.
- A default footer action beyond the built-in Cancel and Save controls.

This boundary keeps the component suitable for organization settings, user administration, device configuration, and other record editors that share the same interaction model but have different domain behavior.
