# Utils Markdown Link

The Utils Markdown Link module provides a server-safe, framework-independent contract for reading, editing, and rendering links in Markdown-backed content. It supports the two link representations used by the frontend library:

- Standard Markdown links for ordinary followed links.
- HTML anchors for links carrying authored search-engine relationship tokens such as `nofollow`, `ugc`, or `sponsored`.

The module is part of the `@flamingo-stack/openframe-frontend-core` frontend library. Its implementation is contained in `openframe-frontend-core/src/utils/markdown-link.ts` and exposes link field types plus helpers for relationship-token normalization, link discovery, and serialization.

## Purpose And Scope

Utils Markdown Link centralizes link behavior so editors and renderers apply the same rules. It deliberately does not depend on React, browser DOM APIs, or a sanitizer. This makes the helpers usable in editors, server-side rendering, tests, and other non-browser execution paths.

The module is responsible for:

1. Defining the allowed authored `rel` tokens.
2. Normalizing relationship tokens into a stable order.
3. Determining whether a link is `nofollow`.
4. Producing renderer-ready `rel` values, including new-tab safety tokens.
5. Finding the link that contains a selection or caret.
6. Formatting edited link fields as Markdown or HTML.
7. Escaping link labels, URLs, attributes, and HTML text for their output contexts.

It is not a Markdown parser. It uses focused regular expressions for the link forms required by the editor and preserves unrelated content by returning only the matched range and normalized fields.

## Architectural Position

The module is a leaf utility within the frontend core library. UI editors can use `findMarkdownLinkAt` to load a selected link into a dialog, while rendering code can use `renderedLinkRel` to add safe relationship attributes when a link opens in a new tab. The formatter is the write path for editor changes.

```mermaid
flowchart LR
    Editor["Markdown editor"] --> Finder["findMarkdownLinkAt"]
    Finder --> Fields["MarkdownLinkFields"]
    Fields --> Formatter["formatMarkdownLink"]
    Formatter --> Stored["Stored Markdown or HTML"]
    Stored --> Finder
    Renderer["Link renderer"] --> RenderRel["renderedLinkRel"]
    RenderRel --> Output["Rendered rel attribute"]
    Tokens["Authored rel tokens"] --> Finder
    Tokens --> Formatter
    Tokens --> RenderRel
```

## Public Data Model

### Authored Relationship Tokens

`AUTHORED_LINK_REL_TOKENS` is the allowlist of relationship values that authors may set:

- `nofollow`: asks search engines not to follow the link.
- `ugc`: identifies user-generated content.
- `sponsored`: identifies a paid or sponsored relationship.

The allowlist is declared with a literal tuple, so `AuthoredLinkRel` is the union of those exact string values. Other values are discarded during normalization rather than being copied to output.

### Markdown Link Fields

`MarkdownLinkFields` is the editor-facing record:

| Field | Type | Meaning |
|---|---|---|
| `text` | `string` | Visible link label. |
| `url` | `string` | Link destination. |
| `rel` | `AuthoredLinkRel[]` | Allowed authored relationship tokens. An empty array means a followed link. |

`MarkdownLinkMatch` extends these fields with `start` and `end`, which identify the matched source range using JavaScript string offsets. The end offset is exclusive.

```mermaid
classDiagram
    class MarkdownLinkFields {
        +string text
        +string url
        +AuthoredLinkRel[] rel
    }
    class MarkdownLinkMatch {
        +number start
        +number end
    }
    MarkdownLinkMatch --|> MarkdownLinkFields
```

## Relationship-Token Processing

### `authoredRelTokens`

`authoredRelTokens` accepts a whitespace-delimited string, a string array, `null`, or `undefined`. It performs the following steps:

1. Return an empty array for a missing or empty value.
2. Split string input on one or more whitespace characters.
3. Trim each token and convert it to lowercase.
4. Remove empty values.
5. Keep only allowlisted tokens.
6. Emit tokens in the canonical order declared by `AUTHORED_LINK_REL_TOKENS`.

Because membership is checked through a `Set`, duplicate values collapse to one value. Canonical ordering makes equivalent inputs serialize identically.

For example, an input equivalent to `SPONSORED nofollow sponsored` becomes `nofollow sponsored`.

### `isNofollowRel`

`isNofollowRel` delegates to `authoredRelTokens` and checks whether the normalized result contains `nofollow`. It therefore handles case differences, repeated values, array input, and unrelated tokens consistently.

### `renderedLinkRel`

`renderedLinkRel` builds the relationship value used by a renderer:

1. Start with the normalized authored SEO tokens.
2. Append `noopener noreferrer` when `opensInNewTab` is `true`.
3. Return the tokens joined by a single space.
4. Return `undefined` when there is no authored token and the link does not open in a new tab.

The new-tab tokens are renderer behavior, not authored metadata. They are never returned by `authoredRelTokens`, and they are not persisted by `formatMarkdownLink`.

```mermaid
flowchart TD
    Input["Authored rel and new-tab flag"] --> Normalize["Normalize allowlisted authored tokens"]
    Normalize --> NewTab{"Opens in new tab?"}
    NewTab -->|"Yes"| Append["Append noopener noreferrer"]
    NewTab -->|"No"| Check["Check token count"]
    Append --> Check
    Check -->|"Tokens exist"| StringValue["Return space-separated rel"]
    Check -->|"No tokens"| Undefined["Return undefined"]
```

## Link Discovery

### Supported Representations

`findMarkdownLinkAt` recognizes both of the following forms:

```markdown
[Visible label](https://example.com)
[Visible label](https://example.com "Optional title")
```

```html
<a href="https://example.com" rel="sponsored">Visible label</a>
```

The Markdown pattern explicitly excludes image syntax, so an image such as `![Alt text](image.png)` is not treated as a text link. Markdown labels may contain escaped brackets. Optional angle brackets around a Markdown destination and an optional quoted title are supported.

The HTML pattern accepts one anchor at a time. Since nested anchors are invalid HTML, the first closing anchor tag terminates the match. Attributes are read with a case-insensitive attribute-name matcher and support double-quoted, single-quoted, and unquoted values.

### Selection Containment

The function accepts `selectionStart` and an optional `selectionEnd`. It normalizes reversed selections with `Math.min` and `Math.max`, then requires the link range to contain the complete selection:

```text
link start <= selection start <= selection end <= link end
```

A collapsed selection is a caret. Because containment is inclusive at both boundaries, a caret touching the start or end of a link is considered to be on that link.

HTML anchors are searched before Markdown links. A successful result includes the source range, decoded label, decoded `href`, and normalized authored tokens from `rel`. Markdown results include unescaped label text, the captured URL, and an empty relationship array because Markdown has no attribute syntax for authored `rel` values.

No match returns `null`.

### Entity And Escape Handling

HTML results decode the five entities handled by the module: `&quot;`, `&#39;`, `&lt;`, `&gt;`, and `&amp;`. Markdown labels unescape only escaped backslashes, brackets, and angle brackets. The module does not attempt full HTML entity decoding or full Markdown interpretation.

## Link Formatting

### `formatMarkdownLink`

`formatMarkdownLink` serializes a `MarkdownLinkFields` value according to its normalized authored relationship tokens:

- With no authored tokens, it emits a Markdown link.
- With one or more authored tokens, it emits an HTML anchor.
- An empty label falls back to the URL as the visible label.
- Unknown or duplicate relationship tokens are removed through `authoredRelTokens`.

The output decision is intentional: ordinary links remain in the format historically produced by editors, while links with attributes use the HTML representation already supported by stored content and sanitization.

```mermaid
flowchart TD
    Fields["MarkdownLinkFields"] --> Label["Choose text or URL fallback"]
    Label --> Rel["Normalize authored rel tokens"]
    Rel --> HasRel{"Authored tokens exist?"}
    HasRel -->|"No"| EscapeMarkdown["Escape label and encode URL"]
    EscapeMarkdown --> MarkdownOutput["[label](url)"]
    HasRel -->|"Yes"| EscapeHtml["Escape href and text"]
    EscapeHtml --> HtmlOutput["HTML anchor with rel"]
```

### Markdown Output Safety

The Markdown branch applies context-specific transformations:

- `escapeMarkdownLinkText` prefixes a backslash before backslash, opening bracket, closing bracket, or less-than characters in the label. This prevents the label from ending the link or opening raw HTML.
- `encodeMarkdownUrl` percent-encodes whitespace and parentheses in the URL. These characters can interfere with the destination syntax inside Markdown parentheses.

The resulting shape is equivalent to:

```markdown
[escaped label](encoded destination)
```

### HTML Output Safety

The HTML branch escapes independently for each context:

- `escapeHtmlAttribute` escapes ampersands, double quotes, less-than signs, and greater-than signs in the `href` value.
- `escapeHtmlText` escapes ampersands, less-than signs, and greater-than signs in the visible label.
- Relationship output is generated only from the fixed allowlist, so arbitrary authored attribute text is not copied into the output.

The formatter emits an anchor with `href`, `rel`, and escaped text. It does not include `noopener noreferrer` in stored output because those tokens belong to renderer behavior and are supplied separately by `renderedLinkRel`.

```html
<a href="https://example.com?a=1&amp;b=2" rel="nofollow">Example</a>
```

## End-To-End Processing

The normal editor lifecycle is a read-modify-write cycle:

1. The editor receives source text and a selection or caret position.
2. `findMarkdownLinkAt` identifies the containing Markdown link or HTML anchor.
3. The editor dialog changes `text`, `url`, or authored `rel` fields.
4. `formatMarkdownLink` writes the updated representation.
5. The renderer calls `renderedLinkRel` when it knows whether the destination opens in a new tab.
6. The resulting content remains in its original storage until an editor explicitly changes that link; merely reading a link does not rewrite it.

```mermaid
sequenceDiagram
    participant User as User
    participant Editor as Markdown editor
    participant Utility as Utils Markdown Link
    participant Store as Content store
    participant Renderer as Renderer

    User->>Editor: Select link or place caret
    Editor->>Utility: findMarkdownLinkAt(text, selection)
    Utility-->>Editor: MarkdownLinkMatch or null
    User->>Editor: Edit label, URL, or authored rel
    Editor->>Utility: formatMarkdownLink(fields)
    Utility-->>Editor: Markdown or HTML link
    Editor->>Store: Save changed content
    Renderer->>Utility: renderedLinkRel(authored rel, new-tab flag)
    Utility-->>Renderer: rel value or undefined
```

## Behavioral Reference

| Input condition | Discovery result | Formatting result |
|---|---|---|
| Ordinary Markdown link | Fields with an empty `rel` array | Markdown link |
| HTML anchor without recognized `rel` tokens | Fields with an empty `rel` array | Markdown link after editing |
| HTML anchor with `nofollow`, `ugc`, or `sponsored` | Fields with canonical authored tokens | HTML anchor |
| Image Markdown syntax | No match | Not applicable |
| Empty link label | Parsed label may be empty | URL is used as the output label |
| Unknown `rel` token | Token is ignored | Token is not emitted |
| New-tab rendering without authored tokens | Not a storage field | `noopener noreferrer` |
| Missing link at selection | `null` | Not applicable |

## Integration Guidance

### Editing

Use the returned `start` and `end` offsets when replacing the selected source range. Preserve the surrounding content rather than reserializing the entire document. This follows the module's design goal that links are not rewritten unless an editor changes them.

When displaying a dialog, treat `rel` as the authored SEO state. Do not expose `noopener` or `noreferrer` as authored choices; those are renderer additions controlled by the new-tab decision.

### Rendering

Pass the authored relationship value and the actual new-tab decision to `renderedLinkRel`. Omit the rendered `rel` attribute when the helper returns `undefined`. If authored tokens exist, preserve the returned canonical order.

### Server-Side Use

The utility can run in server-side code because it uses string operations and regular expressions only. Callers should still treat the output as serialized content and apply the application's normal sanitization policy before rendering untrusted HTML.

## Limitations And Edge Cases

- The Markdown matcher targets inline links and does not implement the full CommonMark grammar.
- Markdown destinations containing whitespace or parentheses are encoded when written, but pre-existing unusual syntax may not be discoverable if it does not fit the matcher.
- HTML parsing is intentionally shallow and regex-based. It is suitable for the module's stored anchor form, not for arbitrary malformed or deeply nested HTML.
- Only the five explicitly decoded HTML entities are converted on read.
- Markdown link titles are recognized but are not included in `MarkdownLinkFields`, so formatting an edited link does not preserve a title.
- HTML attributes other than `href` and `rel` are not included in the editable field model and are not preserved when the link is reformatted.
- Selection containment requires the complete selection to be inside one link. A selection spanning surrounding text and a link returns `null`.
- Relationship tokens are case-insensitive on input and canonicalized on output.

## Testing Priorities

Tests for this module should cover:

1. Markdown links with ordinary, empty, escaped, and bracket-containing labels.
2. Optional Markdown titles and angle-bracket destinations.
3. Image links being excluded.
4. HTML anchors with each supported attribute quoting style.
5. Case normalization, duplicate removal, unknown-token filtering, and canonical ordering.
6. Carets at link boundaries and reversed selections.
7. HTML entity decoding and output escaping.
8. Empty labels falling back to the URL.
9. URL whitespace and parentheses being percent-encoded.
10. Separation between authored tokens and renderer-only new-tab tokens.
11. `null` for selections outside a link or spanning multiple links.

## Summary

Utils Markdown Link is the frontend library's small, centralized link contract. It keeps ordinary links in Markdown, represents authored SEO metadata with HTML anchors, normalizes the values search engines understand, and adds new-tab safety only at render time. Its narrow data model and context-specific escaping make editor round trips predictable without requiring a browser or a full Markdown parser.
