# Knowledgebase Repository

The Knowledgebase Repository module is the MongoDB persistence adapter for knowledge-base folders and articles. It exposes a focused repository contract and a `MongoTemplate`-based implementation for querying `KnowledgeBaseItem` documents.

The module is part of the `openframe-data-mongo-sync` artifact and is implemented in the `com.openframe.data.repository.knowledgebase` package. Its primary responsibilities are:

- Listing folders and articles with parent, text, status, and identifier filters.
- Providing stable forward and backward cursor pagination.
- Counting the result sets represented by list queries.
- Separating archived-article access from normal article access.
- Loading the minimal folder relationships needed to resolve a subtree.
- Looking up a document represented by a pagination cursor.
- Applying MongoDB collation that makes folder ordering case-insensitive and numeric-aware.

## Module Position

Knowledgebase Repository belongs to the synchronous MongoDB data layer. The interface defines the persistence boundary, while the implementation translates repository operations into Spring Data MongoDB queries.

```mermaid
flowchart LR
    Consumer["Knowledgebase service or API consumer"] --> Contract["CustomKnowledgeBaseItemRepository"]
    Contract --> Implementation["CustomKnowledgeBaseItemRepositoryImpl"]
    Implementation --> Template["Spring Data MongoTemplate"]
    Template --> Mongo["MongoDB KnowledgeBaseItem documents"]
    Implementation --> Cursor["KnowledgeBaseItemCursor"]
    Implementation --> Parent["KnowledgeBaseParentFilter"]
    Implementation --> Domain["KnowledgeBaseItem, type, and article status"]
```

The supplied module contains two core components:

| Component | Responsibility |
| --- | --- |
| `CustomKnowledgeBaseItemRepository` | Declares the knowledge-base query and counting contract. |
| `CustomKnowledgeBaseItemRepositoryImpl` | Builds and executes MongoDB queries, sort orders, collation rules, and cursor predicates. |

## Architecture Overview

The implementation follows a thin repository-adapter pattern:

1. A caller supplies a parent filter, optional search text, optional item identifiers, status filters, a cursor, direction, and limit.
2. The implementation builds base `Criteria` for item type, parent scope, status, identifiers, and search fields.
3. Cursor criteria are added as keyset predicates rather than using skip-based pagination.
4. Composite criteria are combined under an `and` expression when both search and cursor predicates contain `or` expressions.
5. Sort direction and result limits are applied.
6. `MongoTemplate` executes the query and maps results to `KnowledgeBaseItem`.

```mermaid
flowchart TD
    Request["Repository request"] --> Base["Build base criteria"]
    Base --> Scope["Apply parent and item ID scope"]
    Scope --> Search["Apply name or summary search"]
    Search --> CursorStep["Apply keyset cursor predicate"]
    CursorStep --> Composite["Combine operator criteria"]
    Composite --> Sort["Apply stable sort and limit"]
    Sort --> Execute["MongoTemplate find or count"]
    Execute --> Result["KnowledgeBaseItem results or count"]
```

## Repository Contract

The interface declares operations for three related views of knowledge-base data:

- **Folders:** folder listing and counting, ordered by name.
- **Current articles:** non-archived articles by default, with optional explicit statuses.
- **Archived articles:** a dedicated view that includes only archived articles.

It also exposes two structural operations:

- `findFolderLinks()` loads folder identifiers and parent identifiers without loading full folder documents.
- `findCursorItem(String id)` resolves a cursor item by MongoDB identifier.

Source: [`CustomKnowledgeBaseItemRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/knowledgebase/CustomKnowledgeBaseItemRepository.java)

### Folder Operations

`findFolders(...)` returns a page of folders under a requested parent scope. It supports:

- Optional name search using a case-insensitive regular expression.
- Optional filtering by item identifiers.
- Forward and backward cursor traversal.
- A caller-provided page limit.

Folders are ordered forward by `name` ascending and `_id` descending. Backward traversal reverses both components. The `_id` tie-breaker ensures deterministic results when folder names compare equally.

`countFolders(...)` uses the same folder scope and search filters without pagination. It intentionally does not apply cursor or ordering because the result is a total count.

### Article Operations

`findArticles(...)` returns articles under a parent scope. Search text is matched against both `name` and `summary`. When the status list is absent or empty, archived articles are excluded. This means drafts remain visible to the repository's intended administrative consumers unless a caller supplies a narrower status filter.

Articles are ordered forward by `updatedAt` descending and `_id` descending. Backward traversal uses the reverse order. The timestamp provides the primary recency order, while `_id` provides a stable tie-breaker.

`countArticles(...)` applies the same parent, identifier, status, and search criteria as `findArticles(...)`, but does not apply cursor pagination.

### Archived Article Operations

`findArchivedArticles(...)` is the explicit archived view. It restricts documents to:

- `type = ARTICLE`
- `status = ARCHIVED`

It retains the same name and summary search behavior and the same `updatedAt` plus `_id` keyset ordering as normal article queries.

`countArchivedArticles(...)` counts the matching archived articles without pagination.

### Structural and Cursor Operations

`findFolderLinks()` queries only folder documents and includes `parentId` in the projection. This is intentionally a lightweight operation for reconstructing or resolving folder relationships; it avoids loading full article or folder payloads.

`findAllArticles()` returns every non-archived article, ordered by `name` ascending and `_id` descending. Unlike the paginated methods, it does not accept a parent, search, status, or limit argument.

`findCursorItem(String id)` validates the supplied identifier as a MongoDB `ObjectId`. Invalid identifiers return `Optional.empty()` rather than causing a database query. Valid identifiers are looked up directly by `_id`.

## Filtering Model

### Parent Scope

The implementation delegates parent interpretation to `KnowledgeBaseParentFilter`:

- An unrestricted filter adds no `parentId` criterion.
- An empty parent-ID collection targets root items where `parentId` is null.
- One parent ID uses equality.
- Multiple parent IDs use an `in` criterion.

This gives callers a single repository operation that can represent the root, one folder, several folders, or the complete knowledge-base tree.

### Item Type

Folder methods always constrain `type` to `FOLDER`. Article methods constrain `type` to `ARTICLE`. Type criteria are applied independently of search and status criteria, preventing a folder query from returning article documents and vice versa.

### Item Identifier Filters

When `itemIds` is non-null, the implementation adds an `_id in (...)` criterion. A null list means no identifier restriction. The repository does not normalize or otherwise reinterpret the values before adding the criterion, so callers should provide identifiers in the representation expected by the mapped MongoDB document.

### Text Search

Folder search targets `name`. Article search targets either `name` or `summary`. Search values are passed through `Pattern.quote`, so user-provided text is treated as literal search text rather than an arbitrary regular expression. Matching is case-insensitive.

## Cursor Pagination

The module uses keyset pagination. A cursor identifies the last item seen, and the next query asks MongoDB for documents past that item in the selected direction. This avoids the performance and consistency problems that can occur with large offset-based pages.

### Folder Cursor

Folder position is based on `(name, _id)` under `FOLDER_NAME_COLLATION`:

- Forward: `name` ascending, then `_id` descending.
- Backward: `name` descending, then `_id` ascending.

If the cursor has a name, the implementation selects either names after or before that value. Items with the same name are resolved using the cursor `_id` tie-breaker. If the cursor ID is invalid or absent, only the name comparison is used.

### Article Cursor

Article position is based on `(updatedAt, _id)`:

- Forward: `updatedAt` descending, then `_id` descending.
- Backward: `updatedAt` ascending, then `_id` ascending.

For forward traversal, an item is past the cursor when its timestamp is older, or when its timestamp is equal and its identifier is lower. Backward traversal reverses those comparisons. If the cursor has no timestamp, the implementation falls back to the identifier. If both timestamp and identifier are unusable, it throws `InvalidCursorException` because it cannot construct a safe continuation predicate.

### Combining Search and Cursor Predicates

Article search produces an `or` expression over `name` and `summary`. Cursor positioning also produces an `or` expression. Spring Data MongoDB rejects multiple root criteria with the same null key, so `addComposites(...)` combines present operator criteria under a single root `and` expression. This preserves the intended meaning:

- Match the base type and scope criteria.
- Match the search expression, when present.
- Match the cursor-position expression, when present.

## Ordering and Collation

The public `FOLDER_NAME_COLLATION` is configured as English collation with strength 2 and numeric ordering enabled. This produces user-facing folder ordering that is:

- Case-insensitive, so names such as `apple` and `Zebra` are compared without case dominating the order.
- Numeric-aware, so `Folder 2` precedes `Folder 10`.

The same collation is attached to folder queries and must also be reflected by the MongoDB indexes intended to serve those queries. Without matching index collation, MongoDB may not be able to use the expected index efficiently.

Article queries do not apply this folder-name collation because their primary ordering is based on `updatedAt` and `_id`.

## Query and Data Flow

```mermaid
sequenceDiagram
    participant Caller as "Repository caller"
    participant Repo as "Knowledgebase repository"
    participant Query as "Spring Data query builder"
    participant Mongo as "MongoDB"

    Caller->>Repo: Request page or count
    Repo->>Query: Build type, scope, search, and status criteria
    Query->>Query: Add cursor position and composite predicates
    Query->>Query: Apply collation, sort, and limit when needed
    Query->>Mongo: Execute find or count
    Mongo-->>Query: Documents or count
    Query-->>Repo: Map result to KnowledgeBaseItem
    Repo-->>Caller: Return page, count, or Optional item
```

## Error and Edge-Case Behavior

- Invalid cursor IDs do not necessarily fail a query. For folder cursors, the name predicate can still be used; for article cursors without a timestamp, an unusable ID causes `InvalidCursorException`.
- A null cursor starts from the relevant end of the ordered result set.
- A blank folder search does not add a name criterion.
- A blank article search does not add a name-or-summary criterion.
- An empty status list has the same behavior as a null status list: archived articles are excluded.
- Explicit statuses are passed through as an `in` criterion, allowing callers to request a selected set of article states.
- Invalid IDs passed to `findCursorItem` return an empty optional.
- Limits are applied directly to the MongoDB query, so callers should provide a positive, bounded page size appropriate for their endpoint or service policy.

## Operational Considerations

### Index Alignment

Folder list queries depend on the relationship between their filter fields, `(name, _id)` ordering, and `FOLDER_NAME_COLLATION`. MongoDB indexes serving these queries should use compatible collation settings. Article list queries should account for the article type, status, parent scope, search behavior, and `(updatedAt, _id)` ordering.

### Consistency of Cursor Fields

Consumers should return cursor values containing the fields used by the corresponding sort. Article cursors should preserve `updatedAt` and `_id` whenever possible. Folder cursors should preserve `name` and `_id`. Changing a document's sort field between page requests can legitimately move it between pages, which is a normal keyset-pagination characteristic.

### Archived Visibility

Normal article methods intentionally exclude archived articles by default. Consumers that need retention, recovery, or administrative archive views must use the dedicated archived methods or provide an explicit status filter where supported.

## Component Responsibilities

### `CustomKnowledgeBaseItemRepository`

The interface is the stable persistence contract. It keeps callers independent from `MongoTemplate`, `Query`, `Criteria`, BSON `ObjectId`, and collation details. Its method names describe the knowledge-base views and pagination semantics without exposing query-construction mechanics.

### `CustomKnowledgeBaseItemRepositoryImpl`

The implementation owns all MongoDB-specific behavior:

- Field-name constants and document criteria.
- Parent, folder, article, and archived-article query construction.
- Search regular-expression construction with literal escaping.
- Forward and backward sort definitions.
- Cursor position predicates and identifier conversion.
- Composite `or` expression handling.
- MongoDB collation configuration for folder names.
- Projection for lightweight folder-link loading.
- `MongoTemplate` execution and result mapping.

Source: [`CustomKnowledgeBaseItemRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/knowledgebase/CustomKnowledgeBaseItemRepositoryImpl.java)

## Summary

Knowledgebase Repository provides a purpose-built, cursor-aware MongoDB access layer for knowledge-base navigation and article retrieval. Its key design choices are explicit separation of folders, current articles, and archived articles; deterministic compound ordering; literal, case-insensitive search; parent-aware filtering; and collation-aware folder pagination. These choices keep knowledge-base browsing predictable while allowing callers to work through a small repository contract rather than directly constructing MongoDB queries.
