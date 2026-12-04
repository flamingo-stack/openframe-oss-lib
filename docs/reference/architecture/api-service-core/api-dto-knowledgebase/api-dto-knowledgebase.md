# Api Dto Knowledgebase

The Api Dto Knowledgebase module defines the request objects used by the OpenFrame API for creating, updating, filtering, deleting, and attaching knowledge-base content. The module is located in the `com.openframe.api.dto.knowledgebase` package within `openframe-api-service-core`.

These classes are transport-layer contracts rather than persistence models. They collect client input, expose a stable shape to API handlers, and apply Jakarta Bean Validation constraints before the request reaches knowledge-base services and repositories.

## Module Purpose

The Api Dto Knowledgebase module supports five related operations:

- **Article authoring** through `CreateArticleInput` and `UpdateArticleInput`.
- **Attachment metadata creation** through `CreateKnowledgeBaseAttachmentInput`.
- **Temporary attachment staging** through `CreateKnowledgeBaseTempAttachmentInput`.
- **Attachment association** through `LinkKnowledgeBaseTempAttachmentsInput`.
- **Knowledge-base navigation and filtering** through `KnowledgeBaseFilterInput`.
- **Folder removal behavior** through `DeleteFolderInput`.

The DTOs also carry relationships between articles and other OpenFrame entities, including organizations, devices, tickets, tags, and related knowledge articles.

## Architectural Position

The module sits between API transport adapters and the application services that implement knowledge-base behavior. Controllers or data fetchers construct or receive these inputs, validation is applied to constrained fields, and downstream services interpret the values to perform mutations or queries.

```mermaid
flowchart LR
    Client["API Client"] --> ApiLayer["API Controllers or Data Fetchers"]
    ApiLayer --> Validation["Jakarta Bean Validation"]
    Validation --> KnowledgeDto["Api Dto Knowledgebase"]
    KnowledgeDto --> Service["Knowledge-Base Application Services"]
    Service --> DataLayer["Knowledge-Base Data and Repository Layer"]
    Service --> Related["Organizations, Devices, Tickets, Tags"]
```

The module does not define the knowledge-base document itself, storage behavior, authorization policy, or file-transfer implementation. It references domain types such as `KnowledgeBaseArticleStatus` and `KnowledgeBaseItemType`, and it accepts `AssignmentTargetInput` for assignment-aware filtering. Those types belong to other parts of the application model.

## Component Inventory

| Component | Responsibility | Main operation |
| --- | --- | --- |
| `CreateArticleInput` | Captures article content, hierarchy, status, tags, assignments, and staged attachments for a new article. | Create article |
| `UpdateArticleInput` | Captures the article identifier and optional changes to content, hierarchy, status, assignments, and attachments. | Update article |
| `CreateKnowledgeBaseAttachmentInput` | Describes an attachment that is being created for an existing article. | Create attachment metadata |
| `CreateKnowledgeBaseTempAttachmentInput` | Describes an attachment before it is associated with an article. | Stage attachment metadata |
| `LinkKnowledgeBaseTempAttachmentsInput` | Associates one or more staged attachment identifiers with an article. | Link staged attachments |
| `KnowledgeBaseFilterInput` | Selects a knowledge-base subtree, item type, tags, scope, or assignment target. | Query and filter |
| `DeleteFolderInput` | Identifies a folder and determines what happens to its children during deletion. | Delete folder |

## Article Lifecycle

Article creation and update share most of their content and relationship fields. Creation requires a name, while update requires an article identifier. Update additionally supports explicit movement to the root and removal of existing attachments.

```mermaid
flowchart TD
    Start["Article Request"] --> Choice{{"Create or update?"}}
    Choice -->|"Create"| Create["CreateArticleInput"]
    Choice -->|"Update"| Update["UpdateArticleInput"]
    Create --> ValidateCreate["Require name and validate collection limits"]
    Update --> ValidateUpdate["Require id and validate collection limits"]
    ValidateCreate --> Persist["Apply article mutation"]
    ValidateUpdate --> Persist
    Persist --> Attachments{{"Staged attachments supplied?"}}
    Attachments -->|"Yes"| Link["Associate temporary attachments"]
    Attachments -->|"No"| Complete["Complete article operation"]
    Link --> Complete
```

### CreateArticleInput

`CreateArticleInput` is the creation payload for a knowledge-base article.

| Field | Type | Constraints or meaning |
| --- | --- | --- |
| `name` | `String` | Required and non-blank. |
| `parentId` | `String` | Optional parent folder or article identifier used to place the new item in the hierarchy. |
| `content` | `String` | Optional article body. |
| `summary` | `String` | Optional short description. |
| `status` | `KnowledgeBaseArticleStatus` | Optional article lifecycle status. |
| `tagIds` | `List<String>` | Optional; at most 50 tag identifiers. |
| `assignedOrganizationIds` | `List<String>` | Optional; at most 50 organization identifiers. |
| `assignedDeviceIds` | `List<String>` | Optional; at most 50 device identifiers. |
| `assignedTicketIds` | `List<String>` | Optional; at most 50 ticket identifiers. |
| `assignedKnowledgeArticleIds` | `List<String>` | Optional; at most 50 related knowledge-article identifiers. |
| `attachmentTempIds` | `List<String>` | Optional; at most 50 staged attachment identifiers. |

The DTO does not enforce content presence or uniqueness of identifiers. Those decisions remain with the service and domain layers.

### UpdateArticleInput

`UpdateArticleInput` is the partial-update payload for an existing article.

| Field | Type | Constraints or meaning |
| --- | --- | --- |
| `id` | `String` | Required and non-blank; identifies the article to change. |
| `name` | `String` | Optional replacement name. |
| `parentId` | `String` | Optional new parent location. |
| `content` | `String` | Optional replacement body. |
| `summary` | `String` | Optional replacement summary. |
| `moveToRoot` | `Boolean` | Optional instruction to move the article to the root. |
| `status` | `KnowledgeBaseArticleStatus` | Optional replacement status. |
| `tagIds` | `List<String>` | Optional; at most 50 tag identifiers. |
| `assignedOrganizationIds` | `List<String>` | Optional; at most 50 organization identifiers. |
| `assignedDeviceIds` | `List<String>` | Optional; at most 50 device identifiers. |
| `assignedTicketIds` | `List<String>` | Optional; at most 50 ticket identifiers. |
| `assignedKnowledgeArticleIds` | `List<String>` | Optional; at most 50 related knowledge-article identifiers. |
| `attachmentTempIds` | `List<String>` | Optional; at most 50 staged attachment identifiers. |
| `deleteAttachmentIds` | `List<String>` | Optional; at most 50 existing attachment identifiers to remove. |

`parentId` and `moveToRoot` represent two hierarchy operations. Their conflict handling is not encoded in the DTO and must be defined by the consuming service.

## Attachment Workflow

The attachment DTOs model two stages:

1. Create metadata for a temporary upload before an article is known or before the upload is finalized.
2. Link one or more temporary attachment identifiers to an article, or create an attachment directly for an existing article.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Api as "API Layer"
    participant Temp as "Temporary Attachment Flow"
    participant Article as "Article Service"

    Client->>Api: Submit file metadata
    Api->>Temp: Validate CreateKnowledgeBaseTempAttachmentInput
    Temp-->>Client: Temporary attachment identifier
    Client->>Api: Submit LinkKnowledgeBaseTempAttachmentsInput
    Api->>Article: Validate articleId and tempIds
    Article-->>Client: Article attachments linked
```

### CreateKnowledgeBaseAttachmentInput

This DTO represents attachment metadata associated directly with an article:

- `articleId` is required and non-blank.
- `fileName` is required and non-blank.
- `contentType` is optional.
- `fileSize` is optional but, when supplied, must be zero or greater.

The class does not validate a maximum file size, MIME type allowlist, file-name format, or article existence.

### CreateKnowledgeBaseTempAttachmentInput

This DTO represents attachment metadata before article association:

- `fileName` is required and non-blank.
- `contentType` is optional.
- `fileSize` is optional but, when supplied, must be zero or greater.

The absence of an article identifier is intentional: the temporary object can be created before the final article relationship is established.

### LinkKnowledgeBaseTempAttachmentsInput

This DTO completes temporary attachment association:

- `articleId` is required and non-blank.
- `tempIds` is required, must not be empty, and may contain at most 50 identifiers.

The DTO validates presence and collection size, but not whether each identifier exists, belongs to the caller, or has already been linked.

## Filtering and Scope

`KnowledgeBaseFilterInput` describes read-side selection criteria. All fields are optional, allowing callers to request broad or narrow views:

| Field | Type | Meaning |
| --- | --- | --- |
| `parentId` | `String` | Restricts results to a parent item or folder. |
| `type` | `KnowledgeBaseItemType` | Restricts results by domain item type. |
| `tagIds` | `List<String>` | Filters items associated with selected tags. |
| `scope` | `KnowledgeBaseScope` | Selects the logical visibility or search scope. |
| `assignedTo` | `AssignmentTargetInput` | Filters by an assignment target represented by the shared assignment DTO. |

The filter is declarative. It does not implement query construction, pagination, authorization, or result ordering.

```mermaid
flowchart TD
    Input["KnowledgeBaseFilterInput"] --> Hierarchy["Hierarchy predicate"]
    Input --> Type["Item type predicate"]
    Input --> Tags["Tag predicate"]
    Input --> Scope["Scope predicate"]
    Input --> Assignment["Assignment predicate"]
    Hierarchy --> Query["Composed knowledge-base query"]
    Type --> Query
    Tags --> Query
    Scope --> Query
    Assignment --> Query
    Query --> Results["Filtered knowledge-base items"]
```

## Folder Deletion

`DeleteFolderInput` controls a folder deletion request:

- `id` is required and non-blank.
- `childrenAction` specifies how child items should be handled through the `FolderChildrenAction` domain type.
- `moveTargetFolderId` optionally identifies a destination when children are moved.

The DTO permits both child-action and move-target values to be supplied. Validation of whether that combination is meaningful belongs to the application service. The DTO also does not determine whether the target folder exists or whether the caller can modify it.

## Validation Model

The module uses Jakarta Bean Validation annotations consistently at the transport boundary.

| Annotation | Used for | Effect |
| --- | --- | --- |
| `@NotBlank` | Required string identifiers and names | Rejects null, empty, or whitespace-only strings. |
| `@NotEmpty` | `tempIds` | Rejects null or empty collections. |
| `@Size(max = 50)` | Tag, assignment, attachment, and deletion identifier lists | Limits the collection to 50 entries. |
| `@PositiveOrZero` | Attachment `fileSize` | Rejects negative file sizes. |

Validation is field-oriented. There are no class-level constraints in the provided DTOs, so cross-field rules such as mutually exclusive hierarchy operations or conditional move targets are not represented here.

## Java Usage Shape

The DTOs are Lombok data classes with builder, no-argument, and all-argument construction support. A typical caller can construct a request with a builder and pass it to the API service boundary.

```java
CreateArticleInput input = CreateArticleInput.builder()
    .name("Device onboarding")
    .content("Onboarding instructions")
    .tagIds(List.of("tag-1"))
    .attachmentTempIds(List.of("temp-1"))
    .build();
```

The DTOs expose mutable fields through Lombok-generated accessors. Consumers should treat them as request snapshots after validation and avoid relying on mutation order when applying business rules.

## Dependency Boundaries

The module has the following direct type dependencies:

- `KnowledgeBaseArticleStatus` supplies article status values for create and update requests.
- `KnowledgeBaseItemType` supplies item-type values for filtering.
- `AssignmentTargetInput` supplies shared assignment filtering semantics.
- `FolderChildrenAction` supplies folder-child deletion behavior.
- Jakarta Validation supplies input constraints.
- Lombok supplies generated constructors, accessors, builders, and value-oriented utility methods.

The module is part of the published Maven artifact `com.openframe.oss:openframe-api-service-core` at version `7.3.41`. Its DTOs are consumed by the API service implementation and may be exposed indirectly to downstream OpenFrame applications that depend on the library.

## Operational Considerations

### Boundary Validation

Callers should trigger Jakarta Bean Validation before invoking application services. Passing an invalid DTO beyond the API boundary can produce less precise domain errors and may bypass the intended request contract.

### Collection Limits

The maximum of 50 applies to each annotated list independently. It does not limit the combined number of tags, assignments, and attachments in an article request.

### Identifier Semantics

The DTOs validate presence and basic shape only. They do not confirm that identifiers exist, are unique, are visible to the current tenant, or are authorized for the current principal. Those checks must remain in downstream services and repositories.

### Partial Updates

`UpdateArticleInput` contains nullable fields by design. Consumers must distinguish an omitted value from an explicitly supplied value when the API serialization layer supports that distinction. In particular, hierarchy movement and attachment removal require deliberate service-level handling.

## Source Components

The implementation source for each component is available in the repository:

- [`CreateArticleInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/CreateArticleInput.java)
- [`CreateKnowledgeBaseAttachmentInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/CreateKnowledgeBaseAttachmentInput.java)
- [`CreateKnowledgeBaseTempAttachmentInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/CreateKnowledgeBaseTempAttachmentInput.java)
- [`DeleteFolderInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/DeleteFolderInput.java)
- [`KnowledgeBaseFilterInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/KnowledgeBaseFilterInput.java)
- [`LinkKnowledgeBaseTempAttachmentsInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/LinkKnowledgeBaseTempAttachmentsInput.java)
- [`UpdateArticleInput`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/knowledgebase/UpdateArticleInput.java)

## Summary

Api Dto Knowledgebase is a focused API contract module for knowledge-base mutations and queries. It standardizes article payloads, attachment staging and linking, folder deletion choices, and filtered retrieval criteria while leaving persistence, authorization, cross-field validation, and domain behavior to downstream layers.
