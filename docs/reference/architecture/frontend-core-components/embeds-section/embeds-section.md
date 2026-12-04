# Embeds Section

The Embeds Section is the frontend-core library's reusable presentation layer for displaying external documents, files, media metadata, and interactive third-party content inside OpenFrame surfaces. It provides a consistent visual shell around iframe-based viewers, platform-specific URL conversion, loading and empty states, safe external navigation, responsive containers, and runtime configuration for rich Markdown satellites.

The module is implemented in the `openframe-frontend-core` package. Its public component contracts are TypeScript interfaces and runtime providers, while the actual rendering is performed by client-side React components.

## Purpose and Scope

The Embeds Section addresses several related integration problems:

- Render interactive Figma designs, prototypes, boards, and slides.
- Render Claude artifacts and designs through either a self-hosted mirror or Claude's published embed route.
- Display Google Sheets and PDF documents in a shared viewer experience.
- Present downloadable files when an iframe is not appropriate.
- Render Open Graph link previews with curated metadata, image fallbacks, and degraded states.
- Provide consistent loading, error, empty, fullscreen, and responsive behavior.
- Supply proxy and image-transformation configuration to rich Markdown embed clients.

It is a UI integration layer rather than a document storage or scraping service. Network endpoints, metadata scraping, mirror probing, and URL conversion are supplied by the host application or utility modules.

## Architecture Overview

The module has a shared viewer foundation and several specialized consumers. `EmbedViewerFrame` owns the common header and body contract, while `EmbedIframe` owns iframe lifecycle and loading behavior. Platform viewers provide icons, titles, converted URLs, and platform-specific actions.

```mermaid
flowchart TD
    Host["OpenFrame host surface"] --> Runtime["Rich Markdown runtime"]
    Host --> Viewers["Platform viewers"]
    Viewers --> Frame["Embed Viewer Frame"]
    Frame --> Iframe["Embed Iframe"]
    Iframe --> External["External document or app"]
    Viewers --> Converters["Embed URL converters"]
    Runtime --> Satellites["Markdown embed clients"]
    Satellites --> Proxies["Host proxy endpoints"]
    Frame --> Fullscreen["Fullscreen switch controller"]
    Frame --> Loading["Shared loading skeletons"]
```

### Main Building Blocks

| Building block | Responsibility |
| --- | --- |
| `EmbedViewerFrame` | Shared viewer chrome, title rendering, action slots, loading form, empty state, and optional fullscreen control. |
| `EmbedIframe` | Mounts the iframe, displays its loading skeleton, tracks the loaded source, and releases the embedded document on cleanup. |
| `EmbedLoadingSkeleton` | Provides the standard iframe-sized loading rectangle. |
| `EmbedContainer` | Applies platform-specific width, border, background, spacing, and hover treatment to embed cards. |
| Platform viewers | Convert source URLs and supply platform icons, actions, permissions, and titles. |
| `OGLinkPreview` | Fetches and presents Open Graph metadata, images, placeholders, and safe fallback links. |
| `RichMarkdownRuntimeProvider` | Resolves proxy URLs and image transformation behavior for Markdown satellites. |

## Component Relationships

```mermaid
flowchart LR
    Figma["Figma Embed"] --> Frame["Embed Viewer Frame"]
    Claude["Claude Embed"] --> Frame
    Sheets["Google Sheets Viewer"] --> Frame
    PDF["PDF Viewer"] --> Frame
    Frame --> Iframe["Embed Iframe"]
    File["File Download Card"] --> Button["Download action"]
    OG["Open Graph Link Preview"] --> Card["Responsive link card"]
    Container["Embed Container"] --> Cards["Media and link cards"]
    Markdown["Rich Markdown Runtime"] --> OG
    Markdown --> Satellites["Reddit, Twitter, image clients"]
```

## Shared Viewer Lifecycle

A viewer generally follows this lifecycle:

1. The host passes a source URL and optional display metadata.
2. The specialized viewer validates or converts the URL.
3. `EmbedViewerFrame` renders the title and caller-provided actions.
4. `EmbedIframe` renders a skeleton until the exact source reports `load`.
5. The iframe is keyed by `src`, forcing a clean remount when the source changes.
6. Unmount cleanup replaces the iframe source with `about:blank` when possible.
7. If no source exists, the viewer either renders an inline empty body or, for the historical PDF and Sheets shapes, a standalone empty state without a header.

```mermaid
sequenceDiagram
    participant Host as "Host surface"
    participant Viewer as "Specialized viewer"
    participant Frame as "Embed Viewer Frame"
    participant Iframe as "Embed Iframe"
    participant External as "External content"

    Host->>Viewer: Provide URL and display options
    Viewer->>Viewer: Convert or resolve source URL
    Viewer->>Frame: Provide title, actions, and source
    Frame->>Iframe: Mount source with loading skeleton
    Iframe->>External: Load embedded document
    External-->>Iframe: Load event
    Iframe-->>Frame: Mark exact source as loaded
    Frame-->>Host: Display interactive content
```

## Platform Viewers

### Figma Embed

`FigmaEmbed` is the canonical Figma integration for designs, files, prototypes, boards, and slides. It converts incoming URLs through `toFigmaEmbedUrl` and safely derives the original Figma URL for the external action. The original URL is accepted only when it uses HTTP or HTTPS and belongs to `figma.com` or a subdomain of it.

Figma Slides add a local `present` or `browse` state. Present mode uses the deck viewer, while browse mode uses the thumbnail-oriented viewer. Changing the mode changes the iframe source, so `EmbedIframe` remounts the embedded document and resets its loading state.

Important behavior:

- Default title: `Figma Design`.
- Default iframe loading strategy: `lazy`.
- Optional eager loading supports document-room use cases.
- Clipboard and fullscreen permissions are passed to the frame.
- The shared frame supplies the `Open in Figma` action and empty state.

Source: [Figma Embed](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/figma-embed.tsx)

### Claude Embed

`ClaudeEmbed` renders Claude artifacts and designs using the same viewer shell as Figma. It first uses `useClaudeMirrorSrc` to probe for a host-managed mirror. If a mirror is available, the mirror is preferred; otherwise the component falls back to Claude's embed URL conversion. While probing, the frame keeps its title and displays the shared resolving skeleton rather than flashing an unavailable state.

Because Claude artifacts can contain user-authored HTML and JavaScript, the iframe is sandboxed. The mirror path intentionally omits `allow-same-origin`; the cross-origin Claude route includes it because the Claude runtime needs its own origin for storage and messaging. Top-level navigation is not enabled. Clipboard and fullscreen are allowed.

Important behavior:

- Default kind: `artifact`.
- Headings distinguish `Claude Artifact` and `Claude Design`.
- `Open in Claude` always targets the caller's original URL.
- Fullscreen is supplied by the shared frame.
- A missing embeddable view produces a stable, iframe-sized empty state.

Source: [Claude Embed](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/claude-embed.tsx)

### Google Sheets Viewer

`GoogleSheetsViewer` converts a Sheets URL to its embed form while retaining the original URL for the external action. It uses a caller-supplied filename when available and otherwise labels the document `Google Sheet`.

When no URL is configured and the component is not loading, it preserves the historical standalone empty state without mounting the shared header. During loading, it mounts the shared frame so the user sees the standard loading form.

Source: [Google Sheets Viewer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/google-sheets-viewer.tsx)

### PDF Viewer

`PdfViewer` displays a PDF source through the shared frame and exposes Preview and Download actions. Each action may either invoke a caller callback or use the PDF source as a new-tab link. The frame's loading form is configured with two action skeletons so its geometry matches the two-button header.

When no source is available and the component is not loading, it renders a standalone PDF unavailable state without a header.

Source: [PDF Viewer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/pdf-viewer.tsx)

## Generic File Downloads

`FileDownloadCard` is the default presentation for a generic file document. It displays the filename, MIME type, formatted size, and an optional Download File action. A missing file URL does not remove the metadata card; it only removes the download button.

The loading form uses the same overall card geometry as the loaded state and responds both to the explicit `loading` prop and to the ambient loading scope. This makes it suitable for document hubs that do not have a meaningful iframe source.

Source: [File Download Card](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/file-download-card.tsx)

## Open Graph Link Previews

`OGLinkPreview` is a resilient metadata card for external URLs. It supports `default`, `compact`, and `tile` variants:

- `default` renders a vertical card with a large media area.
- `compact` renders a horizontal card suited to article or document content.
- `tile` renders a text-first press or content tile using caller-provided values and does not scrape the URL.

### Metadata Resolution

For non-tile variants, the component requests `ogEndpointPath` from `apiBaseUrl` with the external URL encoded as a query parameter. The endpoint must return the `OGData` shape. The default path is `/api/og-scraper`, but embedders can provide another endpoint.

Curated fields take precedence over scraped fields. The image precedence chain is:

1. `curatedImage`
2. Scraped `image`
3. Scraped `originalImage`
4. Runtime-generated placeholder, when enabled

Failed image candidates are retired by URL, allowing the next candidate to take over without duplicating precedence logic. Image edge-color extraction supplies a letterbox background for media cards.

### Safety and Degraded States

The component avoids scraping malformed URLs, localhost, and private network ranges. Those inputs render as ordinary external links or loading-compatible states rather than triggering a request. Fetches are cancellation-aware, preventing stale responses from painting metadata for a previous URL. A component-level error boundary prevents a broken third-party preview from crashing the surrounding article.

Skeleton geometry mirrors loaded card geometry to reduce layout shift. If a caller supplies a curated title, the card can paint immediately from local data while the scrape refines it. If scraping fails, the card remains useful through curated or derived title, description, domain, favicon, and external-link behavior.

Source: [Open Graph Link Preview](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/og-link-preview.tsx)

## Containers and Responsive Layout

`EmbedContainer` centralizes card treatment and width limits. The exported sizes are intentionally platform-oriented:

| Size | Maximum width | Intended content |
| --- | ---: | --- |
| `youtube` | 768px | Video content |
| `twitter` | 448px | Narrow social posts |
| `reddit` | 576px | Discussion threads |
| `linkedin` | 512px | LinkedIn posts |
| `linkPreview` | 512px | Link-preview cards |

All containers center the content, clip overflow, apply the design-system border and card background, and add a restrained hover border and shadow transition. Convenience wrappers provide consistent vertical spacing for YouTube, Twitter, Reddit, LinkedIn, and link previews.

Source: [Embed Container](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/embed-container.tsx)

## Loading, Empty, and Error Semantics

### Loading

Loading is controlled by either an explicit `loading` prop or an ambient `useLoadingScope()` value. The shared frame differentiates two cases:

- Document loading: the entire frame becomes a loading form, including title and actions.
- Source resolution: the title remains visible while the body uses the iframe skeleton. Claude mirror probing uses this mode.

`EmbedIframe` tracks the source that actually fired `load`, rather than using a generic boolean. A source change therefore reveals the skeleton immediately and prevents the previous document from appearing under the new source.

### Empty Content

A falsy source normally keeps the header and displays a fixed-height empty body when a height was requested. Figma and Claude use this shared behavior. PDF and Google Sheets preserve their older standalone empty states when no source exists and loading is not active.

### Open Graph Failure

Open Graph failures degrade to a plain external link or a locally assembled card. The error boundary is intentionally narrow and returns the supplied fallback rather than propagating third-party rendering errors.

## Fullscreen Behavior

`EmbedViewerFrame` optionally creates a `FullscreenSwitchController` for the whole frame, not only the iframe. This keeps the header and exit control available while fullscreen. The controller centralizes Fullscreen API calls, WebKit fallbacks, rejection safety, and change-event synchronization.

When fullscreen is active, the wrapper supplies its own background, padding, scrolling, and an adjusted iframe height of `calc(100vh - 96px)`. The adjustment accounts for the header and fullscreen wrapper chrome.

## Rich Markdown Runtime

`RichMarkdownRuntimeProvider` is a small context dedicated to Markdown embeds. It deliberately does not depend on chat runtime context because documentation, legal, data-room, and knowledge-base pages can render rich Markdown without a chat provider.

The runtime exposes:

- `redditProxyUrl` for Reddit embed clients.
- `twitterProxyUrl` for Twitter embed clients.
- `ogScraperUrl` for Open Graph clients.
- `transformImageSrc` for host-specific image transformation, such as a Supabase transformer.

Providers inherit values from an outer provider and override only the props supplied at the current level. The resolved object is memoized to prevent satellite clients from re-rendering on unrelated parent updates. Defaults point to the host's standard routes and use identity image transformation.

Source: [Rich Markdown Runtime](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/embeds/rich-markdown-runtime.tsx)

## Integration Guidance

### Choosing a Component

- Use `FigmaEmbed` for interactive Figma surfaces.
- Use `ClaudeEmbed` for Claude artifacts or designs, especially when a host mirror may exist.
- Use `GoogleSheetsViewer` for spreadsheet documents.
- Use `PdfViewer` when the source is a PDF and Preview or Download actions are needed.
- Use `FileDownloadCard` for files that should be downloaded rather than framed.
- Use `OGLinkPreview` for external content cards driven by Open Graph metadata.
- Use `EmbedContainer` when a social or link card needs a standardized width and visual frame.
- Use `RichMarkdownRuntimeProvider` when Markdown satellites need host-specific endpoints or image rewriting.

### Propagation Rules

Keep source conversion in the specialized viewer and keep generic iframe concerns in `EmbedIframe`. Use `EmbedViewerFrame` for new document viewers so loading, empty states, action layout, and fullscreen behavior remain consistent. Pass user-authored content through `sandbox` and avoid granting top-level navigation unless there is a verified requirement.

### Accessibility

Provide meaningful titles through viewer titles or filenames. The iframe wrapper forwards the title to the iframe's accessible `title` attribute. External actions use explicit platform labels, and fullscreen controls expose `Enter fullscreen` and `Exit fullscreen` labels. Loading skeletons announce `Loading the embed` when they own the loading region.

## Dependency Boundaries

The module relies on neighboring frontend-core utilities and primitives for URL conversion, class composition, loading scopes, image handling, formatting, fullscreen control, icons, buttons, and truncation. Those dependencies are intentionally injected through ordinary imports rather than reimplemented in the embed components.

The host remains responsible for:

- Supplying valid external URLs and document metadata.
- Providing compatible OG scraper or proxy endpoints.
- Configuring cross-origin permissions and CSP headers.
- Hosting or exposing Claude mirrors when required.
- Supplying image transformation behavior appropriate to its deployment.

## Public Component Contracts

The principal exported contracts documented by this module are:

- `ClaudeEmbedProps`
- `EmbedContainerProps`
- `EmbedIframeProps`
- `EmbedViewerFrameProps`
- `FigmaEmbedProps`
- `FileDownloadCardProps`
- `GoogleSheetsViewerProps`
- `OGData`
- `OGLinkPreviewProps`
- `PdfViewerProps`
- `RichMarkdownRuntime`

These contracts form the integration surface for consumers. Changes to source URL handling, iframe permissions, loading semantics, or metadata precedence should be treated as compatibility-sensitive changes because they affect multiple host surfaces and rendered Markdown content.

## Operational Checklist

When adding or changing an embed:

1. Decide whether the content is interactive, downloadable, or metadata-driven.
2. Reuse `EmbedViewerFrame` for interactive document viewers.
3. Ensure URL converters preserve the original external URL for the open-in-provider action.
4. Define loading and empty states for missing or unresolved sources.
5. Apply a sandbox for user-authored framed content and avoid top-level navigation.
6. Verify iframe cleanup when sources change or components unmount.
7. Test narrow layouts because action buttons stack below the header on small screens.
8. Test malformed, private-network, and failed-image inputs for Open Graph cards.
9. Confirm host proxy paths and image transformation behavior through `RichMarkdownRuntimeProvider`.
10. Preserve accessible titles, labels, and loading announcements.
