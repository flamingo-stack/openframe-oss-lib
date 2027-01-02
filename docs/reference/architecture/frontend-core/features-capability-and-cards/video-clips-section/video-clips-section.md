# Video Clips Section

The Video Clips Section is a client-side React/TypeScript wrapper that presents the standardized AI enrichment experience for extracting marketing-ready clips from a video. It adapts video-clip-specific terminology and callbacks to the shared `AIEnrichSection` UI, allowing the same interaction pattern to be used by multiple content entities, including customer interviews and product releases.

The module is defined in [`video-clips-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-clips-section.tsx). It is published as part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose and Scope

The Video Clips Section owns the configuration boundary between a video-clips extraction workflow and the reusable AI enrichment control. It does not perform video analysis, upload files, persist clips, or render the resulting clips. Instead, it:

- Exposes a focused prop contract for starting and cancelling extraction.
- Communicates processing, cancellation, eligibility, and result state.
- Supplies required-field warnings to the shared enrichment UI.
- Chooses user-facing defaults such as `Generate Clips`, `Regenerate Clips`, and `Extracting clips...`.
- Allows consuming features to override labels, descriptions, and disabled-state messaging.

The actual extraction operation is supplied by the consumer through `onExtractClips`. This keeps asynchronous work and domain-specific persistence outside the presentation component.

## Module Position

Within the frontend feature tree, the Video Clips Section belongs to the feature-capability-and-cards area of `frontend-core`. It is adjacent to related video capabilities such as video-bite display, video-bite strips, video-file playback, video previews, and shared video types. The module is intentionally small: its only public declaration is `VideoClipsSectionProps`, together with the default-exported `VideoClipsSection` component.

```mermaid
flowchart TD
    Consumer["Customer Interview or Product Release Feature"] --> Props["VideoClipsSectionProps"]
    Props --> Section["Video Clips Section"]
    Section --> Enrich["AIEnrichSection"]
    Enrich --> Button["Generate or Regenerate Action"]
    Enrich --> Status["Loading, Success, or Error Feedback"]
    Enrich --> Warnings["Required Field Warnings"]
    Consumer --> Extract["Video Clip Extraction Handler"]
    Extract --> Result["Extracted Clip Result"]
```

## Architecture

The component uses a single-wrapper architecture:

1. A parent feature owns the extraction command and its state.
2. The parent passes that state through `VideoClipsSectionProps`.
3. The Video Clips Section translates video-specific names into the generic enrichment API.
4. `AIEnrichSection` renders the title, description, action button, status, warnings, and cancellation controls.
5. The parent updates `isProcessing`, `status`, `statusMessage`, and `hasResult` as the operation progresses.

```mermaid
flowchart LR
    Parent["Feature Container"] -->|"onExtractClips and state"| Wrapper["Video Clips Section"]
    Wrapper -->|"onEnrich and display configuration"| Shared["AIEnrichSection"]
    Shared -->|"user action"| Parent
    Parent -->|"async extraction"| Service["Video Processing Workflow"]
    Service -->|"status and result state"| Parent
```

The shared component supplies the common visual behavior. Its implementation includes an enrichment button, required-field input support, loading and status feedback, cancellation controls, and warning presentation. The Video Clips Section therefore remains responsible only for video-clips semantics and defaults.

## Public API

### `VideoClipsSectionProps`

`VideoClipsSectionProps` is the public interface for configuring the component.

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `onExtractClips` | `() => void` | Yes | Starts the video-clips extraction workflow. |
| `isProcessing` | `boolean` | Yes | Indicates that extraction is currently running. |
| `canEnrich` | `boolean` | Yes | Controls whether the generate action is eligible to run. |
| `requiredFields` | `AIRequiredField[]` | Yes | Fields that the shared UI should display as required or incomplete. |
| `status` | `'loading' \| 'success' \| 'error' \| undefined` | No | Current operation status. |
| `statusMessage` | `string` | No | Additional status text shown to the user. |
| `disabledMessage` | `string` | No | Explanation shown when the action cannot be used. Defaults to `Upload a video first`. |
| `showCancel` | `boolean` | No | Enables cancellation controls. Defaults to `true`. |
| `onCancel` | `() => void` | No | Cancels the active extraction workflow when provided. |
| `isCancelling` | `boolean` | No | Indicates that cancellation is in progress. Defaults to `false`. |
| `hasResult` | `boolean` | No | Selects regeneration wording when a result already exists. Defaults to `false`. |
| `title` | `string` | No | Overrides the section title. Defaults to `Video Clips`. |
| `description` | `string` | No | Overrides the section description. Defaults to `Extract marketing-ready video clips from the video`. |
| `buttonLabel` | `string` | No | Overrides the generated action label. |
| `loadingLabel` | `string` | No | Overrides the loading label. Defaults to `Extracting clips...`. |

`AIRequiredField` is defined by the shared AI enrichment module and is passed through without transformation. Consumers should construct this array from the fields needed by their surrounding workflow, such as a required video or an entity-specific input.

## Default Display Behavior

The component derives the action label when `buttonLabel` is not supplied:

- `Generate Clips` when `hasResult` is false.
- `Regenerate Clips` when `hasResult` is true.

The implementation uses a truthy fallback for `buttonLabel`, so an empty string does not suppress the derived label. To provide a visible custom label, pass a non-empty string.

The default configuration is equivalent to the following values:

```typescript
const defaults = {
  disabledMessage: 'Upload a video first',
  showCancel: true,
  isCancelling: false,
  hasResult: false,
  title: 'Video Clips',
  description: 'Extract marketing-ready video clips from the video',
  loadingLabel: 'Extracting clips...',
};
```

The component also adds a `Sparkles` icon with a height and width of `5` to the shared section. The icon is presentation-only; it does not affect eligibility or extraction behavior.

## Interaction and State Flow

The parent feature is the source of truth for operation state. A typical lifecycle is:

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Ready: "Missing video or required field"
    Ready --> Processing: "User selects Generate Clips"
    Processing --> Success: "Extraction completes"
    Processing --> Error: "Extraction fails"
    Processing --> Cancelling: "User selects Cancel"
    Cancelling --> Ready: "Cancellation completes"
    Success --> Processing: "User selects Regenerate Clips"
    Error --> Processing: "User retries extraction"
    Success --> [*]
```

### Ready State

The consumer sets `isProcessing` to `false`. `canEnrich` determines whether the action is enabled. When it is false, the shared UI can show `disabledMessage`, which defaults to an instruction to upload a video.

### Processing State

The consumer sets `isProcessing` to `true` and normally sets `status` to `loading`. The shared section uses `loadingLabel`, which defaults to `Extracting clips...`. If cancellation is supported, `showCancel` remains true and `onCancel` is supplied.

### Success State

After extraction completes, the consumer can set `status` to `success`, provide `statusMessage`, and set `hasResult` to `true`. A subsequent render then presents `Regenerate Clips` by default.

### Error State

When extraction fails, the consumer can set `status` to `error` and provide a useful `statusMessage`. The wrapper does not interpret or transform that message.

### Cancellation State

Cancellation is opt-in at the handler level. `showCancel` controls whether cancellation is offered, `onCancel` performs the cancellation, and `isCancelling` communicates cancellation progress to the shared UI. The wrapper does not abort requests itself.

## Data and Control Flow

```mermaid
sequenceDiagram
    participant User
    participant Section as Video Clips Section
    participant Parent as Feature Container
    participant Workflow as Extraction Workflow
    User->>Section: Select Generate Clips
    Section->>Parent: Invoke onExtractClips
    Parent->>Workflow: Start extraction
    Workflow-->>Parent: Report loading state
    Parent-->>Section: Set isProcessing and status
    Workflow-->>Parent: Return clips or error
    Parent-->>Section: Set result state and status message
    Section-->>User: Show success, error, or regeneration action
```

The direction of control is important: the wrapper invokes callbacks, but it never owns the promise, request, timer, or result collection used by the extraction workflow.

## Rendering Contract

The component renders `AIEnrichSection` with the following mappings:

| Video Clips Section value | Shared enrichment value |
| --- | --- |
| `title` | `title` |
| `description` | `description` |
| Sparkles icon | `icon` |
| Derived or custom button label | `buttonLabel` |
| `loadingLabel` | `loadingLabel` |
| `onExtractClips` | `onEnrich` |
| `isProcessing` | `loading` |
| `canEnrich` | `canEnrich` |
| `requiredFields` | `requiredFields` |
| `status` | `status` |
| `statusMessage` | `statusMessage` |
| `disabledMessage` | `disabledMessage` |
| `showCancel` | `showCancel` |
| `onCancel` | `onCancel` |
| `isCancelling` | `isCancelling` |

This direct mapping makes the wrapper predictable and allows improvements to the shared enrichment UI to benefit video-clips extraction without changing the video-specific API.

## Usage Example

The following example shows the intended ownership boundary. The surrounding feature manages state and asynchronous work, while the Video Clips Section supplies the user interaction.

```tsx
<VideoClipsSection
  onExtractClips={handleExtractClips}
  isProcessing={isExtractingClips}
  canEnrich={Boolean(videoUrl) && requiredFieldsAreComplete}
  requiredFields={requiredFields}
  status={extractionStatus}
  statusMessage={extractionMessage}
  hasResult={clips.length > 0}
  onCancel={handleCancelExtraction}
  isCancelling={isCancelling}
/>
```

The example assumes that `handleExtractClips`, `handleCancelExtraction`, and the state values are implemented by the consuming feature. They are not exported by this module.

## Integration Guidance

### Provide Stable Callback References

The extraction and cancellation callbacks should represent the current workflow. If the parent uses memoization, ensure that dependencies include the selected video and entity context.

### Keep Eligibility Separate from Processing

Use `canEnrich` for prerequisites such as an uploaded video and complete required fields. Use `isProcessing` for an operation that has already started. Keeping these states separate lets the shared UI distinguish a disabled action from an active request.

### Set `hasResult` from Durable State

Set `hasResult` when the parent has a usable extraction result, rather than merely when a request has been submitted. This ensures that `Regenerate Clips` is shown only after a result exists.

### Make Status Messages Actionable

`statusMessage` is displayed as supplied. Include the relevant outcome or next step, especially for errors and missing prerequisites.

### Treat Cancellation as Cooperative

The wrapper only exposes cancellation controls. The consuming workflow must implement request cancellation, cleanup, and the final state transition.

## Error and Edge-Case Considerations

- If `canEnrich` is false, the action should remain unavailable and the disabled message should explain the missing prerequisite.
- If `isProcessing` is true while `canEnrich` is false, the shared component receives both values; the parent should avoid contradictory state where possible.
- If `showCancel` is true but `onCancel` is omitted, cancellation may be visible without a functional handler. Supply both when cancellation is intended.
- If `hasResult` is true but the result is no longer available, the parent should reset it to false so the action label reflects reality.
- Optional status values are intentionally narrow. Domain-specific details belong in `statusMessage`, not in new status literals.
- The component does not validate `requiredFields`; invalid or incomplete field definitions must be prevented by the consuming feature.

## Testing Considerations

Tests for this module should focus on the wrapper contract and state-to-prop translation:

1. Verify that the default title, description, disabled message, loading label, and Sparkles icon are passed to the shared section.
2. Verify that `Generate Clips` is used without a result and `Regenerate Clips` is used with a result.
3. Verify that a custom `buttonLabel` replaces the derived label.
4. Verify that `onExtractClips` is passed as the enrichment callback.
5. Verify that processing, eligibility, status, required fields, and cancellation props are forwarded unchanged.
6. Verify that custom title, description, disabled message, and loading label override their defaults.

Because the component delegates rendering to `AIEnrichSection`, detailed button, warning, and status presentation tests belong with the shared AI enrichment module. The Video Clips Section tests should avoid duplicating that implementation coverage.

## Extensibility

The wrapper can support additional video-clips workflows without changing its core structure:

- Customize copy for different entity types with `title` and `description`.
- Provide entity-specific prerequisite messaging with `disabledMessage`.
- Use a domain-specific loading phrase through `loadingLabel`.
- Reuse the same state contract for initial generation and regeneration.
- Add richer extraction behavior in the parent without coupling it to the UI wrapper.

Changes to the public prop interface should be treated as package API changes because the frontend core package is consumed by other OpenFrame applications. In particular, avoid renaming existing props or changing the meaning of `canEnrich`, `isProcessing`, `hasResult`, or cancellation flags without coordinating with consumers.

## Source Reference

- [Video Clips Section source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/video-clips-section.tsx)
- [AI enrichment source directory](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/features/ai-enrich)
