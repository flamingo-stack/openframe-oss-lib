# Types Customer Interview Ai

The Types Customer Interview Ai module defines the shared TypeScript contracts for AI-assisted customer-interview video processing. It models transcription, speaker diarization, summarization, semantic video-clip extraction, asynchronous processing status, provider webhooks, UI props, and provider configuration.

The module is a type-only boundary. It does not call AssemblyAI or Twelve Labs, start jobs, persist results, render components, or implement retries. Runtime services and UI components consume these contracts to keep request payloads, asynchronous status updates, provider responses, and presentation data consistent.

## Module Location And Scope

The module is part of the frontend schema, types, and utilities area of OpenFrame OSS. Its source file is `openframe-frontend-core/src/types/customer-interview-ai.types.ts` and it imports the shared `Speaker` and `VideoClip` contracts from `video-processing`.

The module contains 18 exported contracts and one internal status union:

- Processing state and status: `AIProcessingState` and `AIProcessingStatus`.
- Transcription and summarization: `TranscriptionUtterance`, `TranscriptionResult`, `AssemblyAITranscript`, and `AssemblyAISummary`.
- Clip discovery: `VideoClipsResult` and `TwelveLabsSearchResult`.
- Combined orchestration: `VideoProcessingOptions` and `VideoProcessingResult`.
- API interaction: `AIProcessingRequest`, `AIProcessingResponse`, and `AIStatusResponse`.
- Provider callbacks: `AssemblyAIWebhookPayload` and `TwelveLabsWebhookPayload`.
- UI contracts: `TranscriptViewerProps`, `AIProcessingStatusDisplayProps`, and `VideoClipCardProps`.
- Runtime configuration: `VideoAIConfig`.

The source is available in the [Types Customer Interview Ai source file](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/customer-interview-ai.types.ts).

## Architectural Role

Types Customer Interview Ai sits between application orchestration, external AI providers, and frontend presentation. The application can select individual processing stages, submit one job, monitor each stage independently, and display the resulting transcript and clips without coupling UI code directly to provider response shapes.

```mermaid
flowchart LR
    Client["Customer Interview UI"] --> Request["AI Processing Request"]
    Request --> Orchestrator["Video AI Orchestrator"]
    Orchestrator --> Assembly["AssemblyAI Transcription"]
    Orchestrator --> Twelve["Twelve Labs Clip Search"]
    Assembly --> Results["Normalized Processing Results"]
    Twelve --> Results
    Assembly --> AssemblyHook["AssemblyAI Webhook"]
    Twelve --> TwelveHook["Twelve Labs Webhook"]
    AssemblyHook --> Status["AI Status Response"]
    TwelveHook --> Status
    Results --> Transcript["Transcript Viewer"]
    Results --> Clips["Video Clip Cards"]
    Status --> Progress["Processing Status Display"]
```

The contracts intentionally separate provider-shaped data from application-shaped data:

- `AssemblyAITranscript` and `AssemblyAISummary` represent provider or provider-adapter responses.
- `TranscriptionResult` and `VideoClipsResult` represent normalized application results.
- `AIProcessingResponse` and `AIStatusResponse` represent the asynchronous application API.
- Component prop types prevent presentation components from depending on provider-specific payloads.

## Processing Model

Processing is divided into three independently trackable stages: transcript generation, summary generation, and clip extraction. Each stage uses `AIProcessingStatus`, whose values are `pending`, `processing`, `completed`, or `failed`.

`AIProcessingState` is useful for an internal aggregate state because it stores the three stage statuses together with an optional error and lifecycle timestamps. `AIStatusResponse` is intended for status endpoints or polling responses because it additionally exposes per-stage progress and an aggregate `overallProgress` value.

```mermaid
stateDiagram-v2
    [*] --> pending
    pending --> processing
    processing --> completed
    processing --> failed
    failed --> processing
    completed --> [*]
```

A processing request may enable transcription, summary generation, clip extraction, or any combination of those operations. `AIProcessingRequest` is the compact API form. `VideoProcessingOptions` is the richer orchestration form and adds clip queries, speaker diarization, and language selection.

```mermaid
flowchart TD
    Start["Processing Request"] --> Select["Select Enabled Stages"]
    Select --> TranscriptStage["Transcription"]
    Select --> SummaryStage["Summary"]
    Select --> ClipsStage["Clip Extraction"]
    TranscriptStage --> StageStatus["Update Stage Status"]
    SummaryStage --> StageStatus
    ClipsStage --> StageStatus
    StageStatus --> Aggregate["Calculate Overall Progress"]
    Aggregate --> Success["Return Results and Warnings"]
    Aggregate --> Failure["Return Errors for Failed Stages"]
```

## Core Data Contracts

### Processing State And Status

`AIProcessingState` contains the minimum shared state needed by a job coordinator or local UI state store:

| Field | Type | Meaning |
| --- | --- | --- |
| `transcript` | `AIProcessingStatus` | State of transcript generation. |
| `summary` | `AIProcessingStatus` | State of summary generation. |
| `clips` | `AIProcessingStatus` | State of clip extraction. |
| `error` | `string` | Optional aggregate error message. |
| `startedAt` | `string` | Optional processing start timestamp. |
| `completedAt` | `string` | Optional processing completion timestamp. |

`AIStatusResponse` provides a transport-oriented version of the same model. Each stage contains a required status, optional `progress` from 0 to 100, an optional error, and an optional completion timestamp. `overallProgress` is required and should represent the aggregate job progress rather than the progress of only the latest stage.

### Transcription And Speaker Data

`TranscriptionUtterance` represents a speaker-attributed portion of a transcript:

| Field | Type | Meaning |
| --- | --- | --- |
| `speaker` | `string` | Provider or application speaker identifier. |
| `text` | `string` | Spoken content. |
| `start` | `number` | Start offset in milliseconds. |
| `end` | `number` | End offset in milliseconds. |
| `confidence` | `number` | Utterance confidence on a 0 to 1 scale. |

`TranscriptionResult` is the normalized result consumed by the application. It keeps both `transcript_raw` and `transcript_formatted`, allowing an adapter to preserve the provider response while offering Markdown formatted for display. It also includes bullet and gist summaries, optional shared `Speaker` metadata, confidence values, the AssemblyAI transcript identifier, processing duration in seconds, and optional warnings.

The confidence scales are intentionally different:

- Utterance confidence uses 0 to 1.
- Overall transcript and summary confidence use 0 to 100.

Consumers should not compare those values without converting them to a common scale.

`AssemblyAITranscript` models the provider lifecycle. Its status can be `queued`, `processing`, `completed`, or `error`; text, utterances, confidence, and audio duration are optional because they may not exist until processing completes. `AssemblyAISummary` carries the provider response and optional normalized summary fields, together with the required provider `request_id`.

The imported `Speaker` contract supplies a `label`, optional display `name`, and optional confidence. It is shared with the video-processing type family so transcript viewers and clip-related interfaces can use the same speaker metadata.

### Video Clips And Search Results

`VideoClipsResult` is the normalized output of clip extraction. It contains an array of shared `VideoClip` values, the Twelve Labs identifier, processing duration in seconds, and optional warnings.

A `VideoClip` contains:

- `start_time` and `end_time` offsets in seconds.
- A human-readable `description`.
- The `query_used` to find the clip.
- A relevance `confidence` value.
- Optional Twelve Labs and thumbnail identifiers.

`TwelveLabsSearchResult` preserves the provider search shape. Each result includes a video identifier, a textual confidence classification (`high`, `medium`, or `low`), start and end offsets in seconds, descriptive metadata, and a numeric relevance score from 0 to 1.

The timestamp units differ by contract: transcript utterances use milliseconds, while video clips and Twelve Labs search results use seconds. Conversion belongs in the adapter or orchestration layer, not in presentation components.

### Combined Processing Options And Results

`VideoProcessingOptions` controls the complete pipeline:

- `processTranscription`, `processSummary`, and `processClips` select stages.
- `clipQueries` supplies semantic searches for clip extraction.
- `enableSpeakerDiarization` controls speaker separation.
- `language` accepts an ISO language code and defaults conceptually to `en`.

`VideoProcessingResult` combines optional transcription and clip results with aggregate `overallDuration`, required `errors`, and required `warnings`. The separation between errors and warnings allows a successful partial result to be returned when one optional stage has a non-fatal issue.

```mermaid
flowchart LR
    Options["Video Processing Options"] --> Transcription["Transcription Result"]
    Options --> Clips["Video Clips Result"]
    Transcription --> Combined["Video Processing Result"]
    Clips --> Combined
    Combined --> Errors["Errors"]
    Combined --> Warnings["Warnings"]
    Combined --> Duration["Overall Duration"]
```

## API And Webhook Contracts

### Starting A Job

`AIProcessingRequest` is the request body for selecting processing stages. It supports the three stage flags and optional `clipQueries`. It does not include provider credentials or operational configuration.

`AIProcessingResponse` acknowledges asynchronous processing with:

- `jobId`, the application job identifier.
- `status`, initially `queued` or `processing`.
- `estimatedDuration`, expressed in seconds.

The response is an acknowledgement, not a completed result. Consumers should use the job identifier with the application’s status mechanism.

### Monitoring A Job

`AIStatusResponse` supports polling or another status transport. A status consumer should:

1. Render each stage from its own status.
2. Use a stage `progress` value when present.
3. Surface stage-specific errors near the affected feature.
4. Use `overallProgress` for aggregate progress.
5. Treat completion timestamps as optional metadata rather than as the status signal itself.

### Receiving Provider Notifications

`AssemblyAIWebhookPayload` contains the provider `transcript_id`, a terminal `completed` or `error` status, and an optional error message.

`TwelveLabsWebhookPayload` contains the provider `video_id`, a terminal `ready` or `failed` status, and an optional error message.

```mermaid
sequenceDiagram
    participant UI as Customer Interview UI
    participant API as Application API
    participant Provider as AI Provider
    participant Hook as Webhook Handler
    UI->>API: Submit selected processing stages
    API-->>UI: Return jobId and estimated duration
    API->>Provider: Start provider processing
    Provider-->>Hook: Send terminal webhook payload
    Hook->>API: Update application stage status
    UI->>API: Request AI status
    API-->>UI: Return per-stage progress and errors
    UI->>API: Request normalized results
    API-->>UI: Return transcript and clips
```

Webhook handlers should correlate provider identifiers with an application job, validate terminal status values, and preserve provider error messages without treating an optional error as proof of failure when the status is successful.

## UI Integration Contracts

### Transcript Viewer

`TranscriptViewerProps` describes a transcript presentation component. The required `transcript` is Markdown content. Optional behavior includes speaker metadata, collapsibility, initial expansion, timestamp visibility, search highlighting, card wrapping, and a CSS class name.

The type does not prescribe Markdown sanitization, timestamp rendering, or speaker-label formatting. Those remain component responsibilities. Callers should provide trusted or sanitized Markdown because the contract only describes the content format.

### Processing Status Display

`AIProcessingStatusDisplayProps` accepts an `AIStatusResponse`, an optional `onRetry` callback, and an optional CSS class name. A display component can therefore remain independent of the job-starting API while still exposing a retry affordance.

### Video Clip Card

`VideoClipCardProps` accepts a shared `VideoClip`, a required `videoUrl`, an optional `onPlay` callback receiving a start time in seconds, and an optional CSS class name. The component can use `clip.start_time` and `clip.end_time` to seek or render a segment while leaving playback implementation to the consuming application.

## Provider Configuration

`VideoAIConfig` groups configuration for AssemblyAI, Twelve Labs, and processing behavior.

| Area | Fields | Purpose |
| --- | --- | --- |
| `assemblyai` | `apiKey`, `baseUrl` | Provider connection details. |
| `assemblyai.features` | `speaker_diarization`, `sentiment_analysis`, `entity_detection` | Feature capability flags. |
| `twelvelabs` | `apiKey`, `baseUrl` | Clip-search provider connection details. |
| `twelvelabs.defaultQueries` | `string[]` | Default semantic clip queries. |
| `processing` | `timeoutMs`, `webhookEnabled`, `retryAttempts` | Pipeline operational behavior. |

This interface contains secrets by design because it models provider configuration, but API keys must not be exposed to browser bundles, serialized into public responses, or passed through UI props. A backend or secure server-side adapter should own the populated configuration and expose only safe derived behavior to frontend consumers.

## Data Flow And Normalization Rules

The intended normalization path is:

1. The application builds `AIProcessingRequest` or `VideoProcessingOptions`.
2. An orchestration layer starts selected provider operations.
3. Provider responses are represented by `AssemblyAITranscript`, `AssemblyAISummary`, and `TwelveLabsSearchResult`.
4. An adapter converts provider timestamps, status values, confidence values, and identifiers into normalized results.
5. The application publishes `AIStatusResponse` updates and eventually a `VideoProcessingResult`.
6. UI components consume `TranscriptViewerProps`, `VideoClipCardProps`, and `AIProcessingStatusDisplayProps`.

Important invariants for adapters are:

- Keep transcript offsets in milliseconds and clip offsets in seconds unless the target contract explicitly requires another unit.
- Preserve provider identifiers in `assemblyai_id`, `twelvelabs_id`, `transcript_id`, or `video_id` fields as appropriate.
- Keep warnings separate from errors.
- Treat optional provider fields as unavailable until present; do not fabricate empty transcript text, confidence, or utterances.
- Keep status vocabularies mapped explicitly because provider statuses and application statuses are not identical.
- Convert confidence values deliberately when moving between 0 to 1 and 0 to 100 representations.

## Failure And Retry Behavior

The types support partial failure rather than requiring the complete pipeline to succeed. A transcript can complete while clips fail, or clips can complete while summary generation reports an error. `AIProcessingState` and `AIStatusResponse` express this independently per stage, while `VideoProcessingResult.errors` and `warnings` preserve aggregate diagnostics.

A retry implementation should use `AIProcessingStatusDisplayProps.onRetry` to request a new application action. Retry limits and timeouts belong in `VideoAIConfig.processing`; they are not encoded in the result contracts. A retry should also avoid confusing a new job identifier with the provider identifiers from a previous attempt.

## Type Usage Example

The following example shows the relationship between request selection, status rendering, and result presentation. It is illustrative and does not define an API route.

```typescript
const request: AIProcessingRequest = {
  processTranscription: true,
  processSummary: true,
  processClips: true,
  clipQueries: ['customer pain points', 'product feedback'],
};

const options: VideoProcessingOptions = {
  ...request,
  enableSpeakerDiarization: true,
  language: 'en',
};

function renderStatus(status: AIStatusResponse): AIProcessingStatusDisplayProps {
  return {
    status,
    onRetry: () => {
      // Start a new application-level processing attempt.
    },
  };
}
```

## Maintenance Guidance

When changing this module:

- Treat exported interfaces as public package contracts because the frontend-core package is consumed by other OpenFrame applications.
- Preserve timestamp units and document any intentional change prominently.
- Prefer additive optional fields for provider evolution when backward compatibility permits.
- Update both normalized and provider-specific contracts when a new provider response field is exposed to consumers.
- Keep API transport contracts separate from UI props and provider configuration.
- Check all consumers before renaming exported types or changing required fields.
- Avoid adding runtime behavior to this file; place transformations in provider adapters or orchestration modules.

The module’s primary value is consistency: it gives asynchronous video AI workflows a stable vocabulary from job submission through provider callbacks, normalized results, and frontend rendering.
