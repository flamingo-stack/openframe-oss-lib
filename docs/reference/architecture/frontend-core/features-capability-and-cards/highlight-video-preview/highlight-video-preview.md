# Highlight Video Preview

The Highlight Video Preview module provides a reusable client-side React component for displaying, uploading, and deleting a highlight video. It standardizes the highlight-video experience for entities such as Customer Interview and Product Release while allowing each caller to supply its own video-preview renderer and upload implementation.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is implemented in `src/components/features/highlight-video-preview.tsx`.

## Purpose and Responsibilities

Highlight Video Preview coordinates the presentation and lifecycle controls for a single highlight video:

- Displays a configurable label and an optional empty-state message.
- Marks videos whose source is `ai_generated` with the shared AI-generated badge.
- Formats and displays a known duration in `minutes:seconds` form.
- Opens a browser file picker restricted to video MIME types.
- Delegates file persistence to the caller through `onUpload`.
- Disables the upload action and changes its text while an upload is in progress.
- Delegates deletion to the caller through `onDelete`.
- Delegates actual video rendering to `renderVideoPreview`.
- Renders an empty state when no video URL is available.

The component is deliberately orchestration-oriented. It does not upload files itself, manage server state, or prescribe a specific video player implementation.

## Architecture Overview

```mermaid
flowchart TD
    Caller["Entity Editor or Form"] --> Preview["Highlight Video Preview"]
    Preview --> Metadata["Label, Source Badge, and Duration"]
    Preview --> Picker["Browser Video File Picker"]
    Preview --> Renderer["Caller Supplied Video Preview"]
    Preview --> Empty["Empty State"]
    Picker --> Upload["onUpload File Handler"]
    Renderer --> Delete["onDelete Handler"]
    Upload --> State["Caller Upload State"]
    State --> Preview
```

The caller owns the integration boundary. It supplies the current video metadata and callbacks, then updates the props after upload or deletion completes. The module owns the consistent controls and layout around those operations.

## Component Location and Export

The implementation is a client component because it creates a browser file input and responds to user interaction. It exports:

- `HighlightVideoPreviewProps`, the public TypeScript interface.
- `HighlightVideoPreview`, the named React component.
- `HighlightVideoPreview` as the default export.

The component is published as part of the frontend-core package. The source module is the feature file at `openframe-frontend-core/src/components/features/highlight-video-preview.tsx`.

## Public API

### Highlight Video Preview Props

| Prop | Type | Default | Description |
|---|---|---|---|
| `highlightVideoUrl` | `string \| null` | `undefined` | URL of the current highlight video. Its presence selects the preview branch. |
| `highlightVideoThumbnail` | `string \| null` | `undefined` | Optional thumbnail URL passed to the preview renderer. |
| `highlightVideoDurationMs` | `number \| null` | `undefined` | Duration in milliseconds. A truthy value is formatted and shown as a badge. |
| `highlightVideoSource` | `'manual' \| 'ai_generated' \| null` | `undefined` | Identifies how the video was produced. Only `ai_generated` changes the visible metadata. |
| `onUpload` | `(file: File) => Promise<string>` | Required | Persists the selected file and returns its uploaded URL. |
| `onDelete` | `() => Promise<void>` | Required | Removes the current highlight video. |
| `isUploading` | `boolean` | `false` | Disables upload and changes the button label to `Uploading...` when true. |
| `label` | `string` | `Highlight Video` | Custom label shown beside the metadata badges. |
| `emptyMessage` | `string` | `No highlight video yet. Use AI generation above or upload manually.` | Text displayed when `highlightVideoUrl` is absent. |
| `uploadProgressComponent` | `ReactNode` | `undefined` | Optional caller-rendered progress UI placed beneath the header. |
| `renderVideoPreview` | `(props) => ReactNode` | Required | Renders the video preview using the URL, title, optional thumbnail, and delete callback supplied by the module. |

The callback argument supplied to `renderVideoPreview` has this shape:

```typescript
type RenderVideoPreviewProps = {
  videoUrl: string;
  title: string;
  thumbnailUrl?: string;
  onDelete: () => Promise<void>;
};
```

The component always supplies `title: 'Highlight Video'`. A caller can therefore reuse a shared player or provide an entity-specific preview without changing the upload and metadata behavior.

## Rendering Behavior

The component renders a vertical layout with three possible regions:

1. A header containing the label, optional metadata badges, and upload button.
2. The optional upload-progress region.
3. Either the caller-provided video preview or the empty-state paragraph.

### Header Metadata

The label is rendered through the shared `Label` UI component. When `highlightVideoSource` equals `ai_generated`, the header includes `AIGeneratedBadge`, which visually identifies the asset as AI generated. The badge is absent for `manual`, `null`, and `undefined` sources.

When `highlightVideoDurationMs` is truthy, the value is passed to `formatDuration`. The formatter converts milliseconds into a simple `minutes:seconds` string:

```typescript
const minutes = Math.floor(ms / 60000);
const seconds = Math.floor((ms % 60000) / 1000);
return `${minutes}:${String(seconds).padStart(2, '0')}`;
```

Because the render condition is truthiness-based, a duration of `0` does not produce a duration badge. Positive durations are displayed, including values shorter than one minute as values such as `0:05`.

### Upload Control

The upload button uses the shared `Button` component and an upload icon. Clicking it creates an in-memory `input` element with:

- `type = 'file'`
- `accept = 'video/*'`

The input is clicked programmatically, so no persistent file-input element is rendered. When the user selects a file, the first selected file is passed to `onUpload`. Cancelling the picker results in no callback invocation.

The component does not validate file size, extension, codec, duration, or upload errors. Those concerns belong to the caller or the upload service.

### Upload Progress

`uploadProgressComponent` is rendered unconditionally at its insertion point, including when it is `undefined` and when no upload is active. This lets callers render custom progress, status, or retry UI without requiring the component to know the upload protocol.

`isUploading` affects only the upload button in this component:

- `false`: button text is `Upload Highlight` and the button is enabled.
- `true`: button text is `Uploading...` and the button is disabled.

The component does not internally set `isUploading`; the caller must update it around the asynchronous `onUpload` operation.

### Existing Video and Empty State

When `highlightVideoUrl` is truthy, the component calls `renderVideoPreview` with:

- `videoUrl`: the current URL.
- `title`: `Highlight Video`.
- `thumbnailUrl`: the thumbnail URL, or `undefined` when the prop is `null` or absent.
- `onDelete`: the original asynchronous delete callback.

When the URL is absent, the component renders the configured `emptyMessage` in an italic secondary-text paragraph. A thumbnail without a video URL does not independently render a preview.

## Upload Flow

```mermaid
sequenceDiagram
    participant User
    participant Preview as Highlight Video Preview
    participant Browser as Browser File Picker
    participant Caller as Parent Integration
    participant Storage as Upload Service

    User->>Preview: Selects Upload Highlight
    Preview->>Browser: Opens video file picker
    Browser-->>Preview: Returns selected File
    Preview->>Caller: Calls onUpload with File
    Caller->>Storage: Uploads file
    Storage-->>Caller: Returns uploaded URL
    Caller-->>Preview: Updates URL and upload state
    Preview-->>User: Shows preview and refreshed metadata
```

The callback returns a string URL, but the component does not consume the returned value directly. The caller is responsible for storing that URL and passing it back through `highlightVideoUrl`.

## Delete Flow

```mermaid
flowchart TD
    Existing["Existing Highlight Video"] --> Renderer["renderVideoPreview"]
    Renderer --> DeleteAction["User Selects Delete"]
    DeleteAction --> Callback["onDelete()"]
    Callback --> Persistence["Caller Deletes or Unlinks Asset"]
    Persistence --> ParentState["Caller Updates Video URL"]
    ParentState --> EmptyState["Highlight Video Preview Shows Empty State"]
```

The module passes `onDelete` to the preview renderer but does not wrap, await, or handle the promise. The supplied renderer or its parent integration should provide any confirmation, loading indicator, error handling, and state refresh behavior required by the product.

## Integration Contract

A typical integration follows this sequence:

1. Read the entity's current highlight-video URL, thumbnail, duration, and source.
2. Track upload state in the parent and pass it as `isUploading`.
3. Implement `onUpload` to validate and persist the selected `File`.
4. Store the URL returned by the upload service in parent state or the entity form.
5. Implement `onDelete` to remove or clear the asset.
6. Pass a player-specific `renderVideoPreview` implementation.
7. Supply `uploadProgressComponent` when the upload process exposes progress details.

The component is suitable for both generated and manually uploaded videos. AI generation can occur outside this module; once a generated asset has a URL and metadata, setting `highlightVideoSource` to `ai_generated` adds the corresponding badge.

## State and Error Boundaries

Highlight Video Preview is intentionally stateless with respect to persistence. The following responsibilities remain outside the component:

- Uploading bytes and obtaining a URL.
- Updating entity state after upload.
- Deleting the remote asset.
- Tracking upload progress.
- Handling rejected files and upload failures.
- Showing upload or deletion errors.
- Confirming destructive deletion.
- Selecting and implementing the video player.
- Handling playback failures, captions, and fullscreen behavior.

An `onUpload` rejection propagates through the asynchronous event handler. Since the component does not render an internal error state, callers should catch errors in their upload integration and restore their upload state in a `finally` path. The same principle applies to `onDelete` in the supplied preview renderer.

## Data Flow Summary

```mermaid
flowchart LR
    Entity["Entity Video Data"] --> Props["Highlight Video Preview Props"]
    Props --> Metadata["Header Metadata"]
    Props --> Branch{{"Video URL Present?"}}
    Branch -->|"Yes"| Preview["Rendered Video Preview"]
    Branch -->|"No"| Message["Empty Message"]
    User["User Selects File"] --> UploadCallback["onUpload"]
    UploadCallback --> Uploaded["Uploaded URL"]
    Uploaded --> Entity
    Preview --> DeleteCallback["onDelete"]
    DeleteCallback --> Entity
```

The URL is the primary rendering switch. Other metadata enriches the existing-video branch but cannot create a preview without a URL.

## Accessibility and User Experience

The upload button is a real button with an explicit `type="button"`, preventing accidental form submission when the component is placed inside a form. The native file picker handles file selection. The label, button text, empty message, and metadata badges provide visible context for the current state.

The supplied `renderVideoPreview` implementation remains responsible for accessibility details specific to playback, including a meaningful video title, keyboard-accessible controls, captions where applicable, and an accessible delete action.

## Testing Considerations

Tests for an integration using Highlight Video Preview should cover:

- The default label and empty-state message.
- Custom `label` and `emptyMessage` values.
- Rendering of the AI-generated badge only for `ai_generated`.
- Duration formatting for seconds, minute boundaries, and multi-minute values.
- Omission of the duration badge for missing or zero duration.
- Opening the file picker with `type="file"` and `accept="video/*"`.
- No upload callback when the picker is cancelled.
- Passing the selected `File` to `onUpload`.
- Disabled upload behavior during `isUploading`.
- Rendering of `uploadProgressComponent`.
- Correct arguments passed to `renderVideoPreview`.
- Conversion of a `null` thumbnail to `undefined` for the renderer.
- Empty-state rendering when the URL is missing.
- Propagation and caller-side handling of upload and deletion failures.

## Design Trade-Offs

The component centralizes only presentation and interaction primitives. This keeps it reusable across entity types and avoids coupling it to a particular API, storage provider, player, or state-management library. The trade-off is that callers must implement lifecycle state and failure handling themselves.

The programmatically created file input keeps the rendered markup small and makes the upload button the primary interaction surface. The trade-off is that file-input configuration and selection handling are internal, so callers customize validation and advanced picker behavior through `onUpload` rather than through input props.

## Related Feature Boundaries

Highlight Video Preview is the shared preview and manual-upload boundary. A surrounding highlight-video section or combined generation section may own AI generation, entity persistence, and layout composition. A video player or hover-preview feature may own playback behavior. Those responsibilities should remain in their respective integrations rather than being duplicated in this module.
