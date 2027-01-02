# Api Dto Access

## Purpose

The Api Dto Access module defines the validated GraphQL input objects used to manage tenant access roles and user assignments. It sits at the API boundary: callers submit names, identifiers, role templates, area-level grants, presets, and customer scope; the DTOs validate basic shape and normalize area-level entries into the security model consumed by access services and authorization rules.

The module is part of `openframe-api-service-core` and uses types from the core exception, security access, and data document layers. It is intentionally transport-oriented: it carries request data and performs boundary validation, while role persistence and authorization decisions remain outside these DTOs.

## Module Location

- **Package:** `com.openframe.api.dto.access`
- **Published library:** `com.openframe.oss:openframe-api-service-core`
- **Repository:** [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib)
- **Source directory:** `openframe-api-service-core/src/main/java/com/openframe/api/dto/access`

## Architecture Overview

The DTOs form a small conversion boundary between GraphQL mutations and the access domain. Bean Validation annotations reject missing or oversized scalar values, while `AreaLevelInput` converts a list representation into `AccessLevels`. `CreateRoleInput` and `UpdateRoleInput` expose that conversion both to authorization pre-checks and to the role service.

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Mutation["Role or Access Mutation"]
    Mutation --> Validation["Jakarta Bean Validation"]
    Validation --> Inputs["Api Dto Access Inputs"]
    Inputs --> AreaLevels["AreaLevelInput normalization"]
    AreaLevels --> AccessLevels["Security AccessLevels"]
    Inputs --> AccessService["Access service and authorization"]
    AccessLevels --> AccessService
    AccessService --> Persistence["Role and user access persistence"]
```

## Components

### Area-Level Grant Model

- **`AreaLevelInput`** represents one `(Area, Level)` pair. Both fields are required. Its `toLevels` method builds an enum-backed map and returns `AccessLevels`.
- **`CreateRoleInput`** carries the complete definition of a new role: a tenant-unique name, optional description, optional built-in template identifier, and a required list of area-level entries.
- **`UpdateRoleInput`** carries a partial role edit. The role identifier is required; nullable name, description, and levels preserve the distinction between “clear or replace this value” and “keep the existing value.” A version can support optimistic concurrency for previously edited roles.

See [Access Level Inputs](access_level_inputs.md) for the detailed normalization and validation behavior.

### Role and Assignment Commands

- **`DeleteRoleInput`** identifies the custom role to remove through a required non-blank `id`.
- **`SetDefaultAccessInput`** selects the `AccessPreset` assigned to new people in the tenant.
- **`SetUserAccessInput`** identifies a person and a built-in or custom role, with an optional `CustomersInput` scope. A null customer scope represents every customer according to the DTO contract.

See [Role and Access Commands](role_and_access_commands.md) for field semantics and command boundaries.

## Request Processing Flow

```mermaid
flowchart TD
    Start["Mutation request"] --> Shape["Validate required and sized fields"]
    Shape --> Decision{{"Area levels supplied?"}}
    Decision -->|"No for update"| Keep["Keep existing levels"]
    Decision -->|"Yes"| Convert["Convert list to AccessLevels"]
    Convert --> EntryCheck["Check every entry is complete"]
    EntryCheck --> DuplicateCheck["Reject duplicate areas"]
    DuplicateCheck --> CapabilityCheck["Check Area supports Level"]
    CapabilityCheck --> Service["Invoke access service"]
    Keep --> Service
    Service --> Result["Persist or assign access"]
```

## Validation and Normalization Rules

### Scalar Validation

- Role names are required and non-blank, with a maximum length of 60 characters.
- Role descriptions are optional and limited to 500 characters.
- Role, user, and custom-role identifiers are required where annotated with `@NotBlank`.
- `CreateRoleInput.levels` is required and each element is validated with `@Valid`.
- `SetDefaultAccessInput.preset` and each `AreaLevelInput` area and level are required with `@NotNull`.

These annotations are declarative constraints. The surrounding API configuration is responsible for invoking Jakarta Bean Validation and translating violations into the API’s error response.

### Area-Level Conversion

`AreaLevelInput.toLevels` applies the following rules in order:

1. A null entry, missing area, or missing level raises `ValidationException`.
2. An area may occur only once in the list; a second occurrence raises `ValidationException`.
3. The selected area must support the selected level through `Area.canSet`.
4. Areas absent from the list are represented as having no level by `AccessLevels.of`.

The method uses an `EnumMap<Area, Level>`, so the resulting representation is keyed by the complete `Area` enum rather than by client-provided strings.

## Pre-Authorization Behavior

`CreateRoleInput.levelsToCheck` and `UpdateRoleInput.levelsToCheck` are designed for grant rules that execute before the resolver. They deliberately convert malformed lists to `AccessLevels.none()` so malformed data does not accidentally appear to request elevated access during the pre-check. The resolver or service must still call `toLevels`, where malformed input raises `ValidationException` and can be reported as a bad request.

The distinction between the conversion methods is important:

| Input | `levelsToCheck()` on malformed input | `toLevels()` when levels are null | `toLevels()` on malformed input |
|---|---|---|---|
| `CreateRoleInput` | `AccessLevels.none()` | `AccessLevels.none()` | Raises `ValidationException` |
| `UpdateRoleInput` | `AccessLevels.none()` | `null`, meaning keep existing levels | Raises `ValidationException` |

## Update Semantics

`UpdateRoleInput` is a patch-style DTO. A null `levels` field means that the existing role levels must be retained; it does not mean that the role should be changed to no access. The same null-preservation contract is documented for the optional role fields. Consumers should therefore distinguish an omitted field from an explicitly supplied empty value when mapping the GraphQL request.

The optional `version` field records the version loaded by the editor. The access service can use it to detect stale edits, while this DTO only transports the value.

## Dependencies and Boundaries

```mermaid
flowchart TD
    Dto["Api Dto Access"] --> ValidationApi["Jakarta Validation annotations"]
    Dto --> Exception["com.openframe.core.exception.ValidationException"]
    Dto --> Security["com.openframe.security.access.Area, Level, AccessLevels"]
    Dto --> Data["com.openframe.data.document.access.AccessPreset"]
    Dto --> Consumers["API controllers, data fetchers, access services"]
    Consumers --> Domain["Role and authorization domain"]
```

The DTO package does not persist roles, load users, resolve tenant identity, or enforce the complete authorization policy. Those responsibilities belong to the API service, access service, security, and data modules that consume these inputs.

## Operational Considerations

- Keep area-level conversion centralized in `AreaLevelInput.toLevels`; duplicating list-to-map logic can create inconsistent duplicate and capability checks.
- Treat `ValidationException` from `toLevels` as invalid client input, not as an empty access request.
- Preserve the null-versus-empty distinction for `UpdateRoleInput` when implementing partial updates.
- Do not assume that a role identifier is custom: `SetUserAccessInput.roleId` may refer to a built-in role or a custom role.
- Customer scoping is represented by `CustomersInput`, which is referenced by `SetUserAccessInput` but is not defined among this module’s supplied core components.

## Source Components

The implementation is in the repository source tree:

- [AreaLevelInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/AreaLevelInput.java)
- [CreateRoleInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/CreateRoleInput.java)
- [DeleteRoleInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/DeleteRoleInput.java)
- [SetDefaultAccessInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/SetDefaultAccessInput.java)
- [SetUserAccessInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/SetUserAccessInput.java)
- [UpdateRoleInput.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/access/UpdateRoleInput.java)
