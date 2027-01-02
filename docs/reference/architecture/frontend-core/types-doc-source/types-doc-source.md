# Types Doc Source

The Types Doc Source module is the shared type contract for document trees, document content, source data access, link resolution, and renderer callbacks in OpenFrame's frontend library. It provides one vocabulary for knowledge-base documents, data-room documents, company policies, and future document sources without coupling the library to a particular persistence client or backend implementation.

The module is defined in `openframe-frontend-core/src/types/doc-source.ts` and is published as part of the OpenFrame frontend core package.

## Purpose and Scope

Types Doc Source centralizes the structures required to move a document from a source-specific data-access layer to a document viewer:

- `DocNode` describes folders and documents in a navigable tree.
- `DocContent` carries rendered content, section metadata, document metadata, and optional rich-content fields.
- `DocSourceDal` defines the minimal contract for loading a source structure and document content.
- `ResolveLinkResult` describes the outcome of resolving a link from one document into a source tree.
- `DocRenderHandlers` defines the callbacks and context supplied to content renderers.
- `DocumentType` and `DocSourceId` provide reusable type-level discriminators for renderer maps and registered document sources.

The module is intentionally declarative. It does not fetch data, render markdown, resolve links, or select a backend. Those responsibilities belong to consumers that implement these contracts.

## Architectural Role

Types Doc Source sits between source-specific data access and the shared document viewer. A source adapter converts its records into `DocNode` and `DocContent`, while the viewer supplies `DocRenderHandlers` to the renderer. The generic client parameter on `DocSourceDal` keeps the library independent from Supabase while allowing an application to specialize the contract with its own client type.

```mermaid
flowchart LR
    SourceRecords["Document Source Records"] -->|"adapt"| SourceDal["DocSourceDal<Client>"]
    SourceDal -->|"getStructure"| DocTree["DocNode Tree"]
    SourceDal -->|"getContent"| Content["DocContent"]
    DocTree --> Viewer["Document Viewer"]
    Content --> Viewer
    Viewer -->|"provide context"| RenderHandlers["DocRenderHandlers"]
    RenderHandlers --> Renderer["Markdown or Rich Renderer"]
    Renderer -->|"resolve href"| LinkEndpoint["Resolve Link Endpoint"]
    LinkEndpoint --> ResolveResult["ResolveLinkResult"]
    ResolveResult --> Renderer
```

## Core Data Model

### Document Tree

`DocNode` represents one item in a source's hierarchical structure. Both files and folders use the same shape, with `type` distinguishing their roles.

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable identifier for the source item. |
| `name` | `string` | Display name for the item. |
| `slug` | `string` | Source-relative or URL-friendly identifier. |
| `path` | `string` | Path used to identify and retrieve the item. |
| `type` | `'file' \| 'folder'` | Whether the node is a document or a container. |
| `hasReadme` | `boolean` | Optional indication that a folder has a README document. |
| `sortOrder` | `number` | Optional per-row ordering value, primarily populated by data-room rows. |
| `documentType` | `DocumentType` | Optional renderer discriminator. Undefined means markdown. |
| `children` | `DocNode[]` | Optional child nodes for folders. |

The `documentType` discriminator supports markdown and rich document forms: `pdf`, `google_sheet`, `figma`, and `file`. Consumers should treat an omitted value as `'markdown'`.

```typescript
const handbook: DocNode = {
  id: 'handbook',
  name: 'Employee Handbook',
  slug: 'employee-handbook',
  path: 'handbook/employee-handbook.md',
  type: 'file',
  documentType: 'markdown',
};

const folder: DocNode = {
  id: 'policies',
  name: 'Policies',
  slug: 'policies',
  path: 'policies',
  type: 'folder',
  hasReadme: true,
  children: [handbook],
};
```

### Document Type Alias

`DocumentType` is the non-nullable form of `DocNode['documentType']`. It is intended for maps keyed by renderer type and avoids repeating the union or extracting it from `DocNode` at each call site.

```typescript
const renderers: Record<DocumentType, (content: DocContent) => unknown> = {
  markdown: renderMarkdown,
  pdf: renderPdf,
  google_sheet: renderGoogleSheet,
  figma: renderFigma,
  file: renderFile,
};
```

An application that receives a node should normalize the optional discriminator before selecting a renderer:

```typescript
const documentType: DocumentType = node.documentType ?? 'markdown';
const render = renderers[documentType];
```

### Document Content

`DocContent` is the payload returned by `DocSourceDal.getContent`. It combines fields required by markdown renderers with optional metadata required by rich-content viewers and SEO integrations.

| Property | Type | Meaning |
| --- | --- | --- |
| `content` | `string` | Main document content or content payload. |
| `sections` | `{ id: string; title: string; level: number }[]` | Heading or navigation sections extracted from the document. |
| `path` | `string` | Path of the loaded document. |
| `documentType` | `DocNode['documentType']` | Optional content renderer discriminator; omitted means markdown. |
| `brokenLinks` | `string[]` | Optional markdown broken-link details. |
| `fileUrl` | `string` | Optional URL for a stored file. |
| `externalUrl` | `string` | Optional URL for an externally hosted document. |
| `mimeType` | `string` | Optional MIME type for rich content. |
| `fileName` | `string` | Optional original file name. |
| `fileSize` | `number` | Optional file size. |
| `publishedAt` | `string` | Optional ISO publication timestamp. |
| `updatedAt` | `string` | Optional ISO last-update timestamp. |
| `sync` | `DataSync` | Optional synchronization origin and last-read metadata. |

Markdown-only and rich-content properties are optional so a single contract can represent different source types without forcing every source to manufacture irrelevant values.

The timestamp fields are intended for SEO `datePublished` and `dateModified` values. The data-access layer is responsible for populating them from the underlying row's synchronization or update timestamps when those values are known.

### Data-Access Contract

`DocSourceDal<Client>` is the source adapter interface. It has two operations:

```typescript
export interface DocSourceDal<Client = unknown> {
  getStructure(client: Client): Promise<DocNode[]>;
  getContent(client: Client, path: string): Promise<DocContent | null>;
}
```

- `getStructure` returns the complete navigable tree for a source.
- `getContent` loads one document by path and returns `null` when the path cannot be resolved to content.
- `Client` defaults to `unknown`, keeping the library free of a Supabase dependency.
- An application can tighten `Client` to `SupabaseClient` or another source-specific client at its integration boundary.

```typescript
interface SupabaseClientLike {
  from(table: string): unknown;
}

declare const dal: DocSourceDal<SupabaseClientLike>;
declare const client: SupabaseClientLike;

const structure = await dal.getStructure(client);
const content = await dal.getContent(client, 'guides/getting-started.md');
```

The contract does not prescribe caching, authentication, pagination, error handling, or persistence. Those policies remain with the implementing source adapter and its caller.

## Source Identity and Link Resolution

### Registered Source IDs

`DocSourceId` narrows the source registry identifiers that can flow through the shared viewer. The current union is:

- `openframe-docs`
- `data-room-docs`
- `company-policies`

The library does not own or inspect the registry. Adding a source requires both extending this type and registering the source in the consuming application.

### Link Resolution Result

`ResolveLinkResult` is a discriminator-style response from the resolve-link endpoint. The renderer uses `success` together with `type` and `action` to decide whether to navigate, expand a folder, or show a broken-link state.

```typescript
export interface ResolveLinkResult {
  success: boolean;
  resolvedPath?: string;
  type?: string;
  action?: string;
  error?: string;
  message?: string;
}
```

The result is deliberately permissive because endpoint behavior can vary by source and embedder. A successful response may include `resolvedPath`; a failure can provide `error` or `message`. Consumers should not assume optional fields are present solely because `success` is true.

## Renderer Integration

`DocRenderHandlers` is the context supplied to a consumer's `renderContent` callback. It connects rendered content to navigation and link resolution without introducing a separate `DocContentRenderer` interface layer.

| Handler or value | Type | Responsibility |
| --- | --- | --- |
| `onInternalLinkClick` | `(path, options?) => void` | Navigate to a source path and optionally expand a folder or mark the click as an internal-link action. |
| `currentPath` | `string` | Identify the document currently being rendered. |
| `sourceId` | `DocSourceId` | Tell the consumer which registered source owns the document. |
| `onResolveLink` | Optional async callback | Resolve a raw href against the current document path. |

The optional `onResolveLink` callback receives both the raw markdown href and the current path. This is important for relative links such as `./intro.md`, which cannot be reliably fetched as literal paths without source-aware resolution.

```typescript
const handlers: DocRenderHandlers = {
  currentPath: 'guides/start.md',
  sourceId: 'openframe-docs',
  onInternalLinkClick: (path, options) => {
    openDocument(path, options);
  },
  onResolveLink: async (href, currentPath) => {
    return resolveDocumentLink({ href, currentPath });
  },
};
```

## End-to-End Request Flow

The following flow describes the intended collaboration between an application, a source DAL, the viewer, and a renderer. It reflects the contracts in this module rather than a concrete implementation of any endpoint or storage system.

```mermaid
sequenceDiagram
    participant App as "Application"
    participant Dal as "DocSourceDal"
    participant Viewer as "Document Viewer"
    participant Renderer as "Content Renderer"
    participant Resolver as "Resolve Link Endpoint"

    App->>Dal: getStructure(client)
    Dal-->>App: DocNode[]
    App->>Viewer: supply structure
    Viewer->>Dal: getContent(client, path)
    Dal-->>Viewer: DocContent or null
    Viewer->>Renderer: render content and DocRenderHandlers
    Renderer->>Resolver: resolve href and currentPath
    Resolver-->>Renderer: ResolveLinkResult
    Renderer->>Viewer: onInternalLinkClick(resolvedPath, options)
```

## Navigation and Rendering Decisions

A viewer can use the contracts as a small state machine:

```mermaid
flowchart TD
    Start["Select a document path"] --> Load["Call getContent"]
    Load --> Found{{"Content found?"}}
    Found -->|"No"| Missing["Show missing document state"]
    Found -->|"Yes"| Type["Normalize documentType"]
    Type --> Markdown{{"Markdown document?"}}
    Markdown -->|"Yes"| MarkdownRenderer["Render markdown and sections"]
    Markdown -->|"No"| RichRenderer["Render rich-content metadata or file"]
    MarkdownRenderer --> Link{{"Internal href?"}}
    Link -->|"No"| Done["Keep rendered content"]
    Link -->|"Yes"| Resolve["Call onResolveLink"]
    Resolve --> Resolved{{"Resolved?"}}
    Resolved -->|"Yes"| Navigate["Call onInternalLinkClick"]
    Resolved -->|"No"| Broken["Show broken-link feedback"]
    RichRenderer --> Done
    Navigate --> Done
    Broken --> Done
```

## Compatibility and Design Decisions

### One Shared Document Vocabulary

The module replaces source-specific document node and content types with `DocNode` and `DocContent`. This allows knowledge-base, data-room, and future viewers to share navigation and rendering infrastructure while retaining source-specific DAL implementations.

### Optional Rich-Content Fields

Markdown sources do not need to populate file URLs, MIME types, or file sizes. Rich-content sources can provide those values without introducing a second content contract. This makes the viewer generic while preserving the metadata required for PDFs, external documents, and uploaded files.

### Generic Client Boundary

The default `Client = unknown` parameter prevents the frontend core library from pulling in a concrete database client. Consumers decide which client they use and can specialize the DAL type at compile time.

### Explicit Defaults

`documentType` is optional for compatibility with markdown-first documents. Consumers must interpret `undefined` as `'markdown'` for both `DocNode` and `DocContent`.

### Type-Narrowed Source Registry

`DocSourceId` documents the source IDs that may be passed through renderer handlers. It is a type-only integration handle; the viewer does not reach into or manage the application registry.

## Implementation Guidance

When implementing a source adapter:

1. Return stable, source-appropriate paths from `getStructure` and `getContent`.
2. Use `type: 'folder'` for containers and populate `children` when the structure is hierarchical.
3. Set `documentType` for non-markdown documents and omit it only when the document should use markdown behavior.
4. Return `null` from `getContent` when a requested path has no document payload.
5. Populate `sections` consistently so navigation and scroll-aware viewers can use the same metadata.
6. Populate rich-content fields only when the source can provide authoritative values.
7. Keep timestamps in ISO string form.
8. Add a new source ID to `DocSourceId` and the consuming registry together.
9. Pass the current document path to link resolution so relative hrefs can be resolved against the correct source location.

When implementing a renderer:

1. Normalize `content.documentType` with `content.documentType ?? 'markdown'`.
2. Use `sourceId` when calling a source-aware resolve-link endpoint.
3. Treat `onResolveLink` as optional and provide a safe fallback when it is unavailable.
4. Use `onInternalLinkClick` for viewer navigation instead of mutating the tree directly.
5. Handle absent optional metadata without assuming that every document is a stored file.

## Failure and Edge Cases

- A missing document is represented by `getContent` returning `null`, not by an incomplete `DocContent` object.
- A document with no `documentType` is markdown by convention.
- A folder may have no `children` property if its children are not loaded or if the source does not expose them inline.
- `onResolveLink` may be absent, so renderers should not invoke it without checking.
- Link resolution can fail while still returning a structured response; inspect `success` before using `resolvedPath`.
- `brokenLinks` is optional and applies to markdown-oriented content. Its absence does not prove that a document has no broken links.
- `sync` is optional because unsynchronized sources may have no mirror metadata.

## Module Summary

Types Doc Source is the stable type boundary for OpenFrame document viewers. Its tree, content, DAL, link-resolution, and renderer-handler contracts separate source-specific storage from shared navigation and rendering. The design supports markdown by default, rich document types when metadata is available, and multiple registered sources without imposing a database dependency on the frontend core library.
