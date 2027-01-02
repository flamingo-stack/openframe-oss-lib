# Utils Markdown Heading Id

The Utils Markdown Heading Id module provides the single source of truth for converting rendered Markdown headings into stable, unique anchor IDs. It scans Markdown source, identifies the headings that the renderer will actually emit, normalizes heading text into URL-friendly slugs, and adds deterministic suffixes when multiple headings produce the same slug.

The module is part of the `@flamingo-stack/openframe-frontend-core` frontend library. Its implementation is server-safe: it does not depend on React, the browser DOM, or browser-only APIs. The source is available in [`markdown-heading-id.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-heading-id.ts).

## Purpose and Responsibilities

Utils Markdown Heading Id keeps three consumers consistent:

- Markdown section extraction, which publishes section metadata and `sectionIds`.
- Simple Markdown rendering, which emits heading elements and their IDs.
- Rich Markdown rendering, which also emits heading elements and their IDs.

Previously, these consumers contained byte-identical copies of the heading-ID algorithm. The module centralizes that behavior so that a heading has the same identity when it is used for a table of contents, a deep link, a scroll-spy target, or a rendered DOM anchor.

Its responsibilities are deliberately separated:

1. Remove emoji characters when applying the renderer-compatible default slug chain.
2. Convert heading text into a normalized base slug.
3. Scan source lines for ATX, setext, blockquote, list-nested, raw-HTML, and duplicate headings.
4. Ignore content that Markdown treats as frontmatter, fenced code, thematic breaks, or raw HTML blocks.
5. Assign deterministic suffixes to duplicate slugs.

## Architecture Overview

The module has three logical layers: text normalization, source scanning, and ID allocation. The extractor and renderers use the scanner and the same deduplication policy rather than maintaining independent parsing rules.

```mermaid
flowchart TD
    Source["Markdown Source"] --> Scanner["scanHeadings"]
    Scanner --> HeadingRecords["Scanned Heading Records"]
    HeadingRecords --> Normalizer["slugifyHeadingText"]
    Normalizer --> Deduper["createHeadingIdDeduper"]
    Deduper --> IdMap["Stable Heading ID Map"]
    IdMap --> Extractor["Section Extractor"]
    IdMap --> SimpleRenderer["Simple Markdown Renderer"]
    IdMap --> RichRenderer["Rich Markdown Renderer"]
    FenceTracker["Fence Tracker"] --> Scanner
```

The scanner determines *which* headings exist and where they begin. The slug functions determine the base text of each ID. The deduper determines the final ID sequence. Keeping those concerns separate makes the behavior reusable and makes parity tests easier to reason about.

## Public Components

### ScanHeadingsOptions

`ScanHeadingsOptions` controls source scanning:

| Option | Default | Behavior |
| --- | --- | --- |
| `skipFrontmatter` | `true` | Skips a YAML frontmatter block only when it begins on line one and ends with `---` or `...`. |
| `includeRawHtml` | `true` | Includes headings written as raw HTML, such as an `h2` heading. |
| `skipFences` | `true` | Ignores headings inside fenced code blocks. |

These defaults match renderer behavior. Callers can disable a behavior only when they intentionally need a broader or lower-level scan.

### ScannedHeading

`ScannedHeading` describes a heading emitted by the Markdown renderer:

| Field | Type | Description |
| --- | --- | --- |
| `line` | `number` | The one-based line where the heading begins. For setext headings, this is the title run's first line rather than the underline line. |
| `level` | `number` | Heading depth from one through six. |
| `text` | `string` | Raw heading text before inline-Markdown stripping and slugification. |

The line number is important because renderer ID maps are keyed by source location. The scanner preserves original line positions, including carriage returns from CRLF input, instead of rewriting the source.

### SetextRun

`SetextRun` is the internal state used while scanning a paragraph that may become a setext heading. It records:

- The first line of the paragraph run.
- The shared blockquote or list prefix.
- The accumulated title lines.
- Whether a raw HTML block opener disqualifies the run.

The type is internal to the scanner, but its rules explain why a multiline setext heading receives an ID at the first title line and why a prefix mismatch does not create a heading.

## Heading ID Normalization

The normalization pipeline has two functions so callers can choose whether emoji handling is part of the operation.

### `stripHeadingEmojis`

`stripHeadingEmojis` removes characters in the configured emoji ranges and trims the remaining text. The ranges cover common pictographic, miscellaneous-symbol, dingbat, and related emoji blocks.

This function is intentionally separate from base slugification because the section extractor exposes emoji stripping as an option while the renderers use the complete default chain.

### `slugifyHeadingBase`

`slugifyHeadingBase` performs the core conversion:

1. Trim leading and trailing whitespace.
2. Convert text to lowercase.
3. Remove characters that are not word characters, whitespace, or hyphens.
4. Convert runs of whitespace into hyphens.
5. Remove leading and trailing hyphens.

Symbol-only input can produce an empty string. The scanner does not invent a replacement at this stage; the caller that creates section IDs supplies its own fallback, such as `section-N`.

### `slugifyHeadingText`

`slugifyHeadingText` applies `stripHeadingEmojis` and then `slugifyHeadingBase`. It is the default renderer-compatible operation.

```typescript
const first = slugifyHeadingText('  🚀 Deploy to Production  ')
// first === 'deploy-to-production'

const second = slugifyHeadingBase('C++ and APIs')
// second === 'c-and-apis'
```

The algorithm is intentionally simple and deterministic. It does not transliterate text, consult locale-specific casing rules, or preserve punctuation that Markdown renderers generally do not use in anchor slugs.

## Source Scanning

`scanHeadings` walks `content.split('\\n')` in document order. It returns only headings that are expected to receive rendered IDs.

### Processing Sequence

```mermaid
flowchart TD
    Begin["Read Next Source Line"] --> Fence["Update Fence Tracker"]
    Fence -->|"Inside Fence"| Skip["Discard Line From Heading Scan"]
    Fence -->|"Text Line"| Prefix["Remove Container Prefix"]
    Prefix --> Frontmatter["Apply Frontmatter Boundary"]
    Frontmatter --> Setext["Check Setext Underline"]
    Setext -->|"Matching Paragraph Run"| EmitSetext["Emit H1 or H2"]
    Setext --> Atx["Check ATX Heading"]
    Atx -->|"Match"| EmitAtx["Emit H1 Through H6"]
    Atx --> Html["Check Raw HTML Heading"]
    Html -->|"Match"| EmitHtml["Emit Raw HTML Heading"]
    Html --> Paragraph["Accumulate Paragraph Run"]
    Paragraph --> Next["Continue With Next Line"]
    EmitSetext --> Next
    EmitAtx --> Next
    EmitHtml --> Next
    Skip --> Next
```

### ATX Headings

The scanner recognizes CommonMark-style ATX headings with up to three leading spaces and one through six `#` characters. A closing run of `#` characters is excluded from the title. Empty ATX headings remain headings with empty text, allowing the caller to apply a consistent fallback ID policy.

Examples recognized by the scanner include:

```markdown
# Overview
  ## Configuration ##
###
```

The line-anchored expressions explicitly absorb an optional carriage return. This is required for CRLF documents; without it, a strict end anchor can cause every heading on a CRLF document to be missed.

### Setext Headings

A paragraph followed by `===` becomes an H1, and a paragraph followed by `---` becomes an H2. The scanner stores the entire paragraph run and reports the first line as the heading location.

```markdown
A Multiline Heading
Continues Here
==================
```

The resulting record has the title `A Multiline Heading\nContinues Here`, level one, and the line number of `A Multiline Heading`.

The underline must use the same container prefix as the paragraph. Therefore, a blockquote title followed by a bare underline is not treated as a setext heading when CommonMark would parse the lines as separate blocks.

### Blockquotes and List Items

Container prefixes are removed before scanning. This allows the module to recognize headings nested in blockquotes and list items, including both ATX and setext forms:

```markdown
> ## Quoted Heading
- ## Nested Heading
1. List Heading
   -------------
```

The scanner uses a conservative prefix model. It intentionally does not derive arbitrary list-item content columns for every setext case. In that known gap, it prefers omitting a potentially ambiguous heading over emitting an incorrect ID.

### Raw HTML Headings

When `includeRawHtml` is enabled, the scanner recognizes one or more raw HTML headings on a line. It extracts the heading level from the tag and removes nested tags from the captured title text.

```html
<h2 id="provided-by-markdown">Rendered Heading</h2>
<h3>Another Heading</h3>
```

The regular expression is global so multiple headings on one line are all returned. This prevents the second heading from falling through to a suffix-free fallback and creating a duplicate DOM ID.

Raw HTML block openers also disqualify a paragraph run from becoming a setext heading. This avoids treating text inside a raw HTML block as Markdown paragraph content.

### Fenced Code

By default, the scanner uses the shared fence tracker from the Markdown fence utility. Lines inside a fenced code block are not scanned as headings, even if they begin with `#`.

```text
## This Is Code, Not a Heading
```

The scanner clears any pending setext paragraph run when entering or processing a non-text fence role. This prevents a code block from incorrectly completing a paragraph that began before the fence.

### Frontmatter

When `skipFrontmatter` is enabled, only a block that starts with `---` on line one is skipped. The scanner stops at the next line containing `---` or `...`.

A bare `---` later in the document is not treated as a new frontmatter block. It remains subject to setext and thematic-break rules, which prevents a mid-document delimiter from swallowing all subsequent headings.

### Thematic Breaks and Blank Lines

Blank lines and thematic breaks terminate a pending paragraph run. Blank-line detection follows Markdown's spaces-and-tabs rule rather than using a broad trim check, so a non-breaking-space-only line remains paragraph content in the same way as the Markdown parser.

## Duplicate ID Allocation

`createHeadingIdDeduper` returns a closure with a private counter map. Each clean slug is assigned in encounter order:

| Occurrence | Result |
| --- | --- |
| First `overview` | `overview` |
| Second `overview` | `overview-2` |
| Third `overview` | `overview-3` |

The counter is per deduper instance. A new scan or render pass creates a new closure and therefore starts numbering from one.

```typescript
const dedupe = createHeadingIdDeduper()

dedupe('overview')
// 'overview'
dedupe('overview')
// 'overview-2'
dedupe('overview')
// 'overview-3'
```

The extractor and renderers must instantiate and apply the same policy in the same document order. If one side omits a heading or uses a different counter, a deep link can point to the wrong section even when the base slug is correct.

## End-to-End Data Flow

```mermaid
sequenceDiagram
    participant Document as Markdown Document
    participant Scanner as Heading Scanner
    participant Slugger as Slug Functions
    participant Counter as ID Deduper
    participant Consumers as Extractor and Renderers
    Document->>Scanner: Provide source text
    Scanner->>Scanner: Skip frontmatter and fenced code
    Scanner->>Scanner: Recognize heading forms
    Scanner-->>Slugger: Return raw heading records
    Slugger->>Slugger: Strip emoji and normalize title
    Slugger-->>Counter: Provide clean slug
    Counter->>Counter: Add duplicate suffix when needed
    Counter-->>Consumers: Return stable heading ID
    Consumers->>Consumers: Build sections, anchors, and scroll targets
```

## Invariants and Compatibility Rules

The module exists to preserve several cross-component invariants:

- A heading recognized by the extractor must be recognized by the renderer.
- A heading ignored by the renderer must not appear in section metadata.
- A heading's source line must remain stable for line-keyed renderer maps.
- CRLF input must produce the same headings and IDs as LF input.
- Duplicate headings must receive suffixes in document order.
- Setext headings must be keyed to their title run's first line.
- Fenced code and raw HTML blocks must not create phantom headings.
- Blockquote and list prefixes must not become part of the slug text.

The parity test described in the implementation comments validates extractor-versus-renderer agreement over a fixture corpus. Changes to the scanner, slug rules, fence behavior, or deduplication should be accompanied by parity coverage because a locally correct change can still break anchors in another consumer.

## Error Bias and Known Limits

The scanner favors avoiding incorrect IDs over maximizing heading discovery in ambiguous Markdown:

- Setext headings indented to a list item's content column are a deliberate gap because deriving every CommonMark list content column would duplicate parser behavior.
- Raw HTML attribute parsing is approximated when determining whether a line opens an HTML block.
- Symbol-only headings can produce an empty base slug; fallback naming belongs to the caller.
- The scanner identifies raw HTML headings but does not attempt to reproduce every HTML parser transformation.

These limits are safer than publishing an ID for text that the Markdown renderer will not render as a heading. Consumers should use the same Markdown parser and the module's default options when exact anchor parity matters.

## Usage Guidance

Use the complete renderer-compatible chain when generating an anchor for visible Markdown heading text:

```typescript
const cleanId = slugifyHeadingText(headingText)
const nextId = dedupe(cleanId)
```

Use `slugifyHeadingBase` only when emoji stripping must be controlled by the caller. Use `scanHeadings` when a caller needs source locations, heading levels, or raw title text before rendering.

Recommended integration order:

1. Scan the original source without normalizing line endings.
2. Convert each returned heading's text into a base slug.
3. Apply one deduper in document order.
4. Use the resulting IDs consistently for section metadata and rendered anchors.
5. Keep the source line numbers returned by the scanner as the lookup keys.

Do not maintain a second heading parser or a second duplicate counter in a consuming component. Doing so recreates the drift that this module was designed to eliminate.

## Testing Considerations

Tests for this module should cover both isolated behavior and cross-consumer parity:

- ATX headings from levels one through six.
- Empty headings and symbol-only titles.
- Closing ATX markers.
- Setext headings, including multiline runs.
- Blockquotes and list-item prefixes.
- Multiple raw HTML headings on one line.
- Fenced code containing heading-looking lines.
- Leading frontmatter and mid-document thematic breaks.
- LF and CRLF documents.
- Emoji, punctuation, whitespace, and repeated headings.
- Duplicate slugs whose first occurrence is empty or fallback-generated by the caller.

The most important regression test compares IDs emitted by section extraction and both Markdown renderers against the same fixture corpus. That test verifies the module's architectural contract rather than only its individual regular expressions.

## Operational Summary

Utils Markdown Heading Id is a small but high-leverage compatibility boundary. It converts Markdown source into the stable identity system used by navigation, section extraction, rendered anchors, deep links, and scroll tracking. Its correctness depends less on complex transformation than on exact agreement about parser boundaries, source line positions, and duplicate ordering.
