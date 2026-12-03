# Api Dto Force Request

The Api Dto Force Request module defines the Java request payloads used to initiate forceful client and tool-agent operations. Its six data-transfer objects carry either a set of target machine identifiers, a tool-agent identifier, or both. The classes are intentionally small and contain no execution logic, validation, persistence behavior, or transport-specific annotations.

The module is part of the `openframe-api-service-core` artifact, in the `com.openframe.api.dto.force.request` package. The artifact is published as `com.openframe.oss:openframe-api-service-core` at version `7.3.41` in this repository's current ecosystem metadata.

## Module Scope

Api Dto Force Request provides input models for operations that need to be explicitly forced:

- Force client feature-flag application for selected machines.
- Force client uninstall for selected machines.
- Force client update for selected machines.
- Force installation of a tool agent across the operation's applicable targets.
- Force tool reinstallation on selected machines.
- Force tool update on selected machines.

The module does not decide which machines are eligible, execute an operation, publish an event, or report an operation result. Those responsibilities belong to the consuming API and service layers.

## Package Architecture

```mermaid
flowchart TD
    Caller["API Consumer"] --> Controller["API Controller or Data Fetcher"]
    Controller --> Request["Api Dto Force Request"]
    Request --> Service["Force Operation Service"]
    Service --> Delivery["Client or Tool Delivery Workflow"]
    Delivery --> Target["Machine or Tool Agent"]
```

Each request class is a boundary object between an API entry point and downstream application services. The request objects describe intent and target scope; they do not contain the workflow that fulfills that intent.

## Component Inventory

| Component | Target Fields | Intended Operation |
|---|---|---|
| `ForceClientFeatureFlagsRequest` | `machineIds` | Force client feature flags for selected machines. |
| `ForceClientUninstallRequest` | `machineIds` | Force client uninstallation for selected machines. |
| `ForceClientUpdateRequest` | `machineIds` | Force a client update for selected machines. |
| `ForceToolInstallationAllRequest` | `toolAgentId` | Request installation of a tool agent for the operation's full applicable target set. |
| `ForceToolReinstallationRequest` | `machineIds`, `toolAgentId` | Force reinstallation of one tool agent on selected machines. |
| `ForceToolUpdateRequest` | `machineIds`, `toolAgentId` | Force an update of one tool agent on selected machines. |

## Data Model

### Machine-Targeted Requests

`ForceClientFeatureFlagsRequest`, `ForceClientUninstallRequest`, and `ForceClientUpdateRequest` each expose the same field:

| Field | Java Type | Meaning |
|---|---|---|
| `machineIds` | `List<String>` | Identifiers of machines to which the requested client operation applies. |

The repeated shape is deliberate: the operation differs by request type while the target scope remains a collection of machine identifiers.

### Tool-Targeted Requests

Tool operations identify the tool agent separately from the machine scope:

| Field | Java Type | Present In | Meaning |
|---|---|---|---|
| `toolAgentId` | `String` | All tool request classes | Identifies the tool agent involved in the requested operation. |
| `machineIds` | `List<String>` | Reinstallation and update requests | Identifies the machines receiving the tool operation. |

`ForceToolInstallationAllRequest` contains only `toolAgentId`. The class therefore leaves target selection to the downstream operation represented by the “all” request; the DTO itself does not encode a machine list.

## Class Details

### ForceClientFeatureFlagsRequest

Source: [`ForceClientFeatureFlagsRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientFeatureFlagsRequest.java)

This request carries `machineIds` for a client feature-flag operation. It is structurally equivalent to the other client-targeted requests but has a distinct type so consumers can map the payload to the appropriate operation.

### ForceClientUninstallRequest

Source: [`ForceClientUninstallRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientUninstallRequest.java)

This request carries `machineIds` for a forced client uninstall operation. No uninstall behavior is implemented in the DTO.

### ForceClientUpdateRequest

Source: [`ForceClientUpdateRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceClientUpdateRequest.java)

This request carries `machineIds` for a forced client update operation.

### ForceToolInstallationAllRequest

Source: [`ForceToolInstallationAllRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolInstallationAllRequest.java)

This request carries only `toolAgentId`. Its name distinguishes an all-target installation flow from the machine-scoped reinstallation and update flows. The actual meaning of “all,” including tenant, policy, or eligibility boundaries, must be enforced by the consuming service.

### ForceToolReinstallationRequest

Source: [`ForceToolReinstallationRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolReinstallationRequest.java)

This request combines a target list (`machineIds`) with the tool identity (`toolAgentId`). It supports a tool reinstallation directed at specific machines.

### ForceToolUpdateRequest

Source: [`ForceToolUpdateRequest.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/request/ForceToolUpdateRequest.java)

This request combines `machineIds` and `toolAgentId` for a machine-scoped tool update. The source package is `com.openframe.api.dto.force.request`.

## Common Implementation Pattern

All six classes use Lombok's `@Data` annotation:

```java
@Data
public class ForceToolUpdateRequest {

    private List<String> machineIds;
    private String toolAgentId;
}
```

This keeps the DTO declarations focused on their payload fields. Lombok supplies the standard data-object methods, including accessors, mutators, equality, hash-code, and string representation. The classes do not declare explicit validation annotations or constructors.

Because the fields are ordinary mutable properties and there are no `final` or `@NonNull` fields, callers should not infer required-field enforcement from the DTO definitions. Validation, authorization, normalization, duplicate handling, empty-list behavior, and machine or tool existence checks must be performed by the consuming API or service layer.

## Request Processing Flow

```mermaid
sequenceDiagram
    participant Caller as API Consumer
    participant Boundary as API Boundary
    participant Dto as Request DTO
    participant Service as Force Operation Service
    participant Delivery as Delivery Workflow

    Caller->>Boundary: Submit force-operation payload
    Boundary->>Dto: Bind machineIds and or toolAgentId
    Boundary->>Service: Pass typed request
    Service->>Service: Validate authorization and target scope
    Service->>Delivery: Start client or tool operation
    Delivery-->>Service: Report operation outcome
    Service-->>Boundary: Return API result
    Boundary-->>Caller: Return response
```

The DTO binding step is the only behavior directly represented by this module. The remaining steps are architectural context and require the corresponding controller, service, delivery, and response components.

## Component Relationships

```mermaid
flowchart LR
    ClientOps["Client Force Requests"] --> ClientTargets["machineIds"]
    ToolAll["Force Tool Installation All"] --> ToolId["toolAgentId"]
    ToolScoped["Tool Reinstallation and Update"] --> ToolTargets["machineIds"]
    ToolScoped --> ToolId
    ClientTargets --> ForceService["Force Operation Service"]
    ToolTargets --> ForceService
    ToolId --> ForceService
    ForceService --> Execution["Client or Tool Execution"]
```

The model has two targeting patterns:

1. Client operations identify machines only.
2. Tool operations identify a tool agent and, except for the all-target installation request, a machine set.

## Serialization And API Considerations

The source code does not specify a serialization format or endpoint mapping. Framework configuration and the consuming API layer determine whether these classes are exposed through JSON, GraphQL input binding, or another transport.

When these objects are used as request payloads, consumers should document and enforce:

- Whether `machineIds` is required, optional, or allowed to be empty.
- Whether identifiers must be unique and whether ordering matters.
- Whether `toolAgentId` must identify an installed, active, or tenant-visible tool.
- The authorization required to force an operation.
- Whether the operation is synchronous, queued, or eventually consistent.
- How partial failures are represented for multiple machines.

None of these policies is encoded in the six DTO classes.

## Error And Validation Boundaries

The request models accept raw `String` identifiers and `List<String>` collections. They do not validate null values, blank identifiers, malformed identifiers, duplicate entries, or incompatible combinations. A robust consumer should validate before execution:

```text
1. Authenticate the caller and authorize the force operation.
2. Validate the request shape and required identifiers.
3. Resolve machines and the tool agent within the caller's tenant scope.
4. Reject unauthorized, missing, or ineligible targets.
5. Submit the operation to the appropriate delivery workflow.
6. Report aggregate and per-target outcomes according to the API contract.
```

## Maintenance Guidance

When adding or changing a request type:

- Preserve the distinction between client operations and tool-agent operations.
- Use a dedicated request class when the operation has a distinct semantic meaning, even if its fields match another request.
- Keep execution logic out of the DTO package.
- Add validation at the API or service boundary rather than relying on Lombok-generated methods.
- Check downstream consumers before renaming public fields or classes because the library is consumed by other OpenFrame repositories.

The module currently publishes as part of `com.openframe.oss:openframe-api-service-core`; changes to these public classes can therefore affect binary consumers and serialized request contracts.
