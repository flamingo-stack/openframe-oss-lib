# Api Dto Invitation

The Api Dto Invitation module defines the request, filter, response, pagination, and mutation-payload objects used by the invitation API. It is part of the `openframe-api-service-core` Maven artifact and provides the typed boundary between invitation operations and their GraphQL or service-layer callers.

The module is intentionally data-focused. It does not persist invitations, send email, authorize users, or execute invitation workflows. Those responsibilities belong to the services and repositories that consume these DTOs.

## Module Location

- **Package:** `com.openframe.api.dto.invitation`
- **Artifact:** `com.openframe.oss:openframe-api-service-core`
- **Language:** Java
- **Primary conventions:** Lombok-generated accessors and builders, Jakarta Bean Validation, generic pagination, and edge-based mutation payloads

## Responsibilities

The Api Dto Invitation module supports five API concerns:

1. **Create invitations** with an email address and requested roles.
2. **Filter invitations** by lifecycle status and invitee role.
3. **Address an invitation** for revoke and resend operations.
4. **Return invitations** as individual response objects or paginated pages.
5. **Invite users in batches** and report both successful invitation edges and per-user mutation errors.

## Architecture Overview

The DTOs form a boundary model rather than a domain-service layer. Inputs enter through API controllers or data fetchers, validation is applied to constrained fields, and service code maps the DTOs to invitation persistence and delivery workflows. Results are mapped back to `InvitationResponse`, `InvitationPageResponse`, or `InviteUsersPayload`.

```mermaid
flowchart LR
    ApiCaller["API Caller"] --> ApiLayer["API Controllers and Data Fetchers"]
    ApiLayer --> Inputs["Invitation Input DTOs"]
    Inputs --> Validation["Jakarta Validation and Domain Mapping"]
    Validation --> InvitationService["Invitation Service Layer"]
    InvitationService --> Persistence["Invitation Persistence"]
    InvitationService --> Delivery["Invitation Delivery"]
    InvitationService --> Outputs["Invitation Response DTOs"]
    Outputs --> ApiLayer
    ApiLayer --> ApiCaller
```

## Component Inventory

| Component | Kind | Purpose |
|---|---|---|
| `CreateInvitationRequest` | Request DTO | Creates one invitation for an email and a list of roles. |
| `InvitationFilterInput` | Filter DTO | Selects invitations by status and invitee role. |
| `InvitationIdInput` | Request DTO | Identifies an invitation for revoke or resend operations. |
| `InvitationPageResponse` | Page response | Wraps a page of `InvitationResponse` values. |
| `InviteUsersInput` | Batch request DTO | Accepts between one and one hundred email addresses. |
| `InviteUsersPayload` | Mutation payload | Returns successful invitation edges and user-level errors. |
| `UpdateInvitationStatusRequest` | Status mutation DTO | Carries the required target invitation status. |
| `InvitationResponse` | Response DTO | Represents invitation identity, recipient, roles, timestamps, and lifecycle status. |
| `InvitationStatus` | Enum | Defines `PENDING`, `ACCEPTED`, `EXPIRED`, and `REVOKED` states. |

## Request DTOs

### CreateInvitationRequest

`CreateInvitationRequest` is a Lombok `@Data` and `@Builder` DTO with two fields:

- `email`: a `String` annotated with the project’s `@ValidEmail` constraint.
- `roles`: a `List<Role>` describing the roles assigned if the invitation is accepted.

The supplied `Role` enum currently exposes `ADMIN`. The class does not declare a collection-size constraint or a non-null constraint for `roles`, so any required role cardinality or defaulting must be enforced by the consuming service or a higher-level schema.

Source: [`CreateInvitationRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/CreateInvitationRequest.java)

### InviteUsersInput

`InviteUsersInput` is the batch invitation input. Its `emails` field is constrained with:

- `@NotNull`: the list itself must be present.
- `@Size(min = 1, max = 100)`: a request must contain at least one and at most one hundred entries.

The DTO does not apply `@ValidEmail` to each string in the supplied class. Email syntax validation for batch entries therefore needs to be provided by the API schema, service logic, or another validation layer.

Source: [`InviteUsersInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InviteUsersInput.java)

### InvitationIdInput

`InvitationIdInput` carries the identifier used by revoke and resend operations. Its `id` field is `@NotBlank`, so null, empty, and whitespace-only identifiers are invalid.

The class documentation explicitly states that the identifier may be a global invitation ID, while a raw ID is also accepted. Identifier decoding and lookup behavior are outside this DTO.

Source: [`InvitationIdInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationIdInput.java)

### UpdateInvitationStatusRequest

`UpdateInvitationStatusRequest` carries a required `InvitationStatus` value. The `status` field is annotated with `@NotNull`, ensuring that a status mutation cannot be constructed with a missing target state.

The DTO does not restrict legal state transitions. For example, whether an accepted invitation may become revoked is a service-level business rule, not a property of this request class.

Source: [`UpdateInvitationStatusRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/UpdateInvitationStatusRequest.java)

## Filtering Behavior

### InvitationFilterInput

`InvitationFilterInput` supports two optional lists:

- `statuses`: invitation lifecycle statuses. The class documentation identifies `PENDING` and `EXPIRED` as the filtering values and says that an empty selection means both.
- `roles`: `UserRole` values associated with the invitee. An empty selection means any role.

The DTO exposes `expiredOnly()` as a normalization helper for downstream query code:

| `statuses` selection | `expiredOnly()` |
|---|---|
| `null` | `null` |
| Contains pending only | `false` |
| Contains expired only | `true` |
| Contains both pending and expired | `null` |
| Empty list | `null` |
| Any selection with equal pending and expired presence | `null` |

The helper deliberately collapses the two-state filter into a nullable Boolean: `true` means expired-only, `false` means pending-only, and `null` means no single-state restriction. The separate `roles` list remains available for role filtering.

Source: [`InvitationFilterInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/invitation/InvitationFilterInput.java)

```mermaid
flowchart TD
    Filter["InvitationFilterInput"] --> Statuses["Read statuses"]
    Statuses --> HasBoth{{"Pending and expired present?"}}
    HasBoth -->|"Yes"| Any["Return null, include both"]
    HasBoth -->|"No"| HasExpired{{"Expired present?"}}
    HasExpired -->|"Yes"| Expired["Return true, expired only"]
    HasExpired -->|"No"| Pending["Return false, pending only"]
    Statuses --> Roles["Apply roles independently"]
```

## Response Models

### InvitationResponse

`InvitationResponse` is the individual invitation representation. It contains:

- `id`: invitation identifier.
- `email`: invitee email address.
- `roles`: roles associated with the invitation.
- `createdAt`: creation timestamp as `Instant`.
- `expiresAt`: expiration timestamp as `Instant`.
- `status`: current `InvitationStatus`.

The use of `Instant` makes timestamps timezone-independent at the DTO boundary. Formatting and serialization are supplied by the API framework configuration.

### InvitationStatus

The lifecycle enum defines four states:

- `PENDING`: invitation is awaiting acceptance or another terminal outcome.
- `ACCEPTED`: invitation has been accepted.
- `EXPIRED`: invitation passed its validity period.
- `REVOKED`: invitation was intentionally invalidated.

The enum itself does not encode transition rules or expiration calculations.

### InvitationPageResponse

`InvitationPageResponse` extends `PageResponse<InvitationResponse>`. It inherits the common page metadata and collection shape from the pagination abstraction while specializing the page content to invitation responses.

`@EqualsAndHashCode(callSuper = true)` ensures inherited page state participates in equality, and `@SuperBuilder` supports construction across the inheritance hierarchy. The implementation contains no invitation-specific pagination logic.

## Batch Mutation Payload

`InviteUsersPayload` returns the result of a multi-user invitation mutation:

- `invitationEdges`: a list of `GenericEdge<InvitationResponse>` values. Each edge contains an invitation node and a cursor.
- `userErrors`: a list of `MutationError` values for failures associated with individual users or entries.

This shape allows partial success. A caller can receive successful invitation nodes and actionable errors in the same response instead of treating the whole batch as an all-or-nothing operation.

```mermaid
sequenceDiagram
    participant Caller as API Caller
    participant Api as Invitation API
    participant Service as Invitation Service
    participant Store as Invitation Store
    participant Mail as Delivery Service
    Caller->>Api: Submit InviteUsersInput
    Api->>Api: Validate list presence and size
    Api->>Service: Process email entries
    Service->>Store: Create valid invitations
    Service->>Mail: Send invitation messages
    Store-->>Service: Invitation records
    Service-->>Api: Edges and per-user errors
    Api-->>Caller: InviteUsersPayload
```

## Validation and Mapping Boundaries

The DTO layer provides structural constraints, but it does not fully define invitation business behavior.

- **DTO validation:** required values, list size, nonblank IDs, and single-email validation through `@ValidEmail`.
- **API or schema validation:** transport-specific field requirements and serialization.
- **Service validation:** duplicate invitations, tenant ownership, role authorization, resend rules, expiration, and legal status transitions.
- **Persistence mapping:** conversion between DTOs and invitation documents or records.
- **Delivery handling:** email generation, dispatch, retry, and delivery failure reporting.

Keeping these concerns outside the DTOs allows the same models to be used by multiple API entry points without embedding storage or transport behavior in data classes.

## Typical Processing Flows

### Create One Invitation

1. Construct `CreateInvitationRequest` with an email and roles.
2. Apply `@ValidEmail` and any transport-level validation.
3. Authorize the requested roles and determine tenant context in the service layer.
4. Persist an invitation with an initial `PENDING` status and expiration timestamp.
5. Send the invitation through the delivery workflow.
6. Map the stored invitation to `InvitationResponse`.

### List Invitations

1. Construct `InvitationFilterInput` and a standard page request.
2. Convert `statuses` to the nullable `expiredOnly()` query signal.
3. Apply role filtering when `roles` is populated.
4. Query invitation records.
5. Map records to `InvitationResponse` values.
6. Return an `InvitationPageResponse` with inherited page metadata.

### Revoke or Resend an Invitation

1. Accept an `InvitationIdInput`.
2. Validate that `id` is not blank.
3. Resolve either the global ID or raw ID representation.
4. Apply operation-specific authorization and lifecycle rules.
5. For revoke, update the invitation status to `REVOKED`; for resend, issue delivery according to service policy.
6. Return the operation’s API response, using the invitation DTOs where applicable.

### Update Status

1. Accept `UpdateInvitationStatusRequest`.
2. Reject a missing status.
3. Validate the requested transition in the service layer.
4. Persist the resulting status.
5. Return the updated invitation representation.

## Component Interaction

```mermaid
classDiagram
    class CreateInvitationRequest {
        +String email
        +List~Role~ roles
    }
    class InvitationFilterInput {
        +List~InvitationStatus~ statuses
        +List~UserRole~ roles
        +Boolean expiredOnly()
    }
    class InvitationIdInput {
        +String id
    }
    class InviteUsersInput {
        +List~String~ emails
    }
    class UpdateInvitationStatusRequest {
        +InvitationStatus status
    }
    class InvitationResponse {
        +String id
        +String email
        +List~Role~ roles
        +Instant createdAt
        +Instant expiresAt
        +InvitationStatus status
    }
    class InvitationPageResponse {
        +PageResponse~InvitationResponse~ page
    }
    class InviteUsersPayload {
        +List~GenericEdge~InvitationResponse~~ invitationEdges
        +List~MutationError~ userErrors
    }
    CreateInvitationRequest --> InvitationResponse : creates
    InviteUsersInput --> InviteUsersPayload : produces
    InvitationPageResponse o-- InvitationResponse : contains
    InviteUsersPayload o-- InvitationResponse : edges
    InvitationFilterInput --> InvitationResponse : filters
    UpdateInvitationStatusRequest --> InvitationResponse : updates
```

## Usage Considerations

- Treat `InvitationStatus` as a lifecycle value, not as a permission decision. Authorization and transition checks must remain in the service layer.
- Preserve the distinction between `null`, an empty status list, and a list containing one status when building filters. The supplied `expiredOnly()` method intentionally normalizes all non-single-state cases to `null`.
- Do not assume `InviteUsersInput` validates the syntax of every email. The class only enforces list presence and cardinality.
- Use `InviteUsersPayload.userErrors` for entry-level failures in partial-success operations.
- Keep pagination behavior in the shared `PageResponse` abstraction; `InvitationPageResponse` only specializes its element type.
- Treat `InvitationIdInput` as an identifier envelope. It does not prove that the invitation exists or that the caller may operate on it.

## Summary

Api Dto Invitation is the typed API contract for invitation creation, filtering, identification, status mutation, pagination, and batch results. Its seven primary DTOs are lightweight and composable: validation annotations protect basic input shape, `InvitationFilterInput` provides a small query normalization helper, `InvitationPageResponse` reuses shared pagination, and `InviteUsersPayload` supports partial success. Invitation lifecycle, authorization, persistence, and delivery remain deliberately outside this module.
