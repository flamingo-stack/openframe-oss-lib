# Api Dto Knowledgebase Details

This reference describes the eight transport models in the Api Dto Knowledgebase module. The source package is `com.openframe.api.dto.knowledgebase` in the `openframe-api-service-core` artifact.

## Article Inputs

### CreateArticleInput

`CreateArticleInput` describes a new knowledge-base article or folder-relative article placement.

| Field | Type | Contract |
|---|---|---|
| `name` | `String` | Required and nonblank. |
| `parentId` | `String` | Optional parent item identifier. |
| `content` | `String` | Optional article body. |
| `summary` | `String` | Optional short description. |
| `status` | `KnowledgeBaseArticleStatus` | Optional domain status. |
| `tagIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedOrganizationIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedDeviceIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedTicketIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedKnowledgeArticleIds` | `List<String>` | Optional, maximum 50 IDs. |
| `attachmentTempIds` | `List<String>` | Optional, maximum 50 staged attachment IDs. |

The model imports `KnowledgeBaseArticleStatus` from the knowledge-base document model. The DTO does not validate whether the parent, tags, assignments, or temporary attachments exist; those checks belong to the consuming service.

### UpdateArticleInput

`UpdateArticleInput` carries a partial article update identified by `id`.

| Field | Type | Contract |
|---|---|---|
| `id` | `String` | Required and nonblank. |
| `name` | `String` | Optional replacement name. |
| `parentId` | `String` | Optional new parent identifier. |
| `content` | `String` | Optional replacement body. |
| `summary` | `String` | Optional replacement summary. |
| `moveToRoot` | `Boolean` | Optional instruction to move the article to the root. |
| `status` | `KnowledgeBaseArticleStatus` | Optional replacement status. |
| `tagIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedOrganizationIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedDeviceIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedTicketIds` | `List<String>` | Optional, maximum 50 IDs. |
| `assignedKnowledgeArticleIds` | `List<String>` | Optional, maximum 50 IDs. |
| `attachmentTempIds` | `List<String>` | Optional, maximum 50 staged attachment IDs. |
| `deleteAttachmentIds` | `List<String>` | Optional, maximum 50 attachment IDs. |

`moveToRoot` provides an explicit alternative to supplying a new `parentId`. The DTO does not declare mutual-exclusion validation between those fields, so the service layer must define precedence and reject contradictory requests if necessary.

## Attachment Inputs

### CreateKnowledgeBaseAttachmentInput

This model describes an attachment that is already associated with an article.

- `articleId` is required and nonblank.
- `fileName` is required and nonblank.
- `contentType` is optional metadata.
- `fileSize` is optional and, when present, must be zero or greater through `@PositiveOrZero`.

The class carries metadata only. It does not contain file bytes or a storage URL.

### CreateKnowledgeBaseTempAttachmentInput

This model registers attachment metadata before association with an article.

- `fileName` is required and nonblank.
- `contentType` is optional.
- `fileSize` is optional and must not be negative when present.

The resulting temporary identifier can later be supplied through `CreateArticleInput`, `UpdateArticleInput`, or `LinkKnowledgeBaseTempAttachmentsInput`.

### LinkKnowledgeBaseTempAttachmentsInput

This model finalizes staged attachment association.

- `articleId` must be nonblank.
- `tempIds` must be nonempty through `@NotEmpty`.
- `tempIds` may contain at most 50 values through `@Size(max = 50)`.

The class validates presence and batch size, but not whether every temporary ID belongs to the caller or is still available.

## Folder Operations

### DeleteFolderInput

`DeleteFolderInput` controls a folder deletion request.

| Field | Type | Contract |
|---|---|---|
| `id` | `String` | Required and nonblank folder identifier. |
| `childrenAction` | `FolderChildrenAction` | Optional child-handling strategy. |
| `moveTargetFolderId` | `String` | Optional destination when children are moved. |

`FolderChildrenAction` is referenced but not declared in this DTO package. Action-specific requirements, such as requiring `moveTargetFolderId` for a move operation, must therefore be enforced by the application service or schema layer.

## Query Filters

### KnowledgeBaseFilterInput

`KnowledgeBaseFilterInput` expresses optional constraints for knowledge-base queries.

| Field | Type | Meaning |
|---|---|---|
| `parentId` | `String` | Restricts results to a hierarchy parent. |
| `type` | `KnowledgeBaseItemType` | Restricts results by item type. |
| `tagIds` | `List<String>` | Restricts results by tag identifiers. |
| `scope` | `KnowledgeBaseScope` | Applies a knowledge-base visibility or scope rule. |
| `assignedTo` | `AssignmentTargetInput` | Restricts results by an assignment target. |

No bean-validation annotations are declared on this class. An empty filter is therefore structurally valid and can represent an unfiltered query, subject to authorization and service-level safeguards.

`AssignmentTargetInput` comes from the API assignment DTO area, while `KnowledgeBaseItemType` and `KnowledgeBaseScope` are shared domain or API types. Keeping these references shared prevents divergent filter vocabularies between knowledge-base operations.

## Validation and Error Boundaries

```mermaid
flowchart LR
    Input["Incoming Input"] --> BeanValidation["Bean Validation"]
    BeanValidation -->|"valid"| ServiceRules["Service Rules"]
    BeanValidation -->|"invalid"| ValidationError["Validation Error"]
    ServiceRules --> Referential["IDs and Ownership"]
    ServiceRules --> Transition["Hierarchy and Status Rules"]
    ServiceRules --> Attachment["Attachment State"]
    Referential --> Result["Operation Result"]
    Transition --> Result
    Attachment --> Result
```

Bean validation covers only the annotations visible on each class:

- `@NotBlank` rejects null, empty, or whitespace-only strings.
- `@NotEmpty` rejects a null or empty collection.
- `@Size(max = 50)` bounds collection length.
- `@PositiveOrZero` rejects negative file sizes.

It does not validate ID syntax, duplicate IDs, entity existence, tenant ownership, authorization, file content, or relationships between fields.

## Implementation Conventions

All models use Lombok-generated accessors and constructors. The no-argument constructor supports framework deserialization, the all-argument constructor supports direct construction, and the builder supports explicit programmatic assembly. Because `@Data` makes these mutable Java beans, callers should treat them as request snapshots and avoid reusing an instance across concurrent operations.

When extending the module:

1. Add validation only for rules that are local to the request shape.
2. Keep entity and authorization checks in the service or domain layer.
3. Preserve the 50-item batch convention unless the downstream operation has a reviewed replacement.
4. Reuse shared domain enums and assignment inputs.
5. Update API schema mappings and client contracts together with the DTO.
