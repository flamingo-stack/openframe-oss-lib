# Api Dto Knowledgebase

The Api Dto Knowledgebase module defines the request-side data-transfer objects used by the OpenFrame API for knowledge-base navigation, article authoring, attachment handling, folder deletion, filtering, and assignment-aware retrieval. It belongs to the `openframe-api-service-core` Maven artifact and is implemented in the `com.openframe.api.dto.knowledgebase` package.

The module is intentionally transport-focused. Its classes carry validated input between GraphQL or service boundaries and the API application layer; they do not persist articles, upload files, or perform authorization themselves.

## Module Scope

Api Dto Knowledgebase contains eight Java input models:

- `CreateArticleInput` — creates an article or places it beneath a parent item.
- `UpdateArticleInput` — changes article content, placement, status, assignments, and attachments.
- `CreateKnowledgeBaseAttachmentInput` — describes a permanent attachment associated with an article.
- `CreateKnowledgeBaseTempAttachmentInput` — describes an attachment staged before it is linked to an article.
- `LinkKnowledgeBaseTempAttachmentsInput` — links staged attachments to an article in a bounded batch.
- `DeleteFolderInput` — identifies a folder and the action to take for its children.
- `KnowledgeBaseFilterInput` — expresses hierarchy, type, tag, scope, and assignment filters.

All eight classes use Lombok `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor`, providing mutable transport objects plus builder-based construction. Validation annotations are evaluated by the API boundary that consumes these inputs.

## Architecture Overview

The module is an input boundary between API operations and the knowledge-base domain and persistence layers. Domain enums and assignment types are imported rather than redefined here, which keeps the DTO contract aligned with the underlying document model.

```mermaid
flowchart TD
    Client["API Client"] --> ApiBoundary["GraphQL or API Boundary"]
    ApiBoundary --> Dto["Api Dto Knowledgebase"]
    Dto --> Validation["Jakarta Validation"]
    Dto --> Domain["Knowledge Base Domain Types"]
    Validation --> Service["Knowledge Base Service Layer"]
    Domain --> Service
    Service --> Storage["Knowledge Base Persistence"]
    Service --> Files["Attachment Storage"]
```

### Data-Flow Principles

1. A client supplies an input object through an API operation.
2. Boundary validation rejects missing, empty, negative, or oversized values where constraints are declared.
3. The API service interprets the DTO and combines it with domain types such as article status, item type, scope, and assignment targets.
4. Downstream services perform hierarchy changes, association updates, and attachment storage.

The DTOs do not define response payloads. They also do not encode repository queries or storage-specific identifiers beyond the IDs needed by the API contract.

## Input Model Groups

### Article Lifecycle Inputs

`CreateArticleInput` and `UpdateArticleInput` represent article creation and modification. Both support a name, parent folder or article, body content, summary, status, tags, and assignment lists. Creation requires a nonblank name. Update requires a nonblank article ID and additionally supports `moveToRoot` and `deleteAttachmentIds`.

The assignment lists support up to 50 organization IDs, device IDs, ticket IDs, and related knowledge-article IDs. The attachment staging list also has a maximum of 50 IDs. These limits constrain a single API request and do not imply a global limit on an article.

### Attachment Inputs

`CreateKnowledgeBaseAttachmentInput` is used when an attachment is already associated with an article. It requires the article ID and file name, accepts an optional content type, and validates file size as zero or greater.

`CreateKnowledgeBaseTempAttachmentInput` has the same file metadata without an article ID. It supports upload workflows in which file metadata is registered before the final article is known.

`LinkKnowledgeBaseTempAttachmentsInput` completes that workflow by requiring an article ID and a nonempty list of temporary attachment IDs. The list is bounded at 50 IDs.

### Folder and Query Inputs

`DeleteFolderInput` requires a folder ID and accepts a `FolderChildrenAction` plus an optional target folder ID. The action and target together allow the service layer to determine whether children are moved, removed, or otherwise handled during deletion; the DTO itself does not enforce action-specific combinations.

`KnowledgeBaseFilterInput` is an optional-criteria filter. It can constrain results by parent ID, `KnowledgeBaseItemType`, tag IDs, `KnowledgeBaseScope`, and an `AssignmentTargetInput`. Since fields are nullable, callers can combine only the dimensions relevant to a query.

## Validation Contract

| Input | Required values | Collection limits | Numeric constraints |
|---|---|---|---|
| `CreateArticleInput` | `name` must be nonblank | Tags, assignments, and temporary attachments: 50 each | None |
| `UpdateArticleInput` | `id` must be nonblank | Tags, assignments, temporary attachments, and deleted attachments: 50 each | None |
| `CreateKnowledgeBaseAttachmentInput` | `articleId`, `fileName` must be nonblank | None | `fileSize` must be zero or greater |
| `CreateKnowledgeBaseTempAttachmentInput` | `fileName` must be nonblank | None | `fileSize` must be zero or greater |
| `LinkKnowledgeBaseTempAttachmentsInput` | `articleId` nonblank, `tempIds` nonempty | `tempIds`: 50 | None |
| `DeleteFolderInput` | `id` must be nonblank | None | None |
| `KnowledgeBaseFilterInput` | None | None declared here | None |

`@Size(max = 50)` limits collection cardinality but does not validate the contents of each ID. Referential integrity, ownership, permitted transitions, and action-specific rules remain responsibilities of the API and domain layers.

## Article and Attachment Flow

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Boundary as "API Boundary"
    participant Service as "Knowledge Base Service"
    participant Files as "Attachment Storage"
    participant Store as "Knowledge Base Store"

    Client->>Boundary: Submit temporary attachment metadata
    Boundary->>Service: Validate CreateKnowledgeBaseTempAttachmentInput
    Service->>Files: Stage attachment
    Files-->>Service: Return temporary attachment ID
    Client->>Boundary: Create or update article with temporary IDs
    Boundary->>Service: Validate article input
    Service->>Store: Persist article changes
    Client->>Boundary: Link temporary attachments
    Boundary->>Service: Validate LinkKnowledgeBaseTempAttachmentsInput
    Service->>Files: Attach staged files to article
    Files-->>Service: Confirm links
    Service-->>Boundary: Return operation result
    Boundary-->>Client: Return API response
```

## Relationship to Neighboring API Areas

The module consumes shared assignment and knowledge-base domain concepts. It is used alongside the API service layer, data repositories, and knowledge-base data fetchers in the wider OpenFrame library. Those neighboring modules are listed in the supplied module tree, but no links are added here because their generated documentation files are not part of this run.

For the detailed field-by-field reference, validation behavior, and implementation conventions, see [Api Dto Knowledgebase Details](api-dto-knowledgebase/api-dto-knowledgebase.md).

## Compatibility and Maintenance Notes

- These classes are public API-library types, so changing field names or validation constraints can affect OpenFrame API consumers.
- Adding a field should account for both serialization and the service operation that interprets it.
- Tightening a `@NotBlank`, `@NotEmpty`, or `@Size` constraint is a behavior change for clients.
- ID lists are represented as `List<String>` and should remain bounded to protect request size and downstream batch operations.
- Domain enums and shared input types should be reused rather than duplicated in this package.
