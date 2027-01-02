# Transcribe Summarize Section

The Transcribe Summarize Section is a client-side React component that presents the user interface for generating a transcript and AI summary from a video. It standardizes the transcription step for CustomerInterview and ProductRelease experiences while keeping processing, cancellation, validation, and status management in the consuming feature.

The component is a thin adapter around `AIEnrichSection`. It supplies transcription-specific defaults and maps its public props to the generic enrichment section. It does not perform transcription, call an API, manage a request, or store generated results itself.

## Source

The implementation is located in [`transcribe-summarize-section.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/transcribe-summarize-section.tsx).

## Responsibilities

The Transcribe Summarize Section is responsible for:

- Rendering the shared AI enrichment interface with a Sparkles icon.
- Exposing a transcription-specific action through `onTranscribe`.
- Showing processing, success, and error state supplied by the parent.
- Displaying required fields supplied by the parent.
- Selecting `Generate` or `Regenerate` based on whether a result already exists.
- Providing optional cancellation controls.
- Allowing consuming features to override user-facing labels and messages.

The parent feature remains responsible for selecting the video, validating the entity, starting and cancelling work, tracking the operation, and persisting or displaying the result.

## Architecture Overview

```mermaid
flowchart LR
    Consumer["CustomerInterview or ProductRelease"] -->|"Props and callbacks"| Section["Transcribe Summarize Section"]
    Section -->|"Mapped enrichment props"| Enrich["AIEnrichSection"]
    Enrich -->|"User action"| Consumer
    Consumer -->|"Transcription request"| Service["Application transcription workflow"]
    Service -->|"Status and result"| Consumer
```

The component sits between an entity-specific feature and the reusable `AIEnrichSection` presentation component. Its dependency on the application transcription workflow is indirect: the workflow is invoked by the callback provided through `onTranscribe`.

## Component Contract

### Required Props

| Prop | Type | Purpose |
| --- | --- | --- |
| `onTranscribe` | `() => void` | Callback invoked when the user starts transcription. |
| `isProcessing` | `boolean` | Indicates that transcription or summarization is currently running. |
| `canEnrich` | `boolean` | Controls whether the generate action is available. |
| `requiredFields` | `AIRequiredField[]` | Fields that the enrichment UI should display as required or incomplete. |

### Operation State Props

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `status` | `'loading' \| 'success' \| 'error' \| undefined` | `undefined` | Current operation state passed to the enrichment UI. |
| `statusMessage` | `string` | None | Additional status text for the current operation. |
| `isCancelling` | `boolean` | `false` | Indicates that cancellation is in progress. |
| `showCancel` | `boolean` | `true` | Controls whether cancellation is offered by the UI. |
| `onCancel` | `() => void` | None | Callback invoked when cancellation is requested. |
| `hasResult` | `boolean` | `false` | Selects `Regenerate` instead of `Generate` when true. |

### Presentation Props

| Prop | Type | Default | Purpose |
| --- | --- | --- | --- |
| `disabledMessage` | `string` | `Upload a video first` | Explains why the action cannot currently be used. |
| `title` | `string` | `Transcribe & Summarize` | Section heading. |
| `description` | `string` | `Generate transcript with speaker diarization and AI summary` | Section description. |
| `buttonLabel` | `string` | Derived | Explicit action label; overrides the generated default. |
| `loadingLabel` | `string` | `Processing...` | Label shown while processing. |

## Prop Mapping

The wrapper makes the generic enrichment API transcription-specific without changing the underlying state model.

```mermaid
flowchart TD
    Input["Transcribe Summarize Section props"] --> Defaults["Apply transcription defaults"]
    Defaults --> Label["Resolve button label"]
    Label --> Mapping["Map props to AIEnrichSection"]
    Mapping --> Render["Render shared enrichment UI"]
    Render --> Action["onEnrich calls onTranscribe"]
```

The mapping is as follows:

| Transcribe Summarize Section | `AIEnrichSection` |
| --- | --- |
| `onTranscribe` | `onEnrich` |
| `isProcessing` | `loading` |
| `title` | `title` |
| `description` | `description` |
| `loadingLabel` | `loadingLabel` |
| `canEnrich` | `canEnrich` |
| `requiredFields` | `requiredFields` |
| `status` | `status` |
| `statusMessage` | `statusMessage` |
| `disabledMessage` | `disabledMessage` |
| `showCancel` | `showCancel` |
| `onCancel` | `onCancel` |
| `isCancelling` | `isCancelling` |

The wrapper also supplies `icon={<Sparkles className="h-5 w-5" />}`. The `buttonLabel` passed to the child is either the explicit `buttonLabel` value or the derived value `Regenerate` when `hasResult` is true and `Generate` otherwise.

## User Interaction Flow

```mermaid
sequenceDiagram
    participant User
    participant Section as Transcribe Summarize Section
    participant Parent as Consumer Feature
    participant Workflow as Transcription Workflow

    User->>Section: Selects generate action
    Section->>Parent: Calls onTranscribe
    Parent->>Workflow: Starts transcription and summarization
    Workflow-->>Parent: Reports loading state
    Parent-->>Section: Sets isProcessing and status
    Section-->>User: Shows processing label and optional cancel action
    alt User cancels
        User->>Section: Selects cancel
        Section->>Parent: Calls onCancel
        Parent->>Workflow: Requests cancellation
        Workflow-->>Parent: Reports cancellation state
        Parent-->>Section: Sets isCancelling
    else Workflow succeeds
        Workflow-->>Parent: Returns generated result
        Parent-->>Section: Sets success state and hasResult
        Section-->>User: Offers Regenerate
    else Workflow fails
        Workflow-->>Parent: Returns failure
        Parent-->>Section: Sets error state and statusMessage
        Section-->>User: Shows error status
    end
```

## State And Label Behavior

The component does not derive the operation status from internal state. The consumer supplies the state on every render.

```mermaid
stateDiagram-v2
    [*] --> Ready
    Ready --> Processing: onTranscribe
    Processing --> Cancelling: onCancel
    Processing --> Completed: workflow succeeds
    Processing --> Failed: workflow fails
    Cancelling --> Ready: cancellation finishes
    Completed --> Processing: regenerate
    Failed --> Processing: retry
    Completed --> [*]
    Failed --> [*]
```

The visible action label follows this precedence:

1. Use `buttonLabel` when a custom label is provided.
2. Otherwise use `Regenerate` when `hasResult` is true.
3. Otherwise use `Generate`.

`loadingLabel` is independent of the action label and defaults to `Processing...`. A disabled action uses `disabledMessage`, which defaults to `Upload a video first`.

## Integration Pattern

A consuming feature should own the asynchronous operation and pass its state into the component. The following example illustrates the contract without prescribing a particular API client or state-management library.

```tsx
<TranscribeSummarizeSection
  onTranscribe={startTranscription}
  isProcessing={transcriptionState === 'loading'}
  canEnrich={Boolean(videoUrl) && !isProcessing}
  requiredFields={requiredFields}
  status={transcriptionState}
  statusMessage={statusMessage}
  hasResult={Boolean(transcriptSummary)}
  onCancel={cancelTranscription}
  isCancelling={isCancelling}
/>
```

The example assumes that `startTranscription`, `cancelTranscription`, `requiredFields`, and the state values are defined by the consuming feature. The component itself does not validate or create those values.

## Dependency Boundary

The direct implementation dependency is `AIEnrichSection`, imported from the neighboring `ai-enrich` feature module, together with its `AIRequiredField` type. The Transcribe Summarize Section relies on that component for the shared enrichment presentation and action behavior, while this wrapper establishes transcription-specific defaults and naming.

Its other direct dependency is `Sparkles` from `lucide-react`, used as the section icon. No data, persistence, networking, media playback, or transcription engine is imported by this module.

## Error And Cancellation Handling

Error and cancellation behavior is intentionally callback-driven:

- The parent reports failures through `status="error"` and, optionally, `statusMessage`.
- The parent controls whether cancellation is displayed with `showCancel`.
- The parent performs cancellation through `onCancel`.
- The parent reports cancellation progress through `isCancelling`.
- The wrapper forwards these values unchanged to `AIEnrichSection`.

This separation prevents the presentation component from making assumptions about request cancellation, retry policy, backend errors, or whether partial transcription results are retained.

## Design Characteristics

### Reusable Presentation Boundary

The component gives multiple entity features the same transcription interface while allowing each caller to supply its own operation state and required fields.

### Controlled State

All meaningful state is controlled by the parent. This makes the component suitable for request flows managed by React state, a store, or another orchestration layer.

### Safe Defaults With Overrides

Common copy is supplied for the standard workflow, but every important user-facing label can be customized for a different product context or localization strategy.

### Result-Aware Action

`hasResult` changes only the default action label. It does not determine whether a result exists in storage or trigger regeneration; those decisions remain with the consumer.

## Maintenance Guidance

When changing this module:

- Preserve the callback boundary unless the underlying enrichment contract changes.
- Keep operation state controlled by the consuming feature.
- Update the prop table and interaction flow if a new state or callback is introduced.
- Treat changes to `TranscribeSummarizeSectionProps` as a shared frontend API change because multiple entity experiences can consume the wrapper.
- Keep transcription-specific defaults here rather than duplicating them across CustomerInterview and ProductRelease features.
