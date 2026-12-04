# Subtitles Editor

`SubtitlesEditor` is the shared controlled textarea for SRT content. It standardizes labels, helper text, AI-generated metadata, placeholder content, minimum height, disabled behavior, and textarea styling for main videos and highlight reels.

## Responsibilities

- Render nothing when there is neither content nor an edit callback.
- Keep the textarea controlled and report complete text through `onSubtitlesChange`.
- Associate the label and textarea through the configurable id.
- Show the AI Generated badge only when enabled and content exists.
- Disable the field when explicitly disabled or read-only by omission of the callback.

The component does not parse or validate SRT syntax.

## Source

[Subtitles Editor Source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/subtitles-editor.tsx)
