# Api Relay

## Purpose

The Api Relay module provides the GraphQL Relay integration used by the API service core. It connects Relay node identifiers to domain objects, resolves the concrete GraphQL type behind the `AssignableTarget` interface, and centralizes the mapping between assignment-domain enums and Relay node types.

The module is intentionally small, but it sits at a high-value boundary between three layers:

- **GraphQL transport:** DGS type resolution and Relay node loading.
- **API services:** domain-specific lookup services and repositories.
- **Domain models:** machines, organizations, tickets, knowledge-base items, tools, users, invitations, audit events, and RMM resources.

## Architecture Overview

```mermaid
flowchart LR
    GraphQL["GraphQL Request"] --> Relay["Relay Node Identifier"]
    Relay --> Loader["ApiNodeLoaderConfiguration"]
    Loader --> Services["API Services and Repositories"]
    Services --> Domain["Domain Objects and API DTOs"]
    Domain --> Node["Resolved GraphQL Node"]
    GraphQL --> TargetResolver["AssignableTarget Type Resolver"]
    TargetResolver --> TargetTypes["Organization, Machine, Ticket, KnowledgeBaseItem"]
    Assignment["Assignment Item or Target Enum"] --> NodeTypeMap["AssignmentNodeTypes"]
    NodeTypeMap --> Relay
```

`ApiNodeLoaderConfiguration` registers the node loaders consumed by the shared GraphQL Relay infrastructure. `AssignableTargetTypeResolver` handles polymorphic assignment targets after an object has been loaded. `AssignmentNodeTypes` handles the inverse concern for assignment identifiers: it chooses the Relay node type used when encoding item and target IDs.

## Component Responsibilities

### Api Node Loader Configuration

`ApiNodeLoaderConfiguration` is a Spring `@Configuration` class that exposes `NodeLoader` beans. Each loader associates a `NodeType`, a Java result type, and a lookup function. The lookup function delegates persistence and business rules to an existing API service rather than querying storage directly in the relay layer.

The configuration registers loaders for the following node families:

| Relay node type | Result type | Lookup provider | Lookup behavior |
|---|---|---|---|
| `MACHINE` | `Machine` | `DeviceService` | Finds a machine by machine ID. |
| `ORGANIZATION` | `Organization` | `OrganizationService` | Finds an organization by organization ID. |
| `INTEGRATED_TOOL` | `IntegratedTool` | `ToolService` | Finds an integrated tool by ID. |
| `TAG` | `Tag` | `TagService` | Finds a tag by ID. |
| `MACHINE_TAG` | `MachineTag` | `TagService` | Requests the supplied ID as a one-item list and returns the first match. |
| `TOOL_CONNECTION` | `ToolConnection` | `ToolConnectionService` | Finds a tool connection by ID. |
| `INSTALLED_AGENT` | `InstalledAgent` | `InstalledAgentService` | Retrieves an installed agent by ID. |
| `SCRIPT` | `ScriptResponse` | `ScriptService` | Finds an RMM script by ID. |
| `SCRIPT_EXECUTION` | `ScriptExecutionResponse` | `ScriptExecutionService` | Finds a script execution by ID. |
| `SCRIPT_SCHEDULE` | `ScriptScheduleResponse` | `ScheduleScriptService` | Finds a scheduled script by ID. |
| `SCHEDULE_RUN` | `ScheduleRunResponse` | `ScheduleRunService` | Finds a schedule run by ID. |
| `TENANT` | `Tenant` | Optional `TenantRepository` | Looks up the tenant only when the repository is available. |
| `SOFTWARE_BUNDLE` | `SoftwareBundleResponse` | Optional `SoftwareBundleService` | Looks up a bundle only when the service is available. |
| `TICKET` | `Ticket` | Optional `TicketService` plus `AuthPrincipal` | Performs a principal-aware ticket lookup. |
| `AUDIT_EVENT` | `AuditEventSummary` | Optional `AuditEventQueryService` | Loads the summary representation of an audit event. |
| `AUDIT_EVENT_DETAILS` | `AuditEventDetails` | Optional `AuditEventQueryService` | Loads the detailed representation of an audit event. |
| `USER` | `UserResponse` | `UserService` | Requests the supplied ID as a one-item list and returns the first user. |
| `INVITATION` | `InvitationResponse` | `InvitationService` | Finds an open invitation. |

The standard loaders use `LookupNodeLoader.byRawId`, meaning the Relay layer receives a raw identifier and delegates resolution to the supplied function. Tickets use `LookupNodeLoader.byPrincipalAndRawId`, allowing authorization or tenant visibility rules to be applied using the authenticated principal.

### Optional Service Handling

Tenant, software-bundle, ticket, and audit-event loaders receive Spring `ObjectProvider` instances. This allows deployments that do not install the corresponding repository or service bean to remain valid. In those deployments, the lookup returns an empty `Optional` rather than failing during application startup.

This behavior is distinct from a failed lookup: a configured service can still return no result for an unknown or inaccessible identifier, while an unavailable optional dependency means that the node type is not backed by that deployment.

### Assignable Target Type Resolver

`AssignableTargetTypeResolver` is a DGS component registered for the GraphQL `AssignableTarget` type. Its `resolveAssignableTarget` method uses runtime Java type checks to select the GraphQL concrete type:

| Java runtime type | GraphQL type |
|---|---|
| `Organization` | `Organization` |
| `Machine` | `Machine` |
| `Ticket` | `Ticket` |
| `KnowledgeBaseItem` | `KnowledgeBaseItem` |

If a new implementation reaches the resolver without a corresponding branch, it throws `IllegalArgumentException`. This fail-fast behavior prevents silently returning an incorrect GraphQL type and makes schema/model drift visible during execution.

### Assignment Node Types

`AssignmentNodeTypes` is a stateless utility that maps assignment model enums to Relay `NodeType` values. It maintains two immutable maps:

- **Item mapping:** identifies the Relay type used by an assignment's item ID.
- **Target mapping:** identifies the Relay type used by an assignment's target ID.

The mappings are:

| Assignment enum | Relay node type |
|---|---|
| `AssignmentItemType.TICKET` | `NodeType.TICKET` |
| `AssignmentItemType.KNOWLEDGE_ARTICLE` | `NodeType.KNOWLEDGE_BASE_ITEM` |
| `AssignmentItemType.INSIGHT` | `NodeType.INSIGHT` |
| `AssignmentItemType.INSIGHT_GROUP` | `NodeType.INSIGHT_GROUP` |
| `AssignmentTargetType.ORGANIZATION` | `NodeType.ORGANIZATION` |
| `AssignmentTargetType.DEVICE` | `NodeType.MACHINE` |
| `AssignmentTargetType.TICKET` | `NodeType.TICKET` |
| `AssignmentTargetType.KNOWLEDGE_ARTICLE` | `NodeType.KNOWLEDGE_BASE_ITEM` |

The maps are built with `EnumMap` and exposed through `Collections.unmodifiableMap`. This makes the supported mapping explicit and prevents accidental mutation after class initialization. A missing enum entry produces a `null` result from `forItem` or `forTarget`, so callers should validate mappings when introducing new assignment types.

## Request And Resolution Flow

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant Relay as "Relay Infrastructure"
    participant Loader as "Node Loader"
    participant Service as "API Service"
    participant Resolver as "AssignableTarget Resolver"

    Client->>Relay: Request node by encoded ID
    Relay->>Relay: Decode node type and raw ID
    Relay->>Loader: Select registered NodeLoader
    Loader->>Service: Look up raw ID
    Service-->>Loader: Optional domain object or DTO
    Loader-->>Relay: Resolved node
    Relay->>Resolver: Resolve interface type when target is polymorphic
    Resolver-->>Relay: Concrete GraphQL type
    Relay-->>Client: GraphQL response
```

For an assignment identifier, the type selection happens before loading: the assignment enum is passed to `AssignmentNodeTypes`, its `NodeType` participates in Relay ID encoding, and the matching loader is selected when the ID is later requested.

## Data And Dependency Boundaries

The relay layer does not own persistence. Its dependencies are injected through Spring and include API services such as `DeviceService`, `UserService`, `TagService`, `ScriptService`, and `AuditEventQueryService`, plus the optional `TenantRepository`, `TicketService`, and `SoftwareBundleService` integrations.

This keeps responsibilities separated:

1. Relay infrastructure decodes identifiers and dispatches to a node loader.
2. `ApiNodeLoaderConfiguration` chooses the node type and lookup adapter.
3. An API service or repository applies domain lookup and access rules.
4. The resulting domain object or API DTO is returned to GraphQL.
5. DGS resolves polymorphic interfaces using the runtime object type.

```mermaid
flowchart TD
    Identifier["Encoded Relay ID"] --> Decode["Decode Node Type and Raw ID"]
    Decode --> Select["Select NodeLoader"]
    Select --> Lookup["Delegate to Service or Repository"]
    Lookup --> Found{{"Object Found?"}}
    Found -->|"Yes"| Result["Return Domain Object or DTO"]
    Found -->|"No"| Empty["Return Empty Optional"]
    Result --> Poly{{"AssignableTarget?"}}
    Poly -->|"Yes"| Concrete["Resolve Concrete GraphQL Type"]
    Poly -->|"No"| Response["Build GraphQL Response"]
    Concrete --> Response
    Empty --> Response
```

## Deployment Behavior

The module is part of the `openframe-api-service-core` Maven artifact. Its Spring configuration is activated when component scanning includes `com.openframe.api.relay`, and its DGS resolver is discovered through the `@DgsComponent` annotation.

Deployments can differ in the set of available beans. The optional providers in `ApiNodeLoaderConfiguration` are specifically designed for that situation. The module therefore supports a common Relay schema surface while allowing tenant, ticket, software-bundle, and audit-event capabilities to be supplied only by deployments that include their backing services.

## Extension Guidelines

When adding a new Relay-backed domain object:

1. Add or reuse a `NodeType` value in the shared GraphQL Relay model.
2. Register a `NodeLoader` bean in `ApiNodeLoaderConfiguration`.
3. Delegate lookup to the appropriate API service or repository.
4. Use `ObjectProvider` when the backing integration is deployment-specific.
5. Add an `AssignableTargetTypeResolver` branch if the object implements `AssignableTarget`.
6. Add an `AssignmentNodeTypes` mapping if the object can be an assignment item or target.
7. Preserve `Optional`-based not-found behavior and principal-aware lookup where access rules require it.

A new assignment enum without a corresponding node-type mapping is an integration gap: Relay IDs may be absent or undecodable even if the underlying object and service are available.

## Operational Considerations

- **Unknown Relay IDs:** Lookup functions return empty results when the delegated service cannot resolve an identifier.
- **Unavailable optional integrations:** Optional service or repository beans produce empty results instead of preventing startup.
- **Ticket access:** Ticket resolution receives `AuthPrincipal`, so callers should not replace it with an unauthenticated raw-ID lookup.
- **Unsupported polymorphic types:** The type resolver throws an `IllegalArgumentException`, which should be treated as a schema and model compatibility defect.
- **Incomplete assignment mappings:** `forItem` and `forTarget` return `null` for unmapped enum values; mapping completeness should be checked when assignment enums evolve.
- **Invitation visibility:** The invitation loader intentionally resolves open invitations only. Accepted and revoked invitations are not exposed as Relay nodes by this configuration.

## Source Components

The module is implemented by the following classes under `openframe-api-service-core/src/main/java/com/openframe/api/relay`:

- `ApiNodeLoaderConfiguration`
- `AssignableTargetTypeResolver`
- `AssignmentNodeTypes`
