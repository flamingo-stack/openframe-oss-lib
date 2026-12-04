# Api Dto Update

The Api Dto Update module defines request DTOs for initiating forced updates in the OpenFrame API service. It is located in the `com.openframe.api.dto.update` package and contains three small, mutable Java data objects used to carry update targets and tool-agent identity information across the API boundary.

The module is intentionally limited to transport data. It does not perform update orchestration, validate machines, select software versions, or dispatch commands. Those responsibilities belong to the API controllers, data fetchers, service layer, and downstream client or agent integrations that consume these request objects.

## Purpose and Scope

Api Dto Update supports two update-targeting modes:

- **Client update targeting**: identifies one or more machines through `ForceClientUpdateRequest`.
- **Tool-agent update targeting**: identifies a tool agent and, optionally, the machines associated with the request through `ForceToolAgentUpdateRequest` or `ForceToolAgentUpdateAllRequest`.

The DTOs use Lombok's `@Data` annotation. At compile time, Lombok supplies the usual accessor, mutator, equality, hash-code, and string-representation methods for the declared fields. The source files therefore remain focused on the request payload shape rather than boilerplate methods.

## Module Location

| Item | Value |
| --- | --- |
| Java package | `com.openframe.api.dto.update` |
| Service module | `openframe-api-service-core` |
| DTO count | 3 |
| Primary concern | Forced client and tool-agent update request payloads |
| State model | Mutable request objects |

The source files are available in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/update).

## Architecture Overview

Api Dto Update sits at the boundary between API input handling and update execution. A controller or other API entry point can deserialize an incoming request into one of the DTOs, after which application logic can use the identifiers to locate machines or tool agents and initiate the appropriate operation.

```mermaid
flowchart LR
    Client["API Client"] --> Boundary["API Input Boundary"]
    Boundary --> ClientUpdate["ForceClientUpdateRequest"]
    Boundary --> AgentUpdate["ForceToolAgentUpdateRequest"]
    Boundary --> AgentUpdateAll["ForceToolAgentUpdateAllRequest"]
    ClientUpdate --> MachineSelection["Machine Selection"]
    AgentUpdate --> MachineSelection
    AgentUpdateAll --> AgentSelection["Tool Agent Selection"]
    MachineSelection --> UpdateFlow["Update Orchestration"]
    AgentSelection --> UpdateFlow
```

The module does not define the `API Input Boundary`, `Machine Selection`, or `Update Orchestration` components shown in the diagram. They represent consumers in the wider service architecture and are included to clarify the DTOs' position in the request flow.

## Request Models

### Force Client Update Request

`ForceClientUpdateRequest` represents a forced client update request aimed at a list of machines.

| Field | Java type | Meaning |
| --- | --- | --- |
| `machineId` | `List<String>` | Machine identifiers included in the forced client update request |

The field is singularly named `machineId` even though its type is a list. Consumers should preserve that public property name when binding or serializing the request. The class does not enforce non-null, non-empty, uniqueness, or identifier-format constraints in its source definition.

Source: [`ForceClientUpdateRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/update/ForceClientUpdateRequest.java)

### Force Tool Agent Update Request

`ForceToolAgentUpdateRequest` carries both the tool-agent identifier and an explicit list of machines for a targeted tool-agent update.

| Field | Java type | Meaning |
| --- | --- | --- |
| `machineIds` | `List<String>` | Machine identifiers to which the request applies |
| `toolAgentId` | `String` | Identifier of the tool agent being updated |

This DTO supports a scoped operation where the caller supplies both the tool agent and the machines involved. The class itself does not determine whether the machines belong to the tool agent or whether the list is valid; those checks must occur in consuming application logic.

Source: [`ForceToolAgentUpdateRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/update/ForceToolAgentUpdateRequest.java)

### Force Tool Agent Update All Request

`ForceToolAgentUpdateAllRequest` carries a tool-agent identifier without a machine list.

| Field | Java type | Meaning |
| --- | --- | --- |
| `toolAgentId` | `String` | Identifier of the tool agent for the broad update request |

The absence of a machine collection distinguishes this model from `ForceToolAgentUpdateRequest`. The name indicates an all-target operation, but the DTO only transports the tool-agent identifier; the definition of “all” and the selection of eligible machines are determined by the consuming service.

Source: [`ForceToolAgentUpdateAllRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/update/ForceToolAgentUpdateAllRequest.java)

## Request Shape Comparison

```mermaid
classDiagram
    class ForceClientUpdateRequest {
        +List~String~ machineId
    }
    class ForceToolAgentUpdateRequest {
        +List~String~ machineIds
        +String toolAgentId
    }
    class ForceToolAgentUpdateAllRequest {
        +String toolAgentId
    }
```

The models intentionally share the `toolAgentId` concept only in the two tool-agent request types. Client updates are machine-oriented, while tool-agent updates can be either explicitly scoped to machines or broad enough for the consuming service to resolve all applicable targets.

## Data Flow

A typical conceptual flow is:

1. An API client submits a request payload.
2. The API layer binds the payload to the appropriate DTO.
3. The consuming service reads the identifiers from the DTO.
4. Application logic validates authorization, identifier format, target existence, and any ownership relationship.
5. The update operation is dispatched to the relevant client or tool-agent workflow.
6. The operation result is returned through the API layer.

```mermaid
sequenceDiagram
    participant Caller as "API Client"
    participant Api as "API Service"
    participant Dto as "Update Request DTO"
    participant Service as "Update Consumer"
    participant Agent as "Client or Tool Agent"

    Caller->>Api: Submit update request
    Api->>Dto: Bind request fields
    Api->>Service: Pass identifiers from DTO
    Service->>Service: Validate scope and authorization
    Service->>Agent: Dispatch update operation
    Agent-->>Service: Return operation result
    Service-->>Api: Return application result
    Api-->>Caller: Return API response
```

This sequence describes the DTO's boundary role, not a concrete endpoint contract. The provided DTO definitions do not declare routes, validation annotations, response types, or dispatch behavior.

## Validation and Error Handling

No validation annotations or custom methods are declared in the three source files. In particular, the DTO definitions do not specify:

- Whether `machineId`, `machineIds`, or `toolAgentId` is required.
- Whether collections may be empty or contain duplicate values.
- Whether an identifier must match a particular format.
- Whether a tool agent must be associated with every requested machine.
- Which exception or API error should be returned for invalid input.

These concerns should be handled by the layer that owns the relevant business rule. Keeping them outside the DTOs allows the same transport shapes to be reused by different API flows, but it also means consumers must not treat successful deserialization as successful validation.

## Serialization and Compatibility Considerations

The DTOs expose their fields through Lombok-generated accessors and mutators. When changing these classes, maintainers should consider both Java callers and serialized API payloads.

- Preserve existing property names unless a coordinated API change is intended.
- Treat `machineId` and `machineIds` as distinct public properties; changing either name can break clients or binding configuration.
- Additive fields may still affect generated schemas, clients, and validation behavior.
- Changing a field from a scalar to a collection, or changing collection semantics, is a contract change.
- Keep identifier fields as strings unless the wider API contract has a deliberate migration plan.

## Component Responsibilities

| Component | Responsibility | Deliberately not responsible for |
| --- | --- | --- |
| `ForceClientUpdateRequest` | Carries machine identifiers for a client update | Selecting machines, validating access, dispatching updates |
| `ForceToolAgentUpdateRequest` | Carries a tool-agent identifier and explicit machine identifiers | Resolving agent ownership, validating machines, dispatching updates |
| `ForceToolAgentUpdateAllRequest` | Carries a tool-agent identifier for a broad update request | Defining “all,” resolving targets, validating access, dispatching updates |

## Maintenance Guidance

When extending Api Dto Update:

1. Confirm whether the new request is machine-scoped, tool-agent-scoped, or both.
2. Choose field names that match the existing public payload conventions.
3. Add validation where the owning API or service layer can apply the correct business context.
4. Check consumers before renaming or removing a field because these DTOs are part of the published `openframe-api-service-core` library surface.
5. Update API schema or client documentation in the owning service when the serialized request shape changes.

## Summary

Api Dto Update is a compact transport layer for forced update operations. Its three Lombok-backed Java DTOs distinguish machine-targeted client updates, explicitly scoped tool-agent updates, and broad tool-agent updates. The classes intentionally contain no business logic, so validation, authorization, target resolution, and dispatch remain responsibilities of the surrounding API and service architecture.
