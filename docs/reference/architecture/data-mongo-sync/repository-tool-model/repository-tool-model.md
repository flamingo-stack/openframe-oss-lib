# Repository Tool Model

The Repository Tool Model module defines the read-only projection used to expose the machine and agent-tool identifiers associated with an integrated tool connection. It contains one Java interface, `ToolConnectionAgentIdView`, in the `com.openframe.data.repository.tool.model` package.

The interface is intentionally small: it describes the result shape that repository or query code can return without coupling callers to a complete persistence entity. The module belongs to the MongoDB synchronous data-access area and complements the broader tool repository implementation.

## Purpose And Scope

The Repository Tool Model module provides a stable projection contract for two identifiers:

- `machineId`: identifies the managed machine associated with the connection.
- `agentToolId`: identifies the tool connection or agent-side tool record associated with that machine.

The module does not define storage operations, query methods, validation, mutation behavior, or service orchestration. Those responsibilities remain outside the projection interface, primarily in the tool repository and the services that consume repository results.

## Module Position

The Repository Tool Model module is a child of the synchronous MongoDB data-access module. Its single type sits beside the tool repository implementation and is therefore a boundary model between persistence queries and higher-level application code.

```mermaid
flowchart TD
    MongoDataAccess["Synchronous MongoDB Data Access"] --> ToolRepository["Tool Repository"]
    ToolRepository --> ToolModel["Repository Tool Model"]
    ToolModel --> ApplicationCaller["Application Caller"]
    ToolModel -->|"machineId and agentToolId"| ApplicationCaller
```

The diagram describes the architectural role rather than a concrete call graph. The supplied component is a projection interface, so it contributes the result contract rather than an executable repository flow.

## Core Component

### Tool Connection Agent ID View

`ToolConnectionAgentIdView` is a public Java interface with two accessor methods:

```java
package com.openframe.data.repository.tool.model;

public interface ToolConnectionAgentIdView {

    String getMachineId();

    String getAgentToolId();
}
```

The interface has no fields, constructors, default methods, annotations, or implementation logic. Its accessor naming follows JavaBean-style property conventions, allowing persistence or projection infrastructure to map result properties to the two methods.

### Contract Summary

| Method | Return Type | Meaning |
| --- | --- | --- |
| `getMachineId()` | `String` | Returns the identifier of the machine related to the tool connection. |
| `getAgentToolId()` | `String` | Returns the identifier of the agent tool related to the connection. |

The supplied source does not document nullability, identifier format, uniqueness, or lifecycle guarantees. Consumers should therefore rely only on the declared `String` return type and the semantic names of the accessors.

## Architecture And Responsibilities

The module has a projection-oriented architecture:

1. A persistence query or repository operation selects the required tool-connection identifier fields.
2. A projection implementation supplied by the persistence layer or repository infrastructure represents the result as `ToolConnectionAgentIdView`.
3. A caller reads the machine and agent-tool identifiers through the interface methods.
4. Any subsequent lookup, mapping, authorization, or business decision occurs outside this module.

```mermaid
flowchart LR
    Query["Tool Connection Query"] --> Projection["ToolConnectionAgentIdView"]
    Projection --> MachineId["getMachineId()"]
    Projection --> AgentToolId["getAgentToolId()"]
    MachineId --> Consumer["Repository Consumer"]
    AgentToolId --> Consumer
```

This design limits the data crossing the repository boundary to the identifiers needed by the caller. It avoids requiring callers to depend on an entire integrated-tool document when only relationship keys are needed.

## Data Flow

The expected data flow is a narrow read path:

```mermaid
sequenceDiagram
    participant Caller as Application Caller
    participant Repository as Tool Repository
    participant Persistence as Mongo Persistence
    Caller->>Repository: Request tool connection identifiers
    Repository->>Persistence: Execute projection query
    Persistence-->>Repository: Return machine and agent tool fields
    Repository-->>Caller: Expose ToolConnectionAgentIdView
    Caller->>Caller: Read getMachineId() and getAgentToolId()
```

The interface itself does not execute the query or transform values. It defines the shape of the result returned after those operations have been performed by surrounding infrastructure.

## Component Interaction

The component interaction is limited to an interface contract:

```mermaid
classDiagram
    class ToolConnectionAgentIdView {
        <<interface>>
        +String getMachineId()
        +String getAgentToolId()
    }
    class ToolRepository {
        Repository query boundary
    }
    class RepositoryConsumer {
        Uses identifier projection
    }
    ToolRepository ..> ToolConnectionAgentIdView : returns
    RepositoryConsumer ..> ToolConnectionAgentIdView : reads
```

`ToolConnectionAgentIdView` does not depend on a concrete repository class in the supplied source. The relationships shown are architectural dependencies inferred from the interface's package and name, not additional declarations in the file.

## Process Flow

A typical consumer process can be represented as follows:

```mermaid
flowchart TD
    Start["Start Identifier Lookup"] --> Execute["Execute Tool Repository Query"]
    Execute --> Result["Receive Projection Result"]
    Result --> ReadMachine["Read Machine Identifier"]
    ReadMachine --> ReadAgentTool["Read Agent Tool Identifier"]
    ReadAgentTool --> Continue["Continue With Caller Workflow"]
```

No branching, error handling, retries, or mutation states are defined by this module. Those behaviors must be documented and implemented by the repository or service that invokes the projection.

## Dependency Boundaries

### Internal Boundary

The interface is located in the tool repository model namespace and is conceptually adjacent to the tool repository implementation. It provides a type-safe boundary between a query result and its caller.

### External Dependencies

The supplied source imports no external classes and has no declared library dependency beyond the Java language type `String`. Persistence integration, if present, is supplied by the repository infrastructure rather than by this interface.

### Runtime Assembly

At runtime, the interface can be implemented by a projection object created by repository infrastructure or by an application-specific adapter. The source does not provide a concrete implementation, so the exact instantiation strategy is intentionally left unspecified.

## Usage Guidance

Use `ToolConnectionAgentIdView` when a caller needs only the machine-to-agent-tool identifier pair. This keeps the result contract small and reduces coupling to persistence entities.

Avoid expanding this interface with unrelated tool metadata unless the same identifier projection contract genuinely requires it. Additional fields would increase the data boundary and may force repository queries or consumers to change together.

When adding consumers, treat both accessor names as part of the public contract:

- Call `getMachineId()` for the machine identifier.
- Call `getAgentToolId()` for the agent-tool identifier.
- Do not assume either value is numeric; both are declared as `String`.
- Do not infer nullability or formatting rules from this interface alone.

## Testing Considerations

The interface contains no executable logic that requires unit testing in isolation. Tests for the surrounding repository should verify that:

- The query or repository operation produces the expected machine identifier.
- The query or repository operation produces the expected agent-tool identifier.
- Projection mapping uses the property names represented by `machineId` and `agentToolId`.
- Consumers handle the returned identifiers according to their own domain requirements.

Any tests for missing values, malformed identifiers, or authorization behavior belong to the repository or service layer that defines those policies.

## Change Impact

Changes to this interface can affect repository projections and every consumer compiled against the tool model package. In particular:

- Renaming either accessor can break projection mapping and callers.
- Changing a return type can require repository and consumer changes.
- Adding a method may make existing implementations incompatible unless they are updated.
- Removing a method eliminates part of the identifier contract and may break consumers.

Because the module is a public library component, review interface changes as cross-module API changes rather than as local implementation details.

## Source Reference

The implementation contract is defined in [`ToolConnectionAgentIdView.java`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/main/java/com/openframe/data/repository/tool/model/ToolConnectionAgentIdView.java).
