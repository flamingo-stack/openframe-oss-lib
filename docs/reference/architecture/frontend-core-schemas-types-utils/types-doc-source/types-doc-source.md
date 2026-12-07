# Types Doc Source

## Overview

The Types Doc Source module defines the shared TypeScript contracts for document trees, document content, source data access, link resolution, and renderer callbacks. It provides one source-neutral model for every document viewer consumer, including knowledge-base content, data-room files, and future document sources.

The module is located in `openframe-frontend-core/src/types/doc-source.ts` and is part of the frontend schemas and types library published by OpenFrame OSS Library. Its primary responsibility is type coordination: it does not fetch documents, render Markdown, resolve URLs, or access Supabase directly.

The implementation replaces source-specific node and content types with a common contract. As a result, viewers can switch between Markdown and rich documents while preserving a consistent tree-navigation and rendering interface.

Source: [`doc-source.ts`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/doc-source.ts)

## Responsibilities

The Types Doc Source module provides five core contracts and one supporting alias:

- **`DocNode`** describes a file or folder in a navigable document tree.
- **`DocumentType`** exposes the non-nullable document-type union for renderer registries.
- **`DocContent`** describes the content and metadata returned for a selected document.
- **`DocSourceDal`** defines the source adapter boundary for structure and content retrieval.
- **`ResolveLinkResult`** describes the outcome of resolving an internal document link.
- **`DocRenderHandlers`** defines the callbacks and context passed to content renderers.

The module also imports `DataSync` to represent synchronization metadata on mirrored documents. The import is type-only, so the module does not add a runtime dependency for that type.

## Architectural Role

The module sits between document-source adapters, viewer navigation, and content renderers. Adapters implement `DocSourceDal`; viewers consume `DocNode` and `DocContent`; renderers use `DocRenderHandlers` to navigate and resolve links.

```mermaid
flowchart LR
    SourceAdapter["Document Source Adapter"] -->|"DocSourceDal"| Viewer["Document Viewer"]
    Viewer -->|"DocNode tree"| Navigation["Tree Navigation"]
    Viewer -->|"DocContent"| Renderer["Content Renderer"]
    Renderer -->|"DocRenderHandlers"| Navigation
    Renderer -->|"onResolveLink"| Resolver["Resolve-Link Endpoint"]
    Resolver -->|"ResolveLinkResult"| Renderer
    SourceAdapter -->|"DataSync metadata"| Content["Document Content"]
    Content --> Viewer
```

The module is intentionally source-neutral. A source adapter can use a concrete client such as `SupabaseClient` without forcing this shared library to import a Supabase package. That decoupling is achieved through the generic `Client` parameter on `DocSourceDal`.

## Type Model

### `DocNode`

`DocNode` is the recursive representation of a document source tree. Both folders and files use the same shape, distinguished by the `type` discriminator.

| Property | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable identifier for the node. |
| `name` | `string` | Display name shown in navigation. |
| `slug` | `string` | Source-specific or URL-friendly identifier. |
| `path` | `string` | Path used to retrieve or navigate to the node. |
| `type` | `'file' \| 'folder'` | Identifies whether the node is a document or container. |
| `hasReadme` | `boolean` | Optional indication that a folder has a README-like document. |
| `sortOrder` | `number` | Optional per-row ordering value, primarily for data-room rows. |
| `documentType` | `DocumentType` | Optional rich-renderer discriminator. Undefined means Markdown. |
| `children` | `DocNode[]` | Optional recursive children for folders. |

The `documentType` field supports these values:

- `markdown` for ordinary text documents.
- `pdf` for PDF-backed content.
- `google_sheet` for Google Sheets content.
- `figma` for Figma content.
- `file` for a generic file-backed document.

Undefined `documentType` is deliberately meaningful: consumers must treat it as `markdown`. This keeps existing Markdown sources compatible while permitting richer sources to opt into an explicit renderer.

### `DocumentType`

`DocumentType` is a named alias for the non-nullable `DocNode['documentType']` union. Renderer maps can use it without repeating the union or handling `undefined` as a map key.

```typescript
const renderers: Record<DocumentType, RenderDocument> = {
  markdown: renderMarkdown,
  pdf: renderPdf,
  google_sheet: renderGoogleSheet,
  figma: renderFigma,
  file: renderFile,
};
```

A consumer that receives a `DocNode` or `DocContent` still needs to normalize an omitted discriminator before indexing this map.

### `DocContent`

`DocContent` is the payload returned by `DocSourceDal.getContent`. It combines fields needed by Markdown renderers and rich-content viewers without requiring every source to populate every field.

| Property | Type | Meaning |
| --- | --- | --- |
| `content` | `string` | Raw or source-renderable document content. |
| `sections` | `Array<{ id: string; title: string; level: number }>` | Heading or section metadata for navigation and page structure. |
| `path` | `string` | Canonical source path for the content. |
| `documentType` | `DocumentType \| undefined` | Rendering discriminator; omitted means Markdown. |
| `brokenLinks` | `string[]` | Optional Markdown link diagnostics. |
| `fileUrl` | `string` | Optional URL for a stored file. |
| `externalUrl` | `string` | Optional URL for an external provider. |
| `mimeType` | `string` | Optional media type. |
| `fileName` | `string` | Optional source file name. |
| `fileSize` | `number` | Optional file size. |
| `publishedAt` | `string` | Optional ISO publication timestamp. |
| `updatedAt` | `string` | Optional ISO modification timestamp. |
| `sync` | `DataSync` | Optional mirror and last-read synchronization metadata. |

The content shape is intentionally additive. A Markdown source normally needs `content`, `sections`, and `path`; a rich source may additionally populate file and external-provider metadata. SEO consumers can use `publishedAt` and `updatedAt` when the underlying source exposes reliable timestamps.

### `DocSourceDal<Client>`

`DocSourceDal` is the data-access boundary for a document source:

```typescript
interface DocSourceDal<Client = unknown> {
  getStructure(client: Client): Promise<DocNode[]>;
  getContent(client: Client, path: string): Promise<DocContent | null>;
}
```

The contract has two operations:

1. `getStructure` returns the source's navigable tree.
2. `getContent` loads content for a path and returns `null` when no document exists at that path.

The default `Client = unknown` allows the shared library to remain independent of a client implementation. A hub or application can specialize the contract with its own client type.

```typescript
import type { SupabaseClient } from '@supabase/supabase-js';

const docsDal: DocSourceDal<SupabaseClient> = {
  async getStructure(client) {
    return loadDocumentTree(client);
  },
  async getContent(client, path) {
    return loadDocumentContent(client, path);
  },
};
```

The interface does not prescribe caching, authentication, retries, pagination, persistence, or error handling. Those policies belong to the adapter or the application layer.

### `DocSourceId`

`DocSourceId` narrows the registry identifiers that can flow into renderer callbacks:

- `openframe-docs`
- `data-room-docs`
- `company-policies`

Adding a source requires both a type update here and registration in the consuming hub. The library does not inspect or own the source registry; the union exists to prevent callers from converting arbitrary strings into source identifiers without an explicit supported value.

### `ResolveLinkResult`

`ResolveLinkResult` describes the result of resolving a raw document link. The renderer uses `success` together with `type` and `action` to decide whether to navigate, expand a folder, or display a broken-link state.

| Property | Type | Meaning |
| --- | --- | --- |
| `success` | `boolean` | Whether resolution completed successfully. |
| `resolvedPath` | `string` | Resolved tree path when available. |
| `type` | `string` | Resolver-provided result classification. |
| `action` | `string` | Suggested consumer action. |
| `error` | `string` | Error identifier or diagnostic. |
| `message` | `string` | Human-readable diagnostic. |

All fields except `success` are optional because failed resolution and source-specific outcomes may not provide the same metadata.

### `DocRenderHandlers`

`DocRenderHandlers` is the renderer integration contract. It supplies current navigation context and callbacks without introducing an intermediate renderer interface.

| Property | Type | Meaning |
| --- | --- | --- |
| `onInternalLinkClick` | `(path, options?) => void` | Navigates to a resolved internal path and can request folder expansion. |
| `currentPath` | `string` | Path of the document currently being rendered. |
| `sourceId` | `DocSourceId` | Registry identifier used to disambiguate link resolution. |
| `onResolveLink` | `(href, currentPath) => Promise<ResolveLinkResult>` | Optional asynchronous resolver for raw Markdown links. |

The optional resolver is important for relative links. A renderer should pass the raw `href` and current path to the resolver rather than fetching the raw relative string directly. The viewer can auto-wire this callback when a resolve-link endpoint is configured.

## Data And Control Flows

### Loading A Document Tree

```mermaid
sequenceDiagram
    participant Viewer as Document Viewer
    participant Dal as Source DAL
    participant Client as Source Client
    Viewer->>Dal: getStructure(client)
    Dal->>Client: Load source tree
    Client-->>Dal: Source rows or files
    Dal-->>Viewer: DocNode[]
    Viewer->>Viewer: Build navigation from recursive nodes
```

The adapter converts source-specific records into `DocNode` values. The viewer does not need to know whether the tree came from a database, a file system, or an external document provider.

### Loading Document Content

```mermaid
flowchart TD
    Select["User selects a node"] --> Check["Check node type"]
    Check -->|"folder"| Expand["Expand or navigate folder"]
    Check -->|"file"| Fetch["Call getContent(client, path)"]
    Fetch --> Result{{"Content found?"}}
    Result -->|"Yes"| Normalize["Default missing document type to Markdown"]
    Result -->|"No"| Missing["Show missing-document state"]
    Normalize --> Choose["Select renderer"]
    Choose --> Render["Render DocContent"]
```

`getContent` returns `null` instead of requiring every adapter to invent a missing-content exception. Applications can map that result to their own empty, missing, or not-found UI.

### Resolving An Internal Link

```mermaid
sequenceDiagram
    participant Markdown as Markdown Renderer
    participant Handlers as DocRenderHandlers
    participant Endpoint as Resolve-Link Endpoint
    participant Viewer as Document Viewer
    Markdown->>Handlers: onResolveLink(href, currentPath)
    Handlers->>Endpoint: Resolve href for sourceId and currentPath
    Endpoint-->>Handlers: ResolveLinkResult
    alt resolution succeeds
        Handlers-->>Markdown: resolvedPath and action
        Markdown->>Handlers: onInternalLinkClick(resolvedPath, options)
        Handlers->>Viewer: Navigate and optionally expand folder
    else resolution fails
        Handlers-->>Markdown: failure result and diagnostic
        Markdown->>Markdown: Show broken-link state
    end
```

The source identifier is carried through `DocRenderHandlers` so a shared endpoint can distinguish similarly named paths in different document sources.

## Compatibility And Defaults

The contracts preserve compatibility with existing Markdown viewers through explicit defaults:

- Missing `DocNode.documentType` means `markdown`.
- Missing `DocContent.documentType` means `markdown`.
- Rich-content fields remain optional, so Markdown sources do not need placeholder URLs or file metadata.
- `children` is optional, allowing leaf nodes and lazily populated folders.
- `sortOrder` is optional and does not impose ordering on sources that do not provide it.
- `onResolveLink` is optional, allowing renderers to support content without internal-link resolution.

Consumers should normalize document types at the rendering boundary rather than assuming that the property is always present.

```typescript
function getDocumentType(node: Pick<DocNode, 'documentType'>): DocumentType {
  return node.documentType ?? 'markdown';
}
```

## Integration Guidance

### Implementing A Source Adapter

An adapter should translate source records into the shared shapes and preserve canonical paths consistently between `getStructure` and `getContent`.

```typescript
const dataRoomDal: DocSourceDal<DataRoomClient> = {
  async getStructure(client) {
    const rows = await client.listDocuments();
    return rows.map((row) => ({
      id: row.id,
      name: row.name,
      slug: row.slug,
      path: row.path,
      type: row.kind === 'directory' ? 'folder' : 'file',
      documentType: row.mimeType === 'application/pdf' ? 'pdf' : 'file',
      sortOrder: row.sortOrder,
    }));
  },
  async getContent(client, path) {
    const row = await client.getDocument(path);
    if (!row) return null;

    return {
      content: row.text ?? '',
      sections: [],
      path: row.path,
      documentType: row.documentType,
      fileUrl: row.fileUrl,
      mimeType: row.mimeType,
      fileName: row.fileName,
      fileSize: row.fileSize,
      sync: row.sync,
    };
  },
};
```

### Implementing A Renderer Registry

A renderer registry should handle the Markdown default before selecting a renderer. The registry should also define behavior for generic `file` documents, even when the application ultimately delegates them to a download or preview component.

```typescript
function renderDocument(content: DocContent): RenderedDocument {
  const documentType = content.documentType ?? 'markdown';
  return renderers[documentType](content);
}
```

### Wiring Link Handlers

A Markdown renderer should use `onResolveLink` when it is available and fall back to its normal external-link behavior when it is not. It should pass `currentPath` unchanged so relative references can be resolved relative to the document being displayed.

```typescript
async function handleHref(
  href: string,
  handlers: DocRenderHandlers,
): Promise<void> {
  if (!handlers.onResolveLink) {
    openExternalOrUnresolvedLink(href);
    return;
  }

  const result = await handlers.onResolveLink(href, handlers.currentPath);
  if (result.success && result.resolvedPath) {
    handlers.onInternalLinkClick(result.resolvedPath, {
      expandFolder: result.action === 'expand-folder',
      fromInternalLink: true,
    });
    return;
  }

  showBrokenLink(result.message ?? result.error ?? href);
}
```

## Boundaries And Non-Goals

The Types Doc Source module does not:

- Define a database schema or a Supabase query.
- Perform HTTP requests or resolve links itself.
- Decide how Markdown, PDF, Figma, or file content is rendered.
- Define a navigation component or viewer state machine.
- Guarantee that paths are URLs, filesystem paths, or database keys.
- Require every source to support every `documentType`.

These boundaries keep the types reusable across source implementations and allow consuming applications to apply their own transport, authorization, caching, and presentation policies.

## Failure Handling Expectations

Consumers should account for the following states:

- A structure may contain folders with no `children` yet.
- A selected path may produce `null` content.
- A document may omit `documentType` and therefore require Markdown normalization.
- Rich metadata may be absent even when content is available.
- Link resolution may fail while the document itself remains renderable.
- `ResolveLinkResult` may contain diagnostics without a resolved path.

The interfaces expose enough information for applications to present these states, but intentionally do not prescribe user-interface text or error classes.

## Extension Strategy

To add a new document source:

1. Add its registry identifier to `DocSourceId`.
2. Register the source in the consuming hub or application.
3. Implement `DocSourceDal` for the source's client type.
4. Map its structure and content into `DocNode` and `DocContent`.
5. Add renderer behavior if the source introduces a new `DocumentType`.
6. Wire the source identifier into link-resolution requests.

To add a new document format, extend the `documentType` union and `DocumentType` alias through `DocNode`, then update renderer maps and defaulting logic. Existing sources remain compatible because the field is optional and Markdown remains the fallback.

## Summary

Types Doc Source is the shared type boundary for OpenFrame document viewers. It unifies tree navigation, content payloads, source adapters, link resolution, and renderer callbacks while keeping storage and presentation concerns outside the library. Its optional rich-content fields and Markdown defaults allow existing document consumers to migrate to the common model incrementally, while `DocSourceDal<Client>` and `DocSourceId` provide explicit extension points for new sources and clients.
