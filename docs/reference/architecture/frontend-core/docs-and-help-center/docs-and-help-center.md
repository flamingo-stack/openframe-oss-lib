# Docs And Help Center

The Docs And Help Center module is the reusable documentation and help-center surface in the `@flamingo-stack/openframe-frontend-core` package. It provides the client-side composition needed to browse document trees, render heterogeneous document types, search documentation, navigate internal links, preserve page state during transitions, and publish product-support pages with consistent OpenFrame chrome.

The module is presentation and interaction infrastructure rather than a content database. Hosts provide API endpoints, document renderers, optional server-rendered data, platform-aware labels, and routing context. The module then coordinates those inputs into embeddable pages.

The module is published as part of the npm artifact `@flamingo-stack/openframe-frontend-core`, version `0.0.108`. Its public implementation is in the [frontend-core source tree](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components).

## Purpose And Scope

Docs And Help Center has two closely related responsibilities:

- **Document viewing:** browse a hierarchical source, select files and folders, load content, render Markdown or rich documents, resolve relative links, search within the source, and expose section navigation.
- **Help-center pages:** provide complete page wrappers for downloads, onboarding guides, releases, roadmap items, delivery work, security stories, and the trust center.

The module deliberately leaves application-specific data access at the boundary. Endpoints, server-side hydration, authentication-aware fetch behavior, Markdown sanitization, analytics, and platform-specific copy remain host-controlled.

## Architecture Overview

```mermaid
flowchart TD
    Host["Host Application"] --> Hub["Docs Hub Page"]
    Host --> Help["Help Center Page Wrappers"]
    Hub --> Viewer["Doc Viewer"]
    Viewer --> Tree["Document Tree Hook"]
    Viewer --> Navigation["Navigation Context"]
    Viewer --> Scroll["Scroll Spy"]
    Viewer --> Renderer["Document Type Renderers"]
    Tree --> Structure["Structure Endpoint"]
    Tree --> Content["Content Endpoint"]
    Viewer --> Search["In-Source Search"]
    Renderer --> Markdown["Host Markdown Renderer"]
    Renderer --> Rich["PDF, Sheets, Figma, File Embeds"]
    Help --> Shared["Shared Page Views"]
    Shared --> APIs["Host API Endpoints"]
```

At runtime, a host typically mounts `DocsHubPage` or `DocViewer`, supplies a Markdown renderer, and points the viewer at structure and content endpoints. The viewer owns navigation state and layout. The selected document type determines the renderer, loading form, article width, and whether the right-hand section rail is shown.

## Component Inventory

| Component | Responsibility | Source |
| --- | --- | --- |
| `DocNavigationContextValue` and `DocNavigator` | Define the registration and navigation contract for mounted documentation viewers. | [doc-navigation-context.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/doc-navigation-context.tsx) |
| `DocViewerProps` | Configure the generic document viewer, endpoints, shell, title, search, synchronization, and rendering hooks. | [doc-viewer.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/doc-viewer.tsx) |
| `DocsHubPageProps` | Define the embeddable, renderer-aware documentation page with safe defaults for non-Markdown documents. | [docs-hub-page.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/docs-hub-page.tsx) |
| `UseDocumentTreeConfig` | Configure document-tree retrieval, content retrieval, route ownership, and folder-index behavior. | [use-document-tree.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/use-document-tree.ts) |
| `HeldDocumentPage` and `HeldDocumentPageInput` | Keep the previous document visible while the next document loads, preventing title and content flashes. | [use-held-document-page.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/use-held-document-page.ts) |
| `ScrollSpySection`, `Scroller`, `UseScrollSpyOptions`, and `UseScrollSpyReturn` | Track the active article section in the correct scroll container and coordinate section clicks with URL hashes. | [use-scroll-spy.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/use-scroll-spy.ts) |
| Help-center page prop contracts | Configure complete delivery, downloads, onboarding, releases, roadmap, security-story, and trust-center pages. | [help-center-pages](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/help-center-pages) |
| `OnboardingGuideDetailViewProps` | Configure the controlled or self-fetching onboarding-guide detail view. | [onboarding-guide-detail-view.tsx](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/onboarding-guides/onboarding-guide-detail-view.tsx) |

## Document Viewing Pipeline

The document viewer follows a stateful pipeline from source discovery to rendered content.

```mermaid
sequenceDiagram
    participant Host as "Host Application"
    participant Viewer as "Doc Viewer"
    participant Tree as "Document Tree"
    participant API as "Documentation API"
    participant Renderer as "Selected Renderer"

    Host->>Viewer: Mount with source and route configuration
    Viewer->>Tree: Start structure and initial content reads
    Tree->>API: GET structure endpoint
    Tree->>API: GET content endpoint
    API-->>Tree: Validated tree and document payloads
    Tree-->>Viewer: Selection, expansion, content, and loading state
    Viewer->>Renderer: Render content and handlers
    Renderer-->>Viewer: Markdown or rich document output
    Viewer-->>Host: Complete page with navigation and section state
```

### Source And Tree Loading

`useDocumentTree` fetches the structure and initial content in parallel. This keeps initial latency near the slower of the two requests rather than the sum of both requests. It validates untrusted endpoint responses before placing them in state:

- A document node must have an `id`, `name`, `path`, and `type`.
- Document types are restricted to `markdown`, `pdf`, `google_sheet`, `figma`, and `file`.
- Sections require an identifier, title, and numeric heading level.
- Rich documents may omit textual `content`; their `fileUrl` or `externalUrl` drives rendering.
- Synchronization metadata is accepted only for recognized data-sync sources.

Malformed rows are discarded so that a partially bad response does not make the whole sidebar unusable. A malformed top-level payload becomes a visible loading error.

### Folder Semantics

The folder index defaults to `README.md`, but callers may override it. A folder with an index displays that document. A folder without an index resolves to its self-named document when available, otherwise to the first displayable descendant. Empty folders and empty sources produce an empty state rather than an unnecessary request or a stale document body.

The selected sidebar node and the rendered content path are intentionally independent. This allows a no-index folder to remain selected in the tree while its first descendant is rendered. Relative links are resolved against the actual rendered content path, preventing links from resolving relative to the folder shell instead of the document that supplied the body.

### Navigation And URL State

The hook uses browser history for document selection and listens for both `popstate` and host-provided route changes. It expands ancestor nodes, updates the selected path, and scrolls the article below the sticky header. Internal links can either select a document or target a section within the current document.

`DocNavigationProvider` maintains a map of navigators keyed by base route. This lets high-level features such as search or assistant results navigate a deeply mounted viewer without global events. Routes are checked longest-first, so a nested viewer takes precedence over a parent viewer. Storage paths are handled only when exactly one navigator is mounted.

### Stale Request Protection

Content requests carry a latest-path guard. If a speculative request finishes after a newer selection, it cannot overwrite the newer document, error, or loading state. This is important during the initial parallel load, when a root-index probe may be superseded by a first-folder fallback.

## Rendering Model

`DocsHubPage` requires a Markdown renderer because Markdown handling and sanitization are application policy. It supplies default renderers for:

- **PDF:** `PdfViewer` using `fileUrl`.
- **Google Sheets:** `GoogleSheetsViewer` using `externalUrl`.
- **Figma:** `FigmaEmbed` using `externalUrl`.
- **File:** `FileDownloadCard` using file metadata and an optional `fileUrl`.

Unknown document types use a fallback message unless the host supplies a fallback renderer. Hosts can replace any default renderer, for example to add a custom PDF toolbar or credentials for an embedded provider.

The viewer passes render handlers containing the current content path, source identifier, internal-link callback, and asynchronous link resolver. The content path is the authoritative base for relative links even when the selected tree node is a folder.

```mermaid
flowchart LR
    Payload["Document Payload"] --> Type["Document Type"]
    Type --> MarkdownType["Markdown"]
    Type --> PdfType["PDF"]
    Type --> SheetType["Google Sheet"]
    Type --> FigmaType["Figma"]
    Type --> FileType["File"]
    MarkdownType --> HostRenderer["Host Markdown Renderer"]
    PdfType --> PdfViewer["PDF Viewer"]
    SheetType --> SheetViewer["Sheets Viewer"]
    FigmaType --> FigmaViewer["Figma Embed"]
    FileType --> DownloadCard["File Download Card"]
```

## Loading, Holding, And Empty States

The module treats loading as part of the page design rather than as a blank replacement:

- The selected document type determines the loading form for the content area.
- Markdown pages can display an `On This Page` skeleton while sections are unavailable.
- Rich document types do not receive a Markdown section rail.
- `useHeldDocumentPage` holds the current title, body, and section rail while another document loads.
- The held page is dimmed after a delay, then replaced atomically when the next document arrives.
- A source with no documents displays the configured empty-source message.
- An empty no-index folder displays an empty state without leaving the previous document visible.
- Errors are shown in the viewer's error card, while help-center pages use their shared load-error surfaces.

This approach prevents the common transition sequence of old title, blank body, loading title, and new body appearing at different times.

## Section Navigation And Scroll Synchronization

`useScrollSpy` is shared by `DocViewer` and `TrustCenterPage`. It resolves the nearest real scroll container instead of assuming the browser window. This supports application shells whose main content area uses an independent scrolling element.

The same header offset is used for both click placement and active-section detection. Therefore, the section that lands beneath the sticky header is also the section highlighted in the rail. Optional hash synchronization mirrors the section in view without creating history entries and restores a hash when the browser restored a position that no longer matches the URL.

The hook supports:

- `aboveFirst: 'first'` for a conventional table of contents.
- `aboveFirst: 'none'` for pages with a hero before their sections.
- A configurable `headerOffset` shared by scroll and detection calculations.
- Active child anchors for tabs, cards, or other finer-grained targets inside a section.
- Bottom-of-page handling so the final section can become active even when it cannot reach the normal threshold.

## Help Center Page Families

The page wrappers use the same page shell and title layout while delegating data and feature rendering to shared views.

### Delivery Page

`DeliveryPage` wraps completed and in-progress delivery lists. Hosts configure the two GET endpoints, optional title and subtitle overrides, a back button, and optional content below the lists.

### Download Apps Page

`DownloadAppsPage` adapts to a server-provided `DownloadsPublic` projection. It can display desktop installers, package-manager commands, mobile store badges, a mobile install QR code, and a host-owned web signup card. It does not invent download URLs or fallback products. The host controls whether the desktop section appears, analytics callbacks, open-app behavior after download, and the endpoint used to obtain the projection.

### Onboarding Guides

`OnboardingGuidesCatalogPage` wraps the onboarding catalog with optional controlled data or self-fetch endpoints. `OnboardingGuideDetailView` supports both server-hydrated and slug-based self-fetching modes. The detail view renders tags, metadata, optional video and captions, Markdown content, video bites, an author byline, related guides, and a host slot for cross-type related content.

The detail view keeps optional media absent while loading and uses a complete empty guide to let each child component draw its own loading state. Hosts can replace the Markdown renderer and related-card renderer without changing the surrounding page behavior.

### Product Releases And Roadmap

`ProductReleasesListPage` wraps the releases view and accepts a list endpoint, optional server-hydrated first page, and a card-prop builder. `RoadmapPage` wraps the roadmap view and adds endpoint configuration for list reads, per-task refreshes, and voting. Both support a below-content slot and can render either a standalone shell or a host-provided layout.

### Security Stories

`SecurityStoriesListPage` presents the latest software-security stories using the shared page shell, a configurable list endpoint, optional SSR data, a title and introduction, an optional back control, and a below-content slot. The story cards open server-provided destinations rather than constructing unverified routes in the library.

### Trust Center

`TrustCenterPage` renders a projection of compliance frameworks, controls, documents, subprocessors, AI practices, contact information, and FAQs. It uses the same scroll rail and scroll spy as document pages. Controls are queried from the server per domain and search term; the page does not apply its own filtering.

The monitoring indicator is neutral before hydration, then derives its state from synchronization time and the configured monitoring window. A periodic clock update allows an open page to change from monitored to paused without requiring a full reload. Gated documents open a request modal, while PDF download and data attribution remain configurable.

## Data And Endpoint Contracts

The module expects hosts to expose endpoint contracts rather than embedding a particular backend. The principal contracts are:

| Surface | Default or derived route | Purpose |
| --- | --- | --- |
| Structure | `/api/docs/sources/{sourceId}/structure` | Return the navigable document tree. |
| Content | `/api/docs/sources/{sourceId}/content` | Return a document body and rich-document metadata. |
| Search | `/api/search` | Back in-source RAG search when enabled. |
| Link resolution | `/api/docs/resolve-link` | Resolve internal links using source and current document path. |
| Downloads | `DOWNLOADS_API_PATH` | Return public desktop and mobile download projections. |
| Releases | `/api/releases` | Return product-release list data. |
| Roadmap | `/api/roadmap` | Return roadmap items; voting and refresh routes are configurable. |
| Security stories | `/api/stories` | Return the security-story list. |
| Trust center | `TRUST_CENTER_API_PATH` | Return the public trust-center projection. |

Defaults are convenient for first-party hosts. Embedders behind proxy prefixes should pass explicit endpoint props so the library does not assume the host's routing layout.

## Integration Guidance

### Minimal Documentation Hub

A consumer must supply a Markdown renderer and the source-specific route configuration. The library can then provide the tree, content loading, search, rich-document defaults, and page chrome.

```typescript
<DocsHubPage
  sourceId="openframe-docs"
  baseRoute="/knowledge-base"
  chatSource="knowledge-base"
  documentTypeRenderers={{
    markdown: content => <MyMarkdownRenderer content={content.content} />,
  }}
/>
```

The Markdown renderer must be appropriate for untrusted or externally managed content. Sanitization belongs to the host because the library intentionally does not impose one Markdown implementation or security policy.

### Embedded Viewer

Use `DocViewer` directly when the host needs complete control over the document-type dispatch. Set `shell={false}` when the host already owns the page container. Provide `structureEndpoint`, `contentEndpoint`, `searchEndpoint`, and `resolveLinkEndpoint` when the viewer is mounted behind a proxy or nonstandard route.

### Navigation Provider

Mount `DocNavigationProvider` above viewers that need cross-component navigation. A viewer registers its base route while mounted. Consumers should call `useDocNavigation().navigate` with either a registered route or, when only one viewer exists, a storage path.

### Server Hydration

Help-center pages that support `initialData` can skip their first client fetch. This is useful for SEO-oriented hub pages and reduces the first interactive request. The client still owns revalidation where the page contract supports it, such as the trust center's visibility-based refresh.

## Failure And Boundary Behavior

The module is designed to fail locally and visibly:

- Invalid structure or content envelopes become an error state rather than an exception during tree rendering.
- Missing root indexes are handled as a normal fallback case.
- A missing document leaf is reported as an error, while expected no-index folder probes remain silent.
- Stale responses cannot replace newer content.
- Unknown document types use a safe fallback renderer.
- Missing optional media does not create empty frames.
- Hosts can retry failed list, projection, and guide requests through the exposed reload behavior of their shared views.

## Relationships To Adjacent Frontend Modules

Docs And Help Center composes capabilities from the broader `frontend-core` artifact rather than duplicating them. Important collaborators include:

- Navigation and layout components for page shells, sidebars, mobile menus, breadcrumbs, and sticky rails.
- Markdown, loading, error, and data-attribution components for consistent states.
- FAQ and related-content components for page endings and cross-type discovery.
- Chat runtime and search hooks for assistant-aware search and content URLs.
- Download, video, embed, and entity-card components for rich help-center content.
- Shared type modules for document sources, downloads, onboarding guides, product releases, security stories, and trust-center projections.

These collaborators are implementation dependencies of the published frontend library. Hosts should depend on the documented page and viewer contracts instead of reaching into private layout details.

## Maintenance Notes

When changing this module:

1. Preserve the public prop contracts because they are consumed by multiple hosts and embeds.
2. Keep endpoint values injectable; do not hard-code a deployment-specific proxy path.
3. Treat structure, content, and search responses as untrusted input.
4. Keep the selected node, rendered content path, URL, and relative-link base semantics distinct.
5. Reuse the shared header offset for scrolling and active-section detection.
6. Preserve held-page behavior so document transitions remain visually atomic.
7. Do not add a default Markdown implementation without defining its sanitization boundary.
8. Do not invent links, download URLs, release destinations, or trust-center documents in the library; those values come from host data or server projections.

## Source Reference

The complete implementation is maintained in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib). The principal files for this module are:

- [Document navigation context](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/doc-navigation-context.tsx)
- [Document viewer](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/doc-viewer.tsx)
- [Documentation hub page](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/docs-hub-page.tsx)
- [Document tree hook](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/use-document-tree.ts)
- [Held document page hook](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/use-held-document-page.ts)
- [Scroll spy hook](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/docs/use-scroll-spy.ts)
- [Help-center page wrappers](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components/help-center-pages)
- [Onboarding guide detail view](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/onboarding-guides/onboarding-guide-detail-view.tsx)
