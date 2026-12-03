# Utils Markdown Section Extractor

The Utils Markdown Section Extractor module converts Markdown headings into a normalized section model for navigation and deep-link generation. It is implemented in `openframe-frontend-core/src/utils/markdown-section-extractor.ts` and exposes the `extractSections` function together with the `MarkdownSection` and `ExtractSectionsOptions` contracts.

The extractor is intentionally aligned with the heading ID logic used by Markdown rendering. It delegates heading discovery, slug generation, emoji handling, and duplicate detection to shared utilities so navigation links and rendered heading anchors remain consistent.

## Purpose and Scope

The Utils Markdown Section Extractor module addresses four related concerns:

- Discovering ATX, setext, and other headings recognized by the shared heading scanner.
- Restricting the result to a configured maximum heading level.
- Converting heading text into stable, URL-oriented IDs.
- Returning presentation-ready titles and heading levels for navigation components.

The module does not render Markdown, build a table of contents UI, or persist section data. It is a pure transformation over a Markdown string and extraction options.

## Module Architecture

```mermaid
flowchart LR
    MarkdownInput["Markdown content"] --> ExtractSections["extractSections"]
    Options["ExtractSectionsOptions"] --> ExtractSections
    ExtractSections --> HeadingScanner["scanHeadings"]
    ExtractSections --> PlainText["stripInlineMarkdown"]
    ExtractSections --> EmojiCleaner["stripHeadingEmojis"]
    ExtractSections --> Slugger["slugifyHeadingBase"]
    ExtractSections --> Deduper["createHeadingIdDeduper"]
    HeadingScanner --> Sections["MarkdownSection[]"]
    PlainText --> Sections
    EmojiCleaner --> Sections
    Slugger --> Sections
    Deduper --> Sections
```

The extractor is the orchestration layer. The shared heading scanner decides which source lines represent headings, while the text and ID helpers normalize each accepted heading. The resulting array contains only headings that pass the configured level filter.

## Public Contracts

### Markdown Section

`MarkdownSection` is the output shape for one emitted heading:

| Field | Type | Description |
| --- | --- | --- |
| `id` | `string` | The anchor ID generated from the heading title, optionally deduplicated. |
| `title` | `string` | The heading title after optional inline-markup stripping and trimming. |
| `level` | `number` | The heading level detected by the shared scanner. |

### Extract Sections Options

`ExtractSectionsOptions` controls extraction and normalization:

| Option | Default | Behavior |
| --- | ---: | --- |
| `maxLevel` | `2` | Includes headings from H1 through this level. Deeper headings are ignored. |
| `removeEmojis` | `true` | Removes emoji characters before generating the ID. |
| `handleDuplicateIds` | `true` | Appends a counter suffix when multiple headings produce the same base ID. |
| `stripFormattingMarkers` | `true` | Removes bold, italic, and inline-code markers from the title before ID generation and output. |
| `skipCodeAndYamlBlocks` | `true` | Skips headings inside fenced code and the document-leading YAML frontmatter block. |

Options are merged with the module defaults. Passing an empty object therefore enables the standard navigation-safe behavior.

## Extraction Pipeline

```mermaid
flowchart TD
    Start["Receive Markdown and options"] --> Merge["Merge options with defaults"]
    Merge --> Scan["Scan headings with shared scanner"]
    Scan --> LevelCheck{{"Heading level within maxLevel?"}}
    LevelCheck -->|"No"| Next["Inspect next scanned heading"]
    LevelCheck -->|"Yes"| TitleCheck{{"Strip formatting markers?"}}
    TitleCheck -->|"Yes"| Normalize["Strip inline Markdown and trim"]
    TitleCheck -->|"No"| Preserve["Preserve scanned title"]
    Normalize --> EmojiCheck{{"Remove emojis?"}}
    Preserve --> EmojiCheck
    EmojiCheck -->|"Yes"| RemoveEmoji["Strip heading emojis"]
    EmojiCheck -->|"No"| Slug["Slugify heading base"]
    RemoveEmoji --> Slug
    Slug --> EmptyCheck{{"Slug is empty?"}}
    EmptyCheck -->|"Yes"| Fallback["Use section ordinal fallback"]
    EmptyCheck -->|"No"| DuplicateCheck{{"Handle duplicate IDs?"}}
    Fallback --> DuplicateCheck
    DuplicateCheck -->|"Yes"| Dedupe["Apply heading ID deduper"]
    DuplicateCheck -->|"No"| Emit["Emit MarkdownSection"]
    Dedupe --> Emit
    Emit --> Next
    Next --> More{{"More headings?"}}
    More -->|"Yes"| LevelCheck
    More -->|"No"| Finish["Return MarkdownSection[]"]
```

### 1. Option Resolution

The function creates an effective options object by spreading `DEFAULT_OPTIONS` and then the caller's options. This makes each option independently overridable without requiring callers to repeat defaults.

### 2. Shared Heading Scanning

`extractSections` calls `scanHeadings` once with the following mapping:

- `skipFrontmatter` receives `skipCodeAndYamlBlocks`.
- `skipFences` receives `skipCodeAndYamlBlocks`.

This shared scan is important because the renderer uses the same heading recognition rules. The scanner understands fenced-code boundaries and leading YAML frontmatter more accurately than a line-prefix check. In particular, a mid-document thematic break must not be mistaken for a frontmatter delimiter.

The scanner returns a `ScannedHeading` with the detected level, the raw title text, and the first source line. The extractor uses the level and title; the source line is retained by the scanner for diagnostics or downstream consumers but is not included in `MarkdownSection`.

### 3. Heading-Level Filtering

Headings whose level is greater than `maxLevel` are skipped before title or ID normalization. With the default `maxLevel: 2`, H1 and H2 headings are emitted, while H3 and deeper headings are excluded.

A caller can set a larger value to include more detail, or a smaller value to create a shallower navigation model. The implementation does not separately enforce a minimum level, so scanned headings at any valid level at or below the configured maximum are eligible.

### 4. Title Normalization

When `stripFormattingMarkers` is enabled, the raw heading title passes through `stripInlineMarkdown` and then `trim()`. This removes common inline presentation syntax while keeping the returned title suitable for navigation labels.

When the option is disabled, the scanner's title text is preserved as-is. This also means formatting markers may remain in the title used for ID generation.

### 5. ID Generation

The ID pipeline is shared with the renderer's heading ID generation:

1. Optionally remove emoji characters from the title.
2. Convert the resulting title into a slug base with `slugifyHeadingBase`.
3. If the base is empty, use `section-N`, where `N` is the one-based position among headings emitted by this extractor.
4. Optionally pass the ID through the deduper.

The slug is generated after title formatting cleanup. Consequently, a heading such as `## **Installation**` normally yields the title `Installation` and the base ID `installation`.

### 6. Duplicate Handling

A single deduper is created for the whole extraction call. When `handleDuplicateIds` is enabled, repeated base IDs receive counter suffixes according to the deduper's policy. This keeps every emitted section addressable while preserving the first heading's base ID.

If duplicate handling is disabled, repeated headings can return the same ID. That may be appropriate when the caller intentionally wants raw slug output, but it can create ambiguous anchors in a rendered document.

## Data Flow and Renderer Alignment

```mermaid
sequenceDiagram
    participant Caller
    participant Extractor as "extractSections"
    participant Scanner as "scanHeadings"
    participant Renderer as "Markdown renderer"
    participant IDs as "Shared heading ID logic"
    Caller->>Extractor: Markdown and extraction options
    Extractor->>Scanner: Scan frontmatter and fences
    Scanner-->>Extractor: Scanned headings
    Extractor->>IDs: Normalize title and generate slug
    IDs-->>Extractor: Base or fallback ID
    Extractor->>IDs: Deduplicate emitted ID
    IDs-->>Extractor: Stable section ID
    Extractor-->>Caller: MarkdownSection array
    Renderer->>Scanner: Scan the same Markdown
    Scanner-->>Renderer: Matching heading set
    Renderer->>IDs: Generate matching heading anchors
    IDs-->>Renderer: Rendered anchor IDs
```

The central invariant is that the extractor and renderer must agree about both heading recognition and ID generation. If either side recognizes a different heading set or applies a different slug chain, navigation links can point to anchors that do not exist. The implementation comments explicitly identify the shared scanner and slug chain as the source of truth for this reason.

## Behavior Examples

### Default Extraction

```typescript
const sections = extractSections(`# Overview

## Installation

### Local development

## Usage`);
```

The result is conceptually:

```json
[
  { "id": "overview", "title": "Overview", "level": 1 },
  { "id": "installation", "title": "Installation", "level": 2 },
  { "id": "usage", "title": "Usage", "level": 2 }
]
```

The H3 heading is omitted because the default maximum level is 2.

### Including Deeper Headings

```typescript
const sections = extractSections(markdown, { maxLevel: 3 });
```

With `maxLevel: 3`, H3 headings are included in document order. The returned `level` value allows a navigation component to reconstruct the hierarchy without reparsing the source.

### Duplicate and Symbol-Only Headings

```typescript
const sections = extractSections(`## API
## API
## **!!**`);
```

The first two headings share a slug base and are deduplicated. A title that produces no slug base receives a positional fallback such as `section-3`. The ordinal counts emitted headings, not all headings in the source, so excluded deeper headings do not consume fallback numbers.

### Code and Frontmatter Exclusion

```typescript
const sections = extractSections(`---
title: Example
---

# Guide

~~~markdown
## This is an example, not a section
~~~

## Configuration`);
```

With the default settings, the YAML frontmatter and the fenced example heading are ignored. `Guide` and `Configuration` are emitted.

## Operational Considerations

### Stable Deep Links

Use the default `removeEmojis`, `handleDuplicateIds`, and `stripFormattingMarkers` settings when the output is used to build links into rendered Markdown. They mirror the renderer's expected anchor behavior and reduce collisions caused by presentation-only syntax.

### Content Changes

IDs are derived from titles, so changing a heading's wording changes its slug. Duplicate headings can also change suffix assignments when headings are inserted or reordered. Consumers that persist section IDs should therefore treat them as document-location identifiers rather than permanent database keys.

### Empty or Heading-Free Input

An empty string, content containing no recognized headings, or content whose headings all exceed `maxLevel` produces an empty `MarkdownSection[]`. The function does not throw for these normal cases.

### Scanner Configuration Coupling

`skipCodeAndYamlBlocks` controls both frontmatter and fenced-code skipping. The option is intentionally combined because both behaviors must match renderer behavior for navigation correctness. The underlying scanner's defaults also support raw-HTML headings, although the extractor does not expose a separate option for changing that behavior.

## Complexity and State

The extractor performs one shared scan and one normalization pass over the scanned headings. Apart from the deduper's small in-memory state, it does not retain document state between calls, access external services, or mutate the input string.

Its practical cost is linear in the Markdown input plus the number of recognized headings:

- Heading scanning is proportional to the input size.
- Level filtering and normalization are proportional to the number of scanned headings.
- Duplicate tracking is proportional to the number of emitted IDs.

## Integration Guidance

Use this module when a consumer needs a navigation-oriented representation of Markdown headings, such as a table of contents, document outline, or section selector. Pass the same source Markdown that will be rendered so the scanner and ID pipeline operate on identical content.

Consumers should use:

- `id` for hash links or renderer-compatible anchor references.
- `title` for visible navigation labels.
- `level` for indentation and hierarchy decisions.

Consumers should not infer heading hierarchy solely from array position, because excluded levels and configured `maxLevel` values can produce non-contiguous level sequences.

## Related Utilities

The module relies on two neighboring utility areas in the frontend core library:

- The Markdown heading ID utility supplies heading scanning, emoji cleanup, slug generation, and duplicate-ID support.
- The Markdown-to-plain utility supplies inline Markdown cleanup used for navigation titles.

These utilities are implementation dependencies of the extractor. Their shared behavior is more important than any individual helper name: heading discovery and anchor generation must remain consistent with the Markdown renderer.

## Summary

The Utils Markdown Section Extractor module provides a small, deterministic boundary between Markdown source and navigation data. It filters headings, cleans titles, generates renderer-compatible IDs, handles collisions, and excludes non-document headings in code and frontmatter. Its most important design property is reuse of the renderer's scanner and slug chain, which prevents navigation links from drifting away from the anchors visible in rendered content.
