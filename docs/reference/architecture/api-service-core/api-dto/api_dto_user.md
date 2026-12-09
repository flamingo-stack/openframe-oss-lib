# Api Dto User

The Api Dto User module defines the validated input objects used by user-management API operations. It provides request models for deleting a user, transferring ownership, updating a user's name, and filtering users by status, role, or identifier.

The module is part of the API service layer and contains four Lombok-backed Java data-transfer objects. The classes are intentionally small: they carry request data and declare field-level validation constraints, while application services and data fetchers interpret the requests and perform the corresponding operations.

## Module Scope

Api Dto User contains the following request models:

| Model | Primary use | Validation or filtering behavior |
| --- | --- | --- |
| `DeleteUserInput` | Identifies a user for deletion | Requires a non-blank `id` |
| `TransferOwnershipInput` | Identifies the new owner | Requires a non-blank `newOwnerId` |
| `UpdateUserInput` | Identifies a user and optional name changes | Requires a non-blank `id`; limits each name to 128 characters |
| `UserFilterInput` | Describes user-list filtering criteria | Accepts status, role, and exclusion lists |

## Architecture Overview

Api Dto User is a boundary module. API controllers or data fetchers construct these inputs from incoming requests, validation checks the constrained fields, and downstream user-management services consume the resulting values.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["API Boundary"]
    Boundary --> Inputs["Api Dto User Inputs"]
    Inputs --> Validation["Jakarta Validation"]
    Validation --> UserService["User Management Service"]
    UserService --> UserData["User Data Access"]
    Inputs -.-> UserEnums["User Status and Role Types"]
```

The DTOs do not contain persistence logic, authorization decisions, or business workflows. Their responsibility is to provide a consistent, typed representation of user-operation arguments at the API boundary.

## Component Inventory

### DeleteUserInput

`DeleteUserInput` carries the identifier of the user targeted by a delete operation.

| Field | Type | Constraint | Meaning |
| --- | --- | --- | --- |
| `id` | `String` | `@NotBlank` | Identifier of the user to delete |

The class exposes the standard Lombok-generated data methods, a no-argument constructor, an all-argument constructor, and a builder. A blank or missing identifier is invalid when Jakarta Bean Validation is applied.

Source: [DeleteUserInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/user/DeleteUserInput.java)

### TransferOwnershipInput

`TransferOwnershipInput` carries the identifier of the user who should receive ownership.

| Field | Type | Constraint | Meaning |
| --- | --- | --- | --- |
| `newOwnerId` | `String` | `@NotBlank` | Identifier of the new owner |

Like the other request models, the class uses Lombok for data accessors, constructors, and builder support. The input is invalid if the new owner identifier is blank.

Source: [TransferOwnershipInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/user/TransferOwnershipInput.java)

### UpdateUserInput

`UpdateUserInput` represents a user update request. The target user is selected by `id`; `firstName` and `lastName` provide optional name changes.

| Field | Type | Constraint | Meaning |
| --- | --- | --- | --- |
| `id` | `String` | `@NotBlank` | Identifier of the user to update |
| `firstName` | `String` | `@Size(max = 128)` | Updated first name, when supplied |
| `lastName` | `String` | `@Size(max = 128)` | Updated last name, when supplied |

Only the target identifier is required. The name fields are not annotated with `@NotBlank`, so the DTO permits them to be absent or blank subject to the consuming service's rules; when present, each value may contain no more than 128 characters.

Source: [UpdateUserInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/user/UpdateUserInput.java)

### UserFilterInput

`UserFilterInput` represents optional criteria for retrieving users. It has no Bean Validation annotations in the provided implementation, so each criterion is optional from the DTO's perspective.

| Field | Type | Meaning |
| --- | --- | --- |
| `statuses` | `List<UserStatus>` | Restricts results to selected user statuses |
| `roles` | `List<UserRole>` | Restricts results to selected effective roles |
| `excludeIds` | `List<String>` | Excludes users whose identifiers are listed |

The `roles` field uses effective-role semantics: the `ADMIN` role also matches owners. The `excludeIds` comment documents an integration boundary: the data fetcher passes raw identifiers to the service, which is responsible for applying the exclusion behavior.

`UserRole` and `UserStatus` are domain enum types supplied by the user document model. Api Dto User refers to those types rather than redefining their values.

Source: [UserFilterInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/user/UserFilterInput.java)

## Request Validation Flow

The mutation-oriented inputs use Jakarta Bean Validation annotations. Validation is declarative and remains separate from the service operation itself.

```mermaid
flowchart TD
    Request["Incoming User Request"] --> Bind["Bind Request Fields"]
    Bind --> Validate{"Validation Passes?"}
    Validate -->|"No"| Error["Return Validation Error"]
    Validate -->|"Yes"| Operation["Invoke User Operation"]
    Operation --> Result["Return Operation Result"]
```

The constraints have distinct purposes:

- `@NotBlank` rejects a missing, empty, or whitespace-only identifier on delete, ownership-transfer, and update requests.
- `@Size(max = 128)` limits the first and last name values in update requests.
- `UserFilterInput` declares selection types but leaves empty-list handling, null handling, and query semantics to the consuming layer.

## Component Interaction

The four classes form two related groups: operation inputs identify a single target or recipient, while the filter input describes a collection query.

```mermaid
classDiagram
    class DeleteUserInput {
        +String id
    }
    class TransferOwnershipInput {
        +String newOwnerId
    }
    class UpdateUserInput {
        +String id
        +String firstName
        +String lastName
    }
    class UserFilterInput {
        +List~UserStatus~ statuses
        +List~UserRole~ roles
        +List~String~ excludeIds
    }
    class UserStatus
    class UserRole
    UserFilterInput --> UserStatus
    UserFilterInput --> UserRole
```

All four classes use the same construction and data-access pattern:

- `@Data` supplies generated accessors and value-oriented utility methods.
- `@Builder` supports fluent construction in Java callers and tests.
- `@NoArgsConstructor` supports frameworks that require a default constructor.
- `@AllArgsConstructor` supports direct construction when all fields are available.

## Operational Data Flows

### Delete Flow

1. An API boundary binds the request to `DeleteUserInput`.
2. Jakarta Bean Validation checks `id`.
3. The consuming user operation uses the validated identifier to locate the target user.
4. Deletion behavior, authorization, and persistence are handled outside this DTO module.

### Ownership Transfer Flow

1. An API boundary binds the request to `TransferOwnershipInput`.
2. Validation checks that `newOwnerId` is non-blank.
3. The consuming operation resolves the new owner and applies its ownership rules.
4. The DTO does not verify that the recipient exists or is eligible; those checks belong to downstream business logic.

### Update Flow

1. An API boundary binds the request to `UpdateUserInput`.
2. Validation checks the target `id` and the maximum lengths of supplied names.
3. The consuming service determines which provided fields should be changed.
4. Persistence and authorization remain outside the DTO.

### Filter Flow

1. A user-list request is bound to `UserFilterInput`.
2. Optional status, role, and exclusion criteria are passed to the consuming service.
3. Effective-role behavior and raw identifier exclusions are interpreted downstream.
4. The service or data-access layer produces the filtered result set.

## Integration and Design Notes

- Keep DTO validation focused on shape and basic field constraints. Do not move user existence, ownership eligibility, authorization, or persistence rules into these classes.
- Preserve the distinction between `id` and `newOwnerId`: the former identifies the current target, while the latter identifies the ownership recipient.
- Treat `firstName` and `lastName` as optional update fields. Their maximum length is defined here, but whether an empty value clears a name is a service-level decision.
- Keep `UserRole` and `UserStatus` aligned with the domain model used by the data layer. The filter DTO should not duplicate or replace those enums.
- When adding a new user operation, prefer a dedicated input model when its validation or semantics differ from the existing inputs.

## Versioned Library Context

Api Dto User is distributed as part of the `openframe-api-service-core` Maven artifact. The repository publishes that artifact at version `7.3.41` in the documented library release set. The artifact is consumed by the OpenFrame OSS Tenant application, whose documented dependency version is `7.0.11`.

Because these DTOs are public library types, changes to field names, field types, validation annotations, or constructors can affect downstream request binding and validation. Treat such changes as API compatibility changes and coordinate them with consumers before removing or renaming fields.

## Summary

Api Dto User provides four narrowly scoped Java request models for user mutations and queries. `DeleteUserInput`, `TransferOwnershipInput`, and `UpdateUserInput` enforce required identifiers and update-size limits at the API boundary. `UserFilterInput` supplies typed status and role criteria plus identifier exclusions, while leaving query semantics to the consuming service. Together, the classes establish a small, reusable contract between API request handling and user-management logic.
