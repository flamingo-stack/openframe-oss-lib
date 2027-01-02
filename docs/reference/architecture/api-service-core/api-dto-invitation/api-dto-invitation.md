# Api Dto Invitation

## Overview

The Api Dto Invitation module defines the request, filter, identifier, response, and mutation-payload types used to manage user invitations in the OpenFrame API service. It provides a shared contract for both REST endpoints and GraphQL operations while preserving authorization-sensitive access assignments separately from ordinary client-visible role data.

The module is part of the API service core and is consumed by the invitation REST controller, the GraphQL invitation data fetcher, and the invitation service and processor layers. Its seven DTOs cover invitation creation, bulk invitation, filtering, pagination, revocation and resend identifiers, status updates, and mutation results.

## Responsibilities

- Validate invitation emails, identifiers, access assignments, and bulk input sizes.
- Represent requested and granted access for one or more invitees.
- Express invitation filtering semantics for pending and expired invitations.
- Carry invitation collections through page-based REST responses and edge-based GraphQL responses.
- Keep internal access-assignment data out of REST request bodies and ordinary JSON responses.
- Provide a stable status-update request contract.

## Architecture Overview

Api Dto Invitation sits between API transport adapters and invitation application services. REST uses request and page-response DTOs, while GraphQL uses input, payload, edge, and cursor-oriented connection types. Both paths ultimately delegate invitation behavior to the invitation service, where grant rules and persistence are applied.

```mermaid
flowchart TD
    RestClient["REST Client"] --> InvitationController["Invitation Controller"]
    GraphQLClient["GraphQL Client"] --> InvitationDataFetcher["Invitation Data Fetcher"]
    InvitationController --> RequestDtos["Create and Identifier DTOs"]
    InvitationDataFetcher --> GraphQLDtos["Filter, Bulk Input, and Payload DTOs"]
    RequestDtos --> InvitationService["Invitation Service"]
    GraphQLDtos --> InvitationService
    InvitationService --> InvitationResponse["Invitation Response"]
    InvitationResponse --> RestResponse["Invitation Page Response or JSON"]
    InvitationResponse --> GraphQLEdge["Generic Edge and Connection"]
    InvitationService --> InvitationProcessor["Invitation Processor"]
```

## Component Catalog

| Component | Responsibility | Primary Use |
| --- | --- | --- |
| `CreateInvitationRequest` | Captures one invitee email and optional roles. It may also carry an internal `AccessAssignment` after grant rules have run. | REST invitation creation |
| `InvitationFilterInput` | Selects invitations by status and invitee role and derives an expired-only query flag. | GraphQL invitation queries |
| `InvitationIdInput` | Validates a global or raw invitation identifier. | GraphQL revoke and resend mutations |
| `InvitationPageResponse` | Wraps invitation results in the common page-response abstraction. | REST invitation listing |
| `InviteUsersInput` | Captures one to one hundred email addresses and an optional common access assignment. | GraphQL bulk invitation mutation |
| `InviteUsersPayload` | Returns invitation edges and per-user mutation errors. | GraphQL bulk invitation mutation |
| `UpdateInvitationStatusRequest` | Validates a requested non-null invitation status. | Status update operations |

## Invitation Lifecycle

`InvitationStatus` is an adjacent API-service type used by the DTOs and supports four lifecycle values: `PENDING`, `ACCEPTED`, `EXPIRED`, and `REVOKED`. The DTO module does not perform lifecycle transitions. It transports the requested status or the status returned by the service that owns those transitions.

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> ACCEPTED
    PENDING --> EXPIRED
    PENDING --> REVOKED
    EXPIRED --> PENDING: resend or renew
    REVOKED --> PENDING: resend or renew
    ACCEPTED --> [*]
```

## Request DTOs

### Create Invitation Request

`CreateInvitationRequest` is a Lombok data and builder object for creating one invitation. The `email` field is checked with `ValidEmail`. `roles` contains the requested role values for the REST contract.

The `access` field is intentionally annotated with `JsonIgnore`. It is an internal service-populated assignment containing the role and customer scope that passed grant rules. It takes precedence over `roles` and must not be accepted directly from a REST request body. This separation prevents a caller from bypassing authorization by submitting a precomputed assignment.

### Invite Users Input

`InviteUsersInput` supports bulk invitation through GraphQL. The `emails` list is required and must contain at least one and at most one hundred entries. Its optional `access` field is validated recursively and represents the role and customer scope shared by every invitee. A null access assignment means the tenant default is selected by the invitation service.

`AccessAssignmentInput`, used by the optional field, requires a non-blank role identifier. Its customer scope is nullable, where null represents every customer. Grant rules are evaluated before the service creates invitations.

### Invitation ID Input

`InvitationIdInput` is used by revoke and resend mutations. Its `id` field is required to be non-blank. The GraphQL data fetcher accepts a Relay global identifier and also supports a raw identifier, decoding it before calling the service.

### Update Invitation Status Request

`UpdateInvitationStatusRequest` contains one required `InvitationStatus` value. `@NotNull` ensures that a status transition request cannot omit the target state. Transition validity remains an application-service concern rather than a DTO concern.

## Filtering and Pagination

`InvitationFilterInput` provides two optional filters:

- `statuses` accepts `PENDING` and/or `EXPIRED`. A null or empty selection represents both states.
- `roles` limits results to invitations whose invitee receives one of the selected `UserRole` values. An empty selection represents any role.

The `expiredOnly()` helper converts the status list into the boolean shape expected by lower-level query logic:

| Status Selection | `expiredOnly()` |
| --- | --- |
| Null statuses | `null` |
| Empty statuses | `null` |
| Pending only | `false` |
| Expired only | `true` |
| Pending and expired | `null` |

The DTO intentionally treats pending plus expired as an unrestricted lifecycle selection. `InvitationPageResponse` extends the shared `PageResponse<InvitationResponse>` abstraction for REST list operations. GraphQL does not use that page wrapper; it maps invitation results to `GenericEdge<InvitationResponse>` values inside a cursor-based connection.

```mermaid
flowchart LR
    FilterInput["Invitation Filter Input"] --> Statuses["Statuses"]
    Statuses --> PendingOnly["Pending Only"]
    Statuses --> ExpiredOnly["Expired Only"]
    Statuses --> Both["Both or Unspecified"]
    PendingOnly --> QueryFlag["expiredOnly = false"]
    ExpiredOnly --> QueryFlagTrue["expiredOnly = true"]
    Both --> QueryFlagNull["expiredOnly = null"]
    QueryFlag --> InvitationQuery["Invitation Query"]
    QueryFlagTrue --> InvitationQuery
    QueryFlagNull --> InvitationQuery
    Roles["Role Filter"] --> InvitationQuery
    Search["GraphQL Search"] --> InvitationQuery
```

## Response DTOs

`InvitationResponse` is the common invitation representation returned by the service. It includes the invitation identifier, email, role list, creation and expiration timestamps, and lifecycle status. Its internal `AccessAssignment` field is ignored for ordinary JSON serialization but remains available for GraphQL access-related mapping.

`InviteUsersPayload` models the result of a bulk invitation mutation. `invitationEdges` contains successfully created invitations as generic GraphQL edges. `userErrors` contains structured `MutationError` values so individual validation or processing failures can be returned without reducing the result to an unstructured exception.

## Request and Response Flow

```mermaid
sequenceDiagram
    participant Client
    participant Adapter as "REST or GraphQL Adapter"
    participant DTO as "Api Dto Invitation"
    participant Rules as "Grant Rules"
    participant Service as "Invitation Service"
    participant Processor as "Invitation Processor"

    Client->>Adapter: Submit invitation operation
    Adapter->>DTO: Bind and validate input
    DTO->>Rules: Provide requested role and scope
    Rules-->>Adapter: Grant decision and assignment
    Adapter->>Service: Create, list, revoke, or resend
    Service->>Processor: Post-process invitation event
    Processor-->>Service: Complete processing
    Service-->>Adapter: Invitation response or mutation result
    Adapter-->>Client: Transport-specific response
```

## Security Boundaries

Authorization is enforced outside the DTO classes, but the DTO design supports those boundaries:

1. REST creation validates requested roles through grant rules before the service creates an invitation.
2. GraphQL bulk creation validates the optional access assignment against the caller's grantable scope.
3. Resending an invitation applies the same grant constraints because the stored access is issued again.
4. Internal access assignments are excluded from REST JSON input and output with `JsonIgnore`.
5. Bulk input is bounded to one hundred email addresses to limit a single mutation's workload.
6. Identifier input is validated before the GraphQL adapter decodes and uses it.

## Integration Points

- The invitation REST controller uses `CreateInvitationRequest`, `InvitationPageResponse`, and `InvitationResponse` for create, list, revoke, and resend operations.
- The invitation GraphQL data fetcher uses `InvitationFilterInput`, `InviteUsersInput`, `InviteUsersPayload`, and `InvitationIdInput` for queries and mutations.
- `AccessAssignmentInput` connects invitation DTOs to the access DTO family when a caller requests a specific role and customer scope.
- `InvitationResponse` is mapped into GraphQL edges and access fields by the API service's mapping layer.
- The invitation service owns persistence, grant-rule enforcement, lifecycle transitions, and conversion to response data.
- The default invitation processor supplies post-processing hooks for created and revoked invitations and can be replaced by an application-specific implementation.

## Design Notes

- Lombok annotations provide builders, accessors, constructors, and equality behavior without expanding the transport contract with manual boilerplate.
- Validation annotations describe input shape and basic correctness. They do not authorize roles, resolve customer scope, or enforce lifecycle transitions.
- REST and GraphQL intentionally expose different collection shapes: page-based responses for REST and Relay-style edges and connections for GraphQL.
- Access data is treated as a privileged derived value. The service, not an untrusted request body, determines the final assignment.

## Summary

Api Dto Invitation is a transport-focused contract layer for invitation management. It standardizes single and bulk creation, filtering, pagination, identifier handling, lifecycle status updates, and mutation results while keeping grant-rule evaluation and persistence in the invitation service. Its separation between requested roles, derived access assignments, and response representations allows REST and GraphQL clients to share invitation semantics without weakening authorization boundaries.
