# Video Source Selector

The Video Source Selector is a client-side React component for choosing between a YouTube video URL and an uploaded video. It keeps both source values in the host application, exposes upload progress and persistence callbacks, and renders either a YouTube input or an uploaded-video preview.

The component is implemented in [`video-source-selector.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-source-selector.tsx) and is published as part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose and Scope

Video Source Selector standardizes the video-source editing experience across forms that need one of two source modes:

- **YouTube URL**: collects a URL and displays helper text explaining that the video is embedded.
- **Uploaded video**: opens a browser file picker, uploads a selected video, persists the returned URL through the host callback, and displays a preview.

The component is intentionally controlled. The parent owns the selected source type, YouTube URL, and uploaded-video URL. Video Source Selector owns only transient upload state: progress, status text, and errors.

## Architecture Overview

```mermaid
flowchart LR
    HostForm["Host Form"] --> Selector["Video Source Selector"]
    Selector --> SourceToggle["Source Type Toggle"]
    Selector --> YoutubeInput["YouTube URL Input"]
    Selector --> UploadControl["Upload Control"]
    UploadControl --> UploadService["Host Upload Handler"]
    UploadService --> StoredVideo["Uploaded Video URL"]
    StoredVideo --> Preview["Video Preview"]
    Selector --> SharedVideo["Shared Video Component"]
    Selector --> UiPrimitives["Button, Input, Label"]
```

### Responsibilities

| Area | Responsibility | Owner |
| --- | --- | --- |
| Source selection | Display the active source mode and notify changes | Video Source Selector plus host state |
| YouTube value | Render and edit the YouTube URL | Host state through `youtubeUrl` and `onYoutubeUrlChange` |
| File selection | Create a temporary video file input and accept `video/*` files | Video Source Selector |
| Upload transport | Upload the selected file and return a playable URL | Host through `onUploadVideo` |
| URL persistence | Attach or remove the uploaded-video URL | Host through `onMainVideoUrlChange` |
| Upload feedback | Show progress, status messages, and errors | Video Source Selector |
| Preview rendering | Render the uploaded video or a custom preview | Video Source Selector or `VideoPreviewComponent` |

## Component Contract

### `VideoSourceSelectorProps`

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `videoSourceType` | `'youtube' \| 'uploaded'` | Yes | Active source mode. |
| `onVideoSourceTypeChange` | `(type) => void` | Yes | Called when the user selects YouTube or upload mode. |
| `youtubeUrl` | `string` | Yes | Current YouTube URL. |
| `onYoutubeUrlChange` | `(url: string) => void` | Yes | Receives each edited YouTube URL. |
| `mainVideoUrl` | `string` | Yes | Current uploaded-video URL. |
| `onMainVideoUrlChange` | `(url: string) => void \| Promise<void>` | Yes | Persists an uploaded URL, or an empty string when removing it. The upload flow waits for this callback to settle. |
| `onUploadVideo` | `(file: File, onProgress?: (progress: number) => void) => Promise<string>` | Yes | Uploads a file and resolves to its playable URL. It may throw to report failure. |
| `showAIBadge` | `boolean` | No | Enables the AI-generated badge feature. Defaults to `true`. |
| `isAIGenerated` | `boolean` | No | Indicates that the uploaded video was AI generated. Defaults to `false`. |
| `youtubeLabel` | `string` | No | Label for the YouTube field. |
| `uploadLabel` | `string` | No | Label for the upload field. |
| `youtubePlaceholder` | `string` | No | YouTube input placeholder. |
| `youtubeHelperText` | `string` | No | Supporting text below the YouTube input. An empty value hides it. |
| `uploadEmptyText` | `string` | No | Empty-state text when no uploaded video exists. |
| `disabled` | `boolean` | No | Disables source buttons, input, upload, and deletion. Defaults to `false`. |
| `VideoPreviewComponent` | `React.ComponentType<...>` | No | Custom preview receiving `videoUrl`, `onDelete`, and `isAIGenerated`. |
| `UploadProgressComponent` | `React.ComponentType<...>` | No | Custom progress renderer receiving `progress`, `message`, and `className`. |
| `title` | `string` | No | Section heading. Defaults to `Video`. |
| `showTitle` | `boolean` | No | Controls the section heading. Defaults to `true`. |
| `className` | `string` | No | Additional classes appended to the outer container. |

## Source Modes

### YouTube Mode

When `videoSourceType` is `youtube`, the component renders a labeled text input. Every input change is forwarded immediately through `onYoutubeUrlChange`. The component does not validate or normalize the URL; validation and persistence belong to the host form.

The default helper text communicates two product constraints: YouTube videos are embedded, and AI processing is unavailable for YouTube links. Consumers can replace or suppress this text with `youtubeHelperText`.

### Uploaded Video Mode

When `videoSourceType` is `uploaded`, the component renders:

1. An upload label and optional AI-generated badge.
2. An upload button.
3. A custom progress component or built-in progress bar while uploading.
4. An error message when upload or attachment fails.
5. A preview when `mainVideoUrl` is non-empty, or an empty-state message otherwise.

Switching between modes does not clear either value. The host can therefore allow a user to move between modes without losing an in-progress YouTube URL or an existing uploaded-video URL.

## Upload Lifecycle

```mermaid
sequenceDiagram
    participant User
    participant Selector as Video Source Selector
    participant Host as Host Form
    participant Storage as Upload Service
    participant Preview as Video Preview

    User->>Selector: Click Upload Video
    Selector->>Selector: Create video file input
    User->>Selector: Choose a video file
    Selector->>Storage: Upload file with progress callback
    Storage-->>Selector: Progress updates
    Selector-->>User: Render progress and status
    Storage-->>Selector: Resolve with video URL
    Selector->>Host: Persist uploaded URL and related host work
    Host-->>Selector: Resolve after persistence and post-upload work
    Selector-->>User: Show attached status
    Selector->>Preview: Render mainVideoUrl
```

### Detailed State Transitions

1. The upload button creates an input element with `type="file"` and `accept="video/*"`.
2. If the user cancels the picker, the handler returns without changing state.
3. For a selected file, the component sets uploading state, resets progress to zero, sets the message to `Uploading video...`, and clears the previous error.
4. `onUploadVideo` receives the file and a progress callback. Each progress value updates the local progress bar or custom renderer.
5. After the upload resolves, progress is set to `100` and the message changes to `Upload complete — selecting thumbnail...`.
6. `onMainVideoUrlChange` is awaited with the returned URL. This gives the host time to persist the URL and complete related work, such as poster capture and persistence.
7. After attachment settles successfully, the message becomes `Video attached!`.
8. The `finally` block clears uploading state. Progress and status text reset one second later.

Awaiting the attachment callback prevents the dialog or parent form from closing while post-upload work is still running. This is especially important when poster or thumbnail generation is asynchronous.

## Removal Lifecycle

The default preview's delete button calls `onMainVideoUrlChange('')`.

The removal operation is deliberately wrapped in a promise rejection handler. If persistence fails, the component keeps the current preview rendered from `mainVideoUrl` and displays the failure in the same error area used by uploads. This avoids presenting a local visual state that falsely suggests the server-side video was removed.

```mermaid
flowchart TD
    Start["Delete video"] --> ClearError["Clear previous upload error"]
    ClearError --> Persist["Persist empty uploaded-video URL"]
    Persist --> Decision{{"Persistence succeeds?"}}
    Decision -->|"Yes"| HostRefresh["Host updates mainVideoUrl"]
    Decision -->|"No"| ShowError["Display removal error"]
    HostRefresh --> PreviewState["Preview follows controlled value"]
    ShowError --> PreviewState
```

## Rendering and Customization

### Default Preview

If `mainVideoUrl` is present and no custom preview is supplied, the component renders the shared `Video` component with `kind="file"`. The preview uses an aspect-video container with a maximum height of 300 pixels and places a delete button over the upper-right corner.

The shared player is expected to handle both MP4 URLs and Mux HLS manifests. Video Source Selector does not resolve media formats itself.

### Custom Preview

`VideoPreviewComponent` can replace the default player when a product surface needs specialized controls, metadata, thumbnails, or an alternate layout. The component receives:

```typescript
{
  videoUrl: string;
  onDelete: () => void;
  isAIGenerated?: boolean;
}
```

The custom preview owns its visual presentation, but it should invoke `onDelete` for removal so that persistence and error handling remain centralized in Video Source Selector.

### Custom Progress Renderer

`UploadProgressComponent` receives the current numeric progress, status message, and a suggested margin class:

```typescript
{
  progress: number;
  message: string;
  className?: string;
}
```

If it is omitted, the component renders a built-in progress bar and percentage. The upload button remains disabled while an upload is active, preventing overlapping uploads through this control.

## Data Flow and State Ownership

```mermaid
flowchart TD
    ParentState["Parent State"] -->|"videoSourceType"| SelectorState["Selector Props"]
    ParentState -->|"youtubeUrl"| YoutubeField["YouTube Input"]
    ParentState -->|"mainVideoUrl"| UploadedView["Uploaded View"]
    YoutubeField -->|"onYoutubeUrlChange"| ParentState
    SelectorState -->|"onVideoSourceTypeChange"| ParentState
    FilePicker["Browser File Picker"] --> FileUpload["onUploadVideo"]
    FileUpload -->|"URL"| Attach["onMainVideoUrlChange"]
    Attach --> ParentState
    ParentState --> UploadedView
```

### Controlled-State Invariants

- `videoSourceType` is the source of truth for which section is visible.
- `youtubeUrl` is never modified internally.
- `mainVideoUrl` is never modified internally; the component waits for the host to update it.
- Upload progress, upload status, and upload errors are local and transient.
- A failed upload does not replace `mainVideoUrl`.
- A failed removal does not clear the preview unless the host successfully changes `mainVideoUrl`.

## Integration Guidance

A host should provide stable callbacks and keep persistence in the parent domain layer. A minimal integration shape is:

```tsx
<VideoSourceSelector
  videoSourceType={videoSourceType}
  onVideoSourceTypeChange={setVideoSourceType}
  youtubeUrl={youtubeUrl}
  onYoutubeUrlChange={setYoutubeUrl}
  mainVideoUrl={mainVideoUrl}
  onMainVideoUrlChange={async url => {
    await persistVideoUrl(url);
    setMainVideoUrl(url);
  }}
  onUploadVideo={async (file, onProgress) => uploadVideo(file, onProgress)}
/>
```

Recommended host behavior:

- Validate YouTube URLs at the form or domain boundary.
- Validate file size, MIME type, duration, and authorization before uploading.
- Return a URL that the shared `Video` player can consume.
- Make `onMainVideoUrlChange` resolve only after all required persistence and poster-generation work is complete.
- Surface server errors by rejecting the callback with an `Error` or another meaningful error value.
- Keep source mode and both source values in the same form state so switching modes is reversible.

## Error Handling

| Failure point | Local behavior | Host responsibility |
| --- | --- | --- |
| File picker cancelled | No state changes | None |
| Upload rejects or throws | Show the error message, stop uploading, retain the prior URL | Provide actionable upload errors and cleanup partial objects if needed |
| URL attachment rejects | Show the error message, stop uploading, retain controlled state | Persist atomically and reject until required post-upload work finishes |
| URL removal rejects | Show `Failed to remove video` or the supplied error, retain the preview | Keep the server and controlled state authoritative |
| Non-`Error` rejection | Use a generic fallback message | Prefer rejecting with an `Error` containing user-safe text |

The component does not perform retries, URL validation, cancellation of an in-flight network request, or cleanup of abandoned uploads. Those policies belong to the upload and persistence implementations supplied by the host.

## Accessibility and Interaction Notes

- Source choices use buttons with explicit `type="button"`, avoiding accidental form submission.
- The YouTube field is paired with a visible `Label`.
- The delete control has the accessible name `Delete video`.
- Disabled state is propagated to the source buttons, YouTube input, upload button, and default delete button.
- Upload controls are disabled during an active upload to prevent concurrent selection through the component.
- Consumers replacing the preview should preserve an accessible delete action and keyboard operability.
- Consumers should keep the default labels or provide equivalent descriptive labels when customizing them.

## Styling and Visual Structure

The outer container uses the shared ODS design tokens for borders, cards, background, text, accent, and error colors. The component also uses the shared `Button`, `Input`, and `Label` primitives, plus the YouTube brand icon, upload icon, video icon, and close icon.

`className` is appended to the outer container, allowing a host to adjust layout without replacing the component's base structure. Custom progress and preview components are the preferred extension points when a surface needs different visual behavior.

## Testing Considerations

Tests for Video Source Selector should cover:

1. YouTube mode renders the input and forwards edits.
2. Uploaded mode renders the empty state when `mainVideoUrl` is empty.
3. Switching modes calls `onVideoSourceTypeChange` and does not clear either source value.
4. A successful upload forwards progress, awaits `onMainVideoUrlChange`, and then renders the attached state.
5. Upload failure displays the thrown error and resets the uploading state.
6. A custom progress renderer receives progress and status messages.
7. The fallback progress bar renders when no custom renderer is supplied.
8. A custom preview receives the URL, deletion callback, and AI-generated flag.
9. Default deletion calls `onMainVideoUrlChange('')`.
10. A rejected deletion displays an error instead of silently pretending removal succeeded.
11. Disabled mode prevents source changes, upload clicks, text edits, and default deletion.
12. Cancelling the file picker leaves upload state unchanged.

## Operational Summary

Video Source Selector is a presentation and orchestration boundary, not an upload backend. It coordinates browser file selection, host-provided upload work, controlled URL persistence, progress feedback, and preview rendering. Keeping media storage, validation, URL normalization, retries, and domain persistence outside the component allows the same selector to be reused across forms while preserving the host application's data and lifecycle rules.
