# Utils Markdown Section Extractor

The Utils Markdown Section Extractor module converts Markdown headings into a normalized section index for navigation, table-of-contents views, and deep-link handling. It deliberately shares heading scanning and identifier-generation behavior with the Markdown renderer so that a section link points to the same anchor that the rendered document exposes.

The module is part of the `@flamingo-stack/openframe-frontend-core` package and is implemented in [`markdown-section-extractor.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-section-extractor.ts).

## Purpose and Responsibilities

The Utils Markdown Section Extractor has one primary responsibility: extract eligible headings from Markdown and return them as ordered `MarkdownSection` records.

It provides the following behavior:

- Scans ATX headings such as `# Introduction` and `## Configuration`.
- Supports the heading forms recognized by the shared heading scanner, including setext headings, headings in supported container contexts, and configured raw HTML headings.
- Excludes YAML frontmatter and fenced code blocks by default.
- Limits output to a configurable maximum heading level, defaulting to H1 and H2.
- Produces stable, URL-friendly identifiers from heading text.
- Removes heading emoji characters from identifiers by default.
- Makes duplicate identifiers unique by appending an ordinal suffix.
- Removes common inline Markdown markers from display titles by default.
- Supplies deterministic fallback identifiers for headings whose normalized text is empty.

The extractor does not render Markdown, rewrite the source document, or return heading body content. Its output is a lightweight navigation model.

## Module Architecture

The module is intentionally small, but it coordinates several shared utilities. The most important architectural constraint is that heading discovery and slug generation are not duplicated locally. The renderer and the extractor must use equivalent rules or deep links can silently point to different anchors.

```mermaid
flowchart LR
    MarkdownInput["Markdown Content"] --> ExtractSections["extractSections"]
    ExtractSections --> ScanHeadings["scanHeadings"]
    ScanHeadings --> HeadingRecords["Scanned Heading Records"]
    HeadingRecords --> PlainText["stripInlineMarkdown"]
    HeadingRecords --> EmojiHandling["stripHeadingEmojis"]
    EmojiHandling --> Slugging["slugifyHeadingBase"]
    Slugging --> Dedupe["createHeadingIdDeduper"]
    PlainText --> SectionOutput["MarkdownSection[]"]
    Dedupe --> SectionOutput
```

### Component Roles

| Component | Role |
| --- | --- |
| `extractSections` | Orchestrates option merging, heading filtering, title cleanup, identifier generation, deduplication, and output construction. |
| `ExtractSectionsOptions` | Defines the caller-configurable extraction policy. |
| `MarkdownSection` | Describes one navigation-ready heading. |
| `scanHeadings` | Shared Markdown-aware scanner that identifies headings while respecting frontmatter, fences, setext syntax, and container prefixes. |
| `stripInlineMarkdown` | Removes selected inline formatting from the title shown to navigation consumers. |
| `stripHeadingEmojis` | Removes heading emoji characters before slug creation when enabled. |
| `slugifyHeadingBase` | Normalizes heading text into a lowercase, hyphen-separated identifier. |
| `createHeadingIdDeduper` | Ensures repeated normalized identifiers receive unique suffixes. |

## Public Data Model

### `MarkdownSection`

`MarkdownSection` is the output record for each emitted heading.

| Property | Type | Description |
| --- | --- | --- |
| `id` | `string` | The anchor identifier, either a normalized slug, a deduplicated slug, or a generated `section-N` fallback. |
| `title` | `string` | The display title after optional inline-Markdown cleanup. |
| `level` | `number` | The heading level detected by the scanner, such as `1` for H1 or `2` for H2. |

The array preserves source order. No hierarchy tree is constructed, so consumers can build nested navigation from adjacent levels if needed.

### `ExtractSectionsOptions`

All options are optional. The implementation merges them over the following defaults:

| Option | Default | Description |
| --- | ---: | --- |
| `maxLevel` | `2` | Includes headings whose level is less than or equal to this value. |
| `removeEmojis` | `true` | Removes heading emoji characters before slugification. |
| `handleDuplicateIds` | `true` | Adds a numeric suffix to repeated identifiers. |
| `stripFormattingMarkers` | `true` | Removes supported bold, italic, inline-code, and Markdown-link syntax from titles before display and slug generation. |
| `skipCodeAndYamlBlocks` | `true` | Instructs the shared scanner to skip fenced code and YAML frontmatter. |

Options are independent. For example, callers can preserve formatting markers while still skipping code blocks, or allow duplicate identifiers while retaining all other defaults.

## Extraction Pipeline

The extraction pipeline is ordered because each stage affects later stages. In particular, title cleanup occurs before slug creation, so the visible title and identifier are derived from the same cleaned value.

```mermaid
flowchart TD
    Start["Receive Markdown and Options"] --> MergeOptions["Merge Caller Options with Defaults"]
    MergeOptions --> Scan["Scan Headings with Shared Scanner"]
    Scan --> LevelCheck{"Heading Level Within Limit?"}
    LevelCheck -->|"No"| NextHeading["Consider Next Heading"]
    LevelCheck -->|"Yes"| CleanTitle["Optionally Strip Inline Markdown"]
    CleanTitle --> RemoveEmoji["Optionally Remove Heading Emojis"]
    RemoveEmoji --> CreateSlug["Create Slug Base"]
    CreateSlug --> EmptyCheck{"Slug Empty?"}
    EmptyCheck -->|"Yes"| Fallback["Use section-N Fallback"]
    EmptyCheck -->|"No"| KeepSlug["Use Slug Base"]
    Fallback --> Dedupe["Optionally Deduplicate Identifier"]
    KeepSlug --> Dedupe
    Dedupe --> Append["Append MarkdownSection"]
    Append --> NextHeading
```

### 1. Merge Options

`extractSections` creates an effective options object by spreading the default options first and caller options second. An omitted option therefore retains the documented default.

### 2. Scan Markdown

The extractor delegates heading recognition to `scanHeadings` with both `skipFrontmatter` and `skipFences` set from `skipCodeAndYamlBlocks`.

The shared scanner handles details that a line-prefix loop would miss, including:

- Fenced blocks using the supported fence syntax and fence state.
- YAML frontmatter at the start of the document.
- ATX headings with their detected level.
- Setext H1 and H2 headings.
- Container-prefixed headings, such as headings nested in blockquotes or list items where supported by the scanner.
- The distinction between a setext underline and an ordinary thematic break.

This arrangement prevents the extractor from reporting headings that the renderer would not assign an anchor to.

### 3. Apply the Heading-Level Limit

A scanned heading is ignored when its level is greater than `maxLevel`. With the default value of `2`, H1 and H2 headings are emitted while H3 and deeper headings are omitted.

The level filter occurs before fallback numbering. Consequently, `section-N` counts only headings that the extractor emits, not every heading present in the input.

### 4. Build the Display Title

When `stripFormattingMarkers` is enabled, the extractor applies `stripInlineMarkdown` and trims the result. The shared helper removes these common forms:

- Markdown links, retaining link text.
- Bold markers.
- Italic markers.
- Inline-code markers.

The title remains otherwise unchanged. The extractor does not convert full Markdown into plain text or normalize whitespace beyond the trim performed by the helper path.

### 5. Generate an Identifier

The cleaned title, or the original scanned title when formatting stripping is disabled, is passed through the identifier chain:

1. Remove heading emoji characters if `removeEmojis` is enabled.
2. Trim and lowercase the text.
3. Remove characters outside word characters, whitespace, and hyphens.
4. Convert whitespace runs to hyphens.
5. Remove leading and trailing hyphens.

This produces the base identifier used by the rendered heading anchor convention.

### 6. Handle Empty Identifiers

A title can normalize to an empty string when it contains only punctuation, emoji, or other characters removed by slugification. In that case, the extractor creates `section-N`, where `N` is the one-based position among emitted sections.

For example, the first eligible heading that produces no slug receives `section-1`, even if earlier H3 headings were skipped.

### 7. Deduplicate Identifiers

When `handleDuplicateIds` is enabled, the first occurrence keeps its base identifier and later occurrences receive incrementing suffixes:

- `overview`
- `overview-2`
- `overview-3`

Deduplication is applied to fallback identifiers as well as ordinary slugs. When disabled, repeated headings retain the same identifier and the caller is responsible for resolving anchor ambiguity.

## Data Flow Example

The following example illustrates the default behavior without depending on renderer-specific output.

```text
Input:
---
title: Example
---

# Setup

## **Install**

### Internal Detail

```text
# Not a section
```

## Setup

## 🚀

Output:
[
  { id: "setup", title: "Setup", level: 1 },
  { id: "install", title: "Install", level: 2 },
  { id: "setup-2", title: "Setup", level: 2 },
  { id: "section-3", title: "🚀", level: 2 }
]
```

The frontmatter and fenced heading are skipped. The H3 is excluded by the default maximum level. The bold markers are removed from `Install`, the repeated `Setup` receives a suffix, and the emoji-only heading uses the third emitted-section fallback.

## Interaction with Heading Rendering

The extractor is designed to be an anchor-consistency layer rather than an independent Markdown parser. Its comments identify the renderer's heading-ID map as the single source of truth for scanning and slug rules.

```mermaid
sequenceDiagram
    participant Consumer as Navigation Consumer
    participant Extractor as Utils Markdown Section Extractor
    participant Scanner as Shared Heading Scanner
    participant Renderer as Markdown Renderer
    Consumer->>Extractor: Request sections from Markdown
    Extractor->>Scanner: Scan eligible headings
    Scanner-->>Extractor: Ordered heading records
    Extractor-->>Consumer: MarkdownSection records with IDs
    Consumer->>Renderer: Render the same Markdown
    Renderer->>Scanner: Apply shared heading rules
    Scanner-->>Renderer: The same heading positions and levels
    Renderer-->>Consumer: Anchors matching extracted IDs
```

This shared path is especially important for:

- Setext headings, whose anchor position is associated with the paragraph run's first line.
- Headings inside fenced content, which must not become navigation entries.
- YAML frontmatter, which must not consume heading identifiers.
- Duplicate headings, which must receive the same suffix sequence in navigation and rendered output.
- Symbol-only or punctuation-only headings, which require matching fallback ordinal behavior.

## Usage Pattern

A consumer typically calls `extractSections` with Markdown received from a document, knowledge-base entry, or other content source, then maps the returned records into navigation controls.

```typescript
import {
  extractSections,
  type ExtractSectionsOptions,
  type MarkdownSection,
} from './utils/markdown-section-extractor';

const options: ExtractSectionsOptions = {
  maxLevel: 3,
  removeEmojis: true,
  handleDuplicateIds: true,
};

const sections: MarkdownSection[] = extractSections(markdown, options);

for (const section of sections) {
  console.log(section.title, section.id, section.level);
}
```

The import path above is illustrative of the module's local source organization. Consumers of the published frontend package should use the package's configured public export rather than relying on an internal relative path.

## Configuration Guidance

### Navigation or Table of Contents

Use the defaults when generating a compact document outline. H1 and H2 entries provide a shallow navigation structure, duplicate IDs are safe, and code examples do not pollute the section list.

### Deep Documentation Navigation

Set `maxLevel` to `3` or a higher value when the UI needs nested implementation topics. Be aware that increasing the level includes headings that may not be represented in a compact navigation layout.

### Fidelity to Source Titles

Set `stripFormattingMarkers` to `false` when a consumer needs the raw scanned heading text. This also changes slug input, so it should only be disabled when the renderer uses the same policy for anchor generation.

### Duplicate-Anchor Compatibility

Keep `handleDuplicateIds` enabled unless the rendering pipeline explicitly permits duplicate anchors. The default protects navigation links from collapsing onto the first occurrence.

### Emoji-Based Headings

Keep `removeEmojis` enabled for predictable identifiers across platforms. Disable it only when emoji characters are intentionally part of the anchor convention and the renderer applies the same setting.

## Edge Cases and Invariants

- **Empty Markdown:** Returns an empty array.
- **Only skipped content:** Returns an empty array when the document contains only frontmatter, fenced blocks, or headings above `maxLevel`.
- **Missing option values:** Defaults are restored only when an option is omitted. A supplied value is used as part of the merged options object.
- **Repeated headings:** Each repeated slug is unique when duplicate handling is enabled.
- **Punctuation-only headings:** Receive a deterministic `section-N` identifier.
- **Emoji-only headings:** Use the same fallback behavior when emoji removal leaves no slug characters.
- **Mixed heading levels:** Output remains source-ordered; the extractor does not infer parent-child relationships.
- **Renderer alignment:** Any change to scanner, slug, emoji, formatting, or fallback rules should be evaluated together with the heading renderer because mismatched rules break deep links.

## Performance Characteristics

The extractor performs one shared scan of the Markdown and one pass over the scanned heading records. The scanner splits the input into lines, while slugification and deduplication operate only on eligible headings. Its working state is proportional to the document size for scanning plus the number of emitted sections for the result and dedupe table.

There is no network access, persistence, asynchronous work, or mutable module-level configuration. Each call creates a fresh deduper, so duplicate-ID state does not leak between documents.

## Maintenance Considerations

When changing this module:

1. Preserve the shared scanner path instead of adding a second line parser.
2. Keep title cleanup and slug generation in the same order unless the renderer changes with it.
3. Update fallback numbering and duplicate handling together with the renderer's heading-ID implementation.
4. Test fenced blocks, YAML frontmatter, setext headings, duplicate headings, formatting markers, emoji headings, and headings above the configured level.
5. Treat `MarkdownSection.id` as a public navigation contract because downstream consumers may store or link to it.

## Related Source Utilities

The implementation directly composes the following source utilities from the frontend core package:

- [`markdown-heading-id.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-heading-id.ts) for scanning, emoji removal, slug generation, and deduplication.
- [`markdown-to-plain.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-to-plain.ts) for removing selected inline Markdown markers from display titles.
