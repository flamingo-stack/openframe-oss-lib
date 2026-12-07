# Api Dto Force Request

The Api Dto Force Request module defines the Java request objects used to carry force-operation inputs through the OpenFrame API service. The module is part of the `com.openframe.api.dto.force.request` package in `openframe-api-service-core` and contains six Lombok-backed data-transfer objects.

The requests cover two operation families:

- **Client operations** target one or more machines by machine identifier.
- **Tool operations** target a tool agent and, for some operations, a selected set of machines.

These classes are transport models only. They declare request data and Lombok-generated accessors, but do not perform validation, authorization, machine lookup, installation, update, or uninstallation themselves.

## Integration Context

Api Dto Force Request is a child area of the `api-service-core` module. The enclosing library is published as the Maven artifact `com.openframe.oss:openframe-api-service-core` at version `7.3.41`. The OpenFrame OSS Tenant repository is listed as a downstream consumer of this artifact family, so changes to these request types should be treated as shared API-contract changes.

The module tree places these DTOs alongside API configuration, controllers, data fetchers, data loaders, and other DTO families. That placement reflects a boundary role: force requests describe input, while controllers, GraphQL data fetchers, and service components are responsible for binding, authorization, validation, and execution.

## Module Location

The source files are located under `openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/`:

- [ForceClientFeatureFlagsRequest](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientFeatureFlagsRequest.java)
- [ForceClientUninstallRequest](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientUninstallRequest.java)
- [ForceClientUpdateRequest](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientUpdateRequest.java)
- [ForceToolInstallationAllRequest](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolInstallationAllRequest.java)
- [ForceToolReinstallationRequest](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolReinstallationRequest.java)
- [ForceToolUpdateRequest](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolUpdateRequest.java)

## Architecture Overview

Api Dto Force Request sits at the boundary between API transport and force-operation orchestration. A controller or GraphQL resolver can bind incoming request data to one of these DTOs, then pass the populated object to application logic that applies the requested operation.

```mermaid
flowchart LR
    Client["API Client"] --> Transport["API Transport Binding"]
    Transport --> Request["Api Dto Force Request"]
    Request --> Orchestration["Force Operation Orchestration"]
    Orchestration --> Targeting["Machine And Tool Targeting"]
    Targeting --> Execution["Client Or Tool Execution"]
```

The module does not define the transport route or execution workflow. Its responsibility is to provide a stable, typed shape for the operation-specific input fields.

## Request Families

```mermaid
classDiagram
    class ForceClientFeatureFlagsRequest {
        +List~String~ machineIds
    }
    class ForceClientUninstallRequest {
        +List~String~ machineIds
    }
    class ForceClientUpdateRequest {
        +List~String~ machineIds
    }
    class ForceToolInstallationAllRequest {
        +String toolAgentId
    }
    class ForceToolReinstallationRequest {
        +List~String~ machineIds
        +String toolAgentId
    }
    class ForceToolUpdateRequest {
        +List~String~ machineIds
        +String toolAgentId
    }
```

The classes are intentionally separate rather than using one polymorphic request. Each operation has a distinct Java type, which keeps operation-specific input contracts explicit at the API boundary.

## Client Request Models

### Force Client Feature Flags Request

`ForceClientFeatureFlagsRequest` contains a `List<String>` named `machineIds`. It identifies the machines for which a client feature-flag operation should be forced.

The class does not include a feature flag name, desired value, or execution option. Those details, if required by the operation, must be supplied by the surrounding API or service contract rather than this DTO.

### Force Client Uninstall Request

`ForceClientUninstallRequest` contains a `List<String>` named `machineIds`. It represents a request to force client uninstallation for the selected machines.

The DTO does not encode uninstall status, retry behavior, or a response result. Those concerns belong to the operation processor and its response model.

### Force Client Update Request

`ForceClientUpdateRequest` contains a `List<String>` named `machineIds`. It identifies the machines that should receive a forced client update.

The request carries no version field. Version selection and update policy are therefore outside the class itself and must be resolved by the downstream force-update workflow.

## Tool Request Models

### Force Tool Installation All Request

`ForceToolInstallationAllRequest` contains a single `String` named `toolAgentId`. It identifies the tool agent whose installation operation should be forced across the applicable target scope.

Unlike the other tool requests in this module, it does not contain `machineIds`. The meaning of “all” and the target scope are determined by the consuming operation, not by this data class.

### Force Tool Reinstallation Request

`ForceToolReinstallationRequest` contains:

- `toolAgentId`, identifying the tool agent to reinstall.
- `machineIds`, identifying the machines on which the reinstallation should occur.

This model supports a tool-specific operation with explicit machine targeting.

### Force Tool Update Request

`ForceToolUpdateRequest` contains:

- `toolAgentId`, identifying the tool agent to update.
- `machineIds`, identifying the machines that should receive the update.

As with the client update request, no target version is represented in this DTO. Version and rollout behavior are responsibilities of downstream application logic.

## Field Contract

| Request class | `machineIds` | `toolAgentId` | Intended operation shape |
|---|---|---|---|
| `ForceClientFeatureFlagsRequest` | `List<String>` | Not present | Apply a client feature-flag operation to selected machines |
| `ForceClientUninstallRequest` | `List<String>` | Not present | Force client uninstallation on selected machines |
| `ForceClientUpdateRequest` | `List<String>` | Not present | Force a client update on selected machines |
| `ForceToolInstallationAllRequest` | Not present | `String` | Force tool installation for the operation-defined broad scope |
| `ForceToolReinstallationRequest` | `List<String>` | `String` | Reinstall one tool on selected machines |
| `ForceToolUpdateRequest` | `List<String>` | `String` | Update one tool on selected machines |

`machineIds` is represented as a list in all machine-scoped requests, allowing one request object to express a batch operation. `toolAgentId` is singular because each tool-scoped request selects one tool agent definition at a time.

## Data Flow

```mermaid
sequenceDiagram
    participant Caller as "API Caller"
    participant Binding as "Request Binding"
    participant DTO as "Force Request DTO"
    participant Service as "Force Operation Service"
    participant Target as "Machine Or Tool Target"

    Caller->>Binding: Submit operation input
    Binding->>DTO: Populate typed request object
    DTO->>Service: Provide operation fields
    Service->>Target: Resolve selected machines or tool scope
    Target-->>Service: Return target context
    Service-->>Caller: Return operation outcome
```

The DTO is created or populated during request handling and then passed onward. The source code does not add validation annotations or business methods, so callers should not infer that identifiers are non-null, non-empty, unique, or already authorized solely from these classes.

## Lombok Behavior

Every request class is annotated with Lombok `@Data`. At compile time, this supplies the usual data-object methods for the declared fields, including:

- Getters and setters.
- `equals` and `hashCode` implementations based on the fields.
- A `toString` implementation.
- Required constructor behavior for the declared field state according to Lombok's `@Data` semantics.

The classes do not declare custom constructors, methods, annotations for validation, or field-level serialization aliases. Their public shape is therefore driven by the field names and Java types shown in the source.

## Validation And Security Boundaries

Api Dto Force Request does not enforce any of the following:

- Whether `machineIds` is present or contains at least one value.
- Whether an identifier has the expected format.
- Whether identifiers are duplicated.
- Whether `toolAgentId` is present or valid.
- Whether the caller may operate on the selected machines or tool.
- Whether an operation is safe to repeat.

Those checks must be implemented by the API boundary, authorization layer, or force-operation service that consumes the DTO. Keeping these responsibilities outside the DTO prevents transport objects from becoming coupled to persistence or execution policies.

## Extension Guidance

When adding a new force operation, prefer a dedicated request class when the operation has a distinct input contract. Follow the existing conventions:

1. Place the class in `com.openframe.api.dto.force.request`.
2. Use a descriptive operation-oriented name ending in `Request`.
3. Keep identifiers typed as `String` or `List<String>` to match the existing request family unless the surrounding API contract requires another type.
4. Apply Lombok `@Data` if the class remains a simple mutable transport object.
5. Add validation or authorization at the established API and service boundaries rather than assuming the DTO performs those checks.
6. Update the consuming API contract and tests together with the DTO.

Because these request types are public API-library surface, changing a field name, type, or class name can affect serialized clients and downstream consumers. Treat such changes as contract changes and verify all request binders and callers before merging.
