# Types Customer Interview Ai

The Types Customer Interview Ai module defines the TypeScript contracts for AI-assisted customer-interview video processing in `openframe-frontend-core`. It models transcription, speaker-aware summaries, semantic video clips, asynchronous processing status, provider webhooks, UI props, and provider configuration.

The module is type-only: it does not perform transcription, call AssemblyAI or Twelve Labs, manage jobs, or render components. Instead, it provides a shared vocabulary for the application layers that implement those responsibilities.

Source: [customer-interview-ai.types.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/customer-interview-ai.types.ts)

## Purpose and Scope

Types Customer Interview Ai supports a pipeline that can process a recorded interview in three related ways:

- **Transcription**: preserve raw provider output, create speaker-formatted Markdown, and expose confidence and timing information.
- **Summarization**: represent bullet summaries, a short gist, and provider request identifiers.
- **Clip Extraction**: represent semantic search results and the resulting playable video clips.
- **Orchestration**: select processing stages, track each stage independently, and report aggregate progress.
- **Integration**: describe AssemblyAI and Twelve Labs webhook payloads and configurable provider behavior.
- **Presentation**: provide contracts for transcript viewers, processing status displays, and video clip cards.

The module imports `Speaker` and `VideoClip` from the video-processing type family. A `Speaker` contains a label and optional display name and confidence. A `VideoClip` contains start and end times, a description, the query that produced it, confidence, and optional provider and thumbnail metadata.

## Architecture Overview

The module sits at the boundary between application orchestration, external AI providers, and frontend presentation. The contracts deliberately separate provider responses from application-level results and UI props.

```mermaid
flowchart LR
    Input["Interview Video"] --> Orchestrator["Processing Orchestrator"]
    Orchestrator --> Transcription["Transcription And Summary"]
    Orchestrator --> Clips["Semantic Clip Extraction"]
    Transcription --> AssemblyAI["AssemblyAI"]
    Clips --> TwelveLabs["Twelve Labs"]
    AssemblyAI --> Results["Application Results"]
    TwelveLabs --> Results
    Results --> Status["Processing Status"]
    Results --> TranscriptUI["Transcript Viewer"]
    Results --> ClipUI["Video Clip Cards"]
```

### Contract Families

| Family | Main Types | Responsibility |
|---|---|---|
| Status | `AIProcessingState`, `AIProcessingStatus`, `AIStatusResponse` | Track transcript, summary, and clip progress independently. |
| Transcription | `TranscriptionUtterance`, `TranscriptionResult`, `AssemblyAITranscript`, `AssemblyAISummary` | Represent timed speech, provider state, formatted output, and summary data. |
| Clips | `VideoClipsResult`, `TwelveLabsSearchResult` | Represent semantic search matches and normalized clips. |
| Orchestration | `VideoProcessingOptions`, `VideoProcessingResult` | Select stages and aggregate outputs, errors, warnings, and duration. |
| API | `AIProcessingRequest`, `AIProcessingResponse` | Start an asynchronous processing job. |
| Webhooks | `AssemblyAIWebhookPayload`, `TwelveLabsWebhookPayload` | Receive provider completion or failure notifications. |
| Presentation | `TranscriptViewerProps`, `AIProcessingStatusDisplayProps`, `VideoClipCardProps` | Supply data and behavior to frontend components. |
| Configuration | `VideoAIConfig` | Configure providers, features, timeouts, retries, and webhooks. |

## Processing Lifecycle

A job may run transcription, summarization, clip extraction, or any combination of the three. The request starts the job, the status response reports independent stage state, and provider webhooks communicate external completion or failure.

```mermaid
sequenceDiagram
    participant Client as Client
    participant Orchestrator as Processing Orchestrator
    participant Assembly as AssemblyAI
    participant Twelve as Twelve Labs
    participant UI as Frontend UI
    Client->>Orchestrator: AIProcessingRequest
    Orchestrator-->>Client: AIProcessingResponse with jobId
    Orchestrator->>Assembly: Submit transcription when enabled
    Orchestrator->>Twelve: Submit clip processing when enabled
    Assembly-->>Orchestrator: AssemblyAIWebhookPayload
    Twelve-->>Orchestrator: TwelveLabsWebhookPayload
    UI->>Orchestrator: Request AIStatusResponse
    Orchestrator-->>UI: Per-stage status and overall progress
```

## Status And Job Contracts

### `AIProcessingStatus`

`AIProcessingStatus` is the common state machine for each processing stage:

- `pending`: the stage has not started.
- `processing`: work is in progress.
- `completed`: the stage completed successfully.
- `failed`: the stage ended unsuccessfully; an error may explain why.

### `AIProcessingState`

`AIProcessingState` stores the state of `transcript`, `summary`, and `clips` independently. It can also carry a shared error and optional ISO-like timestamp strings in `startedAt` and `completedAt`.

This structure is useful for persisted or internal state because it records lifecycle timestamps but does not include progress percentages for individual stages.

### `AIStatusResponse`

`AIStatusResponse` is optimized for status presentation and polling. Each stage includes:

- `status`
- optional `progress`, expressed from 0 to 100
- optional `error`
- optional `completedAt`

`overallProgress` provides the aggregate progress for the complete job. The contract does not prescribe how the aggregate is calculated, so the orchestrator should document or consistently implement that policy.

### Request And Initial Response

`AIProcessingRequest` selects the optional work:

- `processTranscription`
- `processSummary`
- `processClips`
- `clipQueries`

`AIProcessingResponse` acknowledges an asynchronous job with a `jobId`, an initial `queued` or `processing` status, and an estimated duration in seconds.

```mermaid
stateDiagram-v2
    [*] --> Pending
    Pending --> Processing
    Processing --> Completed
    Processing --> Failed
    Failed --> Processing: Retry
    Completed --> [*]
```

## Transcription And Summary Contracts

### `TranscriptionUtterance`

`TranscriptionUtterance` represents one speaker turn:

- `speaker`: provider or application speaker identifier.
- `text`: spoken content.
- `start` and `end`: millisecond offsets.
- `confidence`: a 0-to-1 confidence value for the utterance.

The millisecond unit is important because it differs from clip search boundaries, which use seconds.

### `TranscriptionResult`

`TranscriptionResult` is the normalized application result. It keeps both source and presentation forms:

- `transcript_raw`: the raw AssemblyAI JSON response serialized as text.
- `transcript_formatted`: Markdown with speaker-oriented formatting.
- `summary_bullets`: concise summary items.
- `summary_gist`: a one- or two-sentence overview.
- optional `speakers`: speaker metadata shared with transcript presentation.
- `confidence_transcript` and `confidence_summary`: overall confidence values on a 0-to-100 scale.
- `assemblyai_id`: the provider transcript identifier.
- `processing_duration`: elapsed processing time in seconds.
- optional `warnings`: non-fatal processing notices.

The two confidence scales should not be confused: utterance confidence uses 0 to 1, while normalized transcript and summary confidence use 0 to 100.

### Provider Responses

`AssemblyAITranscript` mirrors the provider lifecycle. Its `status` may be `queued`, `processing`, `completed`, or `error`. Text, utterances, confidence, and audio duration are optional because they may not exist before completion. Provider failures are represented by the optional `error` field.

`AssemblyAISummary` represents summary output with a required `response` and `request_id`, plus optional `bullets`, `gist`, and `headline` fields.

## Video Clip Contracts

### `TwelveLabsSearchResult`

`TwelveLabsSearchResult` contains semantic search matches in `data`. Each match includes:

- `video_id`: the provider video identifier.
- `confidence`: a qualitative `high`, `medium`, or `low` value.
- `start` and `end`: boundaries in seconds.
- `metadata`: a description of the matched segment.
- `score`: a numeric relevance score from 0 to 1.

### `VideoClipsResult`

`VideoClipsResult` is the normalized clip-processing result. It contains `VideoClip` objects, the Twelve Labs identifier, processing duration in seconds, and optional warnings. The imported `VideoClip` type adds playback-oriented metadata such as description, query, confidence, and optional thumbnail URL.

## Combined Processing Contracts

`VideoProcessingOptions` controls a complete processing run. It can independently enable transcription, summary, and clips, provide clip search queries, enable speaker diarization, and select a language using an ISO language code. The comment in the source identifies English as the default language.

`VideoProcessingResult` aggregates optional transcription and clip results with:

- `overallDuration`, measured in seconds.
- `errors`, for failures that affect processing.
- `warnings`, for non-fatal issues.

Summary output is represented inside `TranscriptionResult` rather than as a separate optional field on `VideoProcessingResult`. Consumers should therefore check the transcription result before reading summary data.

## Provider Webhooks

The webhook payloads are intentionally small and suitable for routing provider events to a job coordinator:

- `AssemblyAIWebhookPayload` identifies a transcript and reports `completed` or `error`, with an optional error message.
- `TwelveLabsWebhookPayload` identifies a video and reports `ready` or `failed`, with an optional error message.

The payloads do not contain the complete result. A webhook handler should use the identifier to retrieve or assemble the corresponding result, then update `AIProcessingState` or `AIStatusResponse` data.

## Frontend Presentation Contracts

### `TranscriptViewerProps`

`TranscriptViewerProps` supplies formatted Markdown to a transcript viewer and optionally enables:

- speaker metadata
- collapse behavior and initial expansion
- timestamp display
- search-term highlighting
- card wrapping
- custom CSS classes

`transcript` is required and is documented as Markdown content.

### `AIProcessingStatusDisplayProps`

`AIProcessingStatusDisplayProps` supplies an `AIStatusResponse` to a status component. An optional `onRetry` callback allows the component to expose recovery without coupling it to a particular job API. `className` supports styling integration.

### `VideoClipCardProps`

`VideoClipCardProps` supplies a `VideoClip` and its `videoUrl`. The optional `onPlay` callback receives a start time in seconds, allowing a player to seek directly to the selected clip. `className` supports host styling.

## Configuration Contract

`VideoAIConfig` groups runtime configuration by concern:

- `assemblyai`: API key, base URL, and feature flags for speaker diarization, sentiment analysis, and entity detection.
- `twelvelabs`: API key, base URL, and default semantic queries.
- `processing`: timeout in milliseconds, webhook enablement, and retry count.

The type requires API keys, but it does not prescribe how secrets are loaded or protected. Applications should keep keys out of browser-visible bundles when provider calls are server-side responsibilities.

## Data Flow And Normalization

```mermaid
flowchart TD
    Request["AIProcessingRequest"] --> Job["Asynchronous Job"]
    Job --> ProviderTranscript["AssemblyAI Transcript"]
    Job --> ProviderSearch["Twelve Labs Search Results"]
    ProviderTranscript --> Utterances["Timed Utterances"]
    ProviderTranscript --> Summary["Summary Output"]
    Utterances --> NormalizedTranscript["TranscriptionResult"]
    Summary --> NormalizedTranscript
    ProviderSearch --> NormalizedClips["VideoClipsResult"]
    NormalizedTranscript --> Combined["VideoProcessingResult"]
    NormalizedClips --> Combined
    Combined --> StatusResponse["AIStatusResponse"]
    Combined --> Viewer["Transcript Viewer And Clip Cards"]
```

The main normalization boundaries are:

1. Provider transcript data becomes `AssemblyAITranscript`.
2. Timed speech and summary data become `TranscriptionResult`.
3. Provider search matches become `VideoClipsResult` and `VideoClip` values.
4. Independent outputs are aggregated into `VideoProcessingResult`.
5. Status-oriented data is exposed as `AIStatusResponse` for polling or UI rendering.

## Error, Warning, And Retry Semantics

The module distinguishes errors from warnings at multiple levels:

- Stage-level status objects can expose an `error`.
- `AIProcessingState` has a shared optional `error`.
- `TranscriptionResult` and `VideoClipsResult` carry provider or normalization warnings.
- `VideoProcessingResult` aggregates `errors` and `warnings` across the run.
- Webhook payloads expose provider failure messages.

No retry algorithm is encoded in these types. `VideoAIConfig.processing.retryAttempts` supplies a policy input, while `AIProcessingStatusDisplayProps.onRetry` supplies a presentation callback. The job coordinator remains responsible for deciding whether a retry is safe and how it affects stage state.

## Implementation Considerations

- Preserve the documented units: utterance offsets are milliseconds, while clip offsets and playback start times are seconds.
- Treat optional provider fields as unavailable until the provider reaches a suitable terminal state.
- Keep raw provider data available for diagnostics, but render `transcript_formatted` for user-facing transcript views.
- Keep provider identifiers such as `assemblyai_id`, `twelvelabs_id`, `transcript_id`, and `video_id` intact for webhook correlation and support investigations.
- Do not infer that a missing optional result means failure; `VideoProcessingOptions` allows stages to be intentionally disabled.
- Validate confidence values at integration boundaries because the contracts document ranges but TypeScript number types do not enforce them at runtime.
- Avoid exposing `VideoAIConfig` API keys to untrusted clients when provider access is intended to remain server-side.

## Module Boundary Summary

Types Customer Interview Ai is the shared contract layer for customer-interview AI processing. It connects asynchronous job control, provider integrations, normalized transcript and clip results, and frontend display components without embedding implementation logic. Changes to these exported interfaces can affect processing services, webhook handlers, polling clients, and UI consumers, so compatibility should be considered across all of those boundaries.
