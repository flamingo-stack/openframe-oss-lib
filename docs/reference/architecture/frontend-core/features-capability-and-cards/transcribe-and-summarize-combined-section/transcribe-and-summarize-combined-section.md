# Transcribe And Summarize Combined Section

The Transcribe And Summarize Combined Section is a client-side React component in the OpenFrame frontend library. It combines an AI enrichment control with editable video-summary, transcript, and optional subtitle content in one reusable section.

The component is designed for modal and form workflows that need to start transcription, expose processing state, and let users review or edit generated content. Its documented consumers are the Customer Interview and Product Release modal flows, although the component itself is generic and accepts all workflow state through props.

Source: [Transcribe And Summarize Combined Section](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/transcribe-and-summarize-combined-section.tsx)

## Purpose And Scope

The component coordinates two visual responsibilities:

1. An AI enrichment section that starts transcription, validates prerequisites, reports status, and optionally cancels an active operation.
2. A transcript and summary editor that displays generated or existing content and emits user edits.

It does not perform transcription, summarize media, upload files, persist edits, or call an API. The parent owns those operations and supplies callbacks, state, validation fields, confidence values, and generated content.

## Position In The Frontend Library

The module belongs to the `frontend-core` package under the feature components area. It is a composition component rather than a media-processing service.

```mermaid
flowchart TD
    ParentFlow["Customer Interview or Product Release Flow"] --> Combined["Transcribe And Summarize Combined Section"]
    Combined --> Enrich["AI Enrich Section"]
    Combined --> Editor["Transcript Summary Editor"]
    ParentFlow --> State["Processing, Status, and Content State"]
    State --> Enrich
    State --> Editor
    Enrich -->|"onTranscribe and onCancel"| ParentFlow
    Editor -->|"Content change callbacks"| ParentFlow
```

The composition relies on two neighboring feature components:

- `AIEnrichSection` supplies the action, prerequisite display, progress state, status messaging, and cancellation UI.
- `TranscriptSummaryEditor` supplies the summary, transcript, and subtitle editing surfaces.

The wrapper owns the layout and the prop translation between the parent and these two children.

## Component Contract

The exported `TranscribeAndSummarizeCombinedSectionProps` interface contains two groups of properties: AI enrichment controls and transcript-editor controls.

### AI Enrichment Properties

| Property | Type | Purpose |
| --- | --- | --- |
| `onTranscribe` | `() => void` | Starts the parent-owned transcription workflow. |
| `isProcessing` | `boolean` | Indicates that transcription is currently running. |
| `canEnrich` | `boolean` | Controls whether the generate or regenerate action can be used. |
| `requiredFields` | `AIRequiredField[]` | Supplies prerequisite fields displayed by the enrichment section. |
| `status` | `'loading' \| 'success' \| 'error' \| undefined` | Current operation status. |
| `statusMessage` | `string \| undefined` | Status detail shown to the user. |
| `disabledMessage` | `string \| undefined` | Explanation shown when enrichment is unavailable. |
| `showCancel` | `boolean \| undefined` | Controls whether cancellation is offered; defaults to `true`. |
| `onCancel` | `() => void \| undefined` | Cancels the parent-owned operation. |
| `isCancelling` | `boolean \| undefined` | Indicates that cancellation is being processed. |
| `hasResult` | `boolean \| undefined` | Changes the default action label from `Generate` to `Regenerate`. |
| `buttonLabel` | `string \| undefined` | Overrides the default action label. |
| `title` | `string \| undefined` | Enrichment heading; defaults to `Transcribe & Summarize`. |
| `description` | `string \| undefined` | Enrichment description; defaults to `Generate transcript with speaker diarization and AI summary`. |
| `loadingLabel` | `string \| undefined` | Processing label; defaults to `Processing...`. |

### Editor Properties

| Property | Type | Purpose |
| --- | --- | --- |
| `videoSummary` | `string \| undefined` | Summary content; normalized to an empty string by the wrapper. |
| `onVideoSummaryChange` | `(value: string) => void` | Receives summary edits. |
| `transcript` | `string \| undefined` | Transcript content; normalized to an empty string by the wrapper. |
| `onTranscriptChange` | `(value: string) => void` | Receives transcript edits. |
| `isAIGenerated` | `boolean \| undefined` | Indicates that the displayed content was AI-generated; defaults to `false`. |
| `videoSummaryConfidence` | `number \| null \| undefined` | Confidence score associated with the summary. |
| `transcriptConfidence` | `number \| null \| undefined` | Confidence score associated with the transcript. |
| `videoSummaryLabel` | `string \| undefined` | Summary field label; defaults to `Video Summary (Markdown supported)`. |
| `videoSummaryHelperText` | `string \| undefined` | Summary helper text. |
| `videoSummaryPlaceholder` | `string \| undefined` | Summary empty-state placeholder. |
| `transcriptLabel` | `string \| undefined` | Transcript field label; defaults to `Video Transcript`. |
| `transcriptHelperText` | `string \| undefined` | Transcript helper text. |
| `transcriptPlaceholder` | `string \| undefined` | Transcript empty-state placeholder. |
| `transcriptMinHeight` | `number \| undefined` | Minimum height passed to the transcript editor. |
| `subtitles` | `string \| undefined` | SRT subtitle content. |
| `onSubtitlesChange` | `(value: string) => void \| undefined` | Receives subtitle edits when subtitle editing is enabled by the child. |
| `disabled` | `boolean \| undefined` | Disables editor fields; defaults to `false`. |
| `className` | `string \| undefined` | Adds classes to the outer layout container. |
| `hasSubtitles` | `boolean \| undefined` | Declared as part of the public contract to describe subtitle availability. |

## Defaulting And Propagation

The wrapper applies defaults during destructuring before rendering its children.

```mermaid
flowchart LR
    Input["Parent Props"] --> Defaults["Wrapper Defaults"]
    Defaults --> ActionProps["AI Enrich Section Props"]
    Defaults --> EditorProps["Transcript Summary Editor Props"]
    ActionProps --> Action["Generate, Status, and Cancel UI"]
    EditorProps --> Fields["Summary, Transcript, and Subtitle Fields"]
```

Important defaults include:

- `disabledMessage`: `Upload a video first`
- `showCancel`: `true`
- `isCancelling`: `false`
- `hasResult`: `false`
- `title`: `Transcribe & Summarize`
- `description`: `Generate transcript with speaker diarization and AI summary`
- `loadingLabel`: `Processing...`
- `videoSummary` and `transcript`: empty strings
- `isAIGenerated`: `false`
- `disabled`: `false`
- `className`: an empty string

The action label is derived as follows:

```mermaid
flowchart TD
    Start["Render component"] --> Explicit{"Custom button label supplied?"}
    Explicit -->|"Yes"| Custom["Use buttonLabel"]
    Explicit -->|"No"| Result{"hasResult is true?"}
    Result -->|"Yes"| Regenerate["Use Regenerate"]
    Result -->|"No"| Generate["Use Generate"]
```

An explicit `buttonLabel` takes precedence over the generated `Generate` or `Regenerate` label.

## Rendered Structure

The component returns one outer `div` with the classes `space-y-4` plus the caller-provided `className`. The two child sections are rendered in a fixed vertical order:

1. `AIEnrichSection`
2. `TranscriptSummaryEditor`

This ordering places the operation control and its status above the editable result.

```mermaid
classDiagram
    class TranscribeAndSummarizeCombinedSection {
        +onTranscribe()
        +onVideoSummaryChange(value)
        +onTranscriptChange(value)
        +onSubtitlesChange(value)
        +render()
    }
    class AIEnrichSection {
        +onEnrich()
        +loading
        +canEnrich
        +status
        +onCancel()
    }
    class TranscriptSummaryEditor {
        +videoSummary
        +transcript
        +subtitles
        +onVideoSummaryChange(value)
        +onTranscriptChange(value)
        +onSubtitlesChange(value)
    }
    TranscribeAndSummarizeCombinedSection --> AIEnrichSection : composes
    TranscribeAndSummarizeCombinedSection --> TranscriptSummaryEditor : composes
```

## Operation And Data Flow

The component is controlled by its parent. User actions travel upward through callbacks, while updated operation and content state travels back down as props.

```mermaid
sequenceDiagram
    participant User
    participant Section as Combined Section
    participant Parent as Parent Workflow
    participant Service as Transcription Workflow

    User->>Section: Select Generate or Regenerate
    Section->>Parent: onTranscribe()
    Parent->>Service: Start transcription and summary generation
    Service-->>Parent: Processing state and status updates
    Parent-->>Section: isProcessing, status, and statusMessage
    Section-->>User: Show loading or result state
    Service-->>Parent: Summary, transcript, and optional subtitles
    Parent-->>Section: Updated editor values
    User->>Section: Edit summary, transcript, or subtitles
    Section->>Parent: Change callback with new text
    Parent-->>Section: Persisted or updated controlled value
```

Cancellation follows the same controlled pattern: `AIEnrichSection` invokes the supplied `onCancel` callback, and the parent reflects cancellation progress through `isCancelling` and status props.

## State And Interaction Semantics

### Starting Processing

`onTranscribe` is passed to the child as `onEnrich`. The combined component does not check files, required fields, or permissions itself. `canEnrich` and `requiredFields` are forwarded to the child, which is responsible for representing whether the action is available.

### Processing Status

`isProcessing` is mapped to the child’s `loading` property. `status` and `statusMessage` are passed through unchanged. This allows the parent to represent loading, successful completion, and failure without the combined component maintaining local state.

### Cancelling

Cancellation is enabled by default through `showCancel`. The callback and progress flag remain optional so a parent can hide cancellation or provide a workflow-specific cancellation implementation.

### Editing Generated Content

The summary and transcript are controlled values. Each edit is emitted through a required callback, so consumers must provide `onVideoSummaryChange` and `onTranscriptChange` even when the initial values are empty. Subtitle updates are optional because subtitle support may not be enabled for every consumer.

### Confidence And AI Provenance

`isAIGenerated`, `videoSummaryConfidence`, and `transcriptConfidence` are passed to the editor. The combined component does not calculate, clamp, or interpret these values. Their meaning and visual presentation belong to `TranscriptSummaryEditor`.

## Subtitle Behavior

The wrapper accepts `subtitles` and `onSubtitlesChange` and forwards both to `TranscriptSummaryEditor`. It also declares `hasSubtitles` in its public props interface.

In the current implementation, `hasSubtitles` is destructured in the interface definition but is not destructured in the function parameters and is not passed to the editor. Therefore, consumers should treat `subtitles` and `onSubtitlesChange` as the effective subtitle integration points. The declared `hasSubtitles` property has no rendering effect in this implementation.

## Usage Pattern

A parent should keep the operation and content state outside the component and connect callbacks to its own workflow.

```tsx
<TranscribeAndSummarizeCombinedSection
  onTranscribe={startTranscription}
  isProcessing={isTranscribing}
  canEnrich={Boolean(videoFile)}
  requiredFields={requiredFields}
  status={transcriptionStatus}
  statusMessage={transcriptionMessage}
  onCancel={cancelTranscription}
  videoSummary={videoSummary}
  onVideoSummaryChange={setVideoSummary}
  transcript={transcript}
  onTranscriptChange={setTranscript}
  subtitles={subtitles}
  onSubtitlesChange={setSubtitles}
  isAIGenerated={isAIGenerated}
/>
```

The example illustrates the data contract only. The component does not prescribe how `startTranscription`, `cancelTranscription`, or persistence functions are implemented.

## Integration Guidance

### Parent Responsibilities

The parent workflow should:

- Determine whether a video or other required input exists.
- Build `requiredFields` and calculate `canEnrich`.
- Start and cancel the transcription workflow.
- Map service progress and failures to `isProcessing`, `status`, and `statusMessage`.
- Supply generated summary, transcript, subtitles, and confidence values.
- Persist user edits received through the change callbacks.
- Decide whether fields should be disabled during processing or saving.

### Accessibility And User Feedback

Use descriptive `title`, `description`, field labels, helper text, and status messages when the surrounding workflow needs terminology different from the defaults. The action child receives the status and cancellation state, while the editor receives labels and helper text for the content fields.

### Regeneration

Set `hasResult` after a result exists to obtain the default `Regenerate` label. Use `buttonLabel` when the surrounding product requires a different action name. Regeneration remains parent-owned; this component only changes the label and forwards the click callback.

## Error And Edge Cases

- If `canEnrich` is false, the child action should remain unavailable and can display `disabledMessage`.
- If `videoSummary` or `transcript` is omitted, the wrapper supplies an empty string to keep the editor controlled.
- If confidence values are unavailable, `null` or `undefined` can be passed through.
- If `onCancel` is omitted while cancellation is shown, the parent has not supplied an operation to cancel; consumers should configure `showCancel` consistently with callback availability.
- If `onSubtitlesChange` is omitted, subtitle content can still be displayed if supported by the editor, but edits cannot be reported to the parent.
- The wrapper does not catch callback errors or service errors. Error handling belongs to the parent and the composed children.

## Maintenance Notes

This component is intentionally thin. Changes should preserve the controlled-data flow and the distinction between action state and editor state. When adding a new editor or enrichment option, update the public props interface, destructuring defaults, child prop mapping, and the corresponding documentation together.

The most significant implementation detail to verify during maintenance is prop forwarding. In particular, `hasSubtitles` is currently declared but unused, while `transcriptMinHeight` is forwarded and summary minimum height is not exposed by this wrapper.
