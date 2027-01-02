# Embeds

The Embeds module provides reusable React and TypeScript building blocks for displaying external documents, media, downloadable files, and rich link previews throughout OpenFrame frontend surfaces. It belongs to the `@flamingo-stack/openframe-frontend-core` library and is designed to work in article content, documentation pages, data-room viewers, and other host applications.

The module separates shared presentation and lifecycle behavior from provider-specific adapters. `EmbedViewerFrame` standardizes document viewers, `EmbedIframe` owns iframe loading and cleanup, `EmbedContainer` standardizes social-card sizing, and the provider components translate source URLs into embeddable views. `OGLinkPreview`, `FileDownloadCard`, and `RichMarkdownRuntime` cover non-iframe content and runtime configuration.

## Module Scope

The Embeds module contains the following public component contracts:

| Component or Type | Responsibility |
| --- | --- |
| `EmbedContainerProps` | Props for a bounded, styled container used by social and link embeds. |
| `EmbedIframeProps` | Props for the lifecycle-safe iframe wrapper and its loading state. |
| `EmbedViewerFrameProps` | Props for the shared viewer header, actions, body, empty state, and fullscreen behavior. |
| `FigmaEmbedProps` | Configuration for Figma files, prototypes, boards, and Slides decks. |
| `GoogleSheetsViewerProps` | Configuration for a Google Sheets document viewer. |
| `PdfViewerProps` | Configuration for an inline PDF viewer and its preview/download actions. |
| `ClaudeEmbedProps` | Configuration for Claude artifacts and designs, including mirror resolution. |
| `FileDownloadCardProps` | Metadata and download action for a generic file document. |
| `OGData` | Metadata shape returned by an Open Graph scrape endpoint. |
| `OGLinkPreviewProps` | Configuration for scraped, curated, compact, default, and tile link previews. |
| `RichMarkdownRuntime` | Proxy and image-transformation configuration shared by rich Markdown satellites. |

## Architecture Overview

The module has two related rendering paths. Document viewers use a shared shell around an iframe. Link and file content use card-oriented renderers. Runtime configuration is supplied independently so Markdown satellites can resolve host-specific proxy endpoints without depending on chat runtime state.

```mermaid
flowchart TD
    Host["OpenFrame Host"] --> Markdown["Rich Markdown Renderer"]
    Host --> Documents["Document Viewers"]
    Host --> Social["Social And Link Embeds"]

    Markdown --> Runtime["Rich Markdown Runtime Provider"]
    Runtime --> OG["OG Link Preview"]
    Runtime --> Proxies["Reddit And Twitter Proxy Consumers"]

    Documents --> Figma["Figma Embed"]
    Documents --> Sheets["Google Sheets Viewer"]
    Documents --> PDF["PDF Viewer"]
    Documents --> Claude["Claude Embed"]

    Figma --> Frame["Embed Viewer Frame"]
    Sheets --> Frame
    PDF --> Frame
    Claude --> Frame
    Frame --> Iframe["Embed Iframe"]
    Iframe --> Loading["Unified Loading Skeleton"]

    Social --> Container["Embed Container"]
    Social --> OG
    Documents --> File["File Download Card"]
```

## Shared Viewer Pipeline

`EmbedViewerFrame` is the central composition point for Figma, Google Sheets, PDF, and Claude. The caller supplies the icon, title, source, actions, and provider-specific iframe policy. The frame owns the common header, responsive action layout, loading form, empty body, and optional fullscreen control.

```mermaid
sequenceDiagram
    participant Caller as "Viewer Component"
    participant Frame as "Embed Viewer Frame"
    participant Iframe as "Embed Iframe"
    participant Remote as "Remote Document"

    Caller->>Frame: Provide title, actions, source, and policy
    Frame->>Frame: Resolve loading scope and viewer state
    alt Source is available
        Frame->>Iframe: Mount source with title and iframe options
        Iframe->>Iframe: Show skeleton until load event
        Iframe->>Remote: Request embedded document
        Remote-->>Iframe: Render document
        Iframe->>Frame: Mark matching source loaded
    else Source is resolving
        Frame-->>Caller: Show body loading skeleton
    else Source is unavailable
        Frame-->>Caller: Show provider empty state
    end
```

### Loading And Resolution States

The viewer pipeline distinguishes three states:

1. **Loading** means the document itself is being read. The frame replaces the title with a text skeleton and replaces the action buttons with button skeletons. A surrounding loading scope has the same effect as the explicit `loading` prop.
2. **Resolving** means the title is known but the iframe source is still being discovered. Claude uses this state while probing for a self-hosted mirror, so the header remains meaningful while only the body shows the iframe skeleton.
3. **Empty** means no source is available after resolution. The frame keeps the header and renders a fixed-height empty body when appropriate. Google Sheets and PDF retain their historical standalone empty state when no URL is provided and the component is not loading.

## Iframe Lifecycle And Security

`EmbedIframe` is deliberately small but owns important lifecycle behavior:

- It keys the iframe by `src`, forcing a complete remount when a viewer changes source.
- It tracks the loaded source rather than using a general loaded flag, preventing the previous document from appearing under a new source.
- It renders a `UnifiedSkeleton` until the matching iframe load event fires.
- It changes the iframe source to `about:blank` during cleanup when possible, releasing the embedded document. Cross-origin cleanup failures are ignored safely.
- It defaults the frame height to `calc(100vh - 250px)` and accepts a CSS height override.
- It forwards `allow`, `referrerPolicy`, `loading`, `allowFullScreen`, and an optional `sandbox` policy.

Provider trust determines the sandbox policy. Figma and Google Sheets are treated as trusted first-party vendor frames and do not pass a sandbox. Claude content can be user-authored, so `ClaudeEmbed` passes a sandbox without `allow-top-navigation`. A mirrored Claude artifact uses an even narrower policy than the cross-origin Claude embed because the mirror is served by the host origin.

## Shared Viewer Shell

`EmbedViewerFrame` exposes the following behavior:

- Header icon and title with either the default heading style or the compact Figma style.
- Caller-owned actions rendered without changing their state ownership. This allows Figma Slides to retain its present/browse state in `FigmaEmbed`.
- Responsive action layout that stacks on small screens and becomes an inline row at the content breakpoint.
- Fullscreen support through `FullscreenSwitchController`. The entire frame, including its header, enters fullscreen so the exit control remains available. Browser fullscreen events, Escape, and fallback behavior are centralized by the controller.
- Loading action placeholders controlled by `loadingActionCount`; PDF uses two placeholders because it has Preview and Download actions.
- A consistent empty-state body with provider icon, message, border, and optional fixed height.

## Provider Viewers

### Figma Embed

`FigmaEmbed` accepts Figma design, file, prototype, board, Slides, deck, and already-resolved embed URLs. It uses the URL converter utilities to derive both the iframe source and a safe original Figma URL for the Open in Figma action.

For Slides URLs, it maintains a local `present` or `browse` state. Present mode uses Figma's deck viewer, while browse mode uses the thumbnail-oriented viewer. Switching modes recomputes the source, and `EmbedIframe` remounts because its key changes. The component opts into clipboard and fullscreen capabilities and can be rendered lazily, eagerly, or inside an explicit loading state.

### Google Sheets Viewer

`GoogleSheetsViewer` converts the supplied external URL into Google's embed URL and separately derives the original URL for its Open in Google Sheets action. The display title defaults to Google Sheet and can be replaced with `fileName`.

When no external URL exists outside a loading state, it renders a standalone Google Sheets empty state without mounting the shared header. Otherwise, it delegates to `EmbedViewerFrame` and inherits the shared iframe loading behavior.

### PDF Viewer

`PdfViewer` renders a PDF through the shared viewer shell and exposes Preview and Download actions. Each action can either use the source URL directly or invoke a caller-provided callback. The default display title is PDF Document.

The component supplies `loadingActionCount` as two so the loading header reserves space for both actions. When no source exists and the component is not loading, it preserves the standalone PDF file not available state.

### Claude Embed

`ClaudeEmbed` supports Claude artifact and design links. Its heading defaults to Claude Artifact or Claude Design, and callers can provide an author-supplied title.

The source selection order is:

1. A self-hosted mirror discovered by `useClaudeMirrorSrc`.
2. The Claude `/embed` URL produced by `toClaudeEmbedUrl`.
3. No source, which produces the shared empty state.

While mirror discovery is probing, the component suppresses the Claude fallback and asks `EmbedViewerFrame` to render its resolving skeleton. It always links the Open in Claude action to the original user-provided URL. The iframe allows clipboard access and fullscreen, but the sandbox prevents top-level navigation for user-authored artifact content.

## Layout Containers

`EmbedContainer` provides a shared card surface with centered layout, rounded corners, border, hover treatment, and a maximum width chosen by embed type. `EMBED_SIZES` defines the supported sizes:

| Size Key | Maximum Width | Intended Content |
| --- | --- | --- |
| `youtube` | `max-w-3xl` | Wide video content. |
| `twitter` | `max-w-md` | Narrow, mobile-oriented posts. |
| `reddit` | `max-w-xl` | Medium-width discussion threads. |
| `linkedin` | `max-w-lg` | Mobile-oriented LinkedIn posts. |
| `linkPreview` | `max-w-lg` | Balanced link-preview cards. |

The platform helpers add vertical spacing and delegate all surface styling to `EmbedContainer`. They do not fetch or interpret provider data.

## Open Graph Link Preview

`OGLinkPreview` is a resilient card renderer for external URLs. It supports three variants:

- **Default**: a vertical card with an aspect-video image area, title, description, source, favicon or publication logo, and optional metadata.
- **Compact**: a roughly 120-pixel horizontal card for in-document placements. It degrades to a favicon-and-text row when no image is available.
- **Tile**: a text-first press tile built entirely from props. It renders no scrape and no image, making it suitable for uniform press walls.

### Scrape And Fallback Flow

```mermaid
flowchart TD
    Start["Receive URL And Props"] --> Validate{{"Valid External URL?"}}
    Validate -->|"No"| Skeleton["Render Loading Geometry"]
    Validate -->|"Local Or Private Host"| Plain["Render Plain External Link"]
    Validate -->|"Tile Variant"| Tile["Render Curated Text Tile"]
    Validate -->|"Yes"| Fetch["Fetch OG Endpoint"]
    Fetch --> Result{{"Scrape Succeeds?"}}
    Result -->|"No"| Curated["Build Props-Based Fallback"]
    Result -->|"Yes"| Data["Normalize OG Data"]
    Data --> Precedence["Resolve Curated, OG, Original, Placeholder Image"]
    Curated --> Precedence
    Precedence --> Image{{"Image Loads?"}}
    Image -->|"No"| Next["Retire Failed Candidate"]
    Next --> Precedence
    Image -->|"Yes"| Card["Render Default Or Compact Card"]
```

The component validates malformed URLs and local or private-looking hosts before making a network request. Valid non-tile URLs are fetched from `apiBaseUrl` plus `ogEndpointPath`; the default endpoint is `/api/og-scraper`. A cancellation guard prevents an older request from painting data after the URL changes.

Metadata is normalized at the route boundary. Curated values win over scraped values for title, description, publication name, logo, and image. Image candidates are attempted in this order:

1. `curatedImage`
2. Scraped `image`
3. Scraped `originalImage`
4. A runtime-generated placeholder when enabled

Failed image URLs are retired from the candidate set, allowing the next candidate to render without duplicating precedence logic. The resolved image is also passed to `useImageEdgeColor` to derive a letterbox background color.

If scraping fails, the preview remains a usable link card rather than crashing the surrounding article. `OGLinkErrorBoundary` provides an additional component-level fallback for render failures and logs the error with `console.warn`.

## File Download Card

`FileDownloadCard` is the default visual representation for a generic file document. It shows a file icon, filename, MIME type, formatted size, and an optional Download File button. The button is omitted when `fileUrl` is absent, while the metadata remains visible.

The loading state uses the same outer and inner card geometry as the loaded state. It replaces text with line skeletons and the action with an interactive button skeleton. An ambient loading scope and the explicit `loading` prop are equivalent.

## Rich Markdown Runtime

`RichMarkdownRuntime` is a small context boundary for rich Markdown satellites. It is intentionally independent from chat runtime state because documentation, blog, legal, data-room, and knowledge-base pages may render Markdown without mounting chat providers.

The runtime carries four host-controlled values:

| Value | Purpose | Default |
| --- | --- | --- |
| `redditProxyUrl` | Proxy endpoint for Reddit embeds. | `/api/blog/reddit-proxy` |
| `twitterProxyUrl` | Proxy endpoint for Twitter embeds. | `/api/blog/twitter-proxy` |
| `ogScraperUrl` | Open Graph scraping endpoint. | `/api/og-scraper` |
| `transformImageSrc` | Optional image URL transformation function. | Identity behavior returning `null`. |

`RichMarkdownRuntimeProvider` fills missing props from the provider above it and only falls back to defaults when no outer value exists. Its memoized value prevents unrelated parent updates from re-rendering satellite consumers. `useRichMarkdownRuntime` returns the ambient configuration and is safe to call outside a provider because the default runtime is available.

## Integration Guidance

### Choosing A Component

- Use `FigmaEmbed`, `GoogleSheetsViewer`, `PdfViewer`, or `ClaudeEmbed` when the content is an interactive provider document.
- Use `FileDownloadCard` when the content is a file that should be downloaded rather than rendered in an iframe.
- Use `OGLinkPreview` for external article or resource links that benefit from title, description, image, and source metadata.
- Use `EmbedContainer` when a social or custom embed needs the module's standard width and surface treatment.
- Use `RichMarkdownRuntimeProvider` when a Markdown host needs to override proxy endpoints or image transformation behavior.

### Height And Loading

Pass a CSS height when an embed is placed inside flowing article content, such as `70vh`. Omit it for the default viewport-relative viewer height. Use `iframeLoading="eager"` for an immediately visible data-room document and `iframeLoading="lazy"` for embeds lower in an article. Use `loading` when the host is fetching document metadata, and use the shared loading scope when an entire region is being loaded together.

### URL And Security Boundaries

Provider components perform URL conversion and validation at their boundaries. Callers should pass the original provider URL rather than manually constructing an iframe URL unless an already-resolved embed URL is explicitly supported by that provider. For user-authored content, pass a restrictive `sandbox` policy and do not grant top-level navigation. Avoid embedding local or private network URLs in link-preview flows; `OGLinkPreview` intentionally degrades those inputs to a plain link.

## Dependency Relationships

The module depends on shared frontend-core primitives rather than owning them:

- Loading components provide `UnifiedSkeleton`, `InteractiveSkeleton`, and `TextLineSkeleton`.
- Loading scope context coordinates explicit and ambient loading states.
- Button and toggle primitives provide accessible actions and Figma Slides mode selection.
- URL converter utilities produce provider-specific embed and original URLs.
- Fullscreen utilities centralize browser API and fallback behavior.
- Image, truncation, Markdown-link, and cover-image utilities support OG card rendering.
- Provider icons and generated brand assets provide consistent visual identity.

The module is published as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108` in the repository ecosystem snapshot. It is consumed by the OpenFrame OSS Frontend through the published package or its package-preview workflow.

## Operational Considerations

- A remote iframe can remain unavailable even when its URL is valid. The loading skeleton, empty state, and Open in provider action provide progressively useful states.
- Changing an iframe source remounts the frame and clears the previous document, which is important when Figma Slides switches between present and browse modes.
- Open Graph scraping is host-configurable. Embedders that do not expose the default route should provide `apiBaseUrl` or `ogEndpointPath` and return the `OGData` shape.
- Curated content is intentionally authoritative. A scraped outlet image cannot override a deliberately selected cover image.
- The module's iframe capabilities are explicit. Clipboard and fullscreen permissions are passed only by viewers that need them, while user-authored Claude artifacts receive a sandbox.
