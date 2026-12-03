# Features Knowledge Base

## Overview

The Features Knowledge Base module is the frontend presentation layer for browsing and reading knowledge base content in OpenFrame. It provides two complementary surfaces:

- A reusable table body for articles and folders, including loading states, archive mode, dates, status tags, row navigation, counts, and optional row actions.
- A reusable article detail view that presents metadata, rendered content, attachments, host-provided actions, and extension content.

The module is intentionally host-driven. It does not fetch articles, mutate publication state, resolve routes, format article content, or decide which actions are available. The host supplies data, navigation callbacks, rendered content, and action definitions while the module standardizes layout and interaction details.

The module belongs to the published frontend library artifact `@flamingo-stack/openframe-frontend-core`.

## Module Location

The implementation is in the `openframe-frontend-core` source tree:

- [`knowledge-base-article-view.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/knowledge-base/knowledge-base-article-view.tsx) contains the article detail surface.
- [`knowledge-base-table.tsx`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/components/features/knowledge-base/knowledge-base-table.tsx) contains the table model, cells, loading behavior, and navigation column.

The module has no declared child sub-modules in the supplied module tree. Its implementation is small, but it composes several shared frontend primitives, so its boundaries are best understood through the two surfaces below.

## Architecture Overview

The module separates article presentation from collection presentation. Both surfaces receive domain-shaped values from their host and delegate lower-level rendering to shared components.

```mermaid
flowchart LR
    Host["Host Feature or Page"] --> Table["Knowledge Base Table"]
    Host --> Article["Knowledge Base Article View"]
    Table --> DataTable["Shared Data Table"]
    Table --> TableCells["Name and Date Cells"]
    Article --> PageLayout["Shared Page Layout"]
    Article --> Metadata["Author, Updated, and Status Metadata"]
    Article --> Content["Host-Rendered Article Content"]
    Article --> Attachments["Shared Attachment Section"]
    DataTable --> Navigation["Row Navigation and New Tab Action"]
    PageLayout --> Actions["Host Actions and Menu"]
```

### Responsibility Boundaries

| Concern | Features Knowledge Base | Host Application | Shared Components |
|---|---|---|---|
| Article and folder data retrieval | No | Yes | No |
| Route construction | No | Yes, through `getHref` | No |
| Article content rendering | No | Yes, through `content` | Markdown or rich-content renderer supplied by the host |
| Publication or archive mutations | No | Yes, through action callbacks | Action menu and buttons |
| Table layout and loading rows | Yes | Configuration only | Data table primitives |
| Article metadata layout | Yes | Supplies values | Cards, tags, avatars, and text primitives |
| Attachment presentation | Yes | Supplies attachment data | Attachment list and detail section |
| Status-to-visual mapping | Yes, through the shared status variant map | Supplies the status value | Tag component |

## Core Components

### Knowledge Base Row

`KnowledgeBaseRow` is the normalized row contract used by the table. It supports both articles and folders:

- `id` identifies the row and is used as the data table row key.
- `type` distinguishes `ARTICLE`, `FOLDER`, or an additional host-defined string.
- `name` is the primary display value.
- `parentId` allows the host to represent hierarchy without making the table responsible for tree traversal.
- `status` carries an article status such as `DRAFT`, `PUBLISHED`, or `ARCHIVED`, while also allowing host-defined values.
- `summary` is shown for article rows when present.
- `createdAt` and `updatedAt` support standard and archive date modes.
- `tags` preserves row-level tag information for hosts that need it, although the supplied table cells do not render these tags directly.

The row contract keeps routing and data ownership outside the table. The host supplies `getHref`, which is used consistently for both row navigation and the open-in-new-tab action.

### Knowledge Base Article View Props

`KnowledgeBaseArticleViewProps` describes the complete article presentation boundary:

- `title` supplies the page heading.
- `onBack` optionally enables a back button.
- `actions` and `menuActions` supply host-built controls for operations such as publishing, archiving, moving, or other article-specific actions.
- `tags` supplies visible article labels.
- `author` supplies the author name, optional image URL, and deleted-account state.
- `updatedLabel` is already formatted by the host, keeping locale and formatting policy outside the component.
- `status` is mapped to a visual tag variant through `KNOWLEDGE_BASE_STATUS_VARIANT`.
- `content` is a `ReactNode`, allowing the host to choose its markdown or rich-content renderer.
- `attachments` supplies ticket-compatible attachments for the shared attachment list.
- `children` provides an extension point for host-specific content below the article, such as assignments or dialogs.
- `className` allows the host to replace the default page spacing.

### Knowledge Base Article Author

`KnowledgeBaseArticleAuthor` centralizes author display data. A `null` name is presented as `Unknown`. When `deleted` is true, the article view uses `DeletedUserAvatar` and error-colored name text. Otherwise, it uses `SquareAvatar`, falling back to the first supplied name character or `A` when no name exists.

This behavior preserves the distinction between an unavailable author identity and a normal author without requiring the host to select avatar components or visual states.

## Table Surface

The table surface is assembled by `KnowledgeBaseTableBody`, `getKnowledgeBaseColumns`, and `getKnowledgeBaseOpenColumn`. The table is configured as non-sortable because ordering and pagination remain host concerns.

### Standard And Archive Modes

`KnowledgeBaseTableMode` has two values:

- `standard` labels the date column `Created` and reads `createdAt`.
- `archive` labels the date column `Archived` and prefers `updatedAt`, falling back to `createdAt`.

Folders do not receive a date value. Article timestamps are split into a formatted date and time by the shared date utilities. The host therefore supplies ISO-compatible timestamp strings, while the table owns the visual representation.

### Name Cell

The name cell selects an item icon from `KNOWLEDGE_BASE_ITEM_ICON` based on the row type. It renders the name with truncation, displays `DRAFT` or `ARCHIVED` status tags when applicable, and renders an article summary beneath the name. Other status values remain available to the row contract but are not shown as a name-cell status tag by the supplied implementation.

The `min-w-0` wrappers are important to the layout: they allow long names and summaries to ellipsize instead of forcing the table wider than its container.

### Navigation And Actions

The table body accepts `getHref`, a stable function that maps each row to its destination. The data table uses that function for row links. The trailing open column uses the same destination and renders an explicit button that opens the target in a new tab.

The open button is marked with `data-no-row-click` so its interaction does not compete with the row-level navigation. It is disabled during loading, preventing placeholder rows from triggering navigation.

An optional `actionsColumn` can be inserted between the leading data columns and the open column. In compact mode, only the name column and the optional actions column are retained; the date and open-in-new-tab columns are omitted for narrow layouts.

### Loading And Empty States

Loading is true when either `isLoading` is supplied or the surrounding loading scope is active. While loading:

1. The table replaces the supplied items with a configurable number of placeholder rows.
2. Placeholder rows use the real name and date cells, allowing skeleton content to match the final geometry.
3. The row count receives the loading state.
4. The open-in-new-tab button remains visible as static disabled chrome.

The default empty message is `No items found.` and can be replaced by the host. `totalCount` allows the row count to represent a server-side total rather than only the currently loaded page.

## Article Detail Surface

`KnowledgeBaseArticleView` builds an article page in a fixed order:

1. Page heading, optional back navigation, and host-provided actions.
2. Optional article tags.
3. Author, updated label, and status metadata card.
4. Host-rendered article body.
5. Optional attachments section.
6. Host-provided child content.

The component does not infer article state from content or attachments. It renders the values passed by the host and leaves mutation behavior to the supplied action definitions.

### Metadata Card

The metadata card uses a responsive grid. On smaller layouts, the status block moves below a border separator; on larger layouts, author, updated, and status information can occupy three columns.

The author block uses the deleted-account treatment described above. The updated value is displayed as a preformatted label, which enables the host to provide relative dates, localized dates, or product-specific wording without coupling the shared component to a date library.

The status tag uses the status-to-variant mapping exported by the knowledge base feature. This keeps status colors and semantic presentation consistent between the table and article view.

### Content And Attachments

`content` is rendered directly after the metadata card. This is deliberately a `ReactNode` rather than a string: the host can provide markdown output, loading content, error content, or a richer renderer without the article view knowing how content is produced.

Attachments are rendered only when the array is non-empty. They are placed in a labeled `TicketDetailSection` and rendered by `TicketAttachmentsList`, reusing the platform's established attachment behavior.

The `children` slot is rendered last. Hosts can use it for related dialogs, assignment controls, or other article-specific sections while preserving the standard article shell.

## Data And Interaction Flow

```mermaid
sequenceDiagram
    participant Host as "Host Page"
    participant Table as "Knowledge Base Table"
    participant Data as "Shared Data Table"
    participant Article as "Knowledge Base Article View"
    participant Renderer as "Host Content Renderer"

    Host->>Table: Provide rows, mode, loading state, and getHref
    Table->>Data: Build columns and row model
    Data-->>Host: Render rows, counts, empty state, and navigation
    Host->>Article: Provide article metadata and actions
    Article->>Renderer: Render supplied content node
    Renderer-->>Article: Return article body node
    Article-->>Host: Render article shell and extension content
```

## Integration Guidance

### Supplying A Table

A host integrating the table should:

1. Normalize article and folder records into `KnowledgeBaseRow` values.
2. Pass a stable `getHref` function, preferably a module-level function or a memoized callback.
3. Use `mode="archive"` for archived listings so the date label and timestamp preference match the archive context.
4. Set `isLoading` while the host is fetching or changing the current result set.
5. Pass `totalCount` when pagination is server-side and the total is known.
6. Provide `actionsColumn` for row actions that must appear beside the name.
7. Set `compact` for narrow layouts where date and open-in-new-tab affordances are not appropriate.

### Supplying An Article

A host integrating the article view should:

1. Pass the article title and a formatted `updatedLabel`.
2. Convert the article's author state into `KnowledgeBaseArticleAuthor`, including deleted-account state.
3. Render article markdown or rich content before passing it as `content`.
4. Build `actions` and `menuActions` from the current article permissions and status.
5. Pass attachments in the shared `TicketAttachment` shape.
6. Use `children` only for content that belongs below the article body and attachments.
7. Supply `onBack` only when the surrounding route has a meaningful back destination.

## State And Error Considerations

The module does not define an error state or retry behavior. Hosts should render an error node through their surrounding page or pass an appropriate content node when article content cannot be loaded. Similarly, a failed table request should be represented by the host outside the table, or by an empty-state message when that is the intended product behavior.

Status values are intentionally extensible at the row boundary, but the supplied visual treatment only maps known knowledge base statuses. If a host introduces additional statuses, it should extend the shared status mapping and the relevant rendering policy rather than assuming unknown values have a safe visual variant.

## Accessibility And Responsive Behavior

The implementation relies on shared primitives for accessible controls and semantics:

- The page layout owns heading, back-button, and action semantics.
- The open-in-new-tab control has an explicit accessible label.
- Avatars receive meaningful fallback and alternative text values.
- Loading controls are disabled rather than interactive.
- Truncation preserves compact layouts while shared tooltip behavior can expose clipped values.
- The table hides lower-priority columns at responsive breakpoints and supports a compact mode for narrow surfaces.

## Dependencies And Reuse

The module composes shared frontend-core primitives rather than duplicating them:

- Layout: `PageLayout` and feature table layout properties.
- Metadata and status: `Card`, `Tag`, `SquareAvatar`, `DeletedUserAvatar`, and `TruncateText`.
- Attachments: `TicketDetailSection` and `TicketAttachmentsList`.
- Tables: `DataTable`, `ColumnDef`, `Row`, `useDataTable`, loading-row helpers, and table layout utilities.
- Interaction: `Button`, `openInNewTab`, and `useLoadingScope`.
- Knowledge base presentation: `KNOWLEDGE_BASE_ITEM_ICON` and `KNOWLEDGE_BASE_STATUS_VARIANT`.

These dependencies keep the module aligned with the rest of the frontend library's spacing, typography, loading, accessibility, and responsive conventions.

## Published Library Context

The module is distributed as part of the npm artifact `@flamingo-stack/openframe-frontend-core`, version `0.0.108` in the repository's published-artifact inventory. The artifact is consumed by OpenFrame OSS Frontend. Public types and components in this module should therefore be treated as shared library API: changes to row shape, article props, status handling, or navigation behavior can affect downstream applications.

## Summary

Features Knowledge Base provides a presentation-focused contract for two knowledge base workflows: finding an article or folder in a responsive table and reading an individual article in a structured detail page. Its principal design choice is to keep data access and business actions in the host while centralizing visual structure, loading behavior, status presentation, navigation affordances, and attachment rendering in reusable frontend components.
