# Docs Section

The Docs Section is the reusable documentation-reading experience in the OpenFrame frontend library. It combines a document tree, URL-aware navigation, document retrieval, pluggable rendering, internal-link resolution, search integration, responsive navigation, and section-level scroll tracking.

The module is designed for multiple document sources, including knowledge bases and data rooms. A host supplies source-specific endpoints and a Markdown renderer, while the module owns the shared navigation and presentation behavior. It is published as part of the `@flamingo-stack/openframe-frontend-core` package.

## Purpose and Scope

The Docs Section provides a consistent experience for browsing heterogeneous documentation sources:

- Builds a navigable tree of files and folders from a source endpoint.
- Resolves a selected tree node to Markdown, PDF, Google Sheets, Figma, or downloadable-file content.
- Keeps the selected document synchronized with the browser URL and browser history.
- Supports folder indexes, folders without `README.md` files, and sources with no documents.
- Provides responsive desktop and mobile navigation through the shared navigation components.
- Tracks the active heading in Markdown documents with a sticky “On this page” navigation rail.
- Resolves internal documentation links relative to the document actually being rendered.
- Connects in-source search results to the same document-navigation flow.
- Allows multiple mounted viewers to register with a shared navigation context.
- Validates endpoint payloads at the client boundary before they enter the document tree or renderer.

The module does not provide a default Markdown renderer. This is intentional: the embedding application chooses its Markdown implementation and sanitization policy. The module does provide default renderers for rich document types through `DocsHubPage`.

## Architecture Overview

```mermaid
flowchart TD
    Host["Host Application"] --> Hub["DocsHubPage"]
    Hub --> Viewer["DocViewer"]
    Viewer --> Tree["useDocumentTree"]
    Viewer --> Spy["useScrollSpy"]
    Viewer --> Search["Document Search"]
    Viewer --> Navigation["DocNavigationProvider"]
    Tree --> Structure["Structure Endpoint"]
    Tree --> Content["Content Endpoint"]
    Tree --> History["Browser URL and History"]
    Hub --> Renderers["Document Type Renderers"]
    Renderers --> Markdown["Host Markdown Renderer"]
    Renderers --> Rich["PDF, Sheets, Figma, or File Viewer"]
    Viewer --> Layout["Shared Page and Navigation Layout"]
```

At runtime, the host normally mounts `DocsHubPage`. It supplies the required Markdown renderer and the source-specific configuration inherited from `DocViewerProps`. `DocsHubPage` selects a renderer by `documentType` and delegates the rest of the experience to `DocViewer`.

## Runtime Responsibilities

### Host Application

The host provides the trusted source context and integration values:

- `sourceId`, `baseRoute`, and `chatSource`.
- The document structure and content endpoints, either by convention or explicit override.
- A Markdown renderer with the host’s sanitization and media policy.
- Optional overrides for rich document renderers.
- Optional title, subtitle, sidebar label, synchronization indicator, and back-button behavior.

The host is also responsible for server-side SEO and for ensuring that `chatSource` is a trusted server-derived value rather than user input.

### DocsHubPage

`DocsHubPage` is the embeddable convenience wrapper. Its required contract is `documentTypeRenderers.markdown`. It merges caller-provided renderers with library defaults for:

| Document type | Default renderer | Primary content fields |
|---|---|---|
| `markdown` | Required from the host | `content`, `sections`, `path` |
| `pdf` | `PdfViewer` | `fileUrl`, `fileName` |
| `google_sheet` | `GoogleSheetsViewer` | `externalUrl`, `fileName` |
| `figma` | `FigmaEmbed` | `externalUrl`, `fileName` |
| `file` | `FileDownloadCard` | `fileUrl`, `fileName`, `mimeType`, `fileSize` |

Unknown document types use the fallback renderer, which displays an unsupported-type message unless the host supplies `fallbackRenderer`.

### DocViewer

`DocViewer` is the orchestration and layout component. It combines the document tree hook, navigation context, scroll spy, search hook, link resolver, page shell, sidebar, mobile dropdown, loading scope, and content renderer.

Its principal responsibilities are:

1. Derive the structure and content endpoints from `sourceId` when they are not overridden.
2. Load and select the document through `useDocumentTree`.
3. Determine the active document type before and after content loading.
4. Render type-appropriate loading states without forcing every document into a Markdown skeleton.
5. Remove a page-owned leading title heading when it would duplicate the page hero.
6. Pass the rendered document path to link handlers so relative links resolve correctly.
7. Render Markdown section navigation only when the active document is Markdown.
8. Display errors, empty-source states, and empty-folder states without exposing stale content.
9. Register the viewer with `DocNavigationProvider` so higher-level features can navigate into it.

The `shell` prop allows the viewer to render either a standalone page shell or a padding-only content container when the host already owns the page’s main container.

## Component Relationships

```mermaid
flowchart LR
    Provider["DocNavigationProvider"] --> Context["DocNavigationContextValue"]
    Context --> Viewer["DocViewer"]
    Viewer --> Tree["useDocumentTree"]
    Tree --> NodeLookup["DocNode Lookup"]
    Tree --> Navigation["Sidebar and Mobile Navigation"]
    Viewer --> ContentState["DocContent State"]
    ContentState --> Renderer["renderContent"]
    Viewer --> Sections["Document Sections"]
    Sections --> ScrollSpy["useScrollSpy"]
    ScrollSpy --> StickyNav["StickySectionNav"]
```

## Document Loading and Selection Flow

```mermaid
sequenceDiagram
    participant Host as "Host Application"
    participant Viewer as "DocViewer"
    participant Tree as "useDocumentTree"
    participant API as "Documentation API"
    participant Renderer as "Document Renderer"

    Host->>Viewer: Mount with source and route configuration
    Viewer->>Tree: Initialize with endpoints and initial path
    Tree->>API: Fetch structure and initial content in parallel
    API-->>Tree: Return validated tree and content envelopes
    Tree->>Tree: Resolve root, folder index, or first document
    Tree-->>Viewer: Publish selection, loading state, and content
    Viewer->>Renderer: Render content with navigation handlers
    Host->>Viewer: Select a file, folder, or internal link
    Viewer->>Tree: Update selection and browser history
    Tree->>API: Fetch selected document
    API-->>Tree: Return document content or rich-document metadata
    Tree-->>Viewer: Publish new content and sections
    Viewer->>Renderer: Render the selected document
```

### Initial Loading

`useDocumentTree` starts the structure and speculative content requests in parallel once it is outside a `LoadingScope`. This reduces landing-page latency. The speculative request targets the initial route or the configured folder index. When the structure identifies a more appropriate document, such as the first folder README, the hook starts a targeted request and ignores stale results from the earlier request.

The hook uses request identity guards so a late response cannot replace newer content, clear a newer spinner, or turn a valid selection into an error. It also keeps the previous content available while a new document is loading, while `DocViewer` chooses the loading renderer based on the document type being opened.

### Folder Resolution

Folder selection is deliberately a navigation destination rather than a separate in-page directory listing:

- A folder with an index document resolves to the configured folder index, normally `README.md`.
- A folder without an index resolves to its self-named document when available, otherwise its first displayable descendant.
- An empty folder produces an empty state.
- A root with no documents produces the source empty state.

The selected folder remains highlighted and expanded even when its body is supplied by a descendant document.

### URL and History Synchronization

The hook supports both browser history and host-driven route changes:

- Tree selection uses `history.pushState` and scrolls the new article into view.
- Browser back and forward events update the selected path and ancestor expansion.
- A changed `initialPath` synchronizes state for routers that update the URL without emitting `popstate`.
- Folder-index paths are normalized so URLs do not unnecessarily expose `README.md`.
- Internal links can preserve a hash anchor and either navigate across documents or jump within the current document.

## Navigation Context

`DocNavigationProvider` exposes a registry of navigators keyed by normalized base route. Each registered `DocNavigator` can find a node by storage path and select that node using the same path as a sidebar click.

The context supports:

- Route navigation such as `/knowledge-base/docs/setup.md`.
- Storage-path navigation such as `docs/setup.md` when exactly one viewer is mounted.
- Longest-base-route matching, allowing nested viewers to win over parent viewers.
- StrictMode-safe cleanup through identity checks during unregister.
- Duplicate-registration warnings while replacing the previous navigator.
- A safe no-op hook result when a component is rendered outside the provider.

This design lets high-level features, such as global ask or search surfaces, request document navigation without global events or manually parsing document URLs.

## Scroll Spy and Section Navigation

`useScrollSpy` tracks the section nearest the configured header offset and returns:

- `activeSection`, the section identifier currently in view.
- `handleSectionClick`, which scrolls a selected section into view and optionally synchronizes the URL hash.

The hook resolves the nearest real scroll container rather than assuming the window scrolls. This supports application shells with a fixed-height scrolling main region. The same offset and scroll-margin calculations are used for click placement and active-section detection, preventing the sticky navigation indicator from getting ahead of the section visible below the header.

Optional hash synchronization can mirror the reader’s position into the URL without adding history entries. It handles active child anchors, anchors inside a section, restored browser scroll positions, and pages whose first visible content is a hero rather than a document section.

`DocViewer` enables the sticky section column only for Markdown content with sections. PDF, Figma, Sheets, and file views do not receive a Markdown section skeleton or section rail.

## Payload Validation and Data Boundaries

The document endpoints are treated as untrusted input because they may be served through an embedder’s reverse proxy. `useDocumentTree` decodes the responses from `unknown` into the library’s document types before rendering.

The decoder validates:

- Tree node identity, name, path, and node type.
- Optional node ordering, README state, slug, and document type.
- Section identifiers, titles, and numeric heading levels.
- Document text, URLs, file metadata, timestamps, and broken-link lists.
- Synchronization metadata through the supported data-sync source values.

Malformed rows are dropped instead of being allowed to crash tree rendering. Malformed envelopes become user-visible load errors. Rich document types may legitimately have empty textual content because their renderers use file or external URLs instead.

## Rendering and Link Resolution

The renderer receives a `DocContent` value and `DocRenderHandlers`. The handlers include the selected source, the path of the document actually served, navigation for internal links, and asynchronous link resolution.

The rendered path is taken from `content.path`, not merely from the selected tree path. This matters when a no-README folder displays a descendant document: relative links must resolve beside the descendant document, not beside the selected folder.

When a page’s own document supplies the page title, `DocViewer` removes its leading title heading before rendering the body. A folder displaying another document retains that document’s heading because it is not the page-owned title.

## Search Integration

When `showAIChat` is enabled, `DocViewer` mounts the shared document search bar. Search receives the trusted `chatSource`, the viewer base route, and an optional search endpoint. Selecting an in-source result delegates to the registered document navigator, keeping search navigation consistent with sidebar navigation.

The wrapper’s `showAIChat` name describes the chat-enabled documentation experience, but the search bar itself does not require a `ChatRuntimeContext`.

## Configuration Reference

### Required Configuration

| Property | Purpose |
|---|---|
| `sourceId` | Identifies the documentation source and supplies default endpoint paths. |
| `baseRoute` | URL prefix owned by the viewer, such as `/knowledge-base`. |
| `chatSource` | Trusted source identifier used by document search. |
| `renderContent` on `DocViewer` | Renders each loaded document and receives link handlers. |
| `documentTypeRenderers.markdown` on `DocsHubPage` | Supplies the host’s Markdown renderer. |

### Endpoint Configuration

| Property | Default |
|---|---|
| `structureEndpoint` | `/api/docs/sources/{sourceId}/structure` |
| `contentEndpoint` | `/api/docs/sources/{sourceId}/content` |
| `searchEndpoint` | `/api/docs/search` |
| `resolveLinkEndpoint` | `/api/docs/resolve-link`, with runtime fallback support |

Override these values when the viewer is mounted behind a proxy prefix or a host-specific route.

### Presentation Configuration

`title`, `subtitle`, `titleIcon`, `documentTitle`, `accentDot`, `colorPalette`, `className`, `sidebarLabel`, `emptyStateText`, `synced`, `folderIndexFile`, `backButton`, and `shell` control the surrounding page experience without changing document-selection behavior.

`initialDocumentType` lets the host provide the type of the server-known page before the client tree arrives. This prevents a rich document from briefly receiving a Markdown layout during its first load.

## Error, Empty, and Loading States

The module distinguishes several states:

- **Structure loading:** the sidebar and mobile navigation show their loading forms.
- **Document loading:** the selected renderer receives an empty content object with the selected document type, allowing each renderer to provide an appropriate skeleton.
- **Endpoint failure:** an error card reports that documents could not be loaded.
- **Empty source:** no documents exist in the loaded tree, so the configured empty-state text is shown.
- **Empty folder:** a selected folder has no README and no descendant document, so stale previous content is suppressed.
- **Unsupported type:** the fallback renderer reports that the document type is unsupported.

These states avoid showing stale document bodies as though they belonged to a new selection and avoid displaying Markdown-specific UI beside non-Markdown embeds.

## Extension Guidelines

When integrating or extending the Docs Section:

1. Keep `chatSource` server-derived and trusted.
2. Provide a sanitized Markdown renderer; the library intentionally does not choose one.
3. Preserve `content.path` as the base for relative links.
4. Add new document types to the `DocumentType` contract and provide a renderer or fallback behavior.
5. Preserve request identity guards when changing loading or fetching logic.
6. Use the shared navigation context instead of global events for programmatic navigation.
7. Keep scroll offsets aligned between section click handling and active-section detection.
8. Validate new endpoint fields at the `unknown` boundary before they reach UI components.
9. Keep rich-document layouts free of Markdown-only section navigation.
10. Use the existing folder-index and no-README rules rather than adding per-caller folder special cases.

## Core Components

The Docs Section core is organized around five implementation files:

- `doc-navigation-context.tsx`: defines `DocNavigator`, the navigation context value, provider registration, route matching, and the no-op fallback hook.
- `doc-viewer.tsx`: composes loading, navigation, search, rendering, page chrome, and document-type-aware layout behavior.
- `docs-hub-page.tsx`: supplies the embeddable wrapper and default rich-document renderer map.
- `use-document-tree.ts`: owns endpoint fetching, payload decoding, tree selection, folder resolution, URL synchronization, stale-request protection, and navigation registration.
- `use-scroll-spy.ts`: tracks active document sections across window and nested scroll containers and optionally synchronizes hashes.

Together these components make the Docs Section a source-agnostic document experience: the host supplies content and rendering policy, while the library supplies navigation, lifecycle, state coordination, and consistent UI behavior.
