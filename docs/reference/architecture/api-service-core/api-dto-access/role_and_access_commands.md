# Role And Access Commands

The Role And Access Commands module defines the GraphQL input contracts used to modify role and access assignments in OpenFrame. It contains three validated DTOs for deleting custom roles, changing the default access preset for new people, and assigning a built-in or custom role to an individual.

These classes are part of the API DTO access layer. They describe request data only: command execution, authorization checks, persistence, and GraphQL resolver behavior are implemented by other modules and are not present in the supplied components.

## Module Scope

The module contains the following inputs:

| Input | Command | Purpose |
| --- | --- | --- |
| `DeleteRoleInput` | `deleteRole` | Identifies the custom role to delete. |
| `SetDefaultAccessInput` | `setDefaultAccess` | Selects the access preset assigned to new people. |
| `SetUserAccessInput` | `setUserAccess` | Assigns a role to a person, optionally limiting the assignment to selected customers. |

The inputs are located in the `com.openframe.api.dto.access` package and use Jakarta Bean Validation annotations. Lombok supplies boilerplate construction and accessor methods.

## Position in the API DTO Layer

The module is a child of the API DTO Access area. The neighboring [Access Level Inputs](access_level_inputs.md) module documents inputs for creating and updating roles and for defining area-level access. The parent [API DTO Access](api-dto-access.md) documentation provides the broader access DTO context.

```mermaid
flowchart TD
    GraphQLClient["GraphQL Client"] --> AccessCommands["Role And Access Commands"]
    AccessCommands --> Validation["Jakarta Bean Validation"]
    Validation --> Resolver["API Resolver Or Command Handler"]
    Resolver --> Authorization["Authorization And Access Services"]
    Authorization --> Persistence["Access Persistence"]
    AccessCommands -.-> AccessLevels["Access Level Inputs"]
```

The dotted relationship indicates a DTO-layer relationship rather than a runtime call established by the supplied source files.

## Component Architecture

```mermaid
classDiagram
    class DeleteRoleInput {
        +String id
    }
    class SetDefaultAccessInput {
        +AccessPreset preset
    }
    class SetUserAccessInput {
        +String userId
        +String roleId
        +CustomersInput customers
    }
    class AccessPreset {
        <<enum from data layer>>
    }
    class CustomersInput {
        <<type referenced by API DTO>>
    }
    SetDefaultAccessInput --> AccessPreset : selects
    SetUserAccessInput --> CustomersInput : optionally scopes
```

`AccessPreset` is imported from `com.openframe.data.document.access.AccessPreset`. `CustomersInput` is referenced by `SetUserAccessInput`, but its definition is not included in the supplied module components; this document therefore describes it only as an optional customer scope.

## Delete Role Input

`DeleteRoleInput` is the request payload for the `deleteRole` GraphQL operation.

### Fields

| Field | Type | Required | Validation | Meaning |
| --- | --- | --- | --- | --- |
| `id` | `String` | Yes | `@NotBlank` | Identifier of the custom role to delete. |

The class is annotated with `@Data`, `@Builder`, `@NoArgsConstructor`, and `@AllArgsConstructor`. Consumers can therefore create it through a no-argument constructor, an all-argument constructor, a Lombok builder, or generated accessors.

The `@NotBlank` constraint rejects a missing, empty, or whitespace-only identifier before the command reaches its handler. The input itself does not establish whether the role exists, whether it is custom, or whether the caller may delete it.

Source: [`DeleteRoleInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/DeleteRoleInput.java)

## Set Default Access Input

`SetDefaultAccessInput` is the request payload for the `setDefaultAccess` GraphQL operation. It controls the preset assigned to people who receive default access under the surrounding access-management policy.

### Fields

| Field | Type | Required | Validation | Meaning |
| --- | --- | --- | --- | --- |
| `preset` | `AccessPreset` | Yes | `@NotNull` | The access preset new people receive. |

`AccessPreset` is an enum from the data document access package. The DTO requires an enum value but does not define the available presets or specify how the selected preset is persisted.

The Lombok annotations provide a data class, builder, no-argument constructor, and all-argument constructor. `@NotNull` ensures that a request cannot proceed without an explicit preset; it does not validate whether a preset is appropriate for a particular tenant or operation.

Source: [`SetDefaultAccessInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/SetDefaultAccessInput.java)

## Set User Access Input

`SetUserAccessInput` is the request payload for the `setUserAccess` GraphQL operation. It identifies a person, chooses a role, and optionally scopes the assignment to customers.

### Fields

| Field | Type | Required | Validation | Meaning |
| --- | --- | --- | --- | --- |
| `userId` | `String` | Yes | `@NotBlank` | Global identifier of the person receiving access. |
| `roleId` | `String` | Yes | `@NotBlank` | Identifier of a built-in role or custom role. |
| `customers` | `CustomersInput` | No | None declared here | Customer scope for the assignment; `null` means every customer according to the field documentation. |

The two identifiers must contain non-whitespace content. The DTO does not verify that the person or role exists, distinguish built-in from custom roles, or authorize the assignment. Those responsibilities belong to the command-processing and security layers that consume the DTO.

The `customers` field is intentionally nullable. A caller that omits it requests the all-customer interpretation documented in the source. Any validation of customer identifiers, scope ownership, or tenant boundaries must occur downstream.

Source: [`SetUserAccessInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/SetUserAccessInput.java)

## Validation And Construction Flow

```mermaid
sequenceDiagram
    participant Client as GraphQL Client
    participant Binding as GraphQL Binding
    participant Validation as Bean Validation
    participant Handler as Access Command Handler
    participant Store as Access Persistence
    Client->>Binding: Submit command input
    Binding->>Binding: Bind fields to DTO
    Binding->>Validation: Validate required fields
    alt validation fails
        Validation-->>Client: Return input validation errors
    else validation succeeds
        Validation->>Handler: Provide validated DTO
        Handler->>Handler: Apply authorization and business rules
        Handler->>Store: Persist access change
        Store-->>Handler: Return operation result
        Handler-->>Client: Return GraphQL response
    end
```

The sequence describes the expected boundary behavior implied by the DTO annotations. The supplied classes do not define the binding, handler, persistence, or response types, so their exact implementation and error format must be obtained from the corresponding API service components.

## Command Semantics And Boundaries

The three DTOs share a deliberately narrow responsibility:

1. Represent input fields in Java types suitable for GraphQL binding.
2. Declare basic presence constraints for fields that cannot be blank or null.
3. Preserve optional scoping information for user access changes.
4. Provide standard construction and property access through Lombok.

They do not perform the following work:

- Load roles, people, customers, or access presets.
- Check caller permissions or tenant ownership.
- Prevent deletion of protected or built-in roles.
- Resolve `roleId` into a role document.
- Apply default access to new people.
- Persist changes or publish access events.
- Define GraphQL schema names beyond the operation names documented in the class comments.

Keeping these responsibilities outside the DTOs allows the API service layer to apply authorization and transactional rules consistently while the DTO layer remains a stable transport contract.

## Representative Input Shapes

The following examples show the fields represented by each DTO. They are illustrative payload shapes, not a complete GraphQL schema or a statement of the valid `AccessPreset` enum values.

```graphql
mutation DeleteRole {
  deleteRole(input: { id: "role-id" })
}

mutation SetDefaultAccess {
  setDefaultAccess(input: { preset: STANDARD })
}

mutation SetUserAccess {
  setUserAccess(input: {
    userId: "user-id"
    roleId: "role-id"
    customers: null
  })
}
```

`STANDARD` is an illustrative enum token only. Use an `AccessPreset` value exposed by the deployed GraphQL schema. The `customers` value may be omitted or supplied according to the schema contract; the Java field documentation defines `null` as every customer.

## Operational Considerations

### Validation

Validate these DTOs before invoking access-management handlers. `@NotBlank` is used for the role and person identifiers, while `@NotNull` is used for the default preset. A null `customers` value is valid according to this module and must not be treated as a missing required field.

### Authorization

Presence validation is not authorization. Deleting a role, changing the default preset, and assigning access should each be authorized by the consuming service using the current principal, tenant context, and role-management policy.

### Role Identity

`SetUserAccessInput.roleId` accepts either a built-in role identifier or a custom role identifier. The DTO does not encode that distinction, so downstream role resolution must enforce the rules for each role category.

### Customer Scope

A null customer scope has broad semantics: every customer. Consumers should handle this explicitly and avoid silently converting null into an empty customer set. When a non-null scope is supplied, downstream code should validate customer identity and ownership before applying the assignment.

### Deletion Safety

`DeleteRoleInput` validates only that an identifier is present. The delete operation should perform existence checks, reject protected roles where applicable, and apply any cleanup or reassignment policy outside this DTO.

## Related Source And Documentation

- [API DTO Access](api-dto-access.md) provides the parent access DTO context.
- [Access Level Inputs](access_level_inputs.md) covers role creation, role updates, and area-level access input contracts.
- [`DeleteRoleInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/DeleteRoleInput.java)
- [`SetDefaultAccessInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/SetDefaultAccessInput.java)
- [`SetUserAccessInput.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/SetUserAccessInput.java)
