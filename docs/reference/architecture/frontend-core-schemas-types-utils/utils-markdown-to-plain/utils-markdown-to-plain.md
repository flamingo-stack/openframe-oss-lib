# Utils Markdown To Plain

The Utils Markdown To Plain module converts Markdown source into the prose a reader would see after the frontend Markdown rendering pipeline has processed it. It is designed for two presentation contexts: preserving paragraph structure for article and SEO output, and producing compact one-line text for chat-card previews and Open Graph snippets.

The module lives in the frontend core library and is implemented in `openframe-frontend-core/src/utils/markdown-to-plain.ts`. Its public options contract is `MarkdownToPlainOptions`; the same file also provides the conversion and formatting helpers used by callers.

## Purpose And Scope

Utils Markdown To Plain provides a synchronous, renderer-aligned Markdown-to-text conversion. It intentionally does not implement a second, simplified Markdown parser. Instead, it assembles the same unified utility stages used by the renderer:

1. Parse Markdown with GitHub-Flavored Markdown support.
2. Convert ordinary newlines to explicit break nodes.
3. Convert the Markdown abstract syntax tree to a HAST HTML tree.
4. Parse raw HTML embedded in the generated tree.
5. Remove content that is not prose.
6. Extract readable text from the resulting tree.
7. Normalize whitespace according to the requested mode.
8. Apply an optional character cap.

This alignment keeps generated article echoes and previews close to the text users see in rendered content, including the treatment of links, emphasis, entities, raw HTML, tables, and line breaks.

## Architectural Position

Utils Markdown To Plain is a frontend utility rather than a rendering component. It consumes Markdown strings and returns plain strings. It has no network, storage, browser, or asynchronous runtime dependency.

```mermaid
flowchart LR
    SourceMarkdown["Markdown source"] --> MarkdownToPlain["Utils Markdown To Plain"]
    MarkdownToPlain --> ArticleEcho["Article body echo"]
    MarkdownToPlain --> ChatPreview["Chat card preview"]
    MarkdownToPlain --> OgSnippet["Open Graph snippet"]
    Renderer["Frontend Markdown renderer"] -.->|"same parsing and HTML semantics"| MarkdownToPlain
```

The module is part of the published `@flamingo-stack/openframe-frontend-core` package. Its output is consumed by higher-level frontend features, while the conversion itself remains presentation-neutral.

## Public API

### `MarkdownToPlainOptions`

`MarkdownToPlainOptions` configures the conversion function.

| Property | Type | Default | Behavior |
|---|---|---|---|
| `mode` | `'article' \| 'preview'` | `'article'` | Selects paragraph-preserving or single-line whitespace normalization. |
| `maxChars` | `number \| undefined` | No cap | Truncates the resulting string when its length exceeds the supplied value. |

The character cap is applied after parsing and whitespace normalization. Truncation does not add an ellipsis, allowing each caller to choose its own truncation presentation.

### `markdownToPlainText`

The primary conversion function accepts Markdown and an optional `MarkdownToPlainOptions` object. It returns a string containing prose only.

```typescript
markdownToPlainText(markdown: string, options?: MarkdownToPlainOptions): string
```

The function defaults to article mode. Passing `mode: 'preview'` collapses all whitespace, including paragraph breaks, into single spaces.

### `stripInlineMarkdown`

The module also exports `stripInlineMarkdown`, a small fixed-format helper for one-line Markdown fragments. It removes the markers for:

- Inline links such as `[text](url)`.
- Bold text such as `**text**`.
- Italic text such as `*text*`.
- Inline code such as `` `text` ``.

It is deliberately regex-based and separate from the full conversion pipeline. The implementation is shared by heading and section-related utilities so that anchor-oriented text remains stable.

## Conversion Pipeline

```mermaid
flowchart TD
    Input["Markdown input"] --> Parse["Parse with GFM extensions"]
    Parse --> Breaks["Convert newlines to break nodes"]
    Breaks --> HAST["Convert MDAST to HAST"]
    HAST --> RawHTML["Parse embedded raw HTML"]
    RawHTML --> Filter["Remove non-prose elements"]
    Filter --> Text["Extract text from HAST"]
    Text --> Mode{{"Selected mode?"}}
    Mode -->|"article"| ArticleWhitespace["Normalize line breaks and paragraph spacing"]
    Mode -->|"preview"| PreviewWhitespace["Collapse whitespace to one line"]
    ArticleWhitespace --> Cap["Apply optional maxChars"]
    PreviewWhitespace --> Cap
    Cap --> Output["Plain text result"]
```

### Parsing With GFM

`fromMarkdown` parses the source with `micromark-extension-gfm` and `mdast-util-gfm`. This enables the Markdown features supported by the renderer's GFM configuration, such as tables and other GFM syntax.

### Preserving Explicit Line Breaks

`newlineToBreak` is applied to the Markdown tree before HTML conversion. This makes ordinary Markdown line breaks explicit in the intermediate tree and allows text extraction to reflect rendered line-break behavior.

### Building And Normalizing The HTML Tree

`mdast-util-to-hast` produces a HAST tree with dangerous HTML allowed at this stage. `hast-util-raw` then parses raw HTML nodes into the same tree model. This is important for source containing HTML elements such as links or containers: their tags are not returned as prose, but their readable text can be.

The implementation uses utility functions directly rather than constructing a unified processor. This keeps the conversion synchronous and avoids treating a unified processor as a callable function in CommonJS bundles.

## Prose Filtering Rules

The `proseTree` stage removes elements whose contents are not prose:

- `pre` elements are removed, excluding fenced and block code content.
- `img` elements are removed, excluding image alternative text from the result.

Headings and list structures are retained for their text, but heading syntax and list bullets are not emitted as plain text markers. Links, emphasis, inline code, and raw HTML contribute their readable text.

```mermaid
flowchart LR
    Markdown["Markdown node"] --> HTML["Rendered HAST element"]
    HTML --> Decision{{"Prose content?"}}
    Decision -->|"pre or img"| Remove["Remove subtree"]
    Decision -->|"other element"| Keep["Keep text-bearing structure"]
    Keep --> Extract["Extract readable text"]
```

### Tables And Version Compatibility

The module contains a compatibility check for `hast-util-to-text`. It builds a small table with a header and body and checks whether text extraction already inserts a line break between those sections.

If the installed utility does not provide that separation, the module adds a break after the last row of a table section when another table section follows. This prevents a header row and the first body row from being concatenated in older dependency versions.

The check is cached in `sectionsBreak` after the first execution, so the compatibility probe is performed only once per module instance.

## Output Modes

### Article Mode

Article mode is the default and is intended for article-body echoes on SEO surfaces. It:

- Preserves paragraph breaks.
- Removes whitespace surrounding line breaks.
- Reduces three or more consecutive line breaks to two.
- Trims leading and trailing whitespace.

This produces readable multi-paragraph text while avoiding unstable whitespace introduced by nested Markdown and HTML structures.

### Preview Mode

Preview mode is intended for chat-card previews and compact snippets. It:

- Replaces every run of whitespace with one space.
- Trims leading and trailing whitespace.
- Always returns a single-line result unless the input is empty.

This avoids awkward wrapping caused by source paragraph and table line breaks.

### Character Limits

When `maxChars` is not `null` or `undefined` and the normalized output is longer than the limit, the function returns `out.slice(0, maxChars)`. The function does not validate or reinterpret the limit and does not append an ellipsis.

## Representative Behavior

The following examples describe the intended semantics. They are illustrative inputs and outputs rather than executable tests.

| Input feature | Article-mode behavior | Preview-mode behavior |
|---|---|---|
| Paragraphs | Paragraphs remain separated by a blank line. | Paragraphs become spaces. |
| Bold, italic, or links | Marker syntax is omitted; readable text remains. | Same readable text, with whitespace collapsed. |
| Fenced code | Code block content is removed. | Code block content is removed. |
| Images | Image nodes are removed. | Image nodes are removed. |
| Raw HTML wrapper | Tags are omitted; text content remains when it is prose. | Same, followed by whitespace collapse. |
| Tables | Cell text remains, with section compatibility handling. | Cell text remains on one line. |

For example, a source containing a heading, a paragraph with a link, and a fenced code block yields the heading and paragraph prose but excludes the code block. In preview mode, the remaining text is flattened into one line.

## Component Interaction

```mermaid
sequenceDiagram
    participant Caller
    participant Converter as Utils Markdown To Plain
    participant Parser as GFM parser
    participant Tree as HAST and raw HTML utilities
    participant Extractor as Text extractor
    Caller->>Converter: Provide Markdown and options
    Converter->>Parser: Parse Markdown with GFM
    Parser-->>Converter: Return MDAST
    Converter->>Parser: Convert newlines to break nodes
    Converter->>Tree: Convert MDAST and parse raw HTML
    Tree-->>Converter: Return HAST
    Converter->>Tree: Remove code and image subtrees
    Converter->>Extractor: Extract readable text
    Extractor-->>Converter: Return text with structural whitespace
    Converter->>Converter: Normalize by mode and apply maxChars
    Converter-->>Caller: Return plain text
```

## Design Decisions

### Renderer Alignment Over String Replacement

A sequence of regular-expression replacements would be unable to reliably model nested Markdown, GFM tables, raw HTML, entities, and rendered line breaks. The module instead works with syntax and HTML trees so that text extraction follows rendering semantics.

### Synchronous Utility Composition

The function uses direct utility calls instead of a `remark()` processor. The source explicitly avoids relying on a processor as a callable object because the CommonJS build previously produced a runtime failure when invoking it through the bundler-generated call path. Direct utility composition is sufficient for one synchronous conversion and keeps the dependency boundary explicit.

### Caller-Owned Ellipses

The module truncates without adding punctuation. This keeps article echoes, chat previews, and metadata snippets from receiving a presentation decision that belongs to their caller.

## Runtime Characteristics

- **Input:** Markdown text and optional conversion options.
- **Output:** A normalized plain-text string.
- **Execution:** Synchronous.
- **Side effects:** None.
- **State:** A module-local cached compatibility result for table-section line breaks.
- **External I/O:** None.
- **Security boundary:** Raw HTML is parsed to model rendered text; this utility does not itself render or send HTML to a browser. Callers remain responsible for the safety policy of any subsequent output surface.

## Maintenance Guidance

When changing this module, preserve the relationship between its pipeline and the frontend Markdown renderer. Changes to GFM extensions, newline handling, raw HTML parsing, excluded element types, or text extraction can change SEO JSON-LD content and chat-card previews simultaneously.

When changing whitespace behavior, verify both modes independently. Article mode is structural and multiline; preview mode is intentionally flat. When changing table behavior, retain the compatibility probe unless the supported `hast-util-to-text` range makes it unnecessary and the resulting output has been verified.

The source implementation is available at [Markdown To Plain source](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/utils/markdown-to-plain.ts).
