# Markdown Rendering

The Markdown Rendering module is the frontend's shared Markdown presentation and editing system. It converts Markdown into styled React content, applies a layered security policy to raw HTML and media, supports Mermaid and rich embeds, maintains stable heading anchors, and renders streamed responses without reparsing completed blocks unnecessarily.

The module lives beneath the `ui-markdown-marquee-modal` area of `frontend-core-components`. Its core implementation is intentionally split into one parsing engine and several compositions: a restricted composition for chat and general documents, a richer composition for authored content, and an editor for creating Markdown.

## Purpose and Scope

Markdown Rendering provides the following capabilities:

- Parse GitHub-Flavored Markdown with line breaks and optional caller-supplied remark plugins.
- Render headings, links, images, lists, tables, block quotes, code, and horizontal rules with OpenFrame design tokens.
- Render Mermaid fenced diagrams and, in the rich composition, social, video, Figma, Claude, and Open Graph embeds.
- Sanitize raw HTML, unsafe URL schemes, event handlers, remote media, CSS positioning, and dangerous embedded content.
- Resolve internal documentation links and same-page anchors while preserving external-link SEO attributes.
- Produce deterministic heading IDs that remain correct during React Strict Mode and streamed rendering.
- Split streaming content into safe atomic units and complete only unterminated fenced code blocks.
- Offer a lazy-loaded Markdown editor with link editing, file upload, paste-to-upload, live preview, resizing, and loading skeletons.

## Module Architecture

The engine is the single parse path for all renderer surfaces. `SimpleMarkdownRenderer` narrows the engine API for chat-safe content, while `RichMarkdownRenderer` supplies authored-content preprocessing, runtime configuration, and embed overrides.

```mermaid
flowchart TD
    Source["Markdown Source"] --> Composition{"Renderer Composition"}
    Composition --> Simple["Simple Markdown Renderer"]
    Composition --> Rich["Rich Markdown Renderer"]
    Simple --> Engine["Markdown Engine"]
    Rich --> Shortcodes["Shortcode Preprocessing"]
    Shortcodes --> Engine
    Engine --> Prepass["HTML and Streaming Prepass"]
    Prepass --> Remark["Remark GFM and Breaks"]
    Remark --> Rehype["Rehype Raw and Sanitization"]
    Rehype --> Components["Standard Component Renderers"]
    Rich --> Embeds["Rich Embed Overrides"]
    Embeds --> Components
    Components --> React["Styled React Output"]
```

### Core Components

| Component | Responsibility |
| --- | --- |
| `MarkdownEngine` | Owns preprocessing, parsing, sanitization, URL transformation, component composition, heading context, streaming, memoization, and skeleton output. |
| `StandardLeafRenderers` | Supplies hook-free code, block quote, and `div` renderers that rich overrides can safely delegate to. |
| `buildBaseComponents` | Builds headings, links, images, lists, tables, paragraphs, and horizontal rules using shared styling and behavior. |
| `SimpleMarkdownRenderer` | Type-narrowed engine composition that does not permit chat callers to widen HTML or remote-media policy. |
| `RichMarkdownRenderer` | Authored-content composition with shortcodes, rich embeds, runtime providers, remote media, and internal-link resolution. |
| `MarkdownEditor` | Client-only editing surface backed by `@uiw/react-md-editor`. |
| `useMarkdownLinkCommand` | Replaces the vendor link command with a dialog that edits Markdown links as one undoable operation. |
| `sanitize.ts` | Defines the shared allowlist, URL policy, raw-text safeguards, and defense-in-depth tree scrubber. |
| `heading-ids.ts` | Computes stable source-line-to-ID mappings and resolves heading IDs without render-order state. |
| `streaming.ts` | Splits streamed Markdown into conservative atomic blocks and completes open fences. |
| `ExternalMediaNotice` | Explains why untrusted third-party images, videos, or diagrams were not loaded. |

## Rendering Pipeline

The engine preserves a deliberate order because several stages depend on the output of earlier stages.

```mermaid
flowchart LR
    Input["Raw Markdown"] --> Preprocess["Composition Preprocess"]
    Preprocess --> Tail["Complete Streaming Fence Tail"]
    Tail --> Escape["Escape Unknown HTML Tags"]
    Escape --> Remark["remarkGfm and remarkBreaks"]
    Remark --> Raw["rehypeRaw"]
    Raw --> Allowlist["rehypeSanitize"]
    Allowlist --> Strip["rehypeStripUnsafe"]
    Strip --> FenceLabel["Label Bare Fences"]
    FenceLabel --> Highlight["Lazy Syntax Highlighting"]
    Highlight --> Urls["Record-Aware URL Transform"]
    Urls --> Render["React Component Map"]
```

### Preprocessing and Parsing

`preprocessContent` is an engine extension point. The rich composition uses it for shortcode expansion before parsing. During streaming, `completeStreamingTail` runs before tag escaping so an open code fence is temporarily balanced without making later escaping unsafe.

The built-in remark plugins are `remark-gfm`, `remark-breaks`, and the inline-only record-link plugin. Callers may append additional plugins. Rehype parsing accepts raw HTML first, because sanitization must inspect the parsed tree rather than Markdown source alone.

Code highlighting is lazy. The engine detects whether the source contains a code construct and dynamically loads `rehype-highlight` only when needed. Until the plugin arrives, code remains readable but unhighlighted. Bare fences receive the `language-code` class so they remain block code rather than becoming inline code.

## Security and Media Policy

Markdown content is treated as untrusted by default. The security model has four cooperating layers:

1. `escapeUnknownHtmlTags` runs before `rehype-raw` and prevents unknown or malformed tags from reaching the HTML parser as active elements.
2. `rehypeSanitize` applies an explicit schema derived from the default schema, the shared safe-tag set, SVG rules, and composition-specific additions.
3. `rehypeStripUnsafe` removes dangerous elements, event handlers, unsafe schemes, `iframe[srcdoc]`, resource-loading CSS, overlay positioning, and disallowed remote media.
4. Renderers refuse empty sources and replace blocked media with `ExternalMediaNotice` rather than loading it.

The pre-pass and sanitizer use a coupled tag allowlist. This prevents one layer from treating a tag as safe while the other escapes or removes it. Raw-text and RCDATA elements such as `textarea`, `iframe`, and `title` receive additional handling because an unclosed opener can cause the HTML tokenizer to consume the rest of the document before sanitization runs.

```mermaid
flowchart TD
    Content["Untrusted Markdown"] --> Escape["Escape Unknown and Dangerous Tag Shapes"]
    Escape --> Parse["Parse Raw HTML"]
    Parse --> Schema["Allowlist Tags and Attributes"]
    Schema --> Scrub["Strip Unsafe URLs, Events, CSS, and Elements"]
    Scrub --> Media{"Remote Media Allowed?"}
    Media -->|"Yes"| Load["Load Rich Media"]
    Media -->|"No"| Notice["Render External Media Notice"]
    Load --> Output["Safe Rendered Output"]
    Notice --> Output
```

### Composition-Specific Policy

The simple composition intentionally hides `extraAllowedHtmlTags` and `allowRemoteMedia`, preventing chat consumers from widening the safety boundary. The rich composition opts into `video`, `source`, and `iframe` for authored content and enables remote media because published posts may contain CDN assets and pasted embeds.

Remote-media blocking is also applied to media that loads outside the rehype tree. Mermaid diagrams and embed components receive `MarkdownMediaOriginsContext`, so they can apply the same origin decision. A blocked image is moved to a private `data-blocked-src` marker and rendered as a notice; content cannot author that marker itself.

The sanitizer additionally:

- Allows `record://` only for `href` values through `recordAwareUrlTransform`.
- Removes JavaScript and data URL schemes from URL-bearing attributes.
- Restricts form attributes and SVG elements to audited subsets.
- Removes CSS declarations that can position content over application chrome.
- Drops scripts, styles, objects, embeds, applets, metadata, and other unsafe elements.
- Preserves selected authored markup, including tables, inline SVG, legacy text tags, and audited inline styles, without permitting external resource sinks.

## Standard Rendering Behavior

`buildBaseComponents` is the visual and behavioral source of truth for normal Markdown nodes.

### Headings and Anchors

Heading IDs are computed once from processed source text in `buildHeadingIdMap`. The map is keyed by source line, and heading renderers perform pure lookups through context. This avoids duplicate IDs when memoized streaming blocks and React Strict Mode render independently.

Backend-provided IDs for top-level sections are preferred, then deduplicated. Otherwise, headings use the shared slug algorithm, with deterministic `section-N` and `heading-N` fallbacks for symbol-only headings. Explicit authored `id` attributes remain authoritative.

Same-page links resolve through the shared hash-navigation helpers so headings land below the sticky hub header. Documentation links can be resolved asynchronously through the configured callback. The rich composition implements that callback with a `POST` request to `/api/docs/resolve-link`, sending the link, current path, and source identifier.

### Links

Links are classified into broken, internal-documentation, in-page, and ordinary external links:

- Broken links render as non-interactive text with a `[BROKEN]` marker.
- Internal documentation links use the caller's navigation callback and may expand folders when the resolver reports `folder-no-readme`.
- Hash links use same-page navigation when a matching target exists.
- External links open in a new tab and receive safe `rel` values.
- Authored `nofollow`, `sponsored`, and `ugc` values are preserved according to the normalized link policy.

### Content Elements

The base component map provides:

- Styled headings and paragraphs using configurable text-size presets.
- Syntax-highlighted fenced code and compact inline code.
- Mermaid diagrams for `mermaid` fences.
- Accent-bordered block quotes.
- Authenticated application images with a 400-pixel inline cap.
- Ordered and unordered lists, including preservation of ordered-list `start` values for streamed continuations.
- Scrollable, bordered tables with corrected rounded clipping and cell borders.
- Design-token horizontal rules.

## Rich Content Composition

`RichMarkdownRenderer` wraps the engine in `RichMarkdownRuntimeProvider`. It supplies proxy and scraper URLs, image transformation, shortcode processing, article typography, authored raw HTML tags, remote media, and link resolution.

```mermaid
flowchart TD
    Article["Authored Article"] --> Runtime["Rich Markdown Runtime"]
    Runtime --> Process["Process Shortcodes"]
    Process --> RichEngine["Markdown Engine"]
    RichEngine --> FenceOverrides["Embed Fence Overrides"]
    RichEngine --> DivOverrides["Shortcode Div Overrides"]
    RichEngine --> MediaOverrides["Image, Iframe, and Video Overrides"]
    FenceOverrides --> Embed["Video, Social, Figma, OG, or Claude Embed"]
    DivOverrides --> Embed
    MediaOverrides --> Embed
    Embed --> ArticleOutput["Article Output"]
```

Rich fence languages include `youtube-embed`, `reddit-embed`, `tweet-embed`, `link-preview`, `figma-embed`, and `linkedin-embed`. Shortcode-expanded `div` elements use validated `data-*` payloads before an embed is created. Missing or malformed payloads fall through to ordinary content or an explicit unavailable state rather than passing `undefined` to an embed.

Raw YouTube iframes are converted to the same click-to-play video facade as YouTube fences. Other iframes are lazy-loaded after source validation. Raw video elements are routed through the shared video component so file playback and HLS behavior remain consistent.

## Streaming Rendering

Streaming is opt-in for the actively receiving message. The splitter cuts only at blank-line boundaries it can prove are block boundaries. It does not split inside fences, indented continuations, loose lists, multi-paragraph block quotes, or an unbalanced raw HTML container.

```mermaid
flowchart TD
    Delta["Incoming Markdown Delta"] --> Complete["Complete Open Fence Tail"]
    Complete --> Split["Split at Proven Atomic Boundaries"]
    Split --> Stable["Memoize Completed Safe Blocks"]
    Split --> Tail["Reparse Live Tail"]
    Stable --> HeadingOffset["Apply Document Line Offset"]
    Tail --> HeadingOffset
    HeadingOffset --> Live["Polite Aria-Live Output"]
    Live --> Settled{"Stream Complete?"}
    Settled -->|"No"| Delta
    Settled -->|"Yes"| Whole["Authoritative Whole-Document Parse"]
```

Each block records its original starting line so its unit-relative HAST positions can query the document-wide heading map. The final unit is never memoized. Blocks containing reference definitions, reference uses, or footnotes are also non-memoizable because those constructs can resolve across block boundaries.

The splitter tracks raw HTML depth and dangling multiline tags. A bounded latch prevents one malformed tag from disabling block splitting for the entire response. Beyond the limit, blocks remain non-memoizable and the completed whole-document parse restores the authoritative structure.

`completeStreamingTail` uses the shared fence tracker and closes only an actually open fenced block, using the original marker character and length. It does not auto-close emphasis or links because doing so could change ordinary prose into a different document.

## Markdown Editor

`MarkdownEditor` is a client-only editing component backed by a dynamically imported `@uiw/react-md-editor`. Server rendering is disabled for the vendor editor, and a height-preserving skeleton prevents surrounding forms from shifting while the editor loads.

```mermaid
sequenceDiagram
    participant User as "User"
    participant Editor as "Markdown Editor"
    participant LinkCmd as "Link Command"
    participant Upload as "Upload Handler"
    participant Preview as "Live Preview"

    User->>Editor: Type or paste Markdown
    Editor->>Preview: Render source
    User->>LinkCmd: Choose link or press Ctrl/Cmd+L
    LinkCmd->>User: Show text, URL, and rel dialog
    User->>LinkCmd: Save or remove link
    LinkCmd->>Editor: Replace selection as one undoable edit
    User->>Editor: Choose or paste a file
    Editor->>Upload: "Upload file"
    Upload-->>Editor: "Return public URL"
    Editor->>Editor: "Insert image or file Markdown"
```

### Editor Features

- `value` and `onChange` provide controlled Markdown state.
- `height` and `minHeight` control the resizable editor frame.
- `renderPreview` can replace the vendor preview with application content.
- `onUploadFile` enables the toolbar upload command and image paste handling.
- Image uploads become `![filename](url)`; other accepted files become `[filename](url)`.
- `onFileUploaded` reports successful insertions.
- Upload failures remain in the editor status area and do not reject the event handler.
- The custom link command finds Markdown or HTML links at the caret, edits them through the vendor text API, and preserves undo semantics.
- Dynamic CSS aligns the vendor editor with OpenFrame colors, typography, borders, focus state, toolbar controls, preview surfaces, and resize affordances.
- Dragging the resize handle can auto-scroll the nearest scrollable parent near its bottom edge.

## Loading and Skeleton States

The engine renders a structural skeleton when its loading scope is active with empty content or when `loading` is set. Callers can describe a title, section count, and responsive line counts. The skeleton uses the same renderer frame, heading classes, paragraph spacing, and text-size configuration as loaded content, reducing layout shift.

The editor uses a separate field skeleton because its loading state represents one form field rather than a complete Markdown document. Both the dynamically imported editor and a `Suspense` host use the configured editor height.

## Performance and Stability Invariants

Several implementation decisions are load-bearing:

- `MarkdownEngine` is memoized, avoiding a complete React Markdown reparse when stable props are reused.
- Completed streaming blocks are independently memoized; only the live tail normally reparses per token.
- `NO_BROKEN_LINKS` is a module-level stable array so a default prop does not invalidate component memoization.
- Heading maps retain object identity when heading assignments did not change.
- Syntax highlighting is loaded only for content containing code.
- Sanitization masking is length-preserving so source offsets remain valid.
- Sanitizer tree scrubbing uses copy-on-write and preserves untouched node identity.
- Container scans use bounded recursion and windowed edits to avoid stack overflow and repeated whole-document rebuilding.
- Hook-free standard leaf renderers can be called by rich overrides without violating the Rules of Hooks.
- Caller component overrides are spread last, allowing chat cards and rich embeds to take precedence intentionally.

## Extension Guidelines

Extend the engine rather than creating a second Markdown pipeline.

- Use `componentOverrides` for surface-specific rendering.
- Use `additionalRemarkPlugins` for additional syntax.
- Use `preprocessContent` for source transformations such as shortcode expansion.
- Use `extraAllowedHtmlTags` only for a composition with an explicit content-trust model.
- Preserve the coupled pre-pass and sanitizer allowlist when adding HTML support.
- Preserve document-wide heading ID derivation and line offsets for streaming.
- Keep remote media disabled for untrusted content unless the composition owns the trust boundary.
- Route new video or social behavior through the rich override layer so chat bundles do not receive embed code unnecessarily.
- Keep standard leaf renderers hook-free if rich compositions delegate to them as plain functions.

## Source Files

The implementation is distributed across the following verified source files:

- [`Markdown Editor`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown-editor.tsx)
- [`Markdown Link Command`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown-link-command.tsx)
- [`Base Components`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/base-components.tsx)
- [`Markdown Engine`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/engine.tsx)
- [`External Media Notice`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/external-media-notice.tsx)
- [`Heading IDs`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/heading-ids.ts)
- [`Rich Embed Overrides`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/rich/embed-overrides.tsx)
- [`Rich Markdown Renderer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/rich/rich-markdown-renderer.tsx)
- [`Sanitization`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/sanitize.ts)
- [`Simple Markdown Renderer`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/simple-markdown-renderer.tsx)
- [`Streaming`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/streaming.ts)
