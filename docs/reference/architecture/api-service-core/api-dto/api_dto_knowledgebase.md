# Api Dto Knowledgebase

The Api Dto Knowledgebase module defines the request objects used by the API service core to create, update, filter, delete, and attach content to knowledge-base items. These Java DTOs form the boundary between API input handling and the knowledge-base domain and persistence services.

The module contains eight input types in the `com.openframe.api.dto.knowledgebase` package. They use Lombok for construction and accessors, Jakarta Bean Validation for request constraints, and shared domain types for article status, item type, scope, and assignment targeting.

## Module Role

Api Dto Knowledgebase is an input-contract module rather than a service or repository. It does not persist files, move folders, or publish events itself. Instead, it carries validated intent to API controllers, data fetchers, and service implementations elsewhere in the API service core.

```mermaid
flowchart LR
    Client["API Client"] --> ApiLayer["API Controllers and Data Fetchers"]
    ApiLayer --> Dto["Api Dto Knowledgebase"]
    Dto --> KnowledgeService["Knowledge-Base Services"]
    KnowledgeService --> Repository["Knowledge-Base Repository"]
    Repository --> Store["Knowledge-Base Data Store"]
    Dto --> Domain["Knowledge-Base Domain Types"]
```

## Package Organization

All DTOs are located under `openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase` and share the same package:

```text
com.openframe.api.dto.knowledgebase
├── CreateArticleInput
├── CreateKnowledgeBaseAttachmentInput
├── CreateKnowledgeBaseTempAttachmentInput
├── DeleteFolderInput
├── KnowledgeBaseFilterInput
├── LinkKnowledgeBaseTempAttachmentsInput
└── UpdateArticleInput
```

The module tree reports seven Java components for this module, while the supplied source set contains eight DTO classes. The source definitions are the authoritative detail for the contracts documented here.

## Common Implementation Pattern

Every DTO uses the following Lombok annotations:

- `@Data` generates accessors, mutators, `equals`, `hashCode`, and `toString`.
- `@Builder` supports readable programmatic construction.
- `@NoArgsConstructor` supports framework deserialization.
- `@AllArgsConstructor` supports complete object construction.

Validation annotations are evaluated when the surrounding API layer invokes Jakarta Bean Validation. The annotations do not execute validation when a DTO is constructed directly in ordinary Java code.

## Create Article Input

`CreateArticleInput` describes a new article or knowledge-base item.

| Field | Type | Constraints or Meaning |
|---|---|---|
| `name` | `String` | Required and non-blank. |
| `parentId` | `String` | Optional parent folder or knowledge-base item identifier. |
| `content` | `String` | Optional article body. |
| `summary` | `String` | Optional short description. |
| `status` | `KnowledgeBaseArticleStatus` | Optional article lifecycle status. |
| `tagIds` | `List<String>` | Optional, with at most 50 tag identifiers. |
| `assignedOrganizationIds` | `List<String>` | Optional, with at most 50 organization identifiers. |
| `assignedDeviceIds` | `List<String>` | Optional, with at most 50 device identifiers. |
| `assignedTicketIds` | `List<String>` | Optional, with at most 50 ticket identifiers. |
| `assignedKnowledgeArticleIds` | `List<String>` | Optional, with at most 50 related article identifiers. |
| `attachmentTempIds` | `List<String>` | Optional, with at most 50 temporary attachment identifiers. |

The DTO supports creating the article and declaring its initial hierarchy, metadata, assignments, related articles, and temporary attachments in one request. Only the article name is required by the DTO itself.

## Update Article Input

`UpdateArticleInput` describes changes to an existing article.

| Field | Type | Constraints or Meaning |
|---|---|---|
| `id` | `String` | Required and non-blank identifier of the article to update. |
| `name` | `String` | Optional replacement name. |
| `parentId` | `String` | Optional destination parent identifier. |
| `content` | `String` | Optional replacement article body. |
| `summary` | `String` | Optional replacement summary. |
| `moveToRoot` | `Boolean` | Optional instruction to move the article to the root. |
| `status` | `KnowledgeBaseArticleStatus` | Optional replacement lifecycle status. |
| `tagIds` | `List<String>` | Optional, with at most 50 tag identifiers. |
| `assignedOrganizationIds` | `List<String>` | Optional, with at most 50 organization identifiers. |
| `assignedDeviceIds` | `List<String>` | Optional, with at most 50 device identifiers. |
| `assignedTicketIds` | `List<String>` | Optional, with at most 50 ticket identifiers. |
| `assignedKnowledgeArticleIds` | `List<String>` | Optional, with at most 50 related article identifiers. |
| `attachmentTempIds` | `List<String>` | Optional, with at most 50 temporary attachment identifiers. |
| `deleteAttachmentIds` | `List<String>` | Optional, with at most 50 attachment identifiers to remove. |

`UpdateArticleInput` differs from `CreateArticleInput` in three important ways: it requires an existing article identifier, it can explicitly move an article to the root, and it can request deletion of existing attachments. The DTO does not enforce that at least one mutable field is supplied; that semantic check belongs to the consuming service.

## Attachment Inputs

### Create Knowledge Base Attachment Input

`CreateKnowledgeBaseAttachmentInput` represents attachment metadata associated with an existing article.

| Field | Type | Constraints or Meaning |
|---|---|---|
| `articleId` | `String` | Required and non-blank article identifier. |
| `fileName` | `String` | Required and non-blank file name. |
| `contentType` | `String` | Optional media type such as an application-defined content type. |
| `fileSize` | `Long` | Optional size in bytes; when supplied, must be zero or greater. |

This DTO references an article directly and is suitable when the attachment operation already has a target article.

### Create Knowledge Base Temp Attachment Input

`CreateKnowledgeBaseTempAttachmentInput` represents attachment metadata before it is linked to an article.

| Field | Type | Constraints or Meaning |
|---|---|---|
| `fileName` | `String` | Required and non-blank file name. |
| `contentType` | `String` | Optional media type. |
| `fileSize` | `Long` | Optional size in bytes; when supplied, must be zero or greater. |

The absence of `articleId` distinguishes this temporary-upload contract from the direct attachment contract. A later link operation associates one or more temporary attachment identifiers with an article.

### Link Knowledge Base Temp Attachments Input

`LinkKnowledgeBaseTempAttachmentsInput` completes the temporary-upload flow.

| Field | Type | Constraints or Meaning |
|---|---|---|
| `articleId` | `String` | Required and non-blank target article identifier. |
| `tempIds` | `List<String>` | Required and non-empty, with at most 50 temporary attachment identifiers. |

The combination of `@NotEmpty` and `@Size(max = 50)` ensures that a request contains at least one temporary attachment and no more than 50. The DTO does not require each list element to be non-blank.

```mermaid
sequenceDiagram
    participant Client as API Client
    participant Upload as Attachment API
    participant Temp as Temporary Attachment Store
    participant Article as Article Service

    Client->>Upload: Create temporary attachment metadata
    Upload->>Temp: Store temporary attachment
    Temp-->>Upload: Return temporary identifier
    Upload-->>Client: Return temporary identifier
    Client->>Article: Link article identifier and temporary identifiers
    Article->>Temp: Resolve temporary attachments
    Temp-->>Article: Return attachment metadata
    Article->>Article: Associate attachments with article
    Article-->>Client: Return link result
```

## Folder Deletion Input

`DeleteFolderInput` describes deletion behavior for a folder or knowledge-base item that can contain children.

| Field | Type | Constraints or Meaning |
|---|---|---|
| `id` | `String` | Required and non-blank folder identifier. |
| `childrenAction` | `FolderChildrenAction` | Optional policy for handling child items. |
| `moveTargetFolderId` | `String` | Optional destination folder when children are moved. |

`FolderChildrenAction` is referenced by the DTO but is not defined in the supplied component set. The consuming service is responsible for validating combinations such as a move action with a usable `moveTargetFolderId`.

## Knowledge Base Filter Input

`KnowledgeBaseFilterInput` describes selection criteria for knowledge-base queries.

| Field | Type | Constraints or Meaning |
|---|---|---|
| `parentId` | `String` | Restricts results to a parent item or folder. |
| `type` | `KnowledgeBaseItemType` | Restricts results by knowledge-base item type. |
| `tagIds` | `List<String>` | Restricts results by tag identifiers. No DTO-level size limit is declared. |
| `scope` | `KnowledgeBaseScope` | Applies a knowledge-base visibility or selection scope. |
| `assignedTo` | `AssignmentTargetInput` | Applies an assignment target filter. |

`AssignmentTargetInput` contains a `targetType` and `targetId`, allowing the filter to represent a typed assignment target rather than a single hard-coded identifier category. `KnowledgeBaseItemType` and `KnowledgeBaseScope` are referenced domain or API types; their values are not included in the supplied source components.

## Validation and Boundary Behavior

The DTO constraints establish basic shape and size rules:

- `@NotBlank` rejects null, empty, or whitespace-only required strings.
- `@NotEmpty` rejects null and empty collections for temporary-attachment linking.
- `@Size(max = 50)` caps the number of identifiers in article assignment, tag, attachment, and deletion collections.
- `@PositiveOrZero` allows zero-byte files while rejecting negative file sizes.

The DTOs do not validate identifier existence, authorization, parent-child relationships, duplicate identifiers, enum compatibility with a specific operation, or whether a requested move would create a cycle. Those checks must be performed by the API service and persistence layers.

## Component Interaction

```mermaid
flowchart TD
    Input["Incoming API Input"] --> Validation["Jakarta Bean Validation"]
    Validation --> Create["CreateArticleInput"]
    Validation --> Update["UpdateArticleInput"]
    Validation --> Attach["Attachment Inputs"]
    Validation --> Delete["DeleteFolderInput"]
    Filter["Query Criteria"] --> FilterDto["KnowledgeBaseFilterInput"]
    Create --> ArticleService["Article and Folder Service"]
    Update --> ArticleService
    Attach --> AttachmentService["Attachment Service"]
    Delete --> ArticleService
    FilterDto --> QueryService["Knowledge-Base Query Service"]
    ArticleService --> DomainModel["Knowledge-Base Domain Model"]
    AttachmentService --> DomainModel
    QueryService --> DomainModel
```

## Usage Considerations

1. Use `CreateArticleInput` for initial article metadata and relationships, not for updating an existing article.
2. Use `UpdateArticleInput.id` to identify the target article. Treat omitted optional fields according to the update service's patch semantics.
3. Use temporary attachment DTOs when file upload and article mutation are separate API operations.
4. Keep `tempIds`, `attachmentTempIds`, and other identifier lists within the declared maximum of 50 elements.
5. Treat `moveToRoot` and `parentId` as potentially competing hierarchy instructions and resolve their precedence in service logic.
6. Supply `moveTargetFolderId` only when the selected child-handling policy requires a destination.
7. Do not assume DTO validation confirms that referenced articles, folders, tags, organizations, devices, tickets, or attachments exist.

## Source Files

- [CreateArticleInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/CreateArticleInput.java)
- [CreateKnowledgeBaseAttachmentInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/CreateKnowledgeBaseAttachmentInput.java)
- [CreateKnowledgeBaseTempAttachmentInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/CreateKnowledgeBaseTempAttachmentInput.java)
- [DeleteFolderInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/DeleteFolderInput.java)
- [KnowledgeBaseFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/KnowledgeBaseFilterInput.java)
- [LinkKnowledgeBaseTempAttachmentsInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/LinkKnowledgeBaseTempAttachmentsInput.java)
- [UpdateArticleInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/UpdateArticleInput.java)

## Summary

Api Dto Knowledgebase provides the API input vocabulary for knowledge-base article lifecycle operations, hierarchical organization, filtering, and attachment management. Its contracts enforce required identifiers, bounded collection sizes, and non-negative file sizes while leaving authorization, referential integrity, and business rules to the services that consume these DTOs.
