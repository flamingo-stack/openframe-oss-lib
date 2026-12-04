# Api Relay

The Api Relay module provides the GraphQL Relay integration points for the API service. It connects Relay node identifiers to domain objects, resolves the GraphQL `AssignableTarget` union, and centralizes the mapping between assignment-domain enums and Relay node types.

The module is small, but it sits at an important boundary: GraphQL clients use stable node types and encoded identifiers, while application services and repositories use domain-specific identifiers and authorization-aware lookup methods.

## Responsibilities

The Api Relay module has three responsibilities:

- Register `NodeLoader` beans for API entities that can be addressed through Relay node identifiers.
- Resolve the concrete GraphQL type behind the `AssignableTarget` interface or union.
- Translate assignment item and target categories into the corresponding `NodeType` values used when Relay identifiers are created or decoded.

## Architecture Overview

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Relay["Relay Node Identifier"]
    Relay --> Loaders["ApiNodeLoaderConfiguration"]
    Loaders --> Services["API Services and Repositories"]
    Services --> Domain["Domain Objects and API Responses"]
    Domain --> TargetResolver["AssignableTargetTypeResolver"]
    TargetResolver --> GraphQL["Concrete GraphQL Type"]
    Assignment["Assignment Item or Target"] --> TypeMap["AssignmentNodeTypes"]
    TypeMap --> Relay
```

`ApiNodeLoaderConfiguration` owns identifier-based lookup. `AssignableTargetTypeResolver` owns runtime type resolution for assignable targets. `AssignmentNodeTypes` owns static assignment-to-node-type translation. These concerns are complementary and intentionally separated.

## Component Summary

| Component | Role |
| --- | --- |
| `ApiNodeLoaderConfiguration` | Declares Spring `NodeLoader` beans and adapts API services, repositories, and principal-aware services to Relay lookups. |
| `AssignableTargetTypeResolver` | Converts supported Java domain object types into GraphQL `AssignableTarget` concrete type names. |
| `AssignmentNodeTypes` | Provides immutable mappings from assignment item and target enums to `NodeType` values. |

## Node Loading

### Loader Registration

`ApiNodeLoaderConfiguration` is a Spring `@Configuration` class. Each `NodeLoader` bean associates a Relay `NodeType`, a Java return type, and a lookup function. The lookup function is generally built with `LookupNodeLoader.byRawId`, which means the encoded Relay identifier is ultimately resolved to a raw identifier before the supplied service method runs.

The module registers loaders for the following node categories:

| Node Type | Returned Object | Lookup Source | Lookup Notes |
| --- | --- | --- | --- |
| `MACHINE` | `Machine` | `DeviceService` | Uses `findByMachineId`. |
| `ORGANIZATION` | `Organization` | `OrganizationService` | Uses `getOrganizationByOrganizationId`. |
| `INTEGRATED_TOOL` | `IntegratedTool` | `ToolService` | Uses `findById`. |
| `TAG` | `Tag` | `TagService` | Uses `findById`. |
| `MACHINE_TAG` | `MachineTag` | `TagService` | Queries by a singleton list of raw IDs and returns the first result. |
| `TOOL_CONNECTION` | `ToolConnection` | `ToolConnectionService` | Uses `findById`. |
| `INSTALLED_AGENT` | `InstalledAgent` | `InstalledAgentService` | Uses `getInstalledAgent`. |
| `SCRIPT` | `ScriptResponse` | `ScriptService` | Uses `findById`. |
| `SCRIPT_EXECUTION` | `ScriptExecutionResponse` | `ScriptExecutionService` | Uses `findById`. |
| `SCRIPT_SCHEDULE` | `ScriptScheduleResponse` | `ScheduleScriptService` | Uses `findById`. |
| `SCHEDULE_RUN` | `ScheduleRunResponse` | `ScheduleRunService` | Uses `findById`. |
| `TENANT` | `Tenant` | `TenantRepository` | Uses an optional repository and returns empty when the repository is unavailable. |
| `SOFTWARE_BUNDLE` | `SoftwareBundleResponse` | `SoftwareBundleService` | Uses an optional service and returns empty when the service is unavailable. |
| `TICKET` | `Ticket` | `TicketService` | Uses the authenticated `AuthPrincipal` together with the raw ID. |
| `USER` | `UserResponse` | `UserService` | Queries by a singleton list of raw IDs and returns the first result. |
| `INVITATION` | `InvitationResponse` | `InvitationService` | Uses `findOpenInvitation`, so only open invitations are addressable as nodes. |

### Lookup Semantics

Most loaders delegate directly to a service method and preserve the service's `Optional` result. This keeps lookup rules, persistence access, and domain-specific validation outside the Relay configuration.

Three lookup patterns deserve special attention:

1. **Batch-shaped service APIs:** Machine tags and users are looked up through methods that accept a list of IDs. The loader wraps the raw ID in a singleton list and returns the first result.
2. **Optional deployment features:** Tenant and software-bundle loaders receive Spring `ObjectProvider` instances. If the relevant repository or service is not registered in a deployment, the loader returns an empty result instead of failing application startup.
3. **Authorization-aware tickets:** The ticket loader uses `LookupNodeLoader.byPrincipalAndRawId`. The current `AuthPrincipal` is passed to `TicketService`, allowing ticket visibility and access checks to remain in the service layer.

### Loader Resolution Flow

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant Node as "Relay Node Resolver"
    participant Loader as "NodeLoader"
    participant Service as "API Service or Repository"
    participant Result as "Domain Object"

    Client->>Node: Request node by encoded identifier
    Node->>Loader: Decode type and raw identifier
    Loader->>Service: Execute type-specific lookup
    Service-->>Loader: Optional domain object or empty result
    Loader-->>Node: Resolved node or unresolved node
    Node-->>Client: GraphQL node response
```

## Assignable Target Resolution

`AssignableTargetTypeResolver` is registered as a DGS component and declares a resolver for the GraphQL `AssignableTarget` type. It uses Java runtime type checks to select the GraphQL concrete type:

| Java Type | GraphQL Type |
| --- | --- |
| `Organization` | `Organization` |
| `Machine` | `Machine` |
| `Ticket` | `Ticket` |
| `KnowledgeBaseItem` | `KnowledgeBaseItem` |

The resolver checks types in a deterministic order and returns the GraphQL type name expected by the schema. If an unsupported object reaches the resolver, it throws `IllegalArgumentException` with the runtime class name. This fail-fast behavior prevents an object from being exposed with an ambiguous or invalid GraphQL type.

```mermaid
flowchart TD
    Input["Assignable Target Object"] --> CheckOrg{{"Organization?"}}
    CheckOrg -->|"yes"| Org["Organization"]
    CheckOrg -->|"no"| CheckMachine{{"Machine?"}}
    CheckMachine -->|"yes"| Machine["Machine"]
    CheckMachine -->|"no"| CheckTicket{{"Ticket?"}}
    CheckTicket -->|"yes"| Ticket["Ticket"]
    CheckTicket -->|"no"| CheckKnowledge{{"KnowledgeBaseItem?"}}
    CheckKnowledge -->|"yes"| Knowledge["KnowledgeBaseItem"]
    CheckKnowledge -->|"no"| Error["IllegalArgumentException"]
```

The resolver does not perform data access. It assumes that the object has already been loaded by the relevant API or assignment workflow.

## Assignment Node Type Mapping

`AssignmentNodeTypes` translates assignment categories into Relay node types. It uses `EnumMap` internally and exposes immutable maps through `Collections.unmodifiableMap`.

### Item Mapping

| `AssignmentItemType` | `NodeType` |
| --- | --- |
| `TICKET` | `TICKET` |
| `KNOWLEDGE_ARTICLE` | `KNOWLEDGE_BASE_ITEM` |
| `INSIGHT` | `INSIGHT` |

### Target Mapping

| `AssignmentTargetType` | `NodeType` |
| --- | --- |
| `ORGANIZATION` | `ORGANIZATION` |
| `DEVICE` | `MACHINE` |
| `TICKET` | `TICKET` |
| `KNOWLEDGE_ARTICLE` | `KNOWLEDGE_BASE_ITEM` |

The public methods `forItem` and `forTarget` return the mapped `NodeType`. Because the implementation uses map lookup, an enum value without a configured mapping produces `null`. Callers should therefore treat the mapping as a supported-type registry and validate the result when handling assignment categories that may evolve independently of this module.

```mermaid
flowchart LR
    Item["Assignment Item Type"] --> ItemMap["AssignmentNodeTypes.forItem"]
    Target["Assignment Target Type"] --> TargetMap["AssignmentNodeTypes.forTarget"]
    ItemMap --> ItemNode["Relay Item NodeType"]
    TargetMap --> TargetNode["Relay Target NodeType"]
    ItemNode --> Identifier["Relay Identifier Encoding"]
    TargetNode --> Identifier
```

## Integration Boundaries

### Spring and DGS

- Spring discovers `ApiNodeLoaderConfiguration` and registers each `NodeLoader` bean.
- DGS discovers `AssignableTargetTypeResolver` through `@DgsComponent`.
- Relay node infrastructure consumes the `NodeLoader` beans and uses their `NodeType` registrations to resolve global node requests.

### API Services

The module depends on API services for lookup behavior rather than accessing most persistence implementations directly. This keeps authorization, filtering, response conversion, and service-specific not-found behavior in their existing layers.

### Data and Security

The loaders reference data documents such as `Machine`, `Organization`, `Tenant`, `Ticket`, and `ToolConnection`. The ticket path additionally depends on `AuthPrincipal`, making it the explicit security-sensitive lookup in this module. Optional providers allow deployments with different feature sets to share the same Relay configuration.

## Error and Absence Behavior

- A service returning no object results in an unresolved Relay node rather than a fabricated object.
- Missing optional tenant or software-bundle infrastructure is represented as an empty lookup result.
- A ticket lookup receives the authenticated principal and should not bypass service-level authorization.
- An unsupported `AssignableTarget` runtime type throws `IllegalArgumentException`.
- An unmapped assignment enum returns `null` from the corresponding mapping method.

## Extension Guidance

When adding a new Relay-addressable entity:

1. Add or reuse an appropriate `NodeType`.
2. Add a `NodeLoader` bean in `ApiNodeLoaderConfiguration`.
3. Delegate lookup to the owning service or repository rather than duplicating persistence logic.
4. Use an `ObjectProvider` when the entity is intentionally deployment-specific.
5. Add a concrete-type branch to `AssignableTargetTypeResolver` only when the entity participates in `AssignableTarget`.
6. Add an assignment mapping to `AssignmentNodeTypes` when the entity can be an assignment item or target.
7. Confirm that the GraphQL schema and the service response type use the same concrete type name.

## Source Components

The implementation is contained in the following files:

- `openframe-api-service-core/src/main/java/com/openframe/api/relay/ApiNodeLoaderConfiguration.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/relay/AssignableTargetTypeResolver.java`
- `openframe-api-service-core/src/main/java/com/openframe/api/relay/AssignmentNodeTypes.java`
