# Utils Markdown To Plain

The Utils Markdown To Plain module converts Markdown source into the plain text a reader would obtain from the rendered page. It is a synchronous, frontend-core utility designed for two presentation contexts: preserving paragraph structure for article and SEO output, and producing a compact one-line preview for chat cards and Open Graph snippets.

The conversion intentionally follows the same parsing stages used by the Markdown renderer. This keeps plain-text output aligned with rendered content while removing formatting syntax, raw HTML tags, comments, scripts, styles, code blocks, and images from the prose result.

Source: [Utils Markdown To Plain implementation](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-to-plain.ts)

## Purpose and Scope

The module provides a boundary between Markdown content and consumers that need readable text rather than rendered markup. Its responsibilities are:

- Parse GitHub-Flavored Markdown synchronously.
- Apply the renderer-compatible newline and raw-HTML handling steps.
- Remove non-prose elements such as fenced code blocks and images.
- Convert links, emphasis, headings, list syntax, escapes, and entities into reader-visible text.
- Format whitespace according to an article or preview mode.
- Apply an optional character cap without adding an ellipsis.

The module does not render a visual component, fetch content, sanitize arbitrary input independently, or decide whether truncation should be shown with an ellipsis. Callers provide Markdown and choose the output policy through `MarkdownToPlainOptions`.

## Architecture Overview

Utils Markdown To Plain is a small adapter around unified ecosystem utility functions. It builds an intermediate Markdown syntax tree, transforms that tree into an HTML syntax tree using the same renderer-oriented steps, removes nodes that are not prose, and finally extracts text from the resulting tree.

```mermaid
flowchart TD
    SourceMarkdown["Markdown source"] --> ParseMarkdown["Parse GFM with mdast-util-from-markdown"]
    ParseMarkdown --> NewlineTransform["Apply newlineToBreak"]
    NewlineTransform --> ConvertHast["Convert mdast to HAST"]
    ConvertHast --> ParseRawHtml["Parse raw HTML with hast-util-raw"]
    ParseRawHtml --> RemoveNonProse["Remove pre and img elements"]
    RemoveNonProse --> ExtractText["Extract reader-visible text"]
    ExtractText --> FormatOutput["Apply article or preview whitespace"]
    FormatOutput --> ApplyLimit["Apply optional maxChars cap"]
    ApplyLimit --> PlainText["Plain-text result"]
```

## Core API

### Markdown To Plain Options

`MarkdownToPlainOptions` controls output formatting:

| Option | Type | Default | Description |
| --- | --- | --- | --- |
| `mode` | `'article' \| 'preview'` | `'article'` | Selects paragraph-preserving or single-line whitespace behavior. |
| `maxChars` | `number` | Not applied | Limits the returned string length by slicing from the beginning. |

The interface is intentionally small because parsing and content semantics are fixed by the renderer-compatible pipeline. Consumers primarily need to choose how whitespace is presented and whether the result needs a maximum length.

### Markdown To Plain Text

The module exports `markdownToPlainText(markdown, options)`, which accepts a Markdown string and an optional `MarkdownToPlainOptions` object.

```typescript
const articleText = markdownToPlainText(markdown);

const previewText = markdownToPlainText(markdown, {
  mode: 'preview',
  maxChars: 240,
});
```

The function is synchronous and returns a string. It does not append an ellipsis when `maxChars` truncates the result, so a caller can apply its own truncation presentation policy.

## Rendering-Compatible Conversion Pipeline

### Markdown Parsing

The input is parsed with `fromMarkdown` using the GFM extension and its corresponding mdast extension. This enables the Markdown features expected by the shared renderer, including GFM constructs such as tables, task-list syntax, and strikethrough where supported by the configured extensions.

The module then calls `newlineToBreak` on the mdast tree. This preserves meaningful source line breaks as explicit break nodes before conversion to HAST.

### HAST Conversion and Raw HTML

The mdast tree is converted with `toHast` using dangerous-HTML allowance, then passed through `hast-util-raw`. The raw-HTML stage parses embedded HTML into the HAST structure so text extraction can behave like the rendered page rather than returning literal tag syntax.

As a result, reader-visible content is retained while markup-only syntax is not. For example, link labels and emphasized text remain, but the Markdown delimiters and URL syntax do not become part of the plain-text output.

### Prose Filtering

Before text extraction, the module visits HAST elements and removes elements in the `NOT_PROSE` set:

- `pre`: excludes fenced and block code content.
- `img`: excludes image alternatives and image nodes from prose output.

The filtering is performed by removing the node from its parent and returning `SKIP`, preventing traversal into content that has already been discarded.

### Text Extraction

`hast-util-to-text` converts the remaining HAST tree into the text a reader would perceive. This handles text from headings, paragraphs, list items, links, tables, and inline formatting while respecting HTML text semantics.

The implementation includes a compatibility probe for table section separation. It constructs a minimal table with `thead` and `tbody` and checks whether the installed `hast-util-to-text` version inserts a newline between sections. If an older behavior is detected, the module adds a break after the last row of a table section when another table section follows.

```mermaid
flowchart LR
    MarkdownInput["Markdown input"] --> Mdast["GFM mdast tree"]
    Mdast --> BreakNodes["Explicit break nodes"]
    BreakNodes --> Hast["HAST tree"]
    Hast --> RawElements["Parsed raw HTML"]
    RawElements --> ProseFilter["Remove code and image nodes"]
    ProseFilter --> TableCompatibility["Normalize table section breaks"]
    TableCompatibility --> ReaderText["Reader-visible text"]
```

## Output Modes

### Article Mode

Article mode is the default and preserves paragraph structure. After text extraction, it:

1. Removes spaces around newline characters.
2. Collapses three or more consecutive newlines to two.
3. Trims leading and trailing whitespace.

This mode is intended for article-body echoes on SEO surfaces, where paragraph boundaries carry useful structure but excessive blank lines do not.

For example, source content with two paragraphs produces output conceptually shaped like:

```text
First paragraph.

Second paragraph.
```

Headings, list bullets, code blocks, and images do not add separate prose markers beyond the text that remains in the extracted tree.

### Preview Mode

Preview mode is intended for chat-card previews and Open Graph snippets. It replaces every run of whitespace with one space and trims the result, producing a single line.

```text
First paragraph. Second paragraph.
```

This avoids awkward line wrapping caused by source paragraph breaks or formatting-specific whitespace in compact cards.

## Character Limits

When `maxChars` is not `null` or `undefined` and the formatted output is longer than the limit, the function returns `out.slice(0, maxChars)`.

Important behavior:

- The limit is applied after parsing, prose filtering, whitespace normalization, and trimming.
- The limit counts JavaScript string length, not rendered width or grapheme clusters.
- No ellipsis is added.
- Negative values are not normalized by the utility; JavaScript slicing semantics determine the result. Callers should validate limits when user input can reach this option.

```mermaid
flowchart TD
    Extracted["Extracted prose"] --> SelectMode["Select output mode"]
    SelectMode --> ArticleMode["Article: preserve paragraph breaks"]
    SelectMode --> PreviewMode["Preview: collapse whitespace"]
    ArticleMode --> Trimmed["Trim output"]
    PreviewMode --> Trimmed
    Trimmed --> HasLimit{{"Output exceeds maxChars?"}}
    HasLimit -->|"No"| ReturnFull["Return formatted text"]
    HasLimit -->|"Yes"| SliceOutput["Slice from the beginning"]
    SliceOutput --> ReturnLimited["Return limited text without ellipsis"]
```

## Content Semantics

The result represents prose, not a serialized version of the source document.

| Input feature | Plain-text behavior |
| --- | --- |
| Headings | Heading text remains; heading syntax does not. |
| Links | Link label remains; destination syntax does not. |
| Bold and italic | Text remains; emphasis markers do not. |
| Inline code | Inline code text remains because only `pre` elements are removed. |
| Fenced code blocks | Entire `pre` element is removed. |
| Images | Image elements are removed. |
| Raw HTML tags | Tags are parsed and omitted while visible text remains. |
| Scripts and styles | Their non-prose content is not included by the text extraction behavior. |
| HTML comments | Comments are not included as reader-visible text. |
| Escapes and entities | They are interpreted through the Markdown and HTML pipeline before text extraction. |
| Tables | Cell text remains, with compatibility handling for section boundaries. |
| List markers | List bullet syntax is omitted while item text remains. |

## Component Interaction

The module has no application service dependencies and does not maintain request state. Its interactions are local to the parsing and text-extraction libraries.

```mermaid
classDiagram
    class MarkdownToPlainOptions {
        +mode: article or preview
        +maxChars: number
    }
    class MarkdownToPlain {
        +markdownToPlainText(markdown, options): string
        -htmlTree(markdown): Root
        -proseTree(markdown): Root
        -toTextBreaksBetweenSections(): boolean
    }
    class MarkdownParser {
        +fromMarkdown()
        +gfm()
        +gfmFromMarkdown()
    }
    class HASTPipeline {
        +newlineToBreak()
        +toHast()
        +raw()
    }
    class TextExtractor {
        +toText()
    }
    MarkdownToPlain --> MarkdownToPlainOptions
    MarkdownToPlain --> MarkdownParser
    MarkdownToPlain --> HASTPipeline
    MarkdownToPlain --> TextExtractor
```

## Processing Sequence

```mermaid
sequenceDiagram
    participant Caller
    participant Utility as Utils Markdown To Plain
    participant Parser as Markdown and HAST utilities
    participant Extractor as Text extractor
    Caller->>Utility: Provide Markdown and options
    Utility->>Parser: Parse GFM source
    Parser-->>Utility: Return mdast and HAST trees
    Utility->>Utility: Remove pre and img elements
    Utility->>Extractor: Convert remaining tree to text
    Extractor-->>Utility: Return reader-visible text
    Utility->>Utility: Normalize whitespace and apply maxChars
    Utility-->>Caller: Return plain-text string
```

## Design Decisions

### Reuse Renderer Semantics

The module deliberately uses the renderer's underlying utility functions rather than a separate Markdown implementation. This reduces divergence between what users see on a page and what SEO, chat, or metadata consumers receive.

### Avoid a Unified Processor Instance

The implementation calls utility functions directly instead of constructing a `remark` processor. This is a compatibility decision for the CommonJS build: a unified processor is a callable object that does not provide the expected `Function.prototype` behavior in the affected bundling path. Direct synchronous utility calls avoid that runtime failure while retaining the required parsing stages.

### Filter Before Text Extraction

Removing `pre` and `img` nodes before calling `toText` ensures that excluded content cannot leak into the result through an alternative text representation or nested text nodes.

### Cache the Table Probe

The table-section compatibility check is stored in `sectionsBreak` after its first execution. The probe therefore runs at most once per module instance and does not add repeated table construction overhead to later conversions.

## Operational Guidance

Use article mode when paragraph boundaries are meaningful to the consuming surface. Use preview mode when the result is displayed in a constrained single-line or compact card layout.

Apply `maxChars` only when the consumer has a known length constraint. Because truncation happens after normalization and does not include an ellipsis, consumers that need a visible continuation marker should reserve space for it and add it themselves.

The utility is synchronous, so it is suitable for already-available Markdown in rendering and serialization paths. It does not perform asynchronous work and should not be treated as a Markdown sanitization boundary for untrusted HTML outside the established renderer pipeline.

## Error and Edge-Case Considerations

- An empty Markdown string produces an empty string after trimming.
- Whitespace-only input also becomes an empty string after mode normalization.
- Unsupported or malformed constructs are handled according to the configured Markdown and HAST utility libraries.
- A missing options object uses article mode and applies no character cap.
- A `maxChars` value of zero returns an empty string when truncation is required.
- The output can differ between article and preview mode even when the source Markdown is identical.
- Changes to renderer plugins, GFM extensions, HAST text semantics, or raw-HTML handling can change this utility's output and should be reviewed together with renderer changes.

## Maintenance Checklist

When changing Utils Markdown To Plain, verify the following behaviors:

1. GFM parsing remains enabled.
2. Newline conversion still matches the Markdown renderer.
3. Raw HTML is parsed rather than returned as literal markup.
4. `pre` and `img` remain excluded from prose unless the product requirement changes.
5. Article mode preserves paragraph separation without excessive blank lines.
6. Preview mode remains a single line.
7. Character truncation remains caller-controlled and ellipsis-free.
8. Table section boundaries remain readable across supported `hast-util-to-text` versions.
9. SEO article echoes and chat-card previews are tested against representative Markdown containing links, tables, raw HTML, code, images, and escaped characters.
