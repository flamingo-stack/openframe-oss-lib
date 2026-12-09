# Api Dto User

The Api Dto User module defines the validated request objects used by the user-facing API for deleting users, transferring ownership, updating profile names, and filtering user queries. It is a small Java DTO boundary in `openframe-api-service-core`, under the `com.openframe.api.dto.user` package.

The module contains four mutable input models. Lombok supplies builders, getters, setters, `equals`, `hashCode`, `toString`, and both no-argument and all-argument constructors. Jakarta Bean Validation annotations express the constraints that API validation should enforce before user operations are processed.

## Module Responsibilities

- Represent the identifiers required by user mutation operations.
- Carry optional profile fields for a user update.
- Carry status, role, and exclusion filters for user queries.
- Keep transport validation close to the API boundary.
- Preserve the domain types used by filtering, including `UserStatus` and `UserRole` from the data document model.

This module does not implement authorization, persistence, user lifecycle rules, or query execution. Those responsibilities belong to the surrounding API controller, data fetcher, processor, service, and data-access layers.

## Architecture Overview

The DTOs sit between transport adapters and application services. A controller or GraphQL data fetcher receives an input object, validation evaluates its annotated fields, and the resulting object is passed to the user processor or service. `UserFilterInput` additionally carries domain enum values and is suitable for translating API filter criteria into a user query.

```mermaid
flowchart LR
    Client["API Client"] --> Adapter["User Controller or Data Fetcher"]
    Adapter --> Validation["Jakarta Bean Validation"]
    Validation --> Dto["Api Dto User Inputs"]
    Dto --> Processor["Default User Processor"]
    Processor --> Service["User Service"]
    Service --> Data["User Data and Repository Layer"]
    Dto --> Filter["User Filter Criteria"]
    Filter --> Service
```

The module's four DTOs are grouped by operation rather than by implementation hierarchy:

```mermaid
flowchart TD
    UserInputs["Api Dto User"] --> Delete["Delete User Input"]
    UserInputs --> Transfer["Transfer Ownership Input"]
    UserInputs --> Update["Update User Input"]
    UserInputs --> FilterInput["User Filter Input"]
    Delete --> DeleteId["Required user id"]
    Transfer --> OwnerId["Required new owner id"]
    Update --> UpdateFields["Required id plus optional names"]
    FilterInput --> FilterFields["Statuses, roles, and excluded ids"]
```

## Input Models

### Delete User Input

`DeleteUserInput` represents a request to delete one user.

| Field | Type | Constraint | Purpose |
| --- | --- | --- | --- |
| `id` | `String` | `@NotBlank` | Identifies the user to delete. |

The identifier must contain non-whitespace content. The DTO does not determine whether the user exists or whether the caller is allowed to delete the user; those checks belong to downstream application logic.

### Transfer Ownership Input

`TransferOwnershipInput` represents a request to move ownership to another user.

| Field | Type | Constraint | Purpose |
| --- | --- | --- | --- |
| `newOwnerId` | `String` | `@NotBlank` | Identifies the user who will receive ownership. |

The input guarantees only that an owner identifier was supplied. Validation of existence, tenant membership, current ownership, and authorization remains outside this module.

### Update User Input

`UpdateUserInput` represents a partial profile update for a user.

| Field | Type | Constraint | Purpose |
| --- | --- | --- | --- |
| `id` | `String` | `@NotBlank` | Identifies the user to update. |
| `firstName` | `String` | `@Size(max = 128)` | Optional replacement first name. |
| `lastName` | `String` | `@Size(max = 128)` | Optional replacement last name. |

The name fields are not marked `@NotBlank`, so the DTO permits them to be absent or, subject to the behavior of the validation provider, empty. Their maximum length is 128 characters. The class does not encode whether at least one name field must change; that is an application-level rule.

### User Filter Input

`UserFilterInput` carries criteria for selecting users.

| Field | Type | Purpose |
| --- | --- | --- |
| `statuses` | `List<UserStatus>` | Restricts results to selected user statuses. |
| `roles` | `List<UserRole>` | Restricts results to selected effective roles. |
| `excludeIds` | `List<String>` | Removes users whose identifiers are listed. |

The `roles` field uses effective-role semantics: the source comment specifies that `ADMIN` also matches owners. The filter object itself does not perform that expansion. The source comment for `excludeIds` also states that the data fetcher passes raw identifiers to the service, so normalization and query behavior are downstream concerns.

## Validation and Construction

All four classes use the same Lombok construction pattern:

- `@NoArgsConstructor` supports framework binding.
- `@AllArgsConstructor` supports direct construction of all fields.
- `@Builder` supports readable programmatic construction.
- `@Data` generates standard accessors and value-style utility methods for mutable fields.

Validation is declarative:

- `@NotBlank` protects required string identifiers.
- `@Size(max = 128)` limits optional name values.
- `UserFilterInput` has no field-level validation annotations in the provided source; empty or absent filter lists therefore require interpretation by the consumer.

A typical processing sequence is:

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Adapter as "User API Adapter"
    participant Validator as "Bean Validator"
    participant Processor as "User Processor"
    participant Service as "User Service"

    Client->>Adapter: Submit user operation input
    Adapter->>Validator: Validate DTO fields
    Validator-->>Adapter: Validation result
    Adapter->>Processor: Pass valid input
    Processor->>Service: Apply user operation or filter
    Service-->>Adapter: Return operation result
    Adapter-->>Client: Return API response
```

## Integration Boundaries

The module is consumed by the broader API service core. The module tree identifies the following adjacent components as the principal user-facing integration points:

- `UserController` exposes user-oriented API operations.
- `UserDataFetcher` handles user query data-fetching concerns.
- `DefaultUserProcessor` applies user operation workflows.
- `UserService` provides the user service boundary.
- The user repository and related data modules provide persistence behavior.

These components are not duplicated here because the Api Dto User module only defines their input contract. When changing a DTO, inspect the corresponding controller, data fetcher, processor, and service call sites for compatibility, especially when changing field names, nullability, enum values, or validation constraints.

## Compatibility and Change Guidance

The DTO classes are public API-library types inside the published `com.openframe.oss:openframe-api-service-core` artifact. The repository ecosystem records version `7.3.41` for the current publication and identifies OpenFrame OSS Tenant as a downstream Maven consumer. Treat field renames, type changes, validation tightening, and enum changes as cross-module or cross-repository compatibility changes.

When extending this module:

1. Preserve existing field names used by request binding and schema generation.
2. Decide explicitly whether a new field is required, optional, or conditionally required.
3. Add validation annotations only when the boundary should reject the value before service processing.
4. Keep authorization and domain invariants in the service or processor layer.
5. Update every request mapping and test that consumes the changed DTO.
6. Document effective-role or filtering semantics in the DTO source when the behavior is not obvious from the field type.

## Source Components

The module consists of these source classes in `openframe-api-service-core`:

- `com.openframe.api.dto.user.DeleteUserInput`
- `com.openframe.api.dto.user.TransferOwnershipInput`
- `com.openframe.api.dto.user.UpdateUserInput`
- `com.openframe.api.dto.user.UserFilterInput`

Together, they provide the input contract for user deletion, ownership transfer, profile updates, and user filtering without coupling transport objects to persistence implementations.
