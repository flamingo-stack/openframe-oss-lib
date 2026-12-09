# Utils Markdown Heading Id

The Utils Markdown Heading Id module is the single source of truth for discovering Markdown headings and generating stable, deduplicated anchor IDs. It is server-safe and has no React or DOM dependency, so the same logic can be used by Markdown renderers, section extraction, table-of-contents generation, deep-link navigation, and scroll-spy behavior.

The implementation is located in [`openframe-frontend-core/src/utils/markdown-heading-id.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-heading-id.ts).

## Purpose And Scope

The module solves two related problems:

1. It determines which source lines produce headings in the Markdown renderer.
2. It converts heading text into the exact IDs used by rendered headings.

Keeping both responsibilities centralized prevents the extractor and renderer from producing different anchors. A mismatch would make table-of-contents links, deep links, and scroll targets appear valid while pointing to nonexistent or duplicate IDs.

```mermaid
flowchart LR
    Source["Markdown Source"] --> Scanner["scanHeadings"]
    Source --> Slugger["slugifyHeadingText"]
    Scanner --> HeadingRecords["Scanned Heading Records"]
    HeadingRecords --> IdMap["Renderer ID Map"]
    Slugger --> Deduper["createHeadingIdDeduper"]
    IdMap --> Rendered["Rendered Heading Anchors"]
    Deduper --> Rendered
    Rendered --> Navigation["Deep Links and Scroll Spy"]
```

## Architectural Role

Utils Markdown Heading Id belongs to the frontend core utility layer. It is consumed by Markdown rendering and section-extraction paths rather than by a visual component directly. The module deliberately keeps parsing and slugging independent:

- `scanHeadings` identifies headings and records their source locations.
- `stripHeadingEmojis` removes supported emoji characters while preserving meaningful text.
- `slugifyHeadingBase` applies the core slug transformation without emoji handling.
- `slugifyHeadingText` composes emoji removal and slugification for the renderer default.
- `createHeadingIdDeduper` assigns deterministic suffixes to repeated IDs.

The source comments identify three historical consumers: the simple Markdown renderer, the rich Markdown renderer, and the Markdown section extractor. A parity test compares extractor and renderer IDs over a fixture corpus.

```mermaid
flowchart TD
    Markdown["Markdown Content"] --> Scan["Heading Discovery"]
    Markdown --> Render["Markdown Rendering"]
    Scan --> Extract["Sections and Table of Contents"]
    Scan --> SharedIds["Shared Heading Metadata"]
    Render --> SharedIds
    SharedIds --> Slug["Emoji Strip and Slugify"]
    Slug --> Dedup["Duplicate ID Suffixing"]
    Dedup --> Anchors["Stable Anchor IDs"]
    Extract --> Links["Navigation Links"]
    Anchors --> Links
```

## Public Data Structures

### Scan Headings Options

`ScanHeadingsOptions` controls how source scanning behaves:

| Option | Default | Behavior |
| --- | --- | --- |
| `skipFrontmatter` | `true` | Ignores a document-leading YAML frontmatter block delimited by `---` or `...`. |
| `includeRawHtml` | `true` | Includes raw HTML heading elements, such as an h2 element containing `Title`. |
| `skipFences` | `true` | Ignores headings written inside fenced code blocks. |

Frontmatter is recognized only at the beginning of the document. A later `---` is treated according to Markdown rules, such as a thematic break or setext underline, rather than as a new frontmatter block.

### Scanned Heading

`ScannedHeading` describes a heading emitted by the renderer:

- `line`: the 1-based source line where the heading starts.
- `level`: the heading level from 1 through 6.
- `text`: the raw title text before inline-Markdown stripping or slugification.

For a setext heading, `line` points to the first line of the paragraph run, not to the underline. This is important because renderer ID maps are keyed by the heading's first source line.

### Setext Run

`SetextRun` is the internal state used while scanning a paragraph that could become a setext heading. It tracks:

- The first line of the paragraph run.
- The container prefix shared by the run, such as a blockquote or list marker.
- The accumulated title lines.
- Whether a raw HTML block opener disqualifies the run.

Although `SetextRun` is internal, it is a core part of the scanner's correctness model.

## Heading Discovery

`scanHeadings(content, options)` returns all headings in document order. It processes the source one line at a time and preserves original line positions, including carriage returns from CRLF content.

```mermaid
flowchart TD
    Begin["Start Scan"] --> Frontmatter{{"Leading Frontmatter?"}}
    Frontmatter -->|"Yes"| Skip["Advance Past Frontmatter"]
    Frontmatter -->|"No"| Lines["Process Source Lines"]
    Skip --> Lines
    Lines --> Fence{{"Inside Fenced Code?"}}
    Fence -->|"Yes"| Ignore["Ignore Line and Clear Setext Run"]
    Fence -->|"No"| Prefix["Remove Container Prefix"]
    Prefix --> Setext{{"Setext Underline?"}}
    Setext -->|"Yes"| EmitSetext["Emit Heading at Run Start"]
    Setext -->|"No"| Atx{{"ATX Heading?"}}
    Atx -->|"Yes"| EmitAtx["Emit ATX Heading"]
    Atx -->|"No"| Raw{{"Raw HTML Heading?"}}
    Raw -->|"Yes"| EmitRaw["Emit Each HTML Heading"]
    Raw -->|"No"| Paragraph["Accumulate Paragraph Run"]
    EmitSetext --> Lines
    EmitAtx --> Lines
    EmitRaw --> Lines
    Paragraph --> Lines
    Ignore --> Lines
```

### ATX Headings

The scanner supports CommonMark-style ATX headings with up to three leading spaces and levels one through six. It also handles empty ATX headings, including forms such as `###` and `## ###`. A closing run of hash characters is excluded from the title.

Examples recognized by the scanner include:

```text
# Installation
   ## Configuration ##
> ### Quoted Heading
- ## List Heading
###
```

Container prefixes are removed before heading matching. This allows headings nested in blockquotes and list items to participate in the same ID and duplicate-counting rules as top-level headings.

### Setext Headings

A paragraph followed by an `=` or `-` underline becomes a level-one or level-two heading respectively. The scanner accumulates the complete paragraph run, so multiline titles retain all title lines and are reported at the first line.

```text
A Multiline
Heading Title
---
```

The container prefix on the underline must exactly match the prefix on the paragraph run. Consequently, a quoted title followed by a bare thematic break is not incorrectly interpreted as a setext heading.

The scanner intentionally ends a paragraph run on a blank line or thematic break. Blank-line detection follows Markdown whitespace rules rather than using `trim()`, so a non-breaking-space-only line remains paragraph content.

### Raw HTML Headings

When `includeRawHtml` is enabled, the scanner recognizes raw HTML heading elements from level one through level six. The regular expression is global, allowing multiple headings on one source line to be returned in document order. Tags nested inside the heading content are removed from the recorded title text.

Raw HTML block openers also prevent a preceding paragraph from being incorrectly converted into a setext heading. This avoids phantom headings inside HTML blocks.

### Fenced Code

When `skipFences` is enabled, the scanner uses the shared fence tracker from the Markdown fences utility. Lines inside fenced code are not considered headings, and an active setext paragraph is cleared when a fence begins. This matches renderer behavior: a heading-looking line in a code sample does not receive an anchor.

### Line Ending Preservation

All line-anchored expressions accept an optional carriage return before the line ending. The scanner does not normalize the source before reporting positions. This preserves line-number agreement with renderer maps and other length-preserving Markdown processing, including CRLF documents.

## Slug Generation

Slug generation is a two-stage pipeline.

```mermaid
flowchart LR
    Title["Raw Heading Text"] --> Emoji["stripHeadingEmojis"]
    Emoji --> Base["slugifyHeadingBase"]
    Base --> Candidate["Candidate Slug"]
    Candidate --> Counter["createHeadingIdDeduper"]
    Counter --> Anchor["Final Heading ID"]
```

### Emoji Removal

`stripHeadingEmojis(text)` removes characters in the following Unicode ranges:

- Miscellaneous Symbols and Pictographs, from `U+1F300` through `U+1F9FF`.
- Miscellaneous Symbols, from `U+2600` through `U+26FF`.
- Dingbats, from `U+2700` through `U+27BF`.

The result is trimmed. Emoji removal is intentionally separate from the base slug operation because section extraction can expose emoji stripping as an option.

### Base Slugification

`slugifyHeadingBase(text)` applies this chain:

1. Trim leading and trailing whitespace.
2. Convert text to lowercase.
3. Remove characters other than word characters, whitespace, and hyphens.
4. Replace one or more whitespace characters with a hyphen.
5. Trim leading and trailing hyphens.

Symbol-only input can produce an empty string. Callers are responsible for applying a fallback such as `section-N` when an empty slug is not acceptable.

### Default Slugification

`slugifyHeadingText(text)` applies `stripHeadingEmojis` first and then delegates to `slugifyHeadingBase`. This is the complete default chain used by renderers.

```text
Input:  "🚀 Getting Started!"
Output: "getting-started"
```

Inline Markdown stripping is not performed by these functions. `ScannedHeading.text` deliberately remains raw so the renderer or extractor can apply its own inline-content handling before choosing the final slug input.

## Duplicate ID Handling

`createHeadingIdDeduper()` returns a closure with an isolated counter map. The first occurrence of a clean ID is unchanged. Later occurrences receive an incrementing numeric suffix:

```text
Heading: "Setup"       ID: "setup"
Heading: "Setup"       ID: "setup-2"
Heading: "Setup"       ID: "setup-3"
```

The counter is created per scan or render operation. This prevents IDs from leaking between documents and ensures that extractor and renderer instances can apply identical counting rules to the same heading sequence.

```mermaid
sequenceDiagram
    participant Source as Markdown Source
    participant Slugger as Slug Generator
    participant Deduper as ID Deduper
    participant Renderer as Renderer
    Source->>Slugger: Read heading text
    Slugger->>Deduper: Submit clean slug
    alt First occurrence
        Deduper-->>Renderer: Return bare slug
    else Repeated occurrence
        Deduper-->>Renderer: Return slug with numeric suffix
    end
    Renderer-->>Source: Emit anchor target
```

## End-To-End Processing

The complete operation can be understood as four coordinated stages:

1. **Discovery**: scan source lines while respecting frontmatter, fences, containers, HTML blocks, ATX syntax, and setext syntax.
2. **Metadata**: retain the heading level, raw title, and renderer-aligned source line.
3. **Normalization**: remove supported emoji and convert the title into a base slug.
4. **Uniqueness**: pass the slug through a fresh deduper before rendering or publishing navigation metadata.

```mermaid
flowchart TD
    Input["Markdown Document"] --> Discover["Discover Rendered Headings"]
    Discover --> Metadata["Line, Level, and Raw Text"]
    Metadata --> Normalize["Normalize Heading Text"]
    Normalize --> Unique["Apply Duplicate Suffix"]
    Unique --> Output["Anchor ID and Navigation Record"]
```

## Integration Guidance

### Renderer Integration

A renderer should use the same heading discovery and ID rules as the section extractor. It should not maintain a second slug implementation or infer IDs from rendered DOM text. The source line recorded by `scanHeadings` is the stable key for associating a heading with its generated ID.

### Section Extraction Integration

Section extraction should preserve the scanner's document order and use the same deduper sequence as rendering. If extraction and rendering process headings in different orders, repeated titles can receive different suffixes even when the slug function is identical.

### Deep-Link Integration

Consumers should link to the final deduplicated ID, not the unsuffixed slug. For repeated headings, the second and subsequent targets are `-2`, `-3`, and so on. Symbol-only headings require the caller's documented fallback because the base slug may be empty.

## Edge Cases And Deliberate Behavior

- A leading frontmatter block is skipped only when it starts on line one.
- A mid-document `---` is not treated as frontmatter.
- Hash characters in an ATX closing run are not included in the title.
- Empty ATX headings are still discovered.
- Multiple raw HTML headings on one line are all discovered.
- Headings in fenced code are skipped by default.
- Setext headings are keyed to the first line of their paragraph run.
- Setext underlines must share the paragraph's container prefix.
- Raw HTML block openers disqualify a paragraph from becoming a setext heading.
- CRLF input remains position-compatible because carriage returns are absorbed by matching expressions rather than removed from the source.
- A known gap remains for setext underlines indented to a list item's content column. The scanner may omit that heading, but it avoids producing a wrong ID.

## Maintenance Considerations

Changes to heading recognition, slug normalization, or duplicate suffixing affect every consumer that generates or follows Markdown anchors. Any change should therefore be validated against:

- ATX and setext headings.
- Duplicate titles.
- Blockquotes and list-item containers.
- Raw HTML headings and HTML blocks.
- Frontmatter and fenced code.
- LF and CRLF documents.
- Emoji, punctuation, whitespace, and symbol-only titles.
- Extractor-versus-renderer parity fixtures.

The most important invariant is that a heading receives one deterministic ID regardless of whether it is encountered by a renderer, section extractor, table-of-contents builder, or navigation feature.
