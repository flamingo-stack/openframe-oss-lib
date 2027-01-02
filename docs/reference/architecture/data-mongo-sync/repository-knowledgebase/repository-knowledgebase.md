# Repository Knowledgebase

## Purpose

The Repository Knowledgebase module provides the MongoDB persistence boundary for knowledge-base folders and articles. It defines a custom repository contract and a Spring Data MongoDB implementation for filtering, searching, counting, cursor-based pagination, archive handling, folder-tree resolution, and cursor lookup.

The module is part of the `openframe-data-mongo-sync` artifact and operates on `KnowledgeBaseItem` documents. It does not expose HTTP endpoints or own authorization decisions. Instead, it supplies query behavior to higher-level services that need deterministic knowledge-base navigation and article retrieval.

Source files:

- [`CustomKnowledgeBaseItemRepository.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/knowledgebase/CustomKnowledgeBaseItemRepository.java)
- [`CustomKnowledgeBaseItemRepositoryImpl.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/knowledgebase/CustomKnowledgeBaseItemRepositoryImpl.java)

## Architecture Overview

The module follows a narrow repository-port and adapter design:

- `CustomKnowledgeBaseItemRepository` declares the domain-oriented read operations.
- `CustomKnowledgeBaseItemRepositoryImpl` translates those operations into Spring Data `Query`, `Criteria`, `Sort`, and `Collation` objects.
- `MongoTemplate` executes the resulting queries against the `KnowledgeBaseItem` collection.
- `KnowledgeBaseParentFilter`, `KnowledgeBaseItemCursor`, `KnowledgeBaseArticleStatus`, and `KnowledgeBaseItemType` provide the filtering, pagination, status, and item-kind vocabulary used by the repository.

```mermaid
flowchart LR
    Caller["Knowledge Base Service"] --> Contract["Custom Knowledge Base Item Repository"]
    Contract --> Adapter["Custom Knowledge Base Item Repository Implementation"]
    Adapter --> Query["Spring Data Mongo Query"]
    Query --> Mongo["Mongo Template"]
    Mongo --> Store["Knowledge Base Item Documents"]
    Filter["Parent Filter and Item IDs"] --> Adapter
    Cursor["Knowledge Base Item Cursor"] --> Adapter
    Status["Article Status"] --> Adapter
```

## Responsibilities

### Repository Contract

The contract separates knowledge-base read concerns from query construction. Its methods cover four related use cases:

1. Browse folders within a parent scope.
2. Browse articles within a parent scope, optionally filtered by status.
3. Browse archived articles explicitly.
4. Resolve folder relationships and retrieve items needed to establish a cursor.

List methods accept a `limit` and cursor direction. Count methods use the same filtering rules without pagination. This lets callers return both a page and an accurate total for the same logical view.

### MongoDB Adapter

The implementation owns the persistence details:

- It builds reusable base queries for folders, active articles, and archived articles.
- It applies parent, item-ID, status, and text-search criteria.
- It converts cursor values into keyset predicates rather than using offset pagination.
- It applies stable sort orders and a folder-specific collation.
- It combines multiple operator criteria safely when a query contains both search and cursor conditions.
- It validates MongoDB identifiers before constructing an `_id` lookup.

## Query Operations

### Folder Browsing

`findFolders` returns folder documents after or before a cursor in the requested direction. The forward order is:

1. `name` ascending.
2. `_id` descending as the tie-breaker.

The backward order reverses both fields. Folder names use an English collation with case-insensitive comparison and numeric ordering. Consequently, names such as `Folder 2` sort before `Folder 10`, and case differences do not affect the primary ordering.

Folder queries can be restricted by:

- A parent filter.
- A case-insensitive substring match on `name`.
- An optional list of item IDs.

`countFolders` applies the same folder and filter criteria without cursor or limit constraints.

### Article Browsing

`findArticles` returns article documents using the following forward order:

1. `updatedAt` descending.
2. `_id` descending as the tie-breaker.

Backward paging reverses the effective fetch direction. Article searches match the requested text against both `name` and `summary`, using a quoted, case-insensitive regular expression.

When no status list is supplied, archived articles are excluded. A non-empty status list replaces that default and restricts results to the requested statuses. This preserves the team-collaboration behavior documented in the implementation: drafts remain visible to administrators, while archived content is held back unless explicitly requested.

`countArticles` mirrors the article filters and search behavior without pagination.

### Archived Article Browsing

`findArchivedArticles` is the explicit archive view. It requires both:

- `type = ARTICLE`
- `status = ARCHIVED`

It supports the same name-or-summary search and article keyset pagination as the general article query. `countArchivedArticles` reports the corresponding total.

### Folder Link Resolution

`findFolderLinks` retrieves every folder while projecting only the parent relationship fields needed to resolve a subtree. The projection avoids loading full folder documents when a caller only needs the folder graph.

The returned data is sufficient for a higher-level resolver to reconstruct parent-child relationships, identify root folders, and determine which folder IDs belong to a requested subtree.

### Article Export-Style Retrieval

`findAllArticles` returns all non-archived articles without parent filtering, text filtering, or cursor pagination. Its order is `name` ascending followed by `_id` descending. This operation is suited to callers that need a complete active-article set rather than a user-facing page.

### Cursor Item Lookup

`findCursorItem` converts the supplied string to a MongoDB `ObjectId` only when the value is valid. Invalid identifiers return `Optional.empty()` without querying MongoDB. Valid identifiers are looked up by `_id`, and a missing document is also represented as an empty `Optional`.

## Parent Scope Semantics

Parent filtering is centralized in `addParentCriteria`:

- An unrestricted parent filter adds no parent criterion.
- An empty parent-ID collection selects root items where `parentId` is null.
- One parent ID uses an equality predicate.
- Multiple parent IDs use an `in` predicate.

This allows the same repository methods to support unrestricted views, a single folder view, a root view, and a resolved subtree view without duplicating query logic.

```mermaid
flowchart TD
    Start["Parent Filter"] --> Restricted{{"Unrestricted?"}}
    Restricted -->|"Yes"| NoParent["Do Not Add Parent Criterion"]
    Restricted -->|"No"| HasParents{{"Parent IDs Present?"}}
    HasParents -->|"No"| Root["parentId Is Null"]
    HasParents -->|"One"| Single["parentId Equals One ID"]
    HasParents -->|"Many"| Multiple["parentId In Parent IDs"]
    NoParent --> Query["Execute Knowledge Base Query"]
    Root --> Query
    Single --> Query
    Multiple --> Query
```

## Keyset Pagination

The module uses keyset pagination to avoid the instability and increasing cost associated with offset-based paging. A cursor contains the last item’s relevant sort values and ID. The implementation then selects documents past that position in the requested direction.

### Folder Cursor Rules

For the forward folder order `(name ascending, _id descending)`, a document is after the cursor when either:

- Its name is greater than the cursor name under the configured collation.
- Its name is equal under the collation and its ID is lower than the cursor ID.

Backward paging reverses those comparisons. If the cursor has no valid ID, only the name comparison is used. If the cursor has no name, no folder position predicate is added.

### Article Cursor Rules

For the forward article order `(updatedAt descending, _id descending)`, a document is after the cursor when either:

- Its `updatedAt` is earlier than the cursor timestamp.
- Its timestamp is equal and its ID is lower than the cursor ID.

Backward paging reverses the timestamp and ID comparisons. A cursor without `updatedAt` falls back to ID-only positioning, but it must still contain a valid ID. A cursor without both values raises `InvalidCursorException`.

### Stable Tie-Breaking

The `_id` component makes ordering deterministic when names or timestamps collide. Without that tie-breaker, documents sharing the primary sort value could be skipped or repeated between pages as the database evaluates successive requests.

## Search And Criteria Composition

Folder searches apply a quoted regular expression to `name`. Article searches apply the same approach to both `name` and `summary` using an `$or` expression.

MongoDB query construction has an important implementation constraint: multiple operator criteria can collide when added directly to the root `Query`. The adapter therefore collects non-null composite criteria and:

- Adds one composite directly when only one exists.
- Wraps multiple composites in an explicit `$and` when search and cursor predicates coexist.

This keeps independent `$or` expressions intact and avoids Spring Data Mongo criteria-key collisions.

## Sorting And Collation

Folder sorting uses `FOLDER_NAME_COLLATION`, configured as English, strength 2, with numeric ordering enabled. The collation must be consistent across:

- The visible folder sort.
- The folder keyset comparisons.
- The MongoDB indexes that serve those operations, as indicated by the implementation’s reference to `MongoIndexConfig`.

Article sorting does not use the folder collation. It uses timestamp and object ID ordering, with the fetch direction inverted for backward pages. The query limit is applied after the sort is configured.

## Data And Error Boundaries

The repository assumes `KnowledgeBaseItem` is the persisted aggregate and uses these fields directly:

| Field | Role |
|---|---|
| `type` | Distinguishes folders from articles. |
| `parentId` | Associates an item with a folder or the root. |
| `name` | Folder ordering and folder/article search. |
| `summary` | Article search. |
| `status` | Active versus archived article selection. |
| `updatedAt` | Article ordering and cursor positioning. |
| `_id` | Stable tie-breaker and cursor identity. |

The adapter does not return null for optional cursor lookups. Invalid string IDs are handled as empty results, while structurally invalid article cursors that cannot establish a position fail with `InvalidCursorException`.

## Typical Request Flow

```mermaid
sequenceDiagram
    participant Caller as "Knowledge Base Service"
    participant Repo as "Repository Contract"
    participant Adapter as "Mongo Adapter"
    participant Mongo as "Mongo Template"

    Caller->>Repo: Request article page with filters and cursor
    Repo->>Adapter: findArticles(parent, search, ids, statuses, cursor, direction, limit)
    Adapter->>Adapter: Build type, parent, ID, and status criteria
    Adapter->>Adapter: Add search and keyset criteria
    Adapter->>Adapter: Apply article sort and limit
    Adapter->>Mongo: Execute query for Knowledge Base Item
    Mongo-->>Adapter: Return matching documents
    Adapter-->>Repo: Return article page
    Repo-->>Caller: Return page and optional count
```

## Operational Considerations

### Index Alignment

Folder performance depends on indexes that match the folder query predicates, sort fields, and configured collation. The collation used for keyset comparisons must match the collation used by the supporting index. Article views benefit from indexes covering article type, status, parent scope, search strategy, and the `(updatedAt, _id)` ordering used for pagination.

Exact index definitions are maintained outside this module, so deployment-specific index behavior should be verified in the data configuration used by the application.

### Page Limits

The repository applies the caller-provided `limit` directly to MongoDB queries. Higher layers should validate sensible limits before invoking the repository to protect database and application resources.

### Search Cost

The implementation uses regular expressions for name and summary search. Because the pattern is quoted and case-insensitive, it is safe from regular-expression metacharacter expansion, but substring searches may still require more database work than prefix or indexed text searches.

## Extension Guidance

When adding a knowledge-base query:

1. Add a domain-oriented method to `CustomKnowledgeBaseItemRepository`.
2. Keep document-field and MongoDB-specific details in `CustomKnowledgeBaseItemRepositoryImpl`.
3. Reuse the existing parent, status, search, cursor, and composite-criteria helpers where their semantics apply.
4. Define an explicit stable sort and tie-breaker for any paginated result.
5. Keep cursor comparisons consistent with the visible sort and its collation.
6. Add or verify supporting MongoDB indexes in the data configuration layer.
7. Preserve `Optional` for normal absence in cursor lookup rather than returning null.

## Module Boundaries

The Repository Knowledgebase module intentionally does not document or duplicate the responsibilities of the broader API, service, security, or frontend modules in the repository tree. Those modules may call this persistence boundary, but their endpoint, authorization, presentation, and orchestration behavior belongs to their own documentation.
