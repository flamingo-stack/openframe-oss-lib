# Highlight Video Combined Section

The Highlight Video Combined Section is a client-side React component that provides the complete editing workflow for a generated or manually uploaded highlight video. It combines duration configuration, AI generation controls, video preview and replacement, upload progress, source metadata, and editable SRT subtitles into one reusable section.

The component is exported by the `@flamingo-stack/openframe-frontend-core` package and is designed for modal workflows such as Customer Interview and Product Release editing. Its implementation is in [`highlight-video-combined-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/highlight-video-combined-section.tsx).

## Responsibilities

Highlight Video Combined Section coordinates four concerns without owning persistence or media processing:

1. **Highlight configuration** — exposes the target duration and delegates duration editing to `HighlightConfigSection`.
2. **AI enrichment** — delegates generation, required-field validation, status rendering, and cancellation to `AIEnrichSection`.
3. **Video asset management** — displays the current asset, reports its source and duration, opens a native video-file picker, and delegates upload and deletion to the parent.
4. **Subtitle editing** — binds `SubtitlesEditor` to highlight-specific SRT content and identifies AI-generated captions.

It is an orchestration component. The parent remains responsible for API calls, storage, processing state, error handling, and rendering the actual video player through `renderVideoPreview`.

## Architecture Overview

```mermaid
flowchart TD
    Parent["Parent Modal or Feature"] --> Combined["Highlight Video Combined Section"]
    Combined --> Config["Highlight Config Section"]
    Combined --> Enrich["AI Enrich Section"]
    Combined --> Preview["Video Preview Renderer"]
    Combined --> Subtitles["Subtitles Editor"]
    Enrich --> Generate["onGenerateHighlight Callback"]
    Preview --> Upload["onUpload Callback"]
    Preview --> Delete["onDelete Callback"]
    Subtitles --> SubtitleChange["onSubtitlesChange Callback"]
    Generate --> Parent
    Upload --> Parent
    Delete --> Parent
    SubtitleChange --> Parent
```

The component assembles existing feature primitives rather than duplicating their internal behavior. The configuration and generation sections are rendered inside `AIEnrichSection` through its `configSlot`; the preview is intentionally supplied by the caller so the same orchestration component can work with different player implementations.

## Rendered Sections

### Configuration And Generation

The first rendered section is an `AIEnrichSection` configured with:

- A `HighlightConfigSection` in `configSlot`.
- A sparkle icon and the default title `Highlight Video`.
- A generated description based on the target duration when `description` is not supplied.
- A button labeled `Generate Highlight` or `Regenerate Highlight`, depending on `hasResult`.
- Processing, eligibility, required-field, status, disabled-message, and cancellation state.

The default description is derived as follows:

```typescript
const defaultDescription = `Generate a ${Math.floor(targetDurationSeconds / 60)}-minute summary video using Claude AI + Shotstack`;
```

The duration is converted from seconds to whole minutes with `Math.floor`. Therefore, a duration that is not an exact multiple of 60 is described using its truncated minute count. Callers that need different wording can provide `description` explicitly.

### Video Preview And Upload

The preview section contains a label, optional AI-generated badge, optional formatted duration, upload control, optional upload-progress content, and either a video preview or an empty-state message.

The video duration is supplied in milliseconds and displayed as `minutes:seconds`. Minutes are not capped at 59, so long videos are represented as values such as `60:05` rather than an hours-based format.

When a video URL exists, the component calls `renderVideoPreview` with:

- `videoUrl` — the current highlight URL.
- `title` — always `Highlight Video`.
- `thumbnailUrl` — the thumbnail, omitted when no thumbnail is available.
- `onDelete` — the parent-provided asynchronous deletion handler.

When no URL exists, the component renders `emptyMessage` instead of invoking the preview renderer.

### Highlight Subtitles

The final section is a `SubtitlesEditor` configured specifically for highlight captions:

- DOM id: `highlight-subtitles`.
- Label: `Highlight Subtitles (SRT)`.
- Content: `subtitles`.
- Change handler: `onSubtitlesChange`.
- AI-generated state: `isSubtitlesAIGenerated`.
- Helper text explaining AssemblyAI transcription, selectable player tracks, and manual editing.

This keeps highlight captions separate from the main video transcript. The parent should bind this field to the highlight SRT property, commonly named `highlight_srt_content`, rather than the primary video SRT property.

## Data Flow

```mermaid
sequenceDiagram
    participant User
    participant Combined as Highlight Video Combined Section
    participant Parent
    participant Service as Generation or Media Service
    participant Player as Caller Video Preview

    User->>Combined: Change target duration
    Combined->>Parent: onTargetDurationChange(seconds)
    User->>Combined: Start generation
    Combined->>Parent: onGenerateHighlight()
    Parent->>Service: Start highlight processing
    Service-->>Parent: Processing status and resulting media
    Parent-->>Combined: isProcessing, status, URL, thumbnail, duration
    Combined-->>User: Render status and highlight preview
    User->>Combined: Select a video file
    Combined->>Parent: onUpload(file)
    Parent->>Service: Upload file
    Service-->>Parent: Uploaded URL
    Parent-->>Combined: Updated highlightVideoUrl
    Combined->>Player: renderVideoPreview(video data)
    User->>Combined: Edit SRT content
    Combined->>Parent: onSubtitlesChange(value)
```

Generation and upload are callback-driven. Highlight Video Combined Section does not await the generation callback because generation is represented by the parent-controlled `isProcessing` and `status` props. Upload is awaited inside the file-input change handler, allowing the parent callback to return the uploaded URL even though the component does not use that returned value directly.

## Props Reference

### Configuration Props

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `targetDurationSeconds` | `number` | Required | Target duration used by the configuration control and default description. |
| `onTargetDurationChange` | `(seconds: number) => void` | Required | Receives duration changes from the configuration section. |
| `configDisabled` | `boolean` | `false` | Disables duration configuration. |

### Generation Props

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `onGenerateHighlight` | `() => void` | Required | Starts highlight generation in the parent workflow. |
| `isProcessing` | `boolean` | Required | Shows generation as active. |
| `canEnrich` | `boolean` | Required | Determines whether generation can be started. |
| `requiredFields` | `AIRequiredField[]` | Required | Fields displayed by the AI enrichment UI. |
| `status` | `'loading' \| 'success' \| 'error' \| undefined` | `undefined` | Current generation status. |
| `statusMessage` | `string` | `undefined` | Status text shown by the enrichment section. |
| `disabledMessage` | `string` | `Upload a video and run transcription first` | Explains why generation is unavailable. |
| `showCancel` | `boolean` | `true` | Controls whether cancellation is offered. |
| `onCancel` | `() => void` | `undefined` | Cancels active processing. |
| `isCancelling` | `boolean` | `false` | Indicates that cancellation is underway. |
| `hasResult` | `boolean` | `false` | Switches the default button label to `Regenerate Highlight`. |
| `title` | `string` | `Highlight Video` | Custom generation-section title. |
| `description` | `string` | Duration-based text | Custom generation-section description. |
| `buttonLabel` | `string` | Generated from `hasResult` | Custom generation button label. |
| `loadingLabel` | `string` | `Generating highlight...` | Label shown while generation is active. |

### Video Props

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `highlightVideoUrl` | `string \| null` | `undefined` | Current highlight video URL. |
| `highlightVideoThumbnail` | `string \| null` | `undefined` | Optional preview thumbnail. |
| `highlightVideoDurationMs` | `number \| null` | `undefined` | Duration displayed beside the preview label. |
| `highlightVideoSource` | `'manual' \| 'ai_generated' \| null` | `undefined` | Displays the AI-generated badge when set to `ai_generated`. |
| `onUpload` | `(file: File) => Promise<string>` | Required | Uploads a selected video and returns its URL. |
| `onDelete` | `() => Promise<void>` | Required | Deletes the current highlight video. |
| `isUploading` | `boolean` | `false` | Disables upload and changes the button label to `Uploading...`. |
| `previewLabel` | `string` | `Highlight Video` | Label shown above the preview. |
| `emptyMessage` | `string` | `No highlight video yet...` | Empty-state text when no URL exists. |
| `uploadProgressComponent` | `ReactNode` | `undefined` | Optional caller-rendered upload progress UI. |
| `renderVideoPreview` | function | Required | Renders the actual player or preview surface. |

### Subtitle And Layout Props

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `subtitles` | `string` | `undefined` | Highlight SRT content. |
| `onSubtitlesChange` | `(value: string) => void` | `undefined` | Receives edited SRT content. |
| `isSubtitlesAIGenerated` | `boolean` | `false` | Shows the AI-generated state in the subtitle editor. |
| `className` | `string` | `''` | Adds classes to the root layout container. |

## Upload Interaction

The upload button creates a native file input on demand instead of rendering a persistent input element:

```typescript
const input = document.createElement('input');
input.type = 'file';
input.accept = 'video/*';
input.onchange = async (event: Event) => {
  const target = event.target as HTMLInputElement;
  const file = target.files?.[0];
  if (!file) return;
  await onUpload(file);
};
input.click();
```

This has several behavioral implications:

- The browser limits selection to video media through `accept="video/*"`; the parent should still validate content type and size.
- Selecting no file is a no-op.
- The input is created for each click and is not retained in component state.
- The component does not catch upload errors. The parent should handle failures and update its own error or status UI.
- `isUploading` is controlled externally and is the mechanism used to prevent another upload while one is active.

## State And Control Flow

```mermaid
stateDiagram-v2
    [*] --> Empty
    Empty --> Generating: Generate callback accepted
    Empty --> Uploading: Video file selected
    Generating --> Generating: Parent reports processing
    Generating --> Ready: Parent supplies video URL
    Generating --> Empty: Generation completes without URL
    Generating --> Empty: Generation fails
    Uploading --> Ready: Parent supplies uploaded URL
    Uploading --> Empty: Upload fails or is cleared
    Ready --> Generating: Regenerate callback accepted
    Ready --> Uploading: Replacement file selected
    Ready --> Empty: Delete callback completes
```

The states in the diagram are derived from props rather than stored locally. In particular, the component does not maintain a `loading` state for upload or generation; parents must update `isUploading`, `isProcessing`, the status fields, and video fields as operations progress.

## Integration Guidance

A parent integrating this component should:

1. Store the target duration in state and implement `onTargetDurationChange`.
2. Compute `canEnrich` and `requiredFields` from the parent workflow, including prerequisites such as an uploaded source video and completed transcription.
3. Start generation in `onGenerateHighlight`, then update processing and status props as the operation advances.
4. Return the uploaded URL from `onUpload` and update `highlightVideoUrl`, thumbnail, duration, and source after the upload succeeds.
5. Implement `onDelete` so the persisted asset is removed before clearing the displayed video state.
6. Pass a player or preview component through `renderVideoPreview` and use the provided delete callback.
7. Bind subtitle edits to the highlight SRT field and persist `onSubtitlesChange` updates according to the surrounding form's save model.
8. Render upload progress through `uploadProgressComponent` when the parent has granular progress information.

## Error And Cancellation Boundaries

Highlight Video Combined Section exposes the controls needed to represent operation state but does not define an error policy:

- Generation errors should be represented through `status="error"` and `statusMessage`.
- Generation cancellation is represented through `showCancel`, `onCancel`, and `isCancelling`.
- Upload failures must be handled by the `onUpload` implementation because the file-input handler does not catch exceptions.
- Delete failures must be handled by the `onDelete` implementation or by the supplied preview renderer.
- The component should be treated as a controlled view. A failed operation should not be considered complete until the parent updates the corresponding props.

## Accessibility And UI Considerations

The upload control uses the shared `Button` component and has an explicit `type="button"`, which prevents it from submitting an enclosing form. The subtitle editor receives a stable `id` so its label and textarea can be associated uniquely on a page. The preview label and status content are rendered through shared UI primitives.

Because the native file input is created programmatically, the upload button is the visible keyboard-accessible entry point. Applications should preserve focus behavior and provide an upload error message in the parent workflow when an upload cannot complete.

## Dependencies And Package Context

Highlight Video Combined Section is part of the published `@flamingo-stack/openframe-frontend-core` package. Its direct UI and feature dependencies are:

- `AIEnrichSection` for generation controls and operation status.
- `HighlightConfigSection` for target-duration editing.
- `SubtitlesEditor` for highlight SRT editing.
- Shared `Button`, `Badge`, and `Label` components for the preview header.
- `AIGeneratedBadge` for AI-origin metadata.
- `Sparkles` and `Upload` icons from `lucide-react`.
- React's `ReactNode` type for caller-provided content and preview rendering.

The component itself does not call a backend, access a database, or perform video processing. Generation and media services are reached only through callbacks implemented by the consuming feature.

## Maintenance Notes

When changing this component:

- Preserve the distinction between seconds for `targetDurationSeconds` and milliseconds for `highlightVideoDurationMs`.
- Keep the highlight subtitle binding separate from the main transcript binding.
- Treat callback signatures as public package API because downstream applications may consume this package.
- Maintain the controlled-state model; avoid adding local copies of parent-owned processing or media state without a deliberate synchronization strategy.
- If changing the upload accept filter, retain server-side validation in the parent because browser accept filters are advisory.
