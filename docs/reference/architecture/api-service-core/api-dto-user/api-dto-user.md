# Api Dto User

## Overview

The Api Dto User module defines the request and filter objects used by the API service when it manages users. Its four Java DTOs provide a small boundary between incoming API data and user-oriented application services:

- `DeleteUserInput` identifies a user for deletion.
- `TransferOwnershipInput` identifies the user who should receive ownership.
- `UpdateUserInput` identifies a user and carries optional profile-name changes.
- `UserFilterInput` expresses status, role, and identifier-exclusion criteria for user queries.

The classes are in the `com.openframe.api.dto.user` package. They are data carriers rather than persistence models or business services. Validation is declared on fields that must be present or have bounded lengths, while filtering uses the `UserStatus` and `UserRole` types from the user document model.

## Module Architecture

The module sits at the API input boundary. Controllers or GraphQL data-fetching code can construct these objects, validation can reject malformed command input, and downstream user-processing code can consume the resulting values.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["API Boundary"]
    Boundary --> Commands["User Command Inputs"]
    Boundary --> Filters["User Filter Input"]
    Commands --> Validation["Jakarta Validation"]
    Validation --> UserLogic["User Processing and Services"]
    Filters --> UserLogic
    UserLogic --> UserModel["User Document Model"]
```

The module has no child sub-modules. The four DTOs are cohesive because they all describe user-management operations or query criteria and share the same package-level API boundary.

## Component Summary

| Component | Responsibility | Required Data | Constraints or Semantics |
| --- | --- | --- | --- |
| `DeleteUserInput` | Identifies the user to delete. | `id` | `id` must not be blank. |
| `TransferOwnershipInput` | Identifies the new owner in an ownership-transfer operation. | `newOwnerId` | `newOwnerId` must not be blank. |
| `UpdateUserInput` | Identifies a user and carries editable first and last names. | `id` | `id` must not be blank. Each name may contain at most 128 characters. |
| `UserFilterInput` | Represents user query criteria. | None | Statuses, roles, and excluded identifiers are optional lists. The role comment defines `ADMIN` as matching owners as well. |

## Command Inputs

### Delete User Input

`DeleteUserInput` contains one field, `id`. The `@NotBlank` constraint requires a non-null, non-empty, non-whitespace identifier before the delete operation proceeds.

The class uses Lombok `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor`. These annotations provide ordinary DTO accessors, a builder, and both no-argument and all-argument construction paths without adding operation-specific behavior.

### Transfer Ownership Input

`TransferOwnershipInput` contains `newOwnerId`, the identifier of the user who should receive ownership. The field is annotated with `@NotBlank`, so an ownership transfer cannot be represented with a missing or whitespace-only target identifier.

Like the other command DTOs, it supports bean-style access, builder construction, and no-argument or all-argument construction through Lombok.

### Update User Input

`UpdateUserInput` combines the target identifier with editable profile fields:

- `id` is required and must not be blank.
- `firstName` is optional and limited to 128 characters when supplied.
- `lastName` is optional and limited to 128 characters when supplied.

The name fields do not have a `@NotBlank` constraint. This allows callers to omit either name when only one name should change. The DTO itself does not define whether a null value means “leave unchanged” or another update semantic; that interpretation belongs to the consuming service or processor.

## Filter Input

### User Filter Input

`UserFilterInput` is a query-criteria object with three optional lists:

- `statuses` contains `UserStatus` values used to restrict users by lifecycle or availability state.
- `roles` contains `UserRole` values used to restrict users by effective role. The source contract explicitly states that `ADMIN` also matches owners.
- `excludeIds` contains user identifiers to omit. The source contract states that the data fetcher passes these identifiers to the service as raw IDs.

Unlike the command inputs, `UserFilterInput` declares no Jakarta validation annotations. An empty or absent criterion is therefore available to represent an unconstrained dimension, with the downstream query path responsible for interpreting the lists.

```mermaid
flowchart TD
    Filter["User Filter Input"] --> Statuses["Optional Statuses"]
    Filter --> Roles["Optional Effective Roles"]
    Filter --> Exclusions["Optional Excluded IDs"]
    Statuses --> Query["User Query Service"]
    Roles --> Query
    Exclusions --> Query
    Query --> Results["Filtered User Results"]
```

## Validation And Construction Flow

The command DTOs are designed for framework binding and validation. A typical request flow is:

1. An API boundary binds request fields to one of the command input classes.
2. Jakarta Bean Validation evaluates `@NotBlank` and `@Size` constraints.
3. Validated values are passed to user-processing or service code.
4. The consuming code applies authorization, business rules, and persistence behavior.

```mermaid
flowchart TD
    Request["User Management Request"] --> Bind["Bind Request Fields"]
    Bind --> Input["Construct DTO"]
    Input --> Check{{"Validation Passes?"}}
    Check -->|"No"| Error["Return Validation Error"]
    Check -->|"Yes"| Process["Process User Operation"]
    FilterRequest["User Query Request"] --> FilterBind["Bind Filter Fields"]
    FilterBind --> FilterInput["Construct User Filter Input"]
    FilterInput --> FilterProcess["Execute Filtered User Query"]
```

## Design Considerations

### Separation From Domain And Persistence Models

These classes model API-facing input and are distinct from user documents, repositories, and services. That separation keeps transport concerns such as field validation and request shape out of the persistence layer.

### Validation Scope

Validation is intentionally concentrated on command identifiers and update-name lengths. The DTOs do not perform authorization, verify that an identifier exists, enforce ownership rules, or persist changes. Those responsibilities remain with the API security and user-service layers that consume the values.

### Mutability And Serialization

Lombok-generated setters and no-argument constructors make the DTOs suitable for common Java framework binding. Builders and all-argument constructors provide convenient programmatic construction, while `@Data` supplies value accessors and standard object methods.

## Operational Boundaries

The module should be treated as a contract at the API service boundary:

- Keep identifier fields aligned with the identifier format expected by the user service.
- Preserve the 128-character maximum for first and last names unless the API contract and downstream storage rules change together.
- Treat `UserRole` and `UserStatus` as shared model types rather than duplicating their values in this module.
- Apply authorization and ownership-transfer policy outside the DTOs.
- Preserve the documented effective-role behavior when implementing or changing user filtering.

## Component Reference

| Source File | Main Type | API Role |
| --- | --- | --- |
| `openframe-api-service-core/src/main/java/com/openframe/api/dto/user/DeleteUserInput.java` | `DeleteUserInput` | Delete command input |
| `openframe-api-service-core/src/main/java/com/openframe/api/dto/user/TransferOwnershipInput.java` | `TransferOwnershipInput` | Ownership-transfer command input |
| `openframe-api-service-core/src/main/java/com/openframe/api/dto/user/UpdateUserInput.java` | `UpdateUserInput` | User-profile update input |
| `openframe-api-service-core/src/main/java/com/openframe/api/dto/user/UserFilterInput.java` | `UserFilterInput` | User query filter |
