# Api Dto Force Request

## Overview

The Api Dto Force Request module defines the request payloads used to initiate forced client and tool-agent operations. It belongs to the API service core DTO layer and provides small, serialization-friendly Java objects for identifying the target machines, the target tool agent, or both.

The module contains six Lombok-backed request classes:

- `ForceClientFeatureFlagsRequest` targets one or more machines for a client feature-flag operation.
- `ForceClientUninstallRequest` targets one or more machines for client uninstallation.
- `ForceClientUpdateRequest` targets one or more machines for a client update.
- `ForceToolInstallationAllRequest` identifies a tool agent for an installation-all operation.
- `ForceToolReinstallationRequest` identifies both machines and a tool agent for tool reinstallation.
- `ForceToolUpdateRequest` identifies both machines and a tool agent for a tool update.

The classes are located in the Java package `com.openframe.api.dto.force.request` and are part of the `openframe-api-service-core` artifact.

## Module Responsibilities

Api Dto Force Request is deliberately limited to transport modeling. The classes do not contain business logic, persistence behavior, authorization checks, validation annotations, or operation dispatch. Their responsibilities are to:

1. Define the fields expected by force-operation callers.
2. Provide mutable JavaBean-style accessors and mutators through Lombok.
3. Represent machine and tool-agent identifiers in request payloads.
4. Give controllers or other API entry points distinct types for different force-operation workflows.

Validation, authorization, target resolution, command creation, and execution remain responsibilities of the API and service layers that consume these DTOs.

## Architecture Overview

Api Dto Force Request sits between an external API caller and the force-operation orchestration code. The DTO classes carry identifiers into the application boundary; downstream components decide whether the request is valid and how the requested operation is executed.

```mermaid
flowchart LR
    Caller["API Caller"] --> Boundary["API Boundary"]
    Boundary --> Requests["Api Dto Force Request"]
    Requests --> Validation["Validation and Authorization"]
    Validation --> Orchestration["Force Operation Orchestration"]
    Orchestration --> Target["Machines or Tool Agents"]
```

The module is organized around two target-selection patterns:

```mermaid
flowchart TD
    ClientRequests["Client Force Requests"] --> MachineIds["machineIds: List of String"]
    ToolAllRequest["Tool Installation All Request"] --> ToolAgentId["toolAgentId: String"]
    ToolTargetedRequests["Targeted Tool Requests"] --> MachineIds
    ToolTargetedRequests --> ToolAgentId
```

## Request Model Summary

| Request type | Machine targets | Tool-agent target | Intended operation |
| --- | --- | --- | --- |
| `ForceClientFeatureFlagsRequest` | `List<String> machineIds` | Not present | Force a client feature-flag operation for selected machines |
| `ForceClientUninstallRequest` | `List<String> machineIds` | Not present | Force client uninstallation for selected machines |
| `ForceClientUpdateRequest` | `List<String> machineIds` | Not present | Force a client update for selected machines |
| `ForceToolInstallationAllRequest` | Not present | `String toolAgentId` | Request installation across the scope associated with a tool agent |
| `ForceToolReinstallationRequest` | `List<String> machineIds` | `String toolAgentId` | Reinstall a tool for selected machines |
| `ForceToolUpdateRequest` | `List<String> machineIds` | `String toolAgentId` | Update a tool for selected machines |

The exact interpretation of an empty or missing identifier collection is determined by the consuming API operation. The DTOs themselves do not impose non-null, non-empty, uniqueness, or format constraints.

## Data Contract

### Machine-Targeted Requests

`ForceClientFeatureFlagsRequest`, `ForceClientUninstallRequest`, and `ForceClientUpdateRequest` each expose one property:

- `machineIds`: a list of machine identifier strings.

These classes have the same shape because each operation acts on a selected set of machines. Separate types preserve operation intent at the API boundary even though their field structures are identical.

### Tool-Agent-Scoped Installation Request

`ForceToolInstallationAllRequest` exposes:

- `toolAgentId`: the identifier of the tool agent whose installation operation should be initiated.

This request has no machine list. The consuming operation is expected to derive its effective target scope from the tool agent and the surrounding application context.

### Targeted Tool Requests

`ForceToolReinstallationRequest` and `ForceToolUpdateRequest` expose:

- `machineIds`: the selected machine identifiers.
- `toolAgentId`: the tool-agent identifier associated with the requested tool operation.

The combination allows downstream logic to identify both the machines and the tool-agent context needed to perform a targeted reinstallation or update.

## Serialization and Lombok Behavior

Every class is annotated with Lombok `@Data`. At compile time, this generates the standard data-object methods expected by Java frameworks and callers, including:

- Getters for each field.
- Setters for each field.
- `toString()`.
- `equals(Object)` and `hashCode()`.
- Constructor behavior compatible with the classes' current field declarations, which have no final or `@NonNull` fields and therefore retain an implicit no-argument constructor.

The fields are ordinary Java fields with no explicit JSON, GraphQL, validation, or schema annotations in the module source. The active API framework configuration therefore determines how these JavaBean properties are bound to incoming requests.

## Operation Flow

A typical request flow uses one of the DTOs as an input boundary object. The DTO does not execute the operation itself.

```mermaid
sequenceDiagram
    participant Caller as "API Caller"
    participant Boundary as "API Boundary"
    participant DTO as "Force Request DTO"
    participant Service as "Force Operation Service"
    participant Target as "Target System"

    Caller->>Boundary: Submit force-operation payload
    Boundary->>DTO: Bind machineIds or toolAgentId
    Boundary->>Service: Pass populated request object
    Service->>Service: Validate scope and permissions
    Service->>Target: Dispatch requested operation
    Target-->>Service: Return operation result
    Service-->>Boundary: Return outcome
    Boundary-->>Caller: Return API response
```

## Component Details

### Force Client Feature Flags Request

`ForceClientFeatureFlagsRequest` models a feature-flag force operation for selected machines. Its only field is `machineIds`, represented as `List<String>`.

Source: [ForceClientFeatureFlagsRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientFeatureFlagsRequest.java)

### Force Client Uninstall Request

`ForceClientUninstallRequest` models a client-uninstall request for selected machines. Its only field is `machineIds`, represented as `List<String>`.

Source: [ForceClientUninstallRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientUninstallRequest.java)

### Force Client Update Request

`ForceClientUpdateRequest` models a client-update request for selected machines. Its only field is `machineIds`, represented as `List<String>`.

Source: [ForceClientUpdateRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientUpdateRequest.java)

### Force Tool Installation All Request

`ForceToolInstallationAllRequest` models an installation-all request using a single `toolAgentId`. It does not expose machine-level targeting.

Source: [ForceToolInstallationAllRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolInstallationAllRequest.java)

### Force Tool Reinstallation Request

`ForceToolReinstallationRequest` models a targeted tool reinstallation. It combines `machineIds` with `toolAgentId` so a consumer can identify both the machine scope and the tool context.

Source: [ForceToolReinstallationRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolReinstallationRequest.java)

### Force Tool Update Request

`ForceToolUpdateRequest` models a targeted tool update. It combines `machineIds` with `toolAgentId` using the same targeting shape as the reinstallation request.

Source: [ForceToolUpdateRequest.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolUpdateRequest.java)

## Design Characteristics

### Explicit Operation Types

Although three client request classes and two targeted tool request classes share field shapes, each operation has a dedicated Java type. This keeps operation intent explicit for controller signatures, generated API metadata, and service dispatch code.

### Identifier-Only Payloads

The request classes carry identifiers rather than full machine or tool-agent entities. This keeps the transport contract small and avoids coupling request binding to persistence models.

### No Embedded Business Rules

The module does not decide whether an identifier exists, whether a caller can act on it, or whether an operation is safe to repeat. Those checks must be performed by the consuming application services.

### Mutable Binding Model

The Lombok-generated setters support common request-binding mechanisms that instantiate a DTO and populate its properties after deserialization. Callers should treat the resulting object as an input command rather than as an immutable value object.

## Integration Considerations

Consumers of Api Dto Force Request should apply the following safeguards at the API or service boundary:

- Reject missing or empty machine lists when an operation requires explicit machine targeting.
- Validate the format and ownership of every machine identifier.
- Validate that `toolAgentId` exists and is usable for the requested operation.
- Enforce tenant, organization, and caller authorization before dispatch.
- Define behavior for duplicate machine identifiers.
- Avoid logging identifiers or request payloads in contexts where they may disclose sensitive operational scope.
- Return operation-specific results through the corresponding response or API contract rather than treating the request DTO as an outcome model.

## Relationship to the Wider API Service Core

Api Dto Force Request is one DTO group within `openframe-api-service-core`. It provides input models for force operations while neighboring API layers provide the boundary, authorization, service, and persistence integrations. The module tree also contains a separate force-response DTO group, but this module should remain focused on request inputs and should not duplicate response semantics.

## Maintenance Notes

When changing one of these classes, consider the compatibility impact on:

1. API request binding and generated schemas.
2. Controllers or data fetchers that accept the request type.
3. Service implementations that read its fields.
4. Clients that construct the serialized payload.
5. Downstream consumers of the published `com.openframe.oss:openframe-api-service-core` artifact.

Adding a field changes the request contract. Renaming a field can break serialized clients and framework binding. Reusing a request class for a different operation can obscure authorization and dispatch intent, so a new operation should generally receive a dedicated request type.
