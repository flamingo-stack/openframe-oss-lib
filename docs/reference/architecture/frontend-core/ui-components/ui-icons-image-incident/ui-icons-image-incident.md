# Ui Icons Image Incident

The Ui Icons Image Incident module is a small, reusable UI surface within the OpenFrame frontend core library. It combines three concerns that commonly appear together in operational interfaces:

- **Icon collections** presented as compact visual blocks.
- **Image selection and replacement** with drag-and-drop, keyboard access, validation, previews, and authenticated image loading.
- **Incident progress feeds** that distinguish active work, completed work, approval, and work waiting for a person.

The module is implemented in TypeScript and React under `openframe-frontend-core/src/components/ui`. Its public component contracts are exported through the frontend core package, published as `@flamingo-stack/openframe-frontend-core`.

## Module Scope

The module contains the following public contracts:

| Component contract | Responsibility |
| --- | --- |
| `IconsBlockProps` | Describes a horizontal collection of icon placeholders with small, medium, or large sizing. |
| `ImageUploaderProps` | Configures image selection, drop handling, validation, preview rendering, replacement, removal, and loading states. |
| `IncidentFeedItem` | Describes one incident in an incident feed. |
| `IncidentFeedProps` | Configures the incident collection, status labels, empty state, anchoring, and layout class. |
| `IncidentStatusLineProps` | Configures the normalized visual status line for one incident. |

The implementation is intentionally presentational. `ImageUploader` emits the selected `File` but does not upload it, while `IncidentFeed` receives already-prepared incident data and caller-owned status copy.

## Architecture Overview

```mermaid
flowchart TD
    Consumer["Feature Consumer"] --> Icons["IconsBlock"]
    Consumer --> Uploader["ImageUploader"]
    Consumer --> Feed["IncidentFeed"]
    Uploader --> Validation["Accept and Size Validation"]
    Uploader --> Preview["Authenticated Image Preview"]
    Uploader --> Actions["Replace and Remove Actions"]
    Feed --> ItemModel["IncidentFeedItem"]
    Feed --> Status["IncidentStatusLine"]
    Status --> StatusLine["Shared StatusLine"]
    Feed --> Empty["AnalyzingState Empty State"]
```

The components share the frontend core design system rather than creating isolated styling primitives. The image uploader uses the shared field wrapper, button, image shim, icons, media-type utilities, and authenticated image hook. The incident feed delegates status rendering to `StatusLine` and empty-feed rendering to `AnalyzingState`. The icon block uses the shared `cn` class composition utility.

## Icons Block

`IconsBlock` renders an inline, horizontally aligned group of visual tiles. It accepts ordinary HTML `div` attributes, so consumers can add accessibility attributes, test identifiers, event handlers, and additional classes without changing the component.

### Rendering Behavior

- `icons` defaults to an empty array.
- Each entry produces one rounded tile. The current implementation uses a visual placeholder inside the tile rather than interpreting the string as an icon asset.
- `size` defaults to `md`.
- The size mapping is fixed: `sm` uses `h-4 w-4`, `md` uses `h-6 w-6`, and `lg` uses `h-8 w-8`.
- The root layout is a flex row with centered items and a consistent gap.
- The component forwards its ref to the root `HTMLDivElement`.

```mermaid
flowchart LR
    IconInput["icons string array"] --> Map["Map each entry"]
    Size["size sm, md, or lg"] --> Tile["Sized secondary tile"]
    Map --> Tile
    Tile --> Placeholder["Primary-tinted placeholder"]
    Placeholder --> IconRow["Inline icon row"]
```

### Usage Contract

The `icons` values currently control the number of rendered tiles, not the tile contents. Consumers that need meaningful icon artwork should treat this component as a layout placeholder or pair it with a future icon-rendering implementation rather than assuming that an icon name is resolved automatically.

## Image Uploader

`ImageUploader` provides a controlled image-selection surface. The parent owns the current value and receives a `File` through `onChange`; upload, persistence, and server-side error handling remain outside the component.

### State Model

The component derives its behavior from four inputs:

1. **Value state**: `value` determines whether the preview state is shown.
2. **Interaction state**: `disabled` and `loading` determine whether selection and actions are available.
3. **Pointer state**: drag and pressed state update the empty dropzone styling.
4. **Validation state**: local validation errors take precedence over the external `error` prop when present.

```mermaid
stateDiagram-v2
    [*] --> Empty
    Empty --> Empty : invalid file
    Empty --> Preview : accepted file via onChange
    Empty --> LoadingEmpty : loading
    LoadingEmpty --> Empty : loading ends
    Preview --> Preview : replace image
    Preview --> Empty : remove image
    Preview --> LoadingPreview : loading
    LoadingPreview --> Preview : loading ends
    Empty --> DisabledEmpty : disabled
    Preview --> DisabledPreview : disabled
```

### File Selection and Validation

The component supports both a hidden native file input and drag-and-drop:

- Clicking the empty surface opens the file picker.
- Pressing Enter or Space on the empty, focusable surface opens the file picker.
- Drag enter and drag over events activate the dropzone state.
- Dropping a file validates the first dropped file.
- After native selection, the input value is reset so selecting the same file again can trigger another change event.

Validation occurs before `onChange`:

1. The file must match `accept`, unless the value is empty or `*/*`.
2. Extension patterns such as `.png` are matched against the lowercased filename.
3. Exact MIME patterns are matched against the file MIME type.
4. Wildcard MIME patterns such as `image/*` use the MIME type and the shared `fileMediaType` fallback, which supports files whose browser-reported MIME type is empty.
5. The file size must not exceed `maxSize`.

The default maximum size is 25 MB. Invalid files produce either `Unsupported file type` or a formatted maximum-size error and do not reach `onChange`.

### Preview and Authenticated Sources

When `value` is present, the component stays in preview mode even if the resolved image source is temporarily unavailable. `useAuthedImageSrc` transforms gateway image URLs into authenticated blob URLs where a native image request cannot attach an authorization header. Blob URLs and data URLs pass through unchanged.

The preview uses the project image shim with `unoptimized`, because authenticated blob URLs cannot be fetched by an image optimizer. `objectFit` controls the preview presentation and defaults to `cover`. `aspectRatio` replaces the default fixed height when supplied.

### Actions and Accessibility

The preview state can expose two actions:

- **Replace image**: opens the file picker again.
- **Remove image**: invokes `onRemove`, when provided.

The action buttons stop propagation so clicking them does not activate the surrounding dropzone. The empty state exposes button semantics only while it is interactive. `aria-disabled` communicates disabled or loading behavior, while the action buttons provide explicit labels for assistive technology.

### Loading and Error Presentation

Loading disables interaction and renders a spinner. In the empty state, the spinner replaces the upload prompt. In preview state, it appears as an overlay above the image. The component passes the selected error to `FieldWrapper`, allowing field-level error presentation to remain consistent with other controls.

## Incident Feed

`IncidentFeed` presents incidents oldest first while keeping the newest incident expanded. Earlier incidents collapse into compact rows, reducing visual noise as an agent processes more work. An incident with `waiting` status remains expanded even when newer items arrive, because it requires human attention.

### Incident Data Model

Each `IncidentFeedItem` contains:

- `id`: stable React key.
- `title`: primary incident description.
- `status`: one of `working`, `fixed`, `waiting`, or `approved`.
- `source`: optional source tag such as a log or diagnostic system.
- `detail`: optional explanatory line for an expanded item.
- `time`: optional display-only clock label for item metadata.
- `avatar`: optional React content rendered before the title.

`statusLabels` is supplied separately as a record keyed by status. This keeps wording, localization, and product-specific copy under the caller's control.

### Expansion Rules

For an item at index `index`, the feed opens the item when either condition is true:

- It is the final item in the input array.
- Its status is `waiting`.

All other items render as collapsed rows with metadata, title, and status line. An empty feed renders `AnalyzingState` only when `emptyLabel` is supplied.

```mermaid
flowchart TD
    Start["Read incident items"] --> HasItems{{"Items present?"}}
    HasItems -->|"No"| EmptyCheck{{"emptyLabel supplied?"}}
    EmptyCheck -->|"Yes"| Analyze["Render analyzing state"]
    EmptyCheck -->|"No"| Nothing["Render empty frame"]
    HasItems -->|"Yes"| Select["Evaluate each item"]
    Select --> OpenCheck{{"Newest or waiting?"}}
    OpenCheck -->|"Yes"| Expanded["Render expanded incident"]
    OpenCheck -->|"No"| Collapsed["Render collapsed row"]
    Expanded --> Status["Render status line"]
    Collapsed --> Status
```

### Status Normalization

`IncidentStatusLine` translates incident domain statuses into shared `StatusLine` tones:

| Incident status | Status line tone | Meaning |
| --- | --- | --- |
| `working` | `working` | Agent or system work is in progress. |
| `waiting` | `waiting` | A person needs to review or act. |
| `fixed` | `success` | The incident is resolved. |
| `approved` | `success` | The resolved action has also been approved. |

The component receives the displayed label from the caller and only owns the tone mapping. This prevents duplicated status-color logic while allowing each product surface to choose its wording.

## Layout and Anchoring

The feed frame fills available vertical space, hides overflow, and uses consistent padding. The default `top` anchor grows downward. The `bottom` anchor adds bottom justification and a top fade mask, which is suitable for a short card where the newest incident should remain near the bottom while older rows recede visually.

The optional `className` on both `IconsBlock` and `IncidentFeed` is merged with the component defaults through `cn`. The image uploader exposes separate classes for its field wrapper and dropzone so consumers can customize outer layout without losing the component's internal behavior.

## Integration Boundaries

The module depends on shared frontend-core primitives and utilities:

- `cn` for class composition.
- `FieldWrapper` for field labels and errors.
- `Button` for preview actions.
- `StatusLine` for normalized status presentation.
- `AnalyzingState` for the feed's empty processing state.
- `useAuthedImageSrc` for bearer-mode image previews.
- `fileMediaType` and `IMAGE_FILE_ACCEPT` for media validation defaults.
- The project image shim and image sizing constants for preview rendering.

These dependencies are implementation boundaries rather than additional responsibilities of the module. Consumers should provide upload orchestration, persistence, incident polling or streaming, localization, and domain-specific navigation outside these components.

## Operational Considerations

- Treat `onChange` as a handoff of an unpersisted file. The parent must upload or otherwise process it.
- Keep `value` synchronized with the upload result to transition the uploader into preview mode.
- Use `loading` while an upload or image replacement is being processed to prevent duplicate actions.
- Provide `onRemove` only when removal is supported; omitting it intentionally hides the remove action.
- Supply stable incident IDs because they are used as React keys.
- Keep incident items in oldest-first order to preserve the feed's expansion semantics.
- Always supply labels for all four incident statuses when rendering `IncidentStatusLine` through the feed.
- Prefer `waiting` for incidents that must remain visible until a person acts.

## Package and Repository Context

The module belongs to the frontend portion of the OpenFrame OSS Library. The repository publishes the frontend core package as `@flamingo-stack/openframe-frontend-core` version `0.0.108`. The package is consumed by the OpenFrame OSS Frontend, so changes to these public contracts should be treated as cross-repository API changes.

For implementation details, use the source paths named in this document as the authoritative locations within the frontend core package. No upload endpoint, incident API route, or persistence contract is defined by this module.
