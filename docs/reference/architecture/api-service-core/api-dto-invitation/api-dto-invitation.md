# Api Dto Invitation

The Api Dto Invitation module defines the request, filter, response, pagination, and mutation-payload types used to exchange invitation data in the OpenFrame API service. It is located in the `com.openframe.api.dto.invitation` package and is published as part of the `com.openframe.oss:openframe-api-service-core` Maven artifact.

The module is intentionally transport-oriented: it carries validated input into invitation operations and shapes invitation results for list and batch-mutation responses. Invitation lifecycle processing remains outside these DTOs, in the API service and processor layers.

## Module Scope

The module contains seven invitation-specific types:

| Type | Responsibility |
| --- | --- |
| `CreateInvitationRequest` | Describes one invitation to create, including the invitee email and assigned API roles. |
| `InviteUsersInput` | Describes a bounded batch of invitee email addresses. |
| `InvitationIdInput` | Identifies one invitation for operations such as revocation or resend. |
| `UpdateInvitationStatusRequest` | Carries a requested invitation lifecycle status. |
| `InvitationFilterInput` | Expresses status and role filters and converts status selections into an expiration predicate. |
| `InvitationResponse` | Represents an invitation returned by the API. |
| `InvitationPageResponse` | Wraps invitation results in the shared paginated response model. |
| `InviteUsersPayload` | Returns created invitation edges together with per-user mutation errors. |

The `InvitationStatus` enum and the shared `Role`, `GenericEdge`, `MutationError`, and `PageResponse` types are dependencies of these DTOs rather than additional types declared in this module.

## Architecture Overview

The DTOs sit between API entry points and invitation application services. Controllers and GraphQL data fetchers consume the input models, while processors and persistence-facing services produce response models. Validation annotations are evaluated at the API boundary before the request reaches business logic.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["Invitation Controller or Data Fetcher"]
    Boundary --> Validation["Bean Validation"]
    Validation --> Inputs["Invitation Input DTOs"]
    Inputs --> Processor["Invitation Processing Services"]
    Processor --> Results["Invitation Response DTOs"]
    Results --> Boundary
    Boundary --> Client
    Inputs --> Shared["Shared Roles and Pagination Types"]
    Results --> Shared
```

Within the supplied module tree, the principal API entry points are `InvitationController` and `InvitationDataFetcher`. They are adjacent components of the API service core and are the likely adapters for these DTOs; the DTO package itself does not define routes, authorization, persistence, email delivery, or invitation state transitions.

## Request Models

### Create Invitation Request

`CreateInvitationRequest` represents a single invitation creation request:

- `email` is a string annotated with the project-specific `@ValidEmail` constraint.
- `roles` is a list of API `Role` values.
- Lombok supplies data accessors and a builder.

The current `Role` enum exposes `ADMIN`, so the request currently supports assigning the administrator role through this DTO. The model does not define a default role or enforce a non-empty role list; those rules, if required, belong to the consuming service or validation configuration.

Source: [`CreateInvitationRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/CreateInvitationRequest.java)

### Invite Users Input

`InviteUsersInput` supports a batch invitation operation through an `emails` list:

- `@NotNull` requires the list itself to be present.
- `@Size(min = 1, max = 100)` limits each request to between one and one hundred addresses.
- The DTO does not annotate each list element with `@ValidEmail`; format validation must therefore be supplied by the operation or by downstream validation logic.

This model establishes a transport-level batch limit, not a guarantee that every invitation will be accepted. Per-recipient outcomes are represented by `InviteUsersPayload`.

Source: [`InviteUsersInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InviteUsersInput.java)

### Invitation ID Input

`InvitationIdInput` identifies an invitation for operations such as `revokeInvitation` and `resendInvitation`, as documented by the class comment.

Its `id` field is annotated with `@NotBlank`. The comment states that both a global invitation ID and a raw ID are accepted, so callers should pass the identifier format expected by the surrounding API adapter.

Source: [`InvitationIdInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationIdInput.java)

### Update Invitation Status Request

`UpdateInvitationStatusRequest` carries one non-null `InvitationStatus` value. It is a mutable Lombok data class without a builder or additional transition validation.

The available statuses are:

- `PENDING`
- `ACCEPTED`
- `EXPIRED`
- `REVOKED`

The DTO permits any enum value syntactically. Whether a particular transition is legal is a business rule owned by the invitation processor or service layer.

Source: [`UpdateInvitationStatusRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/UpdateInvitationStatusRequest.java)

## Filtering Behavior

`InvitationFilterInput` supports two optional filter dimensions:

- `statuses`: a list of `InvitationStatus` values. A null or empty selection means that both pending and expired invitations are eligible according to the class documentation.
- `roles`: a list of `UserRole` values. An empty selection means any role.

The `expiredOnly()` helper translates the status list into a three-state predicate:

| Status selection | `expiredOnly()` result | Meaning |
| --- | --- | --- |
| `null` | `null` | Do not restrict by expiration. |
| Both `PENDING` and `EXPIRED` | `null` | Include both states. |
| Only `PENDING` | `false` | Restrict to pending invitations. |
| Only `EXPIRED` | `true` | Restrict to expired invitations. |
| Empty list | `null` | No expiration restriction. |

This conversion keeps callers from duplicating status interpretation. A consumer should preserve the distinction between `null`, `false`, and `true` when translating the filter into a repository query.

The role filter uses `UserRole`, whose shared model includes `ADMIN` and `OWNER`. That role model also defines effective-role behavior in which an owner is treated as an administrator for matching purposes. The invitation DTO does not implement that matching itself; it merely transports the requested role criteria.

Source: [`InvitationFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationFilterInput.java)

## Response Models

### Invitation Response

`InvitationResponse` is the item representation returned to API clients. It contains:

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `String` | Invitation identifier. |
| `email` | `String` | Invitee email address. |
| `roles` | `List<Role>` | Roles assigned by the invitation. |
| `createdAt` | `Instant` | Creation timestamp. |
| `expiresAt` | `Instant` | Expiration timestamp. |
| `status` | `InvitationStatus` | Current lifecycle state. |

The DTO exposes timestamps as Java `Instant` values. Serialization format and GraphQL scalar registration are supplied by the API service configuration rather than by this class.

Source: [`InvitationResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationResponse.java)

### Invitation Page Response

`InvitationPageResponse` specializes the shared `PageResponse` type with `InvitationResponse` as its item type. It inherits the common pagination contract and enables invitation queries to return a page without redefining cursor or page metadata.

The class uses `@EqualsAndHashCode(callSuper = true)` so inherited page state participates in equality, and `@SuperBuilder` so the inherited response structure can be built fluently.

Source: [`InvitationPageResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationPageResponse.java)

### Invite Users Payload

`InviteUsersPayload` is the result of a batch invitation mutation. It contains:

- `invitationEdges`: a list of `GenericEdge<InvitationResponse>` values. Each edge contains an invitation node and a cursor.
- `userErrors`: a list of shared `MutationError` values for recipient-specific or operation-level failures.

The separate success and error collections allow a batch operation to return successful invitations while still reporting failures for other addresses. The DTO does not prescribe ordering, deduplication, or error aggregation rules.

Source: [`InviteUsersPayload.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InviteUsersPayload.java)

## Invitation Lifecycle Flow

The DTOs describe lifecycle values but do not perform state changes. A typical request and response path is:

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Adapter as "Invitation API Adapter"
    participant Validator as "Bean Validation"
    participant Processor as "Invitation Processor"
    participant Response as "Invitation DTOs"

    Client->>Adapter: Submit invitation input
    Adapter->>Validator: Validate request fields
    Validator-->>Adapter: Valid input or validation errors
    Adapter->>Processor: Create, filter, resend, revoke, or update
    Processor-->>Response: Build invitation response or mutation payload
    Response-->>Adapter: Return typed result
    Adapter-->>Client: Serialize API response
```

For batch invitations, `InviteUsersInput` bounds the number of submitted addresses before processing. `InviteUsersPayload` then carries successful invitation edges and mutation errors together. For list operations, `InvitationFilterInput` supplies status and role criteria, and `InvitationPageResponse` carries paginated `InvitationResponse` items.

## Validation and Boundary Semantics

The module uses Jakarta Bean Validation for required and bounded fields:

- `CreateInvitationRequest.email` uses the project-specific `@ValidEmail` constraint.
- `InviteUsersInput.emails` must be present and contain one to one hundred entries.
- `InvitationIdInput.id` must not be blank.
- `UpdateInvitationStatusRequest.status` must not be null.

These annotations only take effect when the surrounding API framework invokes validation. They do not guarantee that values are semantically acceptable for a tenant, that an invitation is unique, or that a requested status transition is legal.

The DTOs also use Lombok annotations for boilerplate generation. Consumers should treat the generated getters, setters, constructors, and builders as part of the Java API while keeping lifecycle and persistence behavior in the service layers.

## Dependency Relationships

```mermaid
flowchart TD
    Create["CreateInvitationRequest"] --> Role["Role"]
    Filter["InvitationFilterInput"] --> Status["InvitationStatus"]
    Filter --> UserRole["UserRole"]
    Id["InvitationIdInput"] --> Validation["Jakarta Validation"]
    Update["UpdateInvitationStatusRequest"] --> Status
    Page["InvitationPageResponse"] --> PageResponse["PageResponse of InvitationResponse"]
    Payload["InviteUsersPayload"] --> Edge["GenericEdge of InvitationResponse"]
    Payload --> Error["MutationError"]
    Response["InvitationResponse"] --> Role
    Response --> Status
```

The most important boundary is that invitation DTOs depend on shared domain vocabulary but do not own it. Changes to roles, statuses, pagination, or mutation-error contracts can therefore affect API compatibility beyond this package.

## Compatibility Considerations

The module is part of the published `com.openframe.oss:openframe-api-service-core:7.3.41` artifact. It is consumed by OpenFrame services that use the API service core, so public DTO changes should be treated as contract changes.

When extending the module:

1. Preserve existing serialized field names unless a coordinated API migration is planned.
2. Keep validation behavior explicit, especially for batch email elements and status transitions.
3. Update both controller and data-fetcher call sites when changing input or output shapes.
4. Check shared role, pagination, and error types before introducing duplicate invitation-specific representations.
5. Preserve partial-success semantics for `InviteUsersPayload` unless all callers are migrated together.

## Source Files

All invitation DTO source files are in the API service core module:

- [`CreateInvitationRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/CreateInvitationRequest.java)
- [`InvitationFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationFilterInput.java)
- [`InvitationIdInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationIdInput.java)
- [`InvitationPageResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationPageResponse.java)
- [`InviteUsersInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InviteUsersInput.java)
- [`InviteUsersPayload.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InviteUsersPayload.java)
- [`UpdateInvitationStatusRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/UpdateInvitationStatusRequest.java)
