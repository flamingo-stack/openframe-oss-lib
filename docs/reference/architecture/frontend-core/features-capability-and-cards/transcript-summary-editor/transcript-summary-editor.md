# Transcript Summary Editor

The Transcript Summary Editor is a controlled React component in the `@flamingo-stack/openframe-frontend-core` package. It gives entity-editing screens one consistent surface for reviewing and changing three related video artifacts:

- An AI-generated or manually edited video summary.
- A transcript with speaker and timestamp formatting.
- Optional SRT subtitles.

The component is presentation-focused. It does not fetch media, run transcription, calculate confidence, or persist changes. The parent owns the values and receives change callbacks, while the editor supplies labels, helper text, placeholders, sizing, disabled state, and AI metadata presentation.

## Module Location

The implementation is in [`transcript-summary-editor.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/transcript-summary-editor.tsx). It is part of the published `@flamingo-stack/openframe-frontend-core` artifact.

The module contains one public interface and one component:

| Symbol | Kind | Responsibility |
| --- | --- | --- |
| `TranscriptSummaryEditorProps` | TypeScript interface | Defines controlled values, callbacks, display overrides, metadata, and layout options. |
| `TranscriptSummaryEditor` | React function component | Renders the summary, transcript, and subtitle editing fields. |

The component also re-exports itself as the module default export.

## Purpose and Scope

### Responsibilities

The Transcript Summary Editor:

1. Normalizes optional text values to empty strings for the summary and transcript fields.
2. Renders separate labels and helper text for the summary and transcript.
3. Displays an AI Generated badge when `isAIGenerated` is enabled.
4. Displays a confidence badge when a summary or transcript confidence value is present.
5. Renders the shared `SubtitlesEditor` for SRT content.
6. Forwards user edits to parent callbacks without storing local field state.
7. Applies configurable minimum heights and disabled state to each editing surface.

### Non-Responsibilities

The component does not:

- Generate a summary or transcript.
- Parse, validate, or convert SRT content.
- Persist edits to an API, database, or browser storage.
- Control video playback.
- Decide whether content is accurate.
- Load confidence scores or infer whether content is AI-generated.

These concerns belong to the parent feature or service that integrates the component.

## Architecture Overview

The editor is a thin composition layer around shared UI primitives and the shared subtitle editor. The parent remains the source of truth for all editable content.

```mermaid
flowchart TD
    Parent["Parent Entity Editor"] -->|"values and metadata"| TranscriptEditor["Transcript Summary Editor"]
    TranscriptEditor --> SummaryField["Video Summary Textarea"]
    TranscriptEditor --> TranscriptField["Transcript Textarea"]
    TranscriptEditor --> SubtitleEditor["Shared Subtitles Editor"]
    TranscriptEditor --> AIBadge["AI Generated Badge"]
    TranscriptEditor --> Confidence["Confidence Badge"]
    SummaryField -->|"onVideoSummaryChange"| Parent
    TranscriptField -->|"onTranscriptChange"| Parent
    SubtitleEditor -->|"onSubtitlesChange"| Parent
```

The component uses these internal dependencies:

- `AIGeneratedBadge` adds a consistent AI attribution indicator.
- `Label` provides accessible field labels.
- `Textarea` supplies the summary and transcript editing controls.
- `ConfidenceBadge` renders a score and confidence label when applicable.
- `SubtitlesEditor` is the shared SRT editing implementation used by related video-editing flows. Its props are documented in the source file [`subtitles-editor.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/subtitles-editor.tsx).

## Data Flow

All three editable values follow a controlled-component flow. A parent passes the current value into the editor. The user changes a textarea, and the editor immediately sends the new string to the corresponding callback. The parent then decides whether and when to render the new value.

```mermaid
sequenceDiagram
    participant Parent as Parent Entity Editor
    participant Editor as Transcript Summary Editor
    participant Field as Editable Field

    Parent->>Editor: Render values and metadata
    Editor->>Field: Set value, placeholder, and disabled state
    Field-->>Editor: User enters text
    Editor-->>Parent: Invoke matching change callback
    Parent->>Editor: Re-render with updated value
```

For subtitles, the same flow is delegated to `SubtitlesEditor`. If `onSubtitlesChange` is omitted, the subtitle editor receives no change callback and cannot report edits to the parent.

## Rendered Sections

### Video Summary Section

The first section renders:

- A label with the default text `Video Summary (Markdown supported)`.
- An optional AI Generated badge.
- An optional confidence badge.
- Helper text, defaulting to `AI-generated summary from video content.`.
- A controlled textarea with a default minimum height of `200` pixels.

The summary value defaults to an empty string when `videoSummary` is `undefined`. Every input event sends the textarea contents to `onVideoSummaryChange`.

The component does not render a Markdown preview. The Markdown-supported wording describes the expected content format; interpretation of that Markdown is handled elsewhere.

### Transcript Section

The second section renders:

- A label with the default text `Transcript`.
- An optional AI Generated badge.
- An optional confidence badge.
- Helper text, defaulting to `Full transcript with speaker diarization and timestamps`.
- A controlled textarea with a default minimum height of `300` pixels.

The default placeholder demonstrates the expected speaker and timestamp style:

```text
**[00:00] Speaker Name:** Text here...
```

The transcript value defaults to an empty string when `transcript` is `undefined`. Every input event sends the textarea contents to `onTranscriptChange`.

### Subtitles Section

The third section is supplied by the shared `SubtitlesEditor`. It receives the subtitle value, optional change callback, display overrides, minimum height, AI state, and disabled state.

The defaults communicate an SRT structure:

```text
1
00:00:00,000 --> 00:00:02,500
Hello, welcome to...
```

The default subtitle minimum height is `200` pixels. Keeping subtitle rendering in `SubtitlesEditor` avoids maintaining a second SRT editor implementation in this component.

## Public Props

### Content And Change Callbacks

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `videoSummary` | `string \| undefined` | `''` | Current video summary value. |
| `onVideoSummaryChange` | `(value: string) => void` | Required | Receives every summary edit. |
| `transcript` | `string \| undefined` | `''` | Current transcript value. |
| `onTranscriptChange` | `(value: string) => void` | Required | Receives every transcript edit. |
| `subtitles` | `string \| undefined` | `undefined` | Current SRT subtitle content. |
| `onSubtitlesChange` | `((value: string) => void) \| undefined` | `undefined` | Receives subtitle edits when supplied. |

The summary and transcript callbacks are required because those fields are always rendered and are always controlled. Subtitle editing is optional at the API boundary because the shared subtitle editor accepts an optional callback.

### AI And Confidence Metadata

| Prop | Type | Default | Behavior |
| --- | --- | --- | --- |
| `isAIGenerated` | `boolean \| undefined` | `false` | Shows an AI Generated badge beside each rendered field label, including the subtitle field. |
| `videoSummaryConfidence` | `number \| null \| undefined` | `undefined` | Shows a summary confidence badge when non-null and defined. |
| `transcriptConfidence` | `number \| null \| undefined` | `undefined` | Shows a transcript confidence badge when non-null and defined. |

Confidence values are documented as scores from 0 to 100. The component passes them to `ConfidenceBadge` with labels, percentages, and the small size enabled. Rendering is conditional: `undefined` and `null` produce no confidence badge. The confidence component may also suppress a badge for its own `none` confidence level.

### Labels, Helper Text, And Placeholders

| Prop | Type | Default |
| --- | --- | --- |
| `videoSummaryLabel` | `string` | `Video Summary (Markdown supported)` |
| `videoSummaryHelperText` | `string` | `AI-generated summary from video content.` |
| `videoSummaryPlaceholder` | `string` | `Brief summary of the video content...` |
| `transcriptLabel` | `string` | `Transcript` |
| `transcriptHelperText` | `string` | `Full transcript with speaker diarization and timestamps` |
| `transcriptPlaceholder` | `string` | `**[00:00] Speaker Name:** Text here...` |
| `subtitlesLabel` | `string` | `Subtitles (SRT)` |
| `subtitlesHelperText` | `string` | `SRT subtitle content generated from transcription. Editable for fine-tuning.` |
| `subtitlesPlaceholder` | `string` | A sample SRT cue with sequence, timestamps, and text |

These props let an embedding screen adapt terminology without changing the editor's layout or event behavior.

### Layout And Interaction

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `videoSummaryMinHeight` | `number` | `200` | Minimum height in pixels for the summary wrapper and textarea. |
| `transcriptMinHeight` | `number` | `300` | Minimum height in pixels for the transcript wrapper and textarea. |
| `subtitlesMinHeight` | `number` | `200` | Minimum height passed to `SubtitlesEditor`. |
| `disabled` | `boolean` | `false` | Disables the summary, transcript, and subtitle editing controls. |
| `className` | `string` | `''` | Additional classes appended to the outer vertical layout container. |

The outer container always uses vertical spacing and then appends `className`. The summary and transcript wrappers use a card-like border, rounded corners, hidden overflow, and transparent textareas.

## Component Interaction

The following flow describes how metadata and edits move through the component.

```mermaid
flowchart LR
    Input["Parent Props"] --> Defaults["Apply Defaults"]
    Defaults --> Summary["Summary Section"]
    Defaults --> Transcript["Transcript Section"]
    Defaults --> Subtitles["Subtitles Editor"]
    Defaults --> Metadata["AI and Confidence Metadata"]
    Summary --> SummaryCallback["Summary Change Callback"]
    Transcript --> TranscriptCallback["Transcript Change Callback"]
    Subtitles --> SubtitleCallback["Optional Subtitle Callback"]
    SummaryCallback --> Parent["Parent State"]
    TranscriptCallback --> Parent
    SubtitleCallback --> Parent
```

The editor does not maintain a separate draft state. This makes it suitable for forms whose parent already owns validation, dirty-state tracking, autosave, submission, and error handling.

## Typical Integration

The following example shows the intended controlled usage. It uses React state in the parent and leaves subtitles optional.

```tsx
import { useState } from 'react';
import { TranscriptSummaryEditor } from '@flamingo-stack/openframe-frontend-core';

export function VideoDetailsForm() {
  const [summary, setSummary] = useState('');
  const [transcript, setTranscript] = useState('');
  const [subtitles, setSubtitles] = useState('');

  return (
    <TranscriptSummaryEditor
      videoSummary={summary}
      onVideoSummaryChange={setSummary}
      transcript={transcript}
      onTranscriptChange={setTranscript}
      subtitles={subtitles}
      onSubtitlesChange={setSubtitles}
      isAIGenerated
      videoSummaryConfidence={86}
      transcriptConfidence={92}
    />
  );
}
```

A parent can also provide custom labels and placeholders for a different entity workflow, or set `disabled` while an asynchronous save or generation operation is in progress.

## Edit Lifecycle

```mermaid
stateDiagram-v2
    [*] --> Rendered
    Rendered --> EditingSummary: User edits summary
    Rendered --> EditingTranscript: User edits transcript
    Rendered --> EditingSubtitles: User edits subtitles
    EditingSummary --> ParentUpdate: Summary callback runs
    EditingTranscript --> ParentUpdate: Transcript callback runs
    EditingSubtitles --> ParentUpdate: Subtitle callback runs
    ParentUpdate --> Rendered: Parent re-renders value
    Rendered --> Disabled: Parent sets disabled
    Disabled --> Rendered: Parent clears disabled
```

The state diagram represents parent-driven rendering rather than internal component state. The editor itself has no loading or save state transition.

## Accessibility And DOM Behavior

- Each summary and transcript textarea has a matching label through the stable IDs `video-summary` and `transcript`.
- The subtitle field receives the ID `subtitles` through the `SubtitlesEditor` integration.
- The textareas expose their disabled state through the underlying control when `disabled` is true.
- The editor uses visible labels and helper text instead of relying only on placeholders.
- The textareas use `resize-none`; consumers should choose suitable minimum heights for the expected content volume.

Because the summary, transcript, and subtitle IDs are fixed by the component, consumers should avoid rendering multiple instances on the same page unless the underlying implementation is updated to support unique IDs. Duplicate IDs can make label targeting and automated accessibility checks ambiguous.

## Styling And Layout

The outer element uses a vertical spacing utility and accepts an additional class name. Each summary and transcript field is wrapped in a card-like surface with:

- Rounded corners.
- A border using the OpenFrame design-token classes.
- Hidden overflow.
- A transparent textarea background.
- Four-unit internal padding.
- No resize handle.
- A line height of `1.6`.

Minimum height is applied both to the wrapper and its textarea so the visible editing area remains consistent. The component does not define a maximum height or scrolling policy beyond the browser behavior of the textarea.

## Integration Guidance

### State Ownership

Keep the values in the parent when the surrounding form needs to validate, save, reset, or compare edits. Pass the latest parent values back to the component after every callback.

### AI Metadata

Set `isAIGenerated` only when the displayed content should be identified as AI-generated. Confidence is independent for summary and transcript, so provide each score separately when the generation pipeline produces them separately.

### Subtitles

Use `subtitles` and `onSubtitlesChange` together for an editable SRT field. If the parent only wants to display subtitle content without accepting edits, pass the value without a callback and consider `disabled` if the shared editor's presentation should be visibly non-editable.

### Persistence And Validation

Perform SRT validation, transcript formatting checks, Markdown validation, autosave, and API persistence in the parent or a form service. The editor forwards strings and does not promise a domain-specific format beyond its labels and placeholders.

## Package And Dependency Context

The component is distributed as part of `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in the current repository ecosystem metadata. The package is consumed by OpenFrame OSS Frontend through the published development package edge. This module is a frontend composition component and does not directly depend on the repository's Java, Rust, NATS, MongoDB, or service-core artifacts at runtime.

## Maintenance Notes

- Preserve the controlled-input contract when changing the component. Converting fields to internal state would alter reset, validation, and autosave behavior for consumers.
- Keep `SubtitlesEditor` as the single subtitle editing implementation so SRT behavior remains consistent across video features.
- Keep confidence rendering conditional so absent or null metadata does not create empty badges.
- When adding a new editable field, add its value, callback, label, helper text, placeholder, minimum height, and disabled behavior consistently.
- If multiple instances become a supported use case, introduce an ID prefix or explicit ID props for every labeled control.

## Source References

- [Transcript Summary Editor implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/transcript-summary-editor.tsx)
- [Subtitles Editor implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/subtitles-editor.tsx)
- [Confidence Badge implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/ai-enrich/ConfidenceBadge.tsx)
