# Highlight Video Section

The Highlight Video Section is a reusable client-side React component for configuring, generating, uploading, previewing, and deleting highlight videos. It is part of the `frontend-core` library, within the feature components associated with highlight-video workflows.

The component is designed to serve both Customer Interview and Product Release experiences without embedding entity-specific data access or generation logic. Parent components own persistence, AI-generation orchestration, upload transport, and state management; Highlight Video Section presents those capabilities through a consistent user interface.

## Responsibilities

Highlight Video Section coordinates four user-facing concerns:

- Selecting a target duration from one to five minutes.
- Starting, monitoring, cancelling, and retrying AI highlight generation.
- Uploading a highlight video manually from a local video file.
- Displaying the current video, its source, its duration, and an optional delete action.

It also handles local upload errors and supports replacement of the default video preview with a consumer-provided preview component.

## Module Context

The module is implemented in `openframe-frontend-core/src/components/features/highlight-video-section.tsx` and exposes the `HighlightVideoSectionProps` contract together with the default `HighlightVideoSection` export.

The component relies on shared frontend UI and media primitives:

- `AIEnrichSection` renders generation controls, required-field guidance, progress status, and cancellation affordances.
- `Video` provides the default file-video preview and supports the library's file playback path.
- `AIGeneratedBadge`, `Badge`, `Button`, `Label`, and `Select` provide the visual and interaction primitives.
- `Sparkles` and `Upload` provide action icons.

The component belongs to the published frontend package `@flamingo-stack/openframe-frontend-core`. Its behavior is UI-only: the callbacks supplied by the parent determine how generation, upload, cancellation, and deletion are executed.

## Architecture Overview

```mermaid
flowchart TD
    Parent["Entity Editor or Feature Screen"] --> Props["HighlightVideoSectionProps"]
    Props --> Section["Highlight Video Section"]
    Section --> Duration["Target Duration Selector"]
    Section --> Enrich["AI Enrich Section"]
    Section --> Upload["Manual Upload Control"]
    Section --> Preview["Video Preview"]
    Enrich --> Generate["onGenerateHighlight callback"]
    Enrich --> Cancel["onCancelGeneration callback"]
    Upload --> UploadCallback["onUploadHighlight callback"]
    Preview --> Delete["onDeleteHighlight callback"]
    Preview --> DefaultVideo["Default Video component"]
    Preview --> CustomVideo["Optional custom preview"]
```

The parent remains the source of truth for remote state. Highlight Video Section receives the current URL, thumbnail, duration, source, and generation state as props and reports user actions through callbacks.

## Public Contract

### Highlight Video Section Props

| Property | Type | Required | Purpose |
| --- | --- | --- | --- |
| `highlightVideoUrl` | `string \| null` | No | Current highlight video URL. Controls whether a preview or empty state is rendered. |
| `highlightVideoThumbnail` | `string \| null` | No | Poster image used by the preview. |
| `highlightVideoDurationMs` | `number \| null` | No | Existing video duration in milliseconds, shown as `minutes:seconds`. |
| `highlightVideoSource` | `'manual' \| 'ai_generated' \| null` | No | Identifies whether the current video was uploaded or generated. |
| `targetDurationSeconds` | `number` | Yes | Selected AI-generation duration in seconds. |
| `onTargetDurationChange` | `(seconds: number) => void` | Yes | Receives a new duration when the selector changes. |
| `onGenerateHighlight` | `() => void` | Yes | Starts generation. |
| `isGenerating` | `boolean` | No | Shows generation as active. Defaults to `false`. |
| `generationProgress` | `number` | No | Optional progress percentage from 0 to 100. |
| `generationStatusMessage` | `string` | No | Optional status text during generation. |
| `generationStatus` | `'idle' \| 'loading' \| 'success' \| 'error'` | No | Status passed to the enrichment section. |
| `canGenerateHighlight` | `boolean` | No | Enables generation when required prerequisites are satisfied. Defaults to `true`. |
| `requiredFields` | `AIRequiredField[]` | No | Required fields displayed by `AIEnrichSection`. |
| `disabledMessage` | `string` | No | Prerequisite message when generation is unavailable. |
| `hasExistingHighlight` | `boolean` | No | Changes the generation button label to `Regenerate Highlight`. |
| `onCancelGeneration` | `() => void` | No | Cancels an active generation when supplied. |
| `isCancelling` | `boolean` | No | Indicates that cancellation is being processed. |
| `onUploadHighlight` | `(file: File) => Promise<string>` | Yes | Uploads a selected video and resolves with a result string. |
| `isUploading` | `boolean` | No | Disables upload while an upload is active. |
| `onDeleteHighlight` | `() => void` | No | Deletes the current highlight. |
| `VideoPreviewComponent` | `React.ComponentType<...>` | No | Replaces the default preview. |
| `disabled` | `boolean` | No | Disables duration, generation, and upload controls. |
| `className` | `string` | No | Adds classes to the outer container. |

The custom preview receives `videoUrl`, an optional `thumbnailUrl`, and an optional `onDelete` callback. This keeps preview presentation extensible while preserving the section's state and action contract.

## Component Layout

The rendered layout has three stacked regions:

1. **Highlight Video Configuration** — a bordered card containing the target-duration selector.
2. **AI Generation Section** — an `AIEnrichSection` configured for highlight generation.
3. **Highlight Video Preview and Manual Upload** — source and duration metadata, upload action, error feedback, and either a preview or an empty-state message.

```mermaid
flowchart LR
    Config["Configuration"] --> Duration["Target duration"]
    Duration --> Generation["AI generation"]
    Generation --> Result["Generated highlight"]
    Result --> Preview["Preview and metadata"]
    Upload["Manual upload"] --> Preview
    Preview --> Existing["Existing video"]
    Preview --> Empty["Empty state"]
```

## Duration Configuration

The selector exposes five fixed values:

| Value | Display label |
| ---: | --- |
| `60` | 1 minute |
| `120` | 2 minutes |
| `180` | 3 minutes (Recommended) |
| `240` | 4 minutes |
| `300` | 5 minutes |

The selected number is converted to a string for the select control. When a new item is selected, the component parses the value and calls `onTargetDurationChange` with a number of seconds.

The duration is also used in the generation description. The description presents the configured value in whole minutes and explains that generation uses Claude AI and Shotstack. The section does not call either service directly; the parent callback owns that integration.

When `disabled` is true, the selector cannot be changed.

## AI Generation Flow

`AIEnrichSection` receives the generation-specific state and callbacks. The button label depends on whether a previous highlight exists:

- `Generate Highlight` when `hasExistingHighlight` is false.
- `Regenerate Highlight` when `hasExistingHighlight` is true.

Generation is enabled only when both `canGenerateHighlight` and `disabled` allow it. Required fields and the configured disabled message are delegated to the enrichment component.

```mermaid
sequenceDiagram
    participant User as User
    participant Section as Highlight Video Section
    participant Parent as Parent feature
    participant Service as Generation service

    User->>Section: Select target duration
    Section->>Parent: onTargetDurationChange(seconds)
    User->>Section: Select Generate Highlight
    Section->>Parent: onGenerateHighlight()
    Parent->>Service: Start generation
    Service-->>Parent: Progress and status
    Parent-->>Section: isGenerating, generationProgress, generationStatusMessage
    Section-->>User: Updated generation state
    Service-->>Parent: Video URL and metadata
    Parent-->>Section: highlightVideoUrl and related props
    Section-->>User: Preview generated highlight
```

Progress is appended to the status message only when a progress value exists and is greater than zero. For example, a status message can be rendered with a percentage suffix such as `(45%)`.

If `onCancelGeneration` is supplied, the enrichment section exposes cancellation. The `isCancelling` prop communicates cancellation progress to that child component.

## Manual Upload Flow

The upload action creates a temporary browser file input when the user selects **Upload Highlight**. The input is configured to accept video files and is opened programmatically. No persistent input element is rendered by Highlight Video Section.

```mermaid
flowchart TD
    Start["User selects Upload Highlight"] --> Input["Create temporary file input"]
    Input --> Choose["User chooses a video file"]
    Choose --> HasFile{{"File selected?"}}
    HasFile -->|"No"| Stop["Stop without changing state"]
    HasFile -->|"Yes"| Clear["Clear previous upload error"]
    Clear --> Callback["Call onUploadHighlight(file)"]
    Callback --> Success{{"Upload succeeds?"}}
    Success -->|"Yes"| ParentState["Parent refreshes video props"]
    Success -->|"No"| Error["Show upload error message"]
    ParentState --> Preview["Render uploaded video"]
```

The upload callback is asynchronous. The component awaits it and catches failures:

- If the thrown value is an `Error`, its message is displayed.
- Otherwise, the generic message `Failed to upload video` is displayed.

Selecting a new file clears the previous upload error before the callback runs. `isUploading` changes the button label to `Uploading...` and disables the button. The `disabled` prop also disables uploading.

The browser file picker is filtered with `video/*`, but the parent upload implementation remains responsible for validating file size, codec, duration, authorization, and storage behavior.

## Preview and Metadata

When `highlightVideoUrl` is present, the component renders one of two preview paths:

- If `VideoPreviewComponent` is provided, it receives the URL, optional thumbnail, and delete callback.
- Otherwise, the default preview renders the shared `Video` component inside a bordered, black, aspect-video container.

The default preview uses the highlight thumbnail as the poster when one exists. An overlay delete button is rendered only when `onDeleteHighlight` is supplied.

The header displays:

- An `AIGeneratedBadge` when `highlightVideoSource` is `ai_generated`.
- A duration badge when `highlightVideoDurationMs` is truthy.

Duration formatting converts milliseconds into whole minutes and a two-digit seconds portion. For example, `185000` milliseconds becomes `3:05`.

If there is no URL, the component renders an empty state explaining that the user can generate a highlight with AI or upload one manually.

## State Ownership

The component has one piece of local state:

- `uploadError` — the most recent manual-upload error message, or `null` when no upload error is active.

All other state is controlled by the parent through props. This includes generation progress, generation status, upload progress, current media metadata, whether prerequisites are met, and whether the section is disabled.

```mermaid
flowchart TD
    ParentState["Parent-controlled state"] --> Props["Component props"]
    Props --> Render["Rendered controls and preview"]
    Render --> UserAction["User action"]
    UserAction --> Callback["Parent callback"]
    Callback --> ParentState
    UploadFailure["Upload exception"] --> LocalError["Local uploadError state"]
    LocalError --> ErrorText["Inline error text"]
```

This separation allows the same component to be used with different entity editors and service implementations while keeping transient upload feedback close to the upload interaction.

## Disabled and Availability Behavior

The `disabled` prop is intended for contexts where highlight processing is not available, such as when an incompatible video source is selected. When disabled:

- The target-duration selector is disabled.
- AI generation is disabled regardless of `canGenerateHighlight`.
- Manual upload is disabled.
- The enrichment section receives the message `Switch to 'Upload Video' to enable AI processing`.

When `disabled` is false but `canGenerateHighlight` is false, the generation section uses `disabledMessage`, whose default is `Upload a video and run transcription first`.

These messages describe UI prerequisites only. The parent should enforce the same prerequisites in its callbacks and service layer.

## Integration Guidance

A parent integrating Highlight Video Section should:

1. Store the selected target duration in entity or form state.
2. Pass the current highlight URL, thumbnail, duration, and source after every generation or upload result.
3. Implement `onGenerateHighlight` to start the AI workflow and update progress props.
4. Implement `onCancelGeneration` when the generation service supports cancellation.
5. Implement `onUploadHighlight` to validate and persist the selected file.
6. Implement `onDeleteHighlight` to remove the video and refresh the parent state.
7. Pass `requiredFields` and `canGenerateHighlight` based on the entity's transcription and content requirements.
8. Set `disabled` when the selected source or workflow does not support highlight processing.

A minimal integration shape is shown below. It is illustrative and leaves service implementations to the consuming feature.

```tsx
<HighlightVideoSection
  highlightVideoUrl={highlightVideoUrl}
  highlightVideoThumbnail={highlightVideoThumbnail}
  highlightVideoDurationMs={highlightVideoDurationMs}
  highlightVideoSource={highlightVideoSource}
  targetDurationSeconds={targetDurationSeconds}
  onTargetDurationChange={setTargetDurationSeconds}
  onGenerateHighlight={generateHighlight}
  isGenerating={isGenerating}
  generationProgress={generationProgress}
  generationStatusMessage={generationStatusMessage}
  generationStatus={generationStatus}
  canGenerateHighlight={canGenerateHighlight}
  requiredFields={requiredFields}
  hasExistingHighlight={Boolean(highlightVideoUrl)}
  onCancelGeneration={cancelGeneration}
  onUploadHighlight={uploadHighlight}
  isUploading={isUploading}
  onDeleteHighlight={deleteHighlight}
  disabled={isSourceIncompatible}
/>
```

## Error and Loading Semantics

| Condition | Visible behavior |
| --- | --- |
| Generation active | `AIEnrichSection` receives `loading={true}` and uses `Generating highlight...`. |
| Generation has progress | Status text includes the positive progress percentage. |
| Generation unavailable | Generation controls are disabled and a prerequisite message is shown. |
| Cancellation active | `AIEnrichSection` receives `isCancelling={true}`. |
| Upload active | Upload button is disabled and reads `Uploading...`. |
| Upload fails | Inline error text appears below the preview header. |
| Existing AI-generated video | AI-generated badge appears beside the label. |
| Existing video has duration | Formatted duration badge appears. |
| No existing video | Empty-state guidance appears. |

The component does not display an upload success notification. Successful upload handling is expected to update the parent-controlled video props.

## Accessibility and Interaction Notes

- The duration control uses a visible `Label` and a select trigger.
- The upload control is a button with an explicit `type="button"`.
- The default delete control has the accessible label `Delete`.
- The temporary file input accepts video media through `video/*`.
- Upload and generation controls are disabled during their respective operations where state is supplied.
- A custom preview is responsible for preserving equivalent keyboard and screen-reader behavior for any replacement controls.

## Extension Points

### Custom Video Preview

Use `VideoPreviewComponent` when a consuming feature needs richer playback controls, custom thumbnails, analytics, or entity-specific actions. The section still supplies the canonical video URL and delete callback.

### Custom Generation Readiness

Use `requiredFields`, `canGenerateHighlight`, and `disabledMessage` to express prerequisites without coupling Highlight Video Section to a particular entity schema.

### Custom Styling

Use `className` to add layout classes to the outer container. Internal controls retain the shared design-system classes and visual conventions.

## Design Constraints

- Highlight Video Section does not own remote data or service calls.
- It does not validate the selected file beyond requesting a video file from the browser picker.
- It does not infer generation progress or status; those values must come from the parent.
- It uses fixed target-duration choices rather than accepting arbitrary values.
- It treats cancellation as an optional capability and relies on the parent to map service outcomes into the supported status values.
- The default preview is intentionally simple; consumers needing specialized playback should provide `VideoPreviewComponent`.

## Summary

Highlight Video Section is the presentation and interaction boundary for highlight-video workflows in the frontend core library. It combines target-duration selection, AI generation controls, cancellation, manual upload, source and duration metadata, and extensible preview rendering while keeping all persistence and workflow orchestration in the consuming feature.
