# Api Dto Force Response

The Api Dto Force Response module defines the response model returned by the force-tool-agent update flow. It wraps the results for one or more machines in an `items` collection, with each result identifying the target machine, the tool agent, and the resulting force-update status.

The module contains one response DTO, `ForceToolAgentUpdateResponse`, and its item type, `ForceToolAgentUpdateResponseItem`. It belongs to the API service DTO layer and is paired conceptually with the force-operation request models documented in [Api Dto Force Request](api_dto_force_request.md).

## Purpose And Responsibilities

The Api Dto Force Response module provides a stable data shape for reporting the outcome of tool-agent update requests.

Its responsibilities are deliberately narrow:

- Group zero or more update results in `ForceToolAgentUpdateResponse.items`.
- Associate each result with a machine identifier.
- Associate each result with a tool-agent identifier.
- Carry the operation result through the `ForceAgentStatus` enum.
- Provide JavaBean-style accessors through Lombok's `@Data` annotation.

The DTO does not perform update operations, persist results, validate identifiers, or decide status values. Those concerns remain in the service and processing layers that construct the response.

## Module Position

The module is a child of the API DTO area within the API service core. The surrounding DTO modules define request and response contracts for other API capabilities, while this module specializes in force-update results.

```mermaid
flowchart TD
    RequestModel["Force Request Models"] --> Operation["Force Tool Agent Update Operation"]
    Operation --> Item["Force Tool Agent Update Response Item"]
    Item --> Response["Force Tool Agent Update Response"]
    Response --> Api["API Response Boundary"]
```

The request side is represented by the neighboring [Api Dto Force Request](api_dto_force_request.md) module. The response side is represented here as a collection because a single force-update operation can produce a result for multiple target machines or agents.

## Class Structure

`ForceToolAgentUpdateResponse` is the aggregate response object. Its only declared property is a list of `ForceToolAgentUpdateResponseItem` values.

`ForceToolAgentUpdateResponseItem` is the per-target result object. The available fields are:

| Field | Type | Role |
| --- | --- | --- |
| `items` | `List<ForceToolAgentUpdateResponseItem>` | Collection of per-target update results on the response wrapper. |
| `machineId` | `String` | Identifier of the machine associated with the result. |
| `toolAgentId` | `String` | Identifier of the tool agent associated with the result. |
| `status` | `ForceAgentStatus` | Status reported for the force-update operation. |

The item type is used by the response class but is not declared in the supplied source file. The available component definition confirms that it contains `machineId`, `toolAgentId`, and `status`.

```mermaid
classDiagram
    class ForceToolAgentUpdateResponse {
        -List~ForceToolAgentUpdateResponseItem~ items
        +getItems() List~ForceToolAgentUpdateResponseItem~
        +setItems(List~ForceToolAgentUpdateResponseItem~ items) void
    }

    class ForceToolAgentUpdateResponseItem {
        -String machineId
        -String toolAgentId
        -ForceAgentStatus status
    }

    class ForceAgentStatus {
        <<enumeration>>
    }

    ForceToolAgentUpdateResponse "1" o-- "0..*" ForceToolAgentUpdateResponseItem : contains
    ForceToolAgentUpdateResponseItem --> ForceAgentStatus : reports
```

## `ForceToolAgentUpdateResponse`

The response wrapper is defined in the `com.openframe.api.dto.force.response` package:

```java
package com.openframe.api.dto.force.response;

import lombok.Data;

import java.util.List;

@Data
public class ForceToolAgentUpdateResponse {

    private List<ForceToolAgentUpdateResponseItem> items;

}
```

### `items`

`items` holds the per-target results. Because it is a `List`, the response preserves the order supplied by the code that constructs it. The DTO itself does not impose a size restriction or a non-null constraint, and the supplied source contains no validation annotation.

The Lombok `@Data` annotation generates the standard data-object methods, including an accessor and mutator for `items`, along with `equals`, `hashCode`, and `toString` implementations.

## `ForceToolAgentUpdateResponseItem`

The item model represents one update result:

```java
public class ForceToolAgentUpdateResponseItem {

    private String machineId;
    private String toolAgentId;
    private ForceAgentStatus status;

}
```

The item identifies both sides of the result relationship: the machine and the tool agent. `status` communicates the operation outcome using the domain-specific `ForceAgentStatus` type rather than an unstructured string.

The item definition also uses Lombok's `@Data` annotation in the supplied component definition, so callers can use generated JavaBean accessors and value-style methods consistently with the wrapper.

## Data Flow

The response is assembled after the force-update operation has evaluated its targets. Each target produces an item, and the items are then placed into the response wrapper before the API boundary serializes or returns the model.

```mermaid
flowchart LR
    Targets["Selected Machines And Agents"] --> Execute["Execute Force Update"]
    Execute --> Identify["Identify Machine And Tool Agent"]
    Identify --> Status["Determine Force Agent Status"]
    Status --> BuildItem["Build Response Item"]
    BuildItem --> Collect["Collect Items"]
    Collect --> BuildResponse["Build Response Wrapper"]
    BuildResponse --> Return["Return API Response"]
```

This module only models the final two stages: collecting `ForceToolAgentUpdateResponseItem` values and exposing them through `ForceToolAgentUpdateResponse`.

## Component Interaction

The response types participate in a simple producer-consumer relationship:

1. A force-update service or processor performs the operation and determines a result for each target.
2. The producer creates a `ForceToolAgentUpdateResponseItem` with the target identifiers and `ForceAgentStatus`.
3. The producer adds the item to the response's `items` list.
4. The API layer returns the completed `ForceToolAgentUpdateResponse`.
5. A client reads each item to correlate status with a machine and tool agent.

```mermaid
sequenceDiagram
    participant Processor as Force Update Processor
    participant Item as Response Item
    participant Response as Response Wrapper
    participant Client as API Client
    Processor->>Item: Create machine and agent result
    Item-->>Processor: Provide identifiers and status
    Processor->>Response: Add item to items
    Response-->>Client: Return aggregated response
    Client->>Client: Correlate status with target identifiers
```

The sequence describes the DTO's intended boundary role. The supplied DTO source does not contain the processor, controller, serialization configuration, or client implementation.

## Construction And Usage

A producer can construct the response with the generated setter and populate it with item values. The exact construction mechanism is not prescribed by the DTO.

```java
ForceToolAgentUpdateResponse response = new ForceToolAgentUpdateResponse();
response.setItems(List.of(resultItem));
```

An item can similarly be populated through generated setters:

```java
ForceToolAgentUpdateResponseItem resultItem = new ForceToolAgentUpdateResponseItem();
resultItem.setMachineId(machineId);
resultItem.setToolAgentId(toolAgentId);
resultItem.setStatus(status);
```

These examples show the Lombok-generated API. They do not prescribe a particular controller, serializer, or service implementation.

## Process States And Result Semantics

`ForceAgentStatus` is the source of truth for the status vocabulary. This module carries that value but does not define the enum constants or transition rules. Consumers should therefore treat `status` as a typed domain result and avoid reproducing an assumed list of string values.

```mermaid
stateDiagram-v2
    [*] --> Targeted
    Targeted --> Reported
    Reported --> [*]
```

The state diagram represents the DTO lifecycle rather than the internal status enum: a target is selected, an item is produced, and the result is reported. The actual operational transitions are owned by the force-update processing code.

## Nullability And Validation

The supplied class declarations do not include bean-validation annotations or constructor checks.

Consequently:

- `items` is not explicitly required by the DTO declaration.
- The list may be empty unless an upstream layer applies a requirement.
- The DTO does not verify that `machineId` or `toolAgentId` is non-empty.
- The DTO does not verify that `status` is present.
- Any null handling, validation, or error mapping must be implemented by the producer or API boundary.

These observations describe the model code only; runtime serialization or framework-level validation may add behavior elsewhere.

## Dependencies

The module has a small direct dependency surface:

- Java `java.util.List` supplies the response collection.
- Lombok `lombok.Data` generates boilerplate methods for the DTO classes.
- `ForceToolAgentUpdateResponseItem` supplies the element type for `items`.
- `ForceAgentStatus` supplies the typed result status for each item.

No persistence, messaging, networking, or update execution dependency is declared in the response wrapper.

## Extension Guidance

When extending this module:

- Add fields only when the API contract requires new response data.
- Preserve `machineId`, `toolAgentId`, and `status` semantics so clients can continue correlating results.
- Prefer domain types such as `ForceAgentStatus` over free-form status strings.
- Consider compatibility for clients that deserialize the response, especially when changing field names or nesting.
- Add validation or documentation at the API boundary if a field becomes mandatory; the DTO currently does not enforce required values.
- Keep execution logic out of these DTOs so the response layer remains a transport model.

## Source Location

The primary response class is located at [`ForceToolAgentUpdateResponse.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dto/force/response/ForceToolAgentUpdateResponse.java) in the `openframe-api-service-core` module. The response item and status types are in the same force-response domain package.
