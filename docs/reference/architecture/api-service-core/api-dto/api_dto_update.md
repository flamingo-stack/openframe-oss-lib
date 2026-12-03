# Api Dto Update

The Api Dto Update module defines the request payloads used to initiate software and agent update operations in the OpenFrame API service. It is a deliberately small data-transfer layer: the module carries machine identifiers and tool-agent identifiers from an API boundary to the application services that perform the update workflow.

The module contains three Lombok-backed Java DTOs in the `com.openframe.api.dto.update` package:

- `ForceClientUpdateRequest` targets one or more client machines.
- `ForceToolAgentUpdateRequest` targets selected machines for a particular tool agent.
- `ForceToolAgentUpdateAllRequest` targets a tool agent without carrying a machine list, allowing the caller to request an update across the applicable fleet.

The DTOs do not validate, authorize, schedule, or execute an update. Those responsibilities remain with the API controllers, service layer, and downstream delivery or agent-integration components.

## Module Position

Api Dto Update is a child of the API DTO area in the API Service Core module. It is consumed at the API boundary and supplies typed request data to update-related operations. The module is published as part of the `com.openframe.oss:openframe-api-service-core` Maven artifact, version `7.3.41` in the repository ecosystem snapshot.

```mermaid
flowchart TD
    Caller["API Client"] --> Controller["API Controller"]
    Controller --> UpdateDto["Api Dto Update"]
    UpdateDto --> UpdateService["Update Application Service"]
    UpdateService --> Delivery["Agent or Machine Delivery"]
    Delivery --> Target["Client Machine or Tool Agent"]
```

The DTO package is adjacent to other API input and output areas, including device, force-request, and RMM operating-system-update DTOs. Api Dto Update should remain focused on its three update request shapes rather than duplicating those neighboring contracts.

## Architecture Overview

The module follows a boundary-model pattern:

1. An API adapter receives an update request.
2. The framework binds the request fields to one of the DTO classes.
3. The application layer reads the generated getters and may use the generated setters during binding or transformation.
4. Application logic resolves authorization, target scope, update availability, and delivery behavior.
5. A downstream update mechanism acts on the selected machines or tool agent.

```mermaid
flowchart LR
    subgraph InputBoundary["Input Boundary"]
        Client["Client Request"]
        Binding["Request Binding"]
    end
    subgraph DtoLayer["Api Dto Update"]
        ClientUpdate["ForceClientUpdateRequest"]
        AgentUpdate["ForceToolAgentUpdateRequest"]
        AgentUpdateAll["ForceToolAgentUpdateAllRequest"]
    end
    subgraph ApplicationLayer["Application Layer"]
        Scope["Scope Resolution"]
        Policy["Authorization and Policy"]
        Dispatch["Update Dispatch"]
    end
    Client --> Binding
    Binding --> ClientUpdate
    Binding --> AgentUpdate
    Binding --> AgentUpdateAll
    ClientUpdate --> Scope
    AgentUpdate --> Scope
    AgentUpdateAll --> Scope
    Scope --> Policy
    Policy --> Dispatch
```

## Data Model

### Force Client Update Request

Source: [`ForceClientUpdateRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/update/ForceClientUpdateRequest.java)

`ForceClientUpdateRequest` contains one field:

| Field | Java Type | Meaning |
|---|---|---|
| `machineId` | `List<String>` | Identifiers of the client machines that should receive a forced client update. |

Although the field name is singular, its type is a list. Consumers should therefore treat the field as a collection and should not infer that only one machine can be targeted.

The source uses Lombok `@Data`, which generates getters, setters, `equals`, `hashCode`, `toString`, and required object methods for the class. The class does not declare constructors, validation annotations, nullability constraints, or identifier-format checks.

### Force Tool Agent Update Request

Source: [`ForceToolAgentUpdateRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/update/ForceToolAgentUpdateRequest.java)

`ForceToolAgentUpdateRequest` combines a tool-agent identifier with an explicit machine scope:

| Field | Java Type | Meaning |
|---|---|---|
| `machineIds` | `List<String>` | Identifiers of the machines on which the tool agent should be updated. |
| `toolAgentId` | `String` | Identifier of the tool agent to update. |

This shape is appropriate when the caller knows both the agent to update and the exact machines that should be included. The DTO itself does not guarantee that the list is non-empty, that identifiers are unique, or that the tool agent belongs to every requested machine. Those checks must occur after binding.

### Force Tool Agent Update All Request

Source: [`ForceToolAgentUpdateAllRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/update/ForceToolAgentUpdateAllRequest.java)

`ForceToolAgentUpdateAllRequest` contains one field:

| Field | Java Type | Meaning |
|---|---|---|
| `toolAgentId` | `String` | Identifier of the tool agent whose applicable installation scope should be considered for update. |

The absence of a machine collection distinguishes this request from `ForceToolAgentUpdateRequest`. The application layer is responsible for deriving the complete target set and applying tenant, authorization, availability, and eligibility rules.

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
    ForceClientUpdateRequest ..> Machine : targets one or more
    ForceToolAgentUpdateRequest ..> Machine : targets explicitly
    ForceToolAgentUpdateRequest ..> ToolAgent : identifies
    ForceToolAgentUpdateAllRequest ..> ToolAgent : identifies
    class Machine {
        <<external domain entity>>
    }
    class ToolAgent {
        <<external domain entity>>
    }
```

The three request types express different targeting semantics rather than an inheritance hierarchy:

- **Machine update:** machine collection only.
- **Scoped tool-agent update:** machine collection plus tool-agent identifier.
- **Fleet-wide tool-agent update:** tool-agent identifier only, with scope resolution deferred to application logic.

## Request Processing Flow

```mermaid
sequenceDiagram
    participant Caller as API Client
    participant Api as API Controller
    participant Dto as Api Dto Update
    participant Service as Update Service
    participant Resolver as Target Resolver
    participant Delivery as Delivery Layer
    Caller->>Api: Submit update request
    Api->>Dto: Bind request fields
    Dto-->>Api: Typed DTO instance
    Api->>Service: Pass validated request
    Service->>Resolver: Resolve target scope and policy
    Resolver-->>Service: Eligible targets
    Service->>Delivery: Dispatch update operation
    Delivery-->>Service: Delivery result
    Service-->>Api: Operation response
    Api-->>Caller: API response
```

The DTO binding step is passive. A successfully constructed DTO means only that the request can be represented by the class. It does not mean that the referenced machines or tool agent exist, that the caller has permission to update them, or that an update was dispatched.

## Target Selection Semantics

The application layer should interpret the request classes as follows:

| Request | Initial Scope | Expected Resolution Responsibility |
|---|---|---|
| `ForceClientUpdateRequest` | The machines in `machineId` | Validate machine identifiers and resolve each machine to an eligible client update target. |
| `ForceToolAgentUpdateRequest` | The machines in `machineIds` for `toolAgentId` | Validate the agent-machine relationship and determine which explicit targets can receive the update. |
| `ForceToolAgentUpdateAllRequest` | All applicable installations of `toolAgentId` | Derive the fleet scope, then apply tenant, permission, compatibility, and availability rules. |

A caller should select the narrowest request shape that matches its intent. The explicit machine-list request makes scope visible and reviewable, while the all-targets request delegates scope discovery to the service layer.

## Validation And Error Handling

No validation annotations or error-handling logic are declared in the three DTO classes. Validation therefore belongs to the API and application layers. A complete update workflow should consider at least the following conditions:

- Missing or empty machine collections.
- A null or blank `toolAgentId`.
- Duplicate machine identifiers.
- Unknown machines or unknown tool agents.
- Machines outside the caller's tenant or authorization scope.
- A tool agent that is not installed on one or more requested machines.
- Unsupported platform, version, or agent state.
- A fleet-wide request that expands to no eligible targets.
- Partial delivery failures after target resolution.

The DTO module should not silently normalize these cases because doing so would hide the distinction between malformed input, unauthorized scope, and a valid request with no eligible targets.

## Serialization And Framework Behavior

The classes are ordinary Java beans with private fields and Lombok `@Data`:

- Frameworks can populate fields through generated setters.
- Application code can read values through generated getters.
- Generated `toString` output may include request identifiers, so logging policy should be reviewed before logging complete DTO instances.
- The DTOs contain only strings and lists of strings, so serialization is structurally simple.
- No custom JSON names, aliases, formats, or deserializers are defined in this module.

Because the field names are part of the request contract, changing `machineId` to `machineIds`, or changing any other field name, can affect API clients and request binders even if the Java type remains unchanged.

## Integration Boundaries

Api Dto Update sits between transport-facing API code and update execution code. Its direct responsibility ends after the request has been represented as a typed object.

```mermaid
flowchart TD
    Transport["HTTP or GraphQL Transport"] --> Binding["DTO Binding"]
    Binding --> ClientShape["ForceClientUpdateRequest"]
    Binding --> AgentShape["ForceToolAgentUpdateRequest"]
    Binding --> AllShape["ForceToolAgentUpdateAllRequest"]
    ClientShape --> Validation["Input and Scope Validation"]
    AgentShape --> Validation
    AllShape --> Validation
    Validation --> UpdateLogic["Update Orchestration"]
    UpdateLogic --> AgentChannel["Agent Update Channel"]
    UpdateLogic --> MachineChannel["Machine Delivery Channel"]
    UpdateLogic --> Result["Operation Result"]
```

The module does not own transport routes, persistence repositories, update binaries, message topics, or delivery retries. Those concerns should be documented with the components that implement them. This separation keeps the DTOs reusable across supported API adapters while preserving a single request vocabulary.

## Compatibility Considerations

The following changes require particular care:

- **Renaming a field:** breaks serialized request names and generated accessor calls.
- **Changing a list to a scalar:** narrows targeting behavior and can break existing clients.
- **Changing a scalar to a list:** changes the wire shape and requires explicit migration behavior.
- **Adding validation annotations:** may turn previously accepted requests into rejected requests.
- **Changing all-target semantics:** can expand the operational blast radius of a request without changing its shape.
- **Reusing a DTO for a new operation:** risks coupling unrelated authorization or targeting rules.

The published API Service Core artifact is consumed by downstream OpenFrame services, so public DTO changes should be treated as cross-module contract changes. In particular, preserve the distinction between `machineId` and `machineIds` unless a coordinated compatibility migration is planned.

## Testing Guidance

Tests around this module should verify both Java-level shape and API-level behavior:

1. Deserialize a client update request containing multiple machine identifiers.
2. Deserialize a scoped tool-agent update containing `machineIds` and `toolAgentId`.
3. Deserialize an all-targets request containing only `toolAgentId`.
4. Confirm generated getters and setters expose the exact field names.
5. Confirm validation rejects missing or unusable identifiers at the appropriate application boundary.
6. Confirm fleet-wide requests resolve scope through service logic rather than through DTO construction.
7. Confirm sensitive identifiers are not unnecessarily emitted in logs or error messages.

## Summary

Api Dto Update provides three narrowly scoped request models for forced client and tool-agent updates. `ForceClientUpdateRequest` identifies machines for a client update, `ForceToolAgentUpdateRequest` identifies both a tool agent and explicit machines, and `ForceToolAgentUpdateAllRequest` identifies a tool agent while leaving fleet scope to the application layer. Lombok supplies the bean behavior, while validation, authorization, target resolution, dispatch, and error handling remain outside the DTO module.
