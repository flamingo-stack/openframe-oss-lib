# Knowledge Base Links Manager

## Overview

The Knowledge Base Links Manager module provides the shared frontend contracts and presentation components used to manage and display knowledge base content. Its core responsibilities are:

- Maintaining an editable list of article paths through `KnowledgeBaseLinksManager`.
- Representing article and folder rows for list and archive views through `KnowledgeBaseTableBody`.
- Rendering a complete article page through `KnowledgeBaseArticleView`.
- Keeping data access, routing, persistence, markdown rendering, and article mutations in the host application rather than inside the presentation components.

The module is part of the `@flamingo-stack/openframe-frontend-core` package. It is a UI library module: consumers provide the data, callbacks, routes, formatted labels, rendered article content, and optional actions.

## Module Boundary

The module is intentionally controlled by props. It does not fetch knowledge base data, update a server, decide authorization, or construct article URLs. Instead, it exposes stable data shapes and delegates those concerns to the consuming application.

```mermaid
flowchart LR
    Host["Host Application"] -->|"Provides data and callbacks"| Manager["Knowledge Base Links Manager"]
    Host -->|"Provides rows and route resolver"| Table["Knowledge Base Table"]
    Host -->|"Provides article state and rendered content"| View["Knowledge Base Article View"]
    Manager -->|"Emits updated links"| Host
    Table -->|"Navigates through host supplied hrefs"| Host
    View -->|"Invokes host supplied actions"| Host
```

## Architecture Overview

The module has three cooperating presentation areas:

1. **Link Management** — `KnowledgeBaseLinksManager` adapts the generic `ArrayEntryManager` to knowledge base article paths.
2. **Collection Browsing** — `KnowledgeBaseTableBody` builds a responsive data table with article and folder rows, loading placeholders, status badges, dates, and optional actions.
3. **Article Presentation** — `KnowledgeBaseArticleView` composes page layout, metadata, article content, attachments, and host-provided children.

These areas share knowledge base concepts such as article status, paths, tags, and article identity, but they remain independently composable.

```mermaid
flowchart TD
    Links["Knowledge Base Links Manager"] --> ArrayManager["Array Entry Manager"]
    TableBody["Knowledge Base Table Body"] --> DataTable["Data Table"]
    TableBody --> RowModel["Knowledge Base Row"]
    ArticleView["Knowledge Base Article View"] --> PageLayout["Page Layout"]
    ArticleView --> ArticleMeta["Article Metadata"]
    ArticleView --> ArticleContent["Host Rendered Content"]
    ArticleView --> Attachments["Optional Attachments"]
    RowModel --> Status["Knowledge Base Status"]
    ArticleMeta --> Status
```

## Core Data Contracts

### Knowledge Base Link

`KBLink` is the editable value managed by `KnowledgeBaseLinksManager`.

| Field | Type | Required | Description |
| --- | --- | --- | --- |
| `kb_article_path` | `string` | Yes | Relative path to the article, such as `/api/authentication/api-keys.md`. |
| `display_order` | `number` | No | Optional ordering value supplied for consumers that need explicit ordering. |

The manager treats the link as an opaque entry. It does not validate whether the path exists or resolve the path into article content.

### Knowledge Base Link Manager Props

`KnowledgeBaseLinksManagerProps` defines the controlled-component interface.

| Prop | Type | Description |
| --- | --- | --- |
| `links` | `KBLink[]` | Current editable collection. |
| `onChange` | `(links: KBLink[]) => void` | Callback receiving the next collection after an entry-management operation. |
| `className` | `string` | Optional styling class forwarded to the underlying entry manager. |

Because the component is controlled, the parent owns the source of truth. The parent should update `links` after handling `onChange`.

### Knowledge Base Row

`KnowledgeBaseRow` is the table-facing model for both articles and folders.

| Field | Type | Description |
| --- | --- | --- |
| `id` | `string` | Stable row identity used by the data table. |
| `type` | `ARTICLE \| FOLDER \| string` | Determines article or folder presentation. Unknown values remain representable. |
| `name` | `string` | Display name for the row. |
| `parentId` | `string \| null` | Optional parent folder identity. |
| `status` | `KnowledgeBaseArticleStatus \| string \| null \| undefined` | Optional article or domain-specific status. |
| `summary` | `string \| null` | Optional article summary. |
| `createdAt` | `string \| null` | Creation timestamp used in standard mode. |
| `updatedAt` | `string \| null` | Update timestamp used in archive mode when available. |
| `tags` | Readonly array of tag records | Optional row metadata containing an identifier, key, and optional color. |

The row model is deliberately broader than the visual table. For example, `parentId` and `tags` can be used by the host for navigation or surrounding UI even though the core table cells do not render every field directly.

### Article Author

`KnowledgeBaseArticleAuthor` supplies the author metadata shown by the article view.

- `name` is nullable and falls back to `Unknown` when absent.
- `imageUrl` is optional and can be loaded directly by the browser.
- `deleted` switches the presentation to a deleted-user avatar and error-colored name.

### Article View Props

`KnowledgeBaseArticleViewProps` describes the complete article page boundary.

| Prop | Type | Description |
| --- | --- | --- |
| `title` | `string` | Article title shown in the page layout. |
| `onBack` | `() => void` | Optional back-navigation callback. |
| `actions` | `PageActionButton[]` | Optional primary page actions supplied by the host. |
| `menuActions` | `ActionsMenuGroup[]` | Optional menu actions supplied by the host. |
| `tags` | Readonly tag array | Optional article tags. |
| `author` | `KnowledgeBaseArticleAuthor` | Author metadata. |
| `updatedLabel` | `string` | Already formatted last-updated label. |
| `status` | `KnowledgeBaseArticleStatus` | Article lifecycle status used to select a status badge variant. |
| `content` | `ReactNode` | Rendered article body, normally produced by the host markdown renderer. |
| `attachments` | `TicketAttachment[]` | Optional attachments shown below the body. |
| `children` | `ReactNode` | Host extension area for assigned items, dialogs, or related controls. |
| `className` | `string` | Optional page styling override. |

## Knowledge Base Links Manager

`KnowledgeBaseLinksManager` is a thin domain adapter around `ArrayEntryManager`.

### Rendering Behavior

The adapter configures the generic manager with knowledge base-specific presentation values:

- Title: `Knowledge Base Articles`.
- Field key: `kb_article_path`.
- Placeholder: `Relative path (e.g., /api/authentication/api-keys.md)`.
- Empty state: `No knowledge base articles linked. Click "Add Article" to link articles.`
- Add action: `Add Article`.
- Icon: a `FileText` icon with the secondary text color.

The component forwards the supplied `links`, `onChange`, and `className` to `ArrayEntryManager`. Consequently, add, edit, remove, and collection-update behavior is owned by the generic entry manager and the controlled parent state.

### Data Flow

```mermaid
sequenceDiagram
    participant Host as "Host Application"
    participant Manager as "Knowledge Base Links Manager"
    participant ArrayManager as "Array Entry Manager"

    Host->>Manager: Pass links and onChange
    Manager->>ArrayManager: Configure article field and labels
    ArrayManager-->>Manager: User edits entries
    Manager-->>Host: Return next KBLink collection
    Host->>Manager: Render updated links
```

### Integration Guidance

1. Keep `links` in parent state or in the host form model.
2. Pass the same `onChange` handler used by the form or editor that persists the article metadata.
3. Store relative article paths in `kb_article_path`; URL resolution belongs to the host.
4. Treat `display_order` as optional metadata. If ordering matters, define the ordering policy in the host and preserve it when handling `onChange`.

## Knowledge Base Table

`KnowledgeBaseTableBody` renders a responsive, non-sorting table body for articles and folders.

### Column Composition

The table builds columns with `getKnowledgeBaseColumns` and optionally adds an actions column and an open-in-new-tab column.

- **Name column** — Always present. Shows the item icon, name, lifecycle status for draft or archived articles, and an article summary when available.
- **Created or archived column** — Present in standard and non-compact layouts. Standard mode uses `createdAt`; archive mode uses `updatedAt` and labels the column `Archived`.
- **Actions column** — Optional and supplied by the host.
- **Open column** — Present in non-compact layouts. It uses `getHref` and opens the resolved destination in a new tab.

The date column is hidden at narrower breakpoints, while compact mode keeps only the name and optional actions. This allows the same model to support full-page tables and constrained layouts.

### Row Navigation

The host supplies `getHref`, a stable function mapping each row to its destination. The table uses that function for both row navigation and the open-in-new-tab button.

Folders and articles can therefore share a table while retaining different destinations. The table itself does not infer routes from `id`, `parentId`, or `type`.

### Loading and Empty States

While loading, the table creates placeholder article rows through `loadingItem`. The real name and date cells render their skeleton forms under the loading scope, preserving the eventual table geometry.

Loading can be activated by either:

- The explicit `isLoading` prop.
- A surrounding loading scope.

When no data is available after loading, `emptyMessage` is rendered. The default is `No items found.` The optional `skeletonRows` value controls the number of placeholder rows, otherwise the shared data-table default is used.

### Standard and Archive Modes

| Mode | Date source | Date label | Row count item name |
| --- | --- | --- | --- |
| `standard` | `createdAt` | `Created` | `item` |
| `archive` | `updatedAt`, falling back to `createdAt` | `Archived` | `article` |

Only articles render dates. Folder rows return no date content, even when a folder has timestamps in the supplied model.

### Table Interaction Flow

```mermaid
flowchart TD
    Input["Host Supplies Rows"] --> Loading{"Loading?"}
    Loading -->|"Yes"| Skeleton["Create Placeholder Rows"]
    Loading -->|"No"| RealRows["Use Knowledge Base Rows"]
    Skeleton --> Columns["Compose Responsive Columns"]
    RealRows --> Columns
    Columns --> Render["Render Data Table"]
    Render --> RowClick["Navigate With getHref"]
    Render --> OpenButton["Open Resolved href in New Tab"]
    Render --> Empty["Show Empty Message When Needed"]
```

## Knowledge Base Article View

`KnowledgeBaseArticleView` presents an already-selected article. It is not an article editor and does not perform article queries or mutations.

### Layout and Metadata

The view composes `PageLayout` with:

1. The title and optional back button.
2. Host-provided primary and menu actions.
3. An optional tag strip.
4. An article metadata card containing author, updated label, and status.
5. The host-provided article body.
6. An optional attachments section.
7. Optional host children rendered after the article details.

The metadata card is responsive. Author and updated metadata share the first row at larger widths, while status moves to its own row on smaller layouts. At larger content widths, all three metadata groups can appear in a three-column arrangement.

### Author Presentation

The author display has three cases:

- A named author with an image uses `SquareAvatar`.
- A named author without an image uses the name as the avatar fallback.
- A deleted author uses `DeletedUserAvatar` and error-colored text.

A null author name is shown as `Unknown`, and the avatar fallback becomes `A` when no name is available.

### Content and Attachments

The `content` prop is rendered as provided. This keeps markdown parsing, sanitization, link handling, and content-specific policies in the host application.

Attachments are rendered only when the collection is non-empty. The view places them in a `TicketDetailSection` labeled `Attachments` and delegates item rendering to `TicketAttachmentsList`.

### Article View Flow

```mermaid
flowchart TD
    Article["Host Article State"] --> Header["Page Layout Header"]
    Article --> Tags["Optional Tags"]
    Article --> Metadata["Author, Updated Label, Status"]
    Article --> Body["Rendered Article Content"]
    Article --> AttachmentCheck{"Attachments Present?"}
    AttachmentCheck -->|"Yes"| AttachmentList["Attachment Section"]
    AttachmentCheck -->|"No"| Children["Host Extension Area"]
    AttachmentList --> Children
```

## Responsibilities and Non-Responsibilities

### Responsibilities

- Provide consistent knowledge base link-entry labels and field naming.
- Provide reusable article and folder row presentation.
- Provide responsive standard and archive table layouts.
- Provide loading skeleton behavior using shared table primitives.
- Present article metadata, status, content, attachments, and extension content.
- Preserve host control over routing, actions, data retrieval, and persistence.

### Non-Responsibilities

- Fetching article lists or article details.
- Validating relative paths or checking whether linked files exist.
- Resolving a row into a route.
- Parsing or rendering markdown.
- Publishing, archiving, deleting, or moving articles.
- Enforcing authorization or deciding which actions are available.
- Persisting link collections or article changes.

## Integration Checklist

When integrating the module into a host feature:

- Provide stable row IDs through `KnowledgeBaseRow.id`.
- Memoize `getHref` where possible because table columns depend on its identity.
- Return a valid destination for both article and folder rows.
- Supply formatted date labels to `KnowledgeBaseArticleView` rather than making the view format dates.
- Pass rendered article content through `content` and keep markdown policy in the host renderer.
- Use `children` for host-specific dialogs or related content rather than modifying the shared view.
- Keep the links manager controlled by updating `links` in response to `onChange`.
- Use `archive` mode for archived content so the table selects the updated timestamp and archive-specific labels.
- Provide `totalCount` when the host knows the server-side total; otherwise the row count represents only loaded rows.

## Source Components

The module is implemented by these source files:

- `openframe-frontend-core/src/components/features/knowledge-base-links-manager.tsx` — link data contract and controlled link manager.
- `openframe-frontend-core/src/components/features/knowledge-base/knowledge-base-article-view.tsx` — article page contract and presentation.
- `openframe-frontend-core/src/components/features/knowledge-base/knowledge-base-table.tsx` — row model, column builders, and table body.

The module is published as part of `@flamingo-stack/openframe-frontend-core` version `0.0.108` in the repository ecosystem snapshot. Java and Rust artifacts are outside this frontend module's runtime boundary.
