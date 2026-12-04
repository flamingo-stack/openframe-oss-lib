# Utils Markdown Link

The Utils Markdown Link module provides the shared link model and parsing and formatting helpers used by Markdown editors and renderers. It supports two persisted representations:

- Markdown links for ordinary followed links: `[label](url)`.
- HTML anchors for links with authored SEO relationship tokens such as `nofollow`, `ugc`, or `sponsored`.

The module is server-safe: it has no React or DOM dependency. It treats link text, URLs, selection ranges, and authored relationship values as plain strings and numbers.

## Purpose and Scope

Utils Markdown Link keeps link editing and rendering behavior consistent across the frontend. Its responsibilities are to:

1. Normalize authored `rel` values to the supported SEO token set and canonical order.
2. Identify the Markdown or HTML link containing an editor selection.
3. Convert a selected link into the editor dialog model.
4. Serialize edited link fields back to Markdown or an HTML anchor.
5. Add `noopener noreferrer` when a renderer opens a link in a new tab.
6. Escape link text, HTML attributes, HTML text, and Markdown URLs at the format boundary.

It does not render links, sanitize complete documents, resolve URLs, or decide whether a link should open in a new tab. Those policies belong to the editor or renderer that calls this module.

## Architectural Position

Utils Markdown Link is a small, dependency-free utility in the frontend core schemas and types utility area. It sits between persisted rich-text content and UI or rendering code.

```mermaid
flowchart LR
    StoredContent["Stored Markdown Or HTML"] --> Parser["Utils Markdown Link"]
    Editor["Markdown Editor"] --> Parser
    Parser --> Fields["Markdown Link Fields"]
    Fields --> Formatter["Link Formatter"]
    Formatter --> EditedContent["Edited Link Content"]
    Renderer["Link Renderer"] --> RelPolicy["Rendered rel Policy"]
    RelPolicy --> Parser
```

The module has no imports from application services, browser APIs, or rendering frameworks. Its only effective dependencies are JavaScript and TypeScript language primitives such as regular expressions, `Set`, `String`, and `Array` operations.

## Public API

### Authored Relationship Tokens

`AUTHORED_LINK_REL_TOKENS` is the allowlist and canonical ordering for relationship values that authors may persist:

1. `nofollow`
2. `ugc`
3. `sponsored`

`AuthoredLinkRel` is the union of those three literal values. Values outside the allowlist are ignored when a relationship value is read or written.

`NEW_TAB_REL` is an internal renderer policy containing `noopener noreferrer`. It is not exported as an author-editable token because it describes renderer behavior rather than SEO authorship.

### `authoredRelTokens`

```typescript
function authoredRelTokens(
  rel: string | readonly string[] | null | undefined,
): AuthoredLinkRel[]
```

This function accepts either a whitespace-delimited string or an array of tokens. It trims and lowercases each value, removes empty entries, filters to the supported allowlist, and returns tokens in canonical allowlist order rather than input order.

Examples:

```typescript
const first = authoredRelTokens('Sponsored nofollow unknown');
// ['nofollow', 'sponsored']

const second = authoredRelTokens(['UGC', 'nofollow', 'ugc']);
// ['nofollow', 'ugc']

const third = authoredRelTokens(null);
// []
```

The result is deduplicated because the implementation collects supplied values in a `Set` before applying the canonical allowlist.

### `isNofollowRel`

```typescript
function isNofollowRel(
  rel: string | readonly string[] | null | undefined,
): boolean
```

This is a focused predicate over `authoredRelTokens`. It returns `true` only when the normalized authored values contain `nofollow`.

### `renderedLinkRel`

```typescript
function renderedLinkRel(
  authoredRel: string | readonly string[] | null | undefined,
  opensInNewTab: boolean,
): string | undefined
```

This function builds the `rel` attribute a renderer should emit:

- Canonical authored SEO tokens are preserved.
- `noopener noreferrer` is appended when `opensInNewTab` is `true`.
- `undefined` is returned when there are no authored tokens and the link does not open in a new tab.

The function deliberately separates authored values from renderer-added safety values. A renderer can therefore apply the same new-tab policy to links regardless of how the content was authored.

### `MarkdownLinkFields`

```typescript
interface MarkdownLinkFields {
  text: string;
  url: string;
  rel: AuthoredLinkRel[];
}
```

This is the link-editing model. `text` is the visible label, `url` is the destination, and `rel` contains only authored SEO tokens. An empty `rel` means the link is a followed link in the editor model.

### `MarkdownLinkMatch`

```typescript
interface MarkdownLinkMatch extends MarkdownLinkFields {
  start: number;
  end: number;
}
```

A `MarkdownLinkMatch` adds the half-open text range occupied by the source link. The range enables an editor to replace exactly the selected link after a dialog edit.

### `findMarkdownLinkAt`

```typescript
function findMarkdownLinkAt(
  text: string,
  selectionStart: number,
  selectionEnd?: number,
): MarkdownLinkMatch | null
```

The function locates the Markdown link or HTML anchor that fully contains the normalized selection. It supports both a caret and a non-empty selection:

1. Selection endpoints are normalized with `Math.min` and `Math.max`.
2. A candidate is accepted when its range contains the entire normalized selection.
3. A caret at either boundary counts as touching the link.
4. HTML anchors are searched before Markdown links.
5. The first matching representation is returned; otherwise the result is `null`.

The Markdown matcher accepts links shaped like `[text](url)` and `[text](url "title")`, including optional angle brackets around the URL. It excludes image syntax by requiring that the opening bracket is not immediately preceded by `!`. Escaped brackets in link text are supported.

The HTML matcher finds an anchor with attributes and text up to the first closing anchor tag. It reads only `href` and `rel`, decodes the five explicitly supported HTML entities, and ignores all other attributes.

### `formatMarkdownLink`

```typescript
function formatMarkdownLink(fields: MarkdownLinkFields): string
```

The formatter chooses the persisted representation from the normalized authored relationship values:

- With no authored tokens, it writes a Markdown link.
- With at least one authored token, it writes an HTML anchor with a `rel` attribute.
- When `text` is empty, it uses `url` as the visible label in either representation.

```mermaid
flowchart TD
    Input["Markdown Link Fields"] --> Normalize["Normalize Authored rel"]
    Normalize --> HasRel{{"Has Authored Token?"}}
    HasRel -->|"No"| Markdown["Escape Label And Encode URL"]
    Markdown --> MarkdownOutput["Markdown Link"]
    HasRel -->|"Yes"| Html["Escape HTML Attribute And Text"]
    Html --> HtmlOutput["HTML Anchor With rel"]
```

## Link Detection Flow

The editor normally calls `findMarkdownLinkAt` when a user opens a link dialog or invokes a link command. The selection can be a caret inside a link, a caret at its boundary, or a selection spanning part of the link. The entire source link must contain the selection; a selection that extends outside the link is not accepted.

```mermaid
sequenceDiagram
    participant Editor as "Markdown Editor"
    participant Finder as "Utils Markdown Link"
    participant Dialog as "Link Dialog"
    Editor->>Finder: "findMarkdownLinkAt(text, start, end)"
    Finder->>Finder: "Normalize selection bounds"
    Finder->>Finder: "Check HTML anchor candidates"
    Finder->>Finder: "Check Markdown link candidates"
    Finder-->>Editor: "MarkdownLinkMatch or null"
    Editor->>Dialog: "Populate text, url, and rel"
    Dialog-->>Editor: "Edited MarkdownLinkFields"
    Editor->>Finder: "formatMarkdownLink(fields)"
    Finder-->>Editor: "Replacement link text"
```

## Parsing Details

### Markdown Links

The Markdown expression recognizes:

- A label enclosed in brackets.
- Escaped characters or non-bracket, non-backslash label characters.
- Optional whitespace after the opening parenthesis.
- A URL without whitespace or a closing parenthesis.
- Optional angle brackets around the URL.
- An optional double-quoted title.

Markdown matches always return an empty authored `rel` array because Markdown link syntax has no supported attribute position for authored relationship tokens.

### HTML Anchors

The HTML expression recognizes an opening anchor with an attribute string, followed by text and the first closing anchor tag. Attribute lookup is case-insensitive and supports double-quoted, single-quoted, and unquoted attribute values.

Only `href` and `rel` affect the returned model:

- `href` becomes `url` after entity decoding.
- `rel` is normalized through `authoredRelTokens`.
- Anchor text becomes `text` after entity decoding.
- Other attributes remain outside the editing model.

The implementation intentionally does not attempt to parse nested HTML or nested anchors. Because nested anchors are invalid HTML, the first closing anchor ends the match.

## Escaping and Serialization

The module applies representation-specific escaping at write time.

### Markdown Output

`escapeMarkdownLinkText` escapes backslashes, opening and closing brackets, and the less-than character in the label. This prevents label content from closing the label syntax or starting raw HTML under CommonMark-style parsing.

`encodeMarkdownUrl` percent-encodes whitespace and parentheses in the URL. Those characters can otherwise break the URL portion enclosed by Markdown parentheses.

### HTML Output

`escapeHtmlAttribute` escapes ampersands, double quotes, and angle brackets in the `href` value.

`escapeHtmlText` escapes ampersands and angle brackets in the visible label.

The formatter emits only the canonical authored tokens in `rel`; unknown or duplicate values cannot be written through the public formatter.

## End-to-End Data Flow

```mermaid
flowchart LR
    Source["Editor Text"] --> Selection["User Selection"]
    Selection --> Detect["findMarkdownLinkAt"]
    Detect --> Match["MarkdownLinkMatch"]
    Match --> Edit["Edit Link Fields"]
    Edit --> Normalize["authoredRelTokens"]
    Normalize --> Format["formatMarkdownLink"]
    Format --> Escaped["Escaped Replacement"]
    Escaped --> Source
    Source --> Render["Renderer Reads Link"]
    Render --> RenderRel["renderedLinkRel"]
    RenderRel --> Anchor["Final rel Policy"]
```

## Behavioral Invariants

The following invariants are important when extending or consuming the module:

- Supported authored relationship values are limited to `nofollow`, `ugc`, and `sponsored`.
- Authored tokens are returned in allowlist order, not source order.
- Duplicate authored tokens are removed.
- Markdown links cannot carry authored relationship values in the editor model.
- HTML links with no recognized authored relationship tokens format as Markdown on the next write.
- Empty link text falls back to the URL.
- `renderedLinkRel` may return `undefined`; callers should omit the attribute rather than serialize the string `undefined`.
- Selection matching requires the whole selection to be within a candidate link.
- HTML candidates are evaluated before Markdown candidates.
- The module does not mutate the input text or input arrays.

## Security and Trust Boundaries

The escaping helpers protect the specific serialized contexts they target, but this module is not a general HTML sanitizer and does not validate URL schemes. Callers should continue to use the application sanitizer and URL policy for stored or rendered content.

`renderedLinkRel` adds `noopener noreferrer` for new-tab links, reducing opener access and referrer exposure at the renderer boundary. Authored SEO tokens are preserved independently of that renderer policy.

When adding support for new attributes or link syntax, keep parsing, normalization, escaping, and sanitizer behavior aligned. A parser change alone does not establish a safe rendering policy.

## Integration Guidance

Use this module when an editor needs to inspect or replace a link without depending on the DOM. A typical integration is:

```typescript
const match = findMarkdownLinkAt(documentText, selectionStart, selectionEnd);
if (match) {
  const edited: MarkdownLinkFields = {
    text: dialogText,
    url: dialogUrl,
    rel: dialogRel,
  };
  const replacement = formatMarkdownLink(edited);
  const nextText = documentText.slice(0, match.start) + replacement + documentText.slice(match.end);
}
```

For rendering, normalize authored values with `renderedLinkRel` and combine the result with the renderer's own target policy. Do not treat `noopener noreferrer` as an authored SEO token in the editor dialog.

## Testing Considerations

Tests for this module should cover:

- String and array inputs to `authoredRelTokens`.
- Case folding, whitespace, duplicates, unknown values, and canonical ordering.
- `isNofollowRel` for accepted and rejected inputs.
- New-tab and non-new-tab output from `renderedLinkRel`.
- Markdown links with escaped label characters, titles, angle-bracketed URLs, and image prefixes.
- HTML anchors with quoted and unquoted attributes and entity-encoded values.
- Carets at link boundaries and selections that are partially outside a link.
- Empty labels and URLs containing spaces or parentheses.
- HTML output escaping for `href` and visible text.
- Round trips between `findMarkdownLinkAt` and `formatMarkdownLink`.

## Module Summary

Utils Markdown Link is the representation boundary for editable links in frontend content. It provides a compact, deterministic model for link fields, reads both legacy and current persisted forms, writes Markdown or HTML according to authored SEO metadata, and applies context-specific escaping without requiring browser APIs. This separation lets editors remain server-safe while renderers independently apply new-tab safety and document sanitization policies.
