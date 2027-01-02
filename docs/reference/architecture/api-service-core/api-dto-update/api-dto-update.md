# Api Dto Update

## Overview

The Api Dto Update module defines request data-transfer objects for update operations initiated through the OpenFrame API. It packages the identifiers needed to force updates for client machines and tool agents while keeping transport concerns separate from controllers, services, and update execution logic.

The module contains three Lombok-backed Java request classes in the `com.openframe.api.dto.update` package:

- `ForceClientUpdateRequest` targets one or more client machines.
- `ForceToolAgentUpdateAllRequest` targets a single tool agent update operation.
- `ForceToolAgentUpdateRequest` targets a tool agent on one or more machines.

These classes are data carriers only. They do not perform authorization, validate identifier values, resolve machines, select an update version, or dispatch an update command. Those responsibilities remain with the API layer and the services that consume the request objects.

## Module Scope

Api Dto Update is a boundary module within the API service. Its public contract is the shape of the request payloads accepted by update-related API operations.

```mermaid
flowchart LR
    Client["API Client"] --> Transport["API Transport Layer"]
    Transport --> Requests["Api Dto Update Requests"]
    Requests --> Controller["Update Controller or Resolver"]
    Controller --> Service["Update Service"]
    Service --> Execution["Agent or Machine Update Execution"]
```

The module is intentionally narrow:

- **Input modeling:** Represents machine and tool-agent identifiers.
- **Transport binding:** Provides JavaBean-style properties for request deserialization and serialization frameworks.
- **Contract reuse:** Gives API handlers a stable, typed boundary instead of passing unstructured maps.
- **No workflow behavior:** Leaves update orchestration, access checks, persistence, and delivery to downstream components.

## Request Types

### Force Client Update Request

`ForceClientUpdateRequest` represents a request to force an update for a collection of client machines.

| Property | Type | Meaning |
| --- | --- | --- |
| `machineId` | `List<String>` | Identifiers of machines whose client software should receive the forced update. |

The property name is singular even though its type is a list. Consumers should use the exact serialized field name expected by the API contract: `machineId`.

The class is annotated with Lombok `@Data`, which supplies generated getters, setters, equality, hash-code, and string-representation methods. There are no explicit nullability or collection-size annotations in the class.

### Force Tool Agent Update All Request

`ForceToolAgentUpdateAllRequest` represents a tool-agent update request identified by one tool-agent identifier.

| Property | Type | Meaning |
| --- | --- | --- |
| `toolAgentId` | `String` | Identifier of the tool agent to update. |

Despite the class name containing `All`, the DTO itself carries only a single `toolAgentId`. Any interpretation of “all” targets, scope expansion, or bulk behavior is implemented by the downstream handler rather than by this request object.

### Force Tool Agent Update Request

`ForceToolAgentUpdateRequest` represents a tool-agent update request scoped to one or more machines.

| Property | Type | Meaning |
| --- | --- | --- |
| `machineIds` | `List<String>` | Identifiers of machines associated with the requested update. |
| `toolAgentId` | `String` | Identifier of the tool agent to update. |

This request combines the target tool agent with an explicit machine scope. The plural `machineIds` field differs from the singular `machineId` field in `ForceClientUpdateRequest`; handlers and clients must preserve these names when mapping payloads.

## Request Selection

The three request types express two related update dimensions: the software target and the machine scope.

```mermaid
flowchart TD
    Start["Update Request"] --> Target{{"Which update target?"}}
    Target -->|"Client software"| ClientRequest["ForceClientUpdateRequest"]
    Target -->|"Tool agent"| AgentScope{{"What scope is supplied?"}}
    AgentScope -->|"Tool agent identifier"| AgentAllRequest["ForceToolAgentUpdateAllRequest"]
    AgentScope -->|"Tool agent and machines"| AgentRequest["ForceToolAgentUpdateRequest"]
    ClientRequest --> MachineList["machineId list"]
    AgentAllRequest --> ToolId["toolAgentId"]
    AgentRequest --> Combined["machineIds list plus toolAgentId"]
```

## Data Flow

A typical request lifecycle is as follows:

1. An API client sends an update request containing identifiers.
2. The API transport layer binds the payload to the matching request class.
3. A controller or resolver receives the typed DTO.
4. The application layer validates access, verifies that the identifiers are usable, and determines the update scope.
5. An update service dispatches the resulting operation to the appropriate agent or machine workflow.
6. The operation outcome is returned through the API layer.

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant API as "API Boundary"
    participant DTO as "Update Request DTO"
    participant Handler as "Update Handler"
    participant Executor as "Update Executor"

    Client->>API: Send update payload
    API->>DTO: Bind payload to request type
    API->>Handler: Pass typed request
    Handler->>Handler: Check access and resolve scope
    Handler->>Executor: Dispatch update operation
    Executor-->>Handler: Return operation result
    Handler-->>API: Return API response
    API-->>Client: Return update outcome
```

## Serialization and Binding Considerations

The DTOs use private fields and Lombok-generated accessors. Framework binding therefore depends on the generated JavaBean-style methods rather than on public fields.

Important contract details include:

- `ForceClientUpdateRequest` uses `machineId`, not `machineIds`.
- `ForceToolAgentUpdateRequest` uses `machineIds` and `toolAgentId`.
- `ForceToolAgentUpdateAllRequest` uses only `toolAgentId`.
- Identifier values are represented as strings, so format and existence checks are outside this module.
- The list fields do not declare default values, immutability, null handling, or size constraints.
- The classes expose mutable properties through generated setters, which is appropriate for deserialization but means consumers should avoid treating instances as immutable value objects.

## Validation and Security Boundaries

No validation or security logic is defined in Api Dto Update. A consuming API operation should determine how to handle the following conditions:

- A missing request body.
- A null identifier or identifier collection.
- An empty collection.
- Duplicate machine identifiers.
- An unknown machine or tool-agent identifier.
- A caller that lacks permission to update the requested targets.
- A request that mixes targets across an unauthorized tenant or organization scope.

The DTOs should therefore be viewed as syntactic input models, not as evidence that an update is valid or authorized. Authorization and tenant scoping must occur before update execution.

## Component Relationships

The relationships between the classes are structural rather than inheritance-based. Each class is independent and selected according to the update operation’s payload shape.

```mermaid
classDiagram
    class ForceClientUpdateRequest {
        +List~String~ machineId
    }
    class ForceToolAgentUpdateAllRequest {
        +String toolAgentId
    }
    class ForceToolAgentUpdateRequest {
        +List~String~ machineIds
        +String toolAgentId
    }
    class UpdateHandler {
        +handleClientUpdate()
        +handleToolAgentUpdate()
    }
    UpdateHandler ..> ForceClientUpdateRequest : consumes
    UpdateHandler ..> ForceToolAgentUpdateAllRequest : consumes
    UpdateHandler ..> ForceToolAgentUpdateRequest : consumes
```

## Compatibility Guidance

Because these classes define request payload shapes, changes can affect API clients and handlers even when the Java implementation remains simple.

When changing a field:

1. Confirm the API operation that binds the DTO.
2. Check all callers for the exact serialized field name.
3. Preserve compatibility when possible by adding fields rather than renaming existing ones.
4. Move normalization, deduplication, and identifier validation into the consuming application layer unless the API contract explicitly requires DTO-level validation.
5. Consider whether a field is part of a published API schema before removing it.

The distinction between `machineId` and `machineIds` is especially important. They represent similar concepts but are different contract fields and should not be normalized implicitly without checking their consumers.

## Summary

Api Dto Update provides three focused request models for forced client and tool-agent updates. `ForceClientUpdateRequest` carries machine targets, `ForceToolAgentUpdateAllRequest` carries a tool-agent target, and `ForceToolAgentUpdateRequest` combines a tool-agent target with machine targets. Lombok supplies the data-access methods, while validation, authorization, target resolution, and update execution remain outside the module.