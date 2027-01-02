# Ui Markdown

The Ui Markdown module is the frontend's unified Markdown authoring and rendering system. It provides a themed Markdown editor, link editing, safe Markdown parsing, standard document components, rich media embeds, heading anchors, loading skeletons, and performance-aware streaming rendering.

The module is implemented in the OpenFrame Frontend Core package. Its primary design constraint is that every Markdown surface should use one parsing and sanitization pipeline instead of maintaining separate behavior for chat, documentation, knowledge-base articles, releases, legal content, and previews.

## Purpose And Scope

Ui Markdown serves two complementary workloads:

- **Authoring:** `MarkdownEditor` provides a client-only editor with live, edit-only, and preview-only modes, toolbar commands, file uploads, paste-to-upload image handling, resize support, theme integration, and a shared link dialog.
- **Rendering:** `MarkdownEngine` parses and renders Markdown through one ordered unified pipeline. `SimpleMarkdownRenderer` exposes the restricted chat-safe composition, while `RichMarkdownRenderer` adds authored-content features such as embeds, shortcodes, remote media, and internal documentation-link resolution.

The module also owns the security boundary for raw HTML and media URLs. Unknown HTML is escaped before parsing, allowed HTML is sanitized, unsafe elements and attributes are removed, and remote media is blocked by default for untrusted content.

## Module Architecture

```mermaid
flowchart TD
    Consumers["Chat, Docs, Knowledge Base, Releases"] --> Simple["Simple Markdown Renderer"]
    Consumers --> Rich["Rich Markdown Renderer"]
    Authoring["Content Authoring"] --> Editor["Markdown Editor"]
    Editor --> LinkCommand["Markdown Link Command"]
    Simple --> Engine["Markdown Engine"]
    Rich --> Runtime["Rich Markdown Runtime"]
    Runtime --> Engine
    Engine --> Preprocess["Preprocess And Streaming Completion"]
    Preprocess --> Sanitize["Raw HTML And Media Sanitization"]
    Sanitize --> Parse["remark And rehype Pipeline"]
    Parse --> Components["Standard Components"]
    Rich --> Embeds["Rich Embed Overrides"]
    Embeds --> Components
    Components --> Output["Themed Markdown UI"]
```

## Core Components

| Component | Responsibility | Source |
|---|---|---|
| `MarkdownEditor` | Client-only Markdown authoring, toolbar integration, upload handling, resizing, and preview configuration | [`markdown-editor.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown-editor.tsx) |
| `MarkdownLinkDialog` and `useMarkdownLinkCommand` | Add, edit, remove, and classify Markdown links while preserving editor undo behavior | [`markdown-link-command.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown-link-command.tsx) |
| `StandardLeafRenderers` | Shared renderers for code, Mermaid, blockquotes, and pass-through `div` elements | [`base-components.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/base-components.tsx) |
| `MarkdownEngine` | Single parsing, sanitization, URL transformation, component, heading, loading, and streaming pipeline | [`engine.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/engine.tsx) |
| `ExternalMediaNotice` | Visible replacement for blocked external images, videos, and diagrams | [`external-media-notice.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/external-media-notice.tsx) |
| `HeadingSection` and heading-ID helpers | Stable, deduplicated heading IDs shared with section extraction and deep-link navigation | [`heading-ids.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/heading-ids.ts) |
| `BuildRichEmbedOverridesOptions` | Rich-content overrides for video, social, Figma, Claude, iframe, raw video, and link-preview content | [`rich/embed-overrides.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/rich/embed-overrides.tsx) |
| `RichMarkdownRenderer` | Authored-content composition over the unified engine | [`rich/rich-markdown-renderer.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/rich/rich-markdown-renderer.tsx) |
| `MarkdownEngineProps` | Public contract for content, links, plugins, sanitization, media, skeletons, and streaming | [`engine.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/engine.tsx) |
| `SimpleMarkdownRenderer` | Chat-safe, type-narrowed alias of the memoized engine | [`simple-markdown-renderer.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/simple-markdown-renderer.tsx) |
| `ScanState` and `StreamingBlock` | Fence-aware streaming state and atomic Markdown block metadata | [`streaming.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/streaming.ts) |
| Sanitization option and range types | Contracts for the coupled HTML allowlist, raw-HTML ranges, masking, and unsafe-content stripping | [`sanitize.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/ui/markdown/sanitize.ts) |

## Rendering Compositions

### Simple Markdown Renderer

`SimpleMarkdownRenderer` is the chat and generally untrusted-content composition. It exposes the engine's rendering, link, plugin, text-size, loading, and streaming options while deliberately hiding `extraAllowedHtmlTags` and `allowRemoteMedia`.

This restriction prevents chat consumers from widening the sanitizer or enabling arbitrary third-party media. It is an alias of the already memoized `MarkdownEngine`, not an additional wrapper, so it does not add another React fiber or shallow comparison.

The default behavior includes:

- GitHub-Flavored Markdown through `remarkGfm`.
- Soft line breaks through `remarkBreaks`.
- Record-aware links through the module's URL transform.
- Standard headings, paragraphs, links, lists, tables, horizontal rules, code blocks, inline code, blockquotes, images, and Mermaid diagrams.
- Broken-link indicators supplied by the caller.
- Optional internal-link callbacks without enabling rich-content features.
- Safe media behavior that blocks third-party media and renders an explanatory notice.

### Rich Markdown Renderer

`RichMarkdownRenderer` is the authored-content composition for documentation, blog posts, and other trusted publishing surfaces. It owns the features that should not be available to the chat-safe composition:

- Shortcode preprocessing.
- The article text-size preset.
- Rich embed component overrides.
- The rich raw-HTML tag set: `video`, `source`, and `iframe`.
- Remote media loading for authored content.
- Fetch-based internal-link resolution through the configured endpoint.
- Runtime configuration for Reddit, Twitter, Open Graph, and image transformation services.

The renderer validates the response from the internal-link endpoint before using it. Malformed or unexpected response bodies degrade to an unsuccessful resolution rather than being trusted as navigation data.

## Markdown Engine Pipeline

The engine applies transformations in a deliberate order:

```mermaid
flowchart LR
    Source["Markdown Source"] --> Preprocess["Composition Preprocessing"]
    Preprocess --> Complete["Complete Streaming Fence Tail"]
    Complete --> Escape["Escape Unknown HTML Tags"]
    Escape --> Remark["remarkGfm, remarkBreaks, Additional Plugins"]
    Remark --> Raw["Parse Raw HTML"]
    Raw --> Allowlist["Apply Sanitization Schema"]
    Allowlist --> Strip["Strip Unsafe Elements, Attributes, And Media"]
    Strip --> FenceLabel["Label Bare Code Fences"]
    FenceLabel --> Highlight["Load Highlighting When Needed"]
    Highlight --> Urls["Transform URLs"]
    Urls --> Render["Render Standard And Caller Components"]
```

### Preprocessing

A composition may provide `preprocessContent`. Rich rendering uses this seam for shortcode expansion. When streaming is enabled, `completeStreamingTail` runs before the unknown-tag escape pass so an unterminated fenced block is closed temporarily without changing the source semantics of already-emitted content.

### Markdown Parsing

The built-in remark plugins are `remarkGfm`, `remarkBreaks`, and the record-link plugin. Consumers can append additional remark plugins. The engine then uses `rehypeRaw`, the generated sanitization schema, the custom unsafe-content stripper, bare-fence labeling, and lazily loaded syntax highlighting.

Syntax highlighting is requested only when the content contains a code block or inline HTML code. If the highlight chunk fails to load, code remains readable and unhighlighted rather than preventing the document from rendering.

### Component Composition

`buildBaseComponents` supplies the standard component map. `componentOverrides` is spread last, allowing rich content and chat-specific features to replace only the elements they own. The rich embed layer delegates ordinary code, blockquote, and `div` behavior back to the standard leaf renderers so shared presentation does not drift between compositions.

## Standard Markdown Presentation

The standard component map provides the following behavior:

- **Headings:** stable IDs, explicit authored IDs when permitted, deduplicated fallback slugs, optional H1-to-H2 demotion, and theme typography classes.
- **Links:** broken-link badges, internal documentation navigation, same-page hash navigation with the sticky-header offset, and record-link protocol support.
- **Images:** authenticated image resolution, a 400 by 400 pixel display cap, loading-scope placeholders, and empty-source suppression.
- **Lists:** ordered-list `start` preservation so streamed or split list fragments retain their original numbering.
- **Tables:** bordered responsive frames, horizontal scrolling, minimum cell widths on narrow screens, and rounded overflow handling.
- **Code:** language-labeled fenced blocks, monospace inline code, and Mermaid diagrams for `mermaid` fences.
- **Blockquotes:** accent borders, surface backgrounds, and secondary text styling.

## Heading IDs And Deep Links

Heading IDs are computed once from the processed source into a line-to-ID map. Heading renderers then perform pure lookups using the HAST source line and a streaming line offset.

This design avoids render-order counters, which would be unstable under React Strict Mode and memoized streaming blocks. It also preserves parity with the shared heading scanner and section extractor. Backend-provided IDs win for matching H1 and H2 sections, but they still pass through the same deduplication process so repeated titles cannot create duplicate DOM IDs.

Explicit authored anchors survive when the sanitization schema permits an `id` attribute. In-page links resolve through the same-page hash helper so emoji-heavy or otherwise normalized heading slugs still reach the correct heading below the sticky header.

## Sanitization And Security

Sanitization is a layered defense rather than a single parser option.

### Coupled Allowlist

The text pre-pass and the rehype sanitization schema derive from one effective tag list. This prevents the pre-pass from escaping tags that the sanitizer would keep and prevents it from allowing tags the sanitizer would later drop. Rich-only tags are added through `extraAllowedHtmlTags`.

The pre-pass also handles unclosed raw-text and RCDATA tags such as `textarea`, `iframe`, and `title`. These tags can swallow the rest of the document before a sanitizer gets a chance to inspect it, so an unclosed opener is escaped even when the tag is otherwise allowlisted.

### Unsafe HTML And Attributes

The sanitizer and defense-in-depth pass remove or restrict:

- Scripts, stylesheets, objects, embeds, applets, base tags, metadata, and related unsafe elements.
- Event-handler attributes.
- `javascript:` and `data:` URL schemes.
- `iframe` `srcdoc` content.
- Unsafe media candidates in `srcset`.
- CSS positioning declarations that could lift untrusted content over application chrome.
- CSS and SVG resource references that could trigger unexpected external loads.
- Untrusted utility classes when media is restricted.
- Dangerous form attributes that could create cross-origin credential-submission surfaces.

The sanitizer preserves audited authored-content markup where possible, including selected legacy tags, inline SVG shapes, table styling, and safe presentation attributes. SVG external-reference attributes remain intentionally restricted.

### External Media Policy

When `allowRemoteMedia` is disabled, media is limited to application origins. A blocked image is not requested and is converted into an `ExternalMediaNotice` that identifies the host when available. This avoids leaking the fact that a reader opened untrusted content to a third-party media host.

Rich authored content enables remote media because published posts can intentionally use CDN images and embeds. Chat-safe rendering keeps the restriction enabled.

## Rich Embeds

Rich embed overrides recognize both fenced embed syntaxes and shortcode-expanded `div` elements.

| Input form | Rendered component |
|---|---|
| `youtube-embed` fence or YouTube shortcode | Shared video component |
| `reddit-embed` fence or shortcode | Reddit embed client |
| `tweet-embed` fence or shortcode | Twitter embed client |
| `linkedin-embed` fence or shortcode | LinkedIn embed client |
| `link-preview` fence or shortcode | Open Graph link preview |
| `figma-embed` fence or shortcode | Figma embed |
| Claude shortcode | Claude artifact or design embed |
| YouTube iframe | Shared click-to-play video component |
| Other iframe | Lazy-loaded iframe after sanitization |
| Raw video element | Shared video component with poster support |
| Authored image | Rich Markdown image with runtime source transformation |

Payload attributes are checked before an embed is created. Missing or malformed payloads fall back to plain content or an explicit unavailable state rather than passing undefined URLs to an embed component.

## Editor Architecture

`MarkdownEditor` loads `@uiw/react-md-editor` dynamically with server-side rendering disabled. While the editor chunk is loading, a height-matched field skeleton prevents surrounding form layout from shifting.

The editor supports:

- `live`, `edit`, and `preview` display modes.
- Configurable height and minimum height.
- Disabled state, placeholder, and accessible text-area labeling.
- Optional custom preview rendering.
- Lazy loading of vendor toolbar commands.
- A shared link command that replaces the vendor's default link behavior.
- Optional file upload toolbar action.
- Image paste uploads when an upload handler is supplied.
- Markdown image syntax for uploaded images and Markdown link syntax for other files.
- Progress and failure messaging without rejected upload promises escaping the component.
- A resize handle with edge-triggered scrolling for editors inside scrollable containers.
- Runtime CSS injection that aligns vendor editor surfaces with the application theme and prevents vendor variable collisions.

The editor treats an upload handler as the capability boundary. If no handler is passed, the upload input and toolbar action are omitted.

## Link Editing Flow

The shared link command is available from the toolbar and the Ctrl/Cmd+L shortcut.

```mermaid
sequenceDiagram
    participant User
    participant Editor
    participant Command
    participant Dialog
    participant TextApi

    User->>Editor: Select text or place caret
    User->>Command: Click link or press Ctrl/Cmd+L
    Command->>TextApi: Find Markdown or HTML link at selection
    Command->>Dialog: Open with text, URL, and rel fields
    User->>Dialog: Submit Follow, Nofollow, Sponsored, or UGC
    Dialog->>TextApi: Replace selected range as one edit
    TextApi-->>Editor: Update value and preserve undo history
```

The dialog distinguishes new links from existing links. Existing links can be removed, and all replacements use the editor's own text API so undo restores the previous range as one operation. A non-Follow choice writes the corresponding `rel` value; Follow writes a normal link.

## Streaming Rendering

When `streaming` is enabled, the engine splits content into units only at boundaries it can prove are safe. Fenced code, raw HTML containers, indented continuations, list and blockquote continuations, reference definitions, and footnotes prevent memoization when their structure could resolve later.

Completed atomic blocks are memoized, while the trailing block remains live. Each block receives its document-wide starting line so heading lookups still use the global ID map. The final completed render discards the streaming block plan and parses the entire document once, allowing late reference definitions, footnotes, list numbering, and other cross-block constructs to settle authoritatively.

The splitter and fence-tail completer share `ScanState` and the server-safe fence tracker. Unterminated fenced blocks are temporarily closed with the same delimiter character and length. Inline emphasis and links are not auto-closed because doing so could incorrectly reinterpret ordinary prose.

## Loading States

The engine can render a Markdown-shaped skeleton instead of an empty generic loader. Callers may specify:

- A number of sections.
- Responsive line counts for an unsectioned paragraph.
- A title row for documents with their own H1.
- Loading state independent of whether content is currently empty.

The skeleton uses the same heading and paragraph typography classes as the loaded body, which keeps layout and visual hierarchy stable during loading.

## Public Prop Groups

### Content And Layout

`content`, `className`, `textSize`, `demoteMarkdownH1ToH2`, and the skeleton options control source content, wrapper styling, typography, heading hierarchy, and loading layout.

### Navigation And Links

`sectionIds`, `brokenLinks`, `currentPath`, `onInternalLinkClick`, and `onResolveLink` connect rendered Markdown to backend section metadata and application navigation.

### Extensibility

`preprocessContent`, `componentOverrides`, `additionalRemarkPlugins`, and `extraAllowedHtmlTags` provide controlled composition seams. Rich rendering owns these seams so callers cannot accidentally bypass its runtime assumptions.

### Media And Trust

`allowRemoteMedia` controls third-party media loading. `MarkdownMediaOriginsContext` provides the origin decision to renderers that load media outside the rehype tree, such as Mermaid diagrams.

### Streaming

`streaming` enables atomic block splitting, fence completion, aria-live announcements, and completed-block memoization. The caller must switch it off after the stream completes so the engine performs the authoritative whole-document parse.

## Extension Guidelines

1. Extend `MarkdownEngine` through its documented seams rather than creating another Markdown parser.
2. Keep the sanitizer's pre-pass allowlist and rehype schema coupled.
3. Treat remote media as a trust decision, not merely a rendering preference.
4. Add rich embeds in `rich/embed-overrides.tsx` so chat bundles do not import unnecessary embed code.
5. Preserve `start` on ordered lists and document-wide line offsets when changing streaming behavior.
6. Keep standard leaf renderers hook-free because rich overrides call them as plain functions.
7. Use the shared heading-ID utilities so rendered anchors and extracted sections remain consistent.
8. Preserve the editor's dynamic loading and height-matched skeleton behavior to avoid server-rendering and layout-shift regressions.

## Related Module Context

Ui Markdown is part of the `frontend-core` library artifact. It consumes shared frontend utilities, loading primitives, image and embed shims, theme hooks, media-origin helpers, Markdown link utilities, and video/embed components from that package. The module tree also places it alongside chat components, documentation and help-center components, and general UI components, which are the primary consumers of its simple and rich compositions.
