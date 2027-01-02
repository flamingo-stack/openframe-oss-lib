# Access Level Inputs

The Access Level Inputs module defines the GraphQL input models used to create and update roles. It translates a list of area-level selections into the immutable `AccessLevels` value used by authorization and service logic, while enforcing structural validation, area-specific level rules, and safe behavior for authorization checks that run before request resolvers.

The module contains three Java types in the `com.openframe.api.dto.access` package:

- `AreaLevelInput` describes one authorization area and the level assigned to it.
- `CreateRoleInput` describes the complete input for `createRole`.
- `UpdateRoleInput` describes the partial input for `updateRole`.

The source files are located under `openframe-api-service-core/src/main/java/com/openframe/api/dto/access/`.

## Module Scope

Access Level Inputs is an API-service DTO module rather than a persistence or authorization-engine module. Its responsibilities are:

1. Representing role-edit input in a form suitable for GraphQL and Jakarta Bean Validation.
2. Converting repeated area-level entries into an `AccessLevels` object.
3. Rejecting incomplete, duplicate, or unsupported area-level entries.
4. Preserving the distinction between an omitted update field and an explicitly supplied empty level list.
5. Providing a conservative value for pre-resolver grant checks when a level list is malformed.

The module does not decide whether the caller may create or update a role. That decision belongs to the authorization and service layers. Instead, it supplies those layers with validated or deliberately conservative access-level data.

## Architecture Overview

```mermaid
flowchart LR
    GraphQLClient["GraphQL Client"] --> CreateInput["CreateRoleInput"]
    GraphQLClient --> UpdateInput["UpdateRoleInput"]
    CreateInput --> AreaInputs["List of AreaLevelInput"]
    UpdateInput --> AreaInputs
    AreaInputs --> Converter["AreaLevelInput.toLevels()"]
    Converter --> Area["Area"]
    Converter --> Level["Level"]
    Converter --> AccessLevels["AccessLevels"]
    AccessLevels --> GrantChecks["Grant Rules"]
    AccessLevels --> RoleService["Role Service and Resolver"]
```

`CreateRoleInput` and `UpdateRoleInput` are the boundary objects. `AreaLevelInput` is the shared element type for their `levels` collections. Conversion produces `AccessLevels`, which is the security-core representation consumed by grant checks and role-processing logic.

## Core Data Model

### Area Level Input

`AreaLevelInput` is a mutable Lombok DTO with a no-argument constructor, an all-argument constructor, getters, setters, a builder, and generated equality methods. It has two required fields:

| Field | Type | Constraints | Meaning |
| --- | --- | --- | --- |
| `area` | `Area` | `@NotNull` | The authorization area being configured. |
| `level` | `Level` | `@NotNull` | The level assigned to that area. |

The supported level vocabulary is supplied by `Level`:

- `NONE` means no access.
- `VIEW` permits reading the area's content within the user's customer scope.
- `MANAGE` permits reading and changing the area's content within that scope.

An omitted area is interpreted as `NONE` by `AccessLevels`. Consequently, the input list only needs to name areas with an explicit selection; it is not required to contain one entry for every `Area` enum value.

### Area-Specific Rules

The `Area` enum owns the set of levels that are valid for each area. `AreaLevelInput.toLevels` calls `area.canSet(level)` before constructing the result. This is important because not every area supports all three levels:

- `UNATTENDED_ACCESS` supports `NONE` and `MANAGE`, but not `VIEW`.
- `AUDIT_LOG` supports `NONE` and `VIEW`, but not `MANAGE`.
- Other areas use the standard `NONE`, `VIEW`, and `MANAGE` set as defined by `Area`.

This keeps the input DTO aligned with the authorization model instead of accepting arbitrary combinations and deferring an invalid state to persistence or permission evaluation.

## Create Role Input

`CreateRoleInput` is the GraphQL input for `createRole`.

| Field | Type | Validation | Semantics |
| --- | --- | --- | --- |
| `name` | `String` | `@NotBlank`, maximum 60 characters | Required role name, unique within a tenant without case sensitivity. |
| `description` | `String` | Maximum 500 characters | Optional role description. |
| `template` | `String` | None declared in this type | Optional built-in role identifier from which the new role is copied. |
| `levels` | `List<AreaLevelInput>` | `@NotNull`, `@Valid` | Required list of explicit area-level assignments. |

The `@Valid` annotation causes nested `AreaLevelInput` objects to participate in Jakarta Bean Validation. This catches null `area` or `level` fields at the DTO-validation boundary. Conversion performs additional semantic checks that annotations cannot express, including duplicate areas and area-level compatibility.

### Create Role Conversion

`CreateRoleInput.toLevels()` returns the level set used by the service:

- A non-null list is passed to `AreaLevelInput.toLevels`.
- A null list is treated as `AccessLevels.none()`, although the declared `@NotNull` constraint means a normal validated request should not reach this state.
- A malformed non-null list throws `ValidationException`.

`CreateRoleInput.levelsToCheck()` is intended for grant rules that execute before the resolver. It attempts the same conversion, but maps a `ValidationException` to `AccessLevels.none()`. This prevents malformed input from appearing to grant permissions during an early authorization check. The resolver or service then remains responsible for rejecting the malformed request as a bad request.

## Update Role Input

`UpdateRoleInput` is the GraphQL input for `updateRole` and represents a partial update.

| Field | Type | Validation | Semantics |
| --- | --- | --- | --- |
| `id` | `String` | `@NotBlank` | Identifier of the role being updated. |
| `version` | `Long` | None declared in this type | Version loaded by the editor; null is allowed for a built-in role that has never been edited. |
| `name` | `String` | Maximum 60 characters | New custom-role name, when supplied. |
| `description` | `String` | Maximum 500 characters | New custom-role description, when supplied. |
| `levels` | `List<AreaLevelInput>` | `@Valid` | Replacement level list, or null to retain the current levels. |

The distinction between null and an empty list is central to update behavior:

- `levels == null` means keep the existing access levels.
- `levels.isEmpty()` means replace the access levels with no explicit grants.
- A non-empty list means replace the current levels with the entries in that list.

`UpdateRoleInput.toLevels()` returns null when `levels` is null, and otherwise delegates to `AreaLevelInput.toLevels`. `UpdateRoleInput.levelsToCheck()` mirrors the create-input safety behavior: null remains null, while a malformed supplied list becomes `AccessLevels.none()` for pre-resolver grant evaluation.

## Conversion And Validation Flow

```mermaid
flowchart TD
    Start["Receive area-level list"] --> ItemCheck{"Every item has an area and level?"}
    ItemCheck -->|"No"| InvalidIncomplete["Throw ValidationException"]
    ItemCheck -->|"Yes"| DuplicateCheck{"Area already present?"}
    DuplicateCheck -->|"Yes"| InvalidDuplicate["Throw ValidationException"]
    DuplicateCheck -->|"No"| CapabilityCheck{"Area can set level?"}
    CapabilityCheck -->|"No"| InvalidCapability["Throw ValidationException"]
    CapabilityCheck -->|"Yes"| Store["Store in EnumMap"]
    Store --> MoreItems{"More items?"}
    MoreItems -->|"Yes"| ItemCheck
    MoreItems -->|"No"| Build["Build AccessLevels"]
    Build --> Result["Return immutable level set"]
```

The conversion algorithm is implemented by `AreaLevelInput.toLevels(List<AreaLevelInput>)`:

1. Create an `EnumMap<Area, Level>`.
2. Inspect every list entry.
3. Reject a null entry, a null area, or a null level with `Every level needs an area and a level`.
4. Insert the area and level into the map.
5. Reject an already-present area with an error stating that the area is listed twice.
6. Reject a level that the selected area does not support.
7. Pass the completed map to `AccessLevels.of`.

The map guarantees one final value per area, while the explicit duplicate check ensures that accidentally repeated input is rejected rather than silently overwritten.

## Pre-Resolver Grant Checks

The two role input classes expose `levelsToCheck()` separately from `toLevels()` because they serve different stages of request handling.

```mermaid
sequenceDiagram
    participant Client as GraphQL Client
    participant Input as Role Input DTO
    participant Grants as Grant Rules
    participant Resolver as Resolver
    participant Service as Role Service

    Client->>Input: Submit role mutation
    Input->>Grants: levelsToCheck()
    alt List is valid
        Grants->>Grants: Evaluate requested levels
    else List is malformed
        Input-->>Grants: AccessLevels.none()
        Grants->>Grants: Do not grant from malformed input
    end
    Input->>Resolver: Bean-validated input
    Resolver->>Resolver: Reject malformed semantic list as bad request
    Resolver->>Service: toLevels()
    Service->>Service: Create or replace role levels
```

A malformed list is not treated as valid authorization data. The fallback to `AccessLevels.none()` is intentionally conservative for the grant phase. It does not replace request validation: `toLevels()` still throws `ValidationException`, allowing the resolver or service layer to return a client-facing bad-request response.

## AccessLevels Integration

`AccessLevels` is the security-core value object produced by this module. Its relevant behavior is:

- `AccessLevels.of` copies the supplied map and validates non-null areas and levels.
- `Level.NONE` entries are omitted from the stored map, so omitted areas and explicit `NONE` have the same effective authorization result.
- `level(area)` returns `NONE` when an area is absent.
- `has(area, level)` checks whether the configured level is at least the requested level.
- `isWithin(other)` verifies that every requested grant is no broader than the caller's level set.
- `permissions()` converts configured non-`NONE` entries into authorities such as `DEVICES_VIEW` or `TICKETS_MANAGE`.

The input module therefore acts as an adapter from GraphQL's list-shaped mutation input to the authorization system's map-shaped immutable model.

## Component Interaction

```mermaid
classDiagram
    class AreaLevelInput {
        +Area area
        +Level level
        +toLevels(List~AreaLevelInput~) AccessLevels
    }
    class CreateRoleInput {
        +String name
        +String description
        +String template
        +List~AreaLevelInput~ levels
        +levelsToCheck() AccessLevels
        +toLevels() AccessLevels
    }
    class UpdateRoleInput {
        +String id
        +Long version
        +String name
        +String description
        +List~AreaLevelInput~ levels
        +levelsToCheck() AccessLevels
        +toLevels() AccessLevels
    }
    class AccessLevels {
        +of(Map~Area, Level~) AccessLevels
        +none() AccessLevels
        +has(Area, Level) boolean
        +isWithin(AccessLevels) boolean
    }
    class Area {
        +canSet(Level) boolean
        +allowedLevels() Set~Level~
        +permission(Level) String
    }
    class Level {
        <<enumeration>>
        NONE
        VIEW
        MANAGE
    }
    CreateRoleInput --> AreaLevelInput : contains
    UpdateRoleInput --> AreaLevelInput : contains
    AreaLevelInput --> Area : selects
    AreaLevelInput --> Level : selects
    AreaLevelInput --> AccessLevels : creates
    AccessLevels --> Area : indexes by
    AccessLevels --> Level : stores
```

## Error Behavior

The module uses two layers of validation:

### Declarative Validation

Jakarta Bean Validation annotations describe basic request shape:

- `@NotBlank` rejects missing or whitespace-only role names and role identifiers.
- `@NotNull` requires the create-role level list and each area-level field.
- `@Size` limits names and descriptions.
- `@Valid` cascades validation into list elements.

### Semantic Validation

`AreaLevelInput.toLevels` raises `ValidationException` for:

- A null list element.
- A missing area.
- A missing level.
- The same area appearing more than once.
- A level that is not supported by the selected area.

The conversion method does not silently normalize these mistakes. Only the pre-resolver `levelsToCheck()` methods catch the exception, and they do so solely to return a non-granting value for the earlier authorization phase.

## Operational Considerations

- Treat `CreateRoleInput.levels` as required at the API boundary, even though `toLevels()` defensively handles null.
- Preserve the null-versus-empty distinction in update handling. Collapsing both values would make it impossible to express “keep current levels” separately from “remove all levels.”
- Do not bypass `AreaLevelInput.toLevels` when constructing role access. Direct map construction could permit duplicate or unsupported selections.
- Use `levelsToCheck()` only for conservative grant evaluation. Use `toLevels()` when the request must be converted for the role service.
- Keep area and level semantics centralized in `Area` and `Level`; this module should not duplicate the list of valid areas or permissions.
- Changes to these public DTOs or their conversion semantics can affect consumers of the published `openframe-api-service-core` artifact and the authorization behavior of services that use it.

## Summary

Access Level Inputs provides the typed boundary between GraphQL role mutations and OpenFrame's authorization model. `AreaLevelInput` validates and normalizes individual area-level selections, `CreateRoleInput` models complete role creation, and `UpdateRoleInput` models partial role updates. Together they produce safe `AccessLevels` values, reject invalid semantic combinations, preserve update intent, and ensure malformed requests cannot pass an early grant check as if they contained permissions.
