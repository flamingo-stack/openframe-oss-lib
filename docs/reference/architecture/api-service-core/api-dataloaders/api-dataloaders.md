# Api Dataloaders

The Api Dataloaders module contains the GraphQL DGS DataLoader implementations used by the OpenFrame API service. It batches related-object and aggregate lookups so GraphQL field resolvers can request data for many parent objects without issuing one repository or service call per row.

The module is part of `openframe-api-service-core` and exposes loaders through `@DgsDataLoader`. Each loader is registered under a stable name and delegates domain behavior to a repository or service. The loaders preserve the ordering of requested keys, return null for unresolved object keys where appropriate, and use asynchronous completion stages for work that may involve persistence or service calls.

## Purpose And Scope

Api Dataloaders addresses several recurring API concerns:

- Preventing N+1 queries for nested GraphQL fields such as machine tags, organization details, script tags, and knowledge-base relationships.
- Resolving polymorphic assignment targets such as devices, tickets, and knowledge-base articles in a single batch.
- Loading derived values, including script schedule device counts, operating-system update device counts, and unread notification counts.
- Preserving tenant-aware or enriched service behavior by routing lookups through application services rather than bypassing them.
- Keeping GraphQL response positions aligned with the original key positions, including duplicate and missing keys.

This module does not define GraphQL schema fields or own the underlying persistence models. Data fetchers and domain services request the loaders; repositories, service implementations, and shared data modules provide the actual data access.

## Architecture Overview

```mermaid
flowchart LR
    GraphQL["GraphQL Field Resolver"] --> Registry["DGS DataLoader Registry"]
    Registry --> Loaders["Api Dataloaders"]
    Loaders --> Services["API Services"]
    Loaders --> Repositories["Data Repositories"]
    Services --> Persistence["Persistence And External Services"]
    Repositories --> Persistence
    Loaders --> Ordered["Ordered Completion Stage Results"]
    Ordered --> GraphQL
```

A typical request proceeds as follows:

1. A GraphQL data fetcher encounters a nested field and submits a key to the request-scoped DataLoader registry.
2. DGS and `org.dataloader` collect keys submitted during the dispatch window.
3. The matching loader receives the collected keys in one `load` call.
4. The loader removes or groups keys as needed, then calls a service or repository in bulk.
5. Results are indexed by their domain identifier when necessary.
6. The loader reconstructs a result list in the exact order of the input keys and completes the `CompletionStage`.

## Loader Categories

```mermaid
flowchart TD
    Root["Api Dataloaders"] --> Relation["Related Object And Collection Loaders"]
    Root --> Polymorphic["Polymorphic Assignment Loaders"]
    Root --> Rmm["RMM Derived Value Loaders"]
    Root --> Notification["Notification Aggregation Loader"]
    Root --> Status["Mapped Status Loader"]

    Relation --> MachineRelations["Machines, Organizations, Tags, Tools, Agents"]
    Relation --> KnowledgeRelations["Knowledge-Base Items, Attachments, Tags, Users"]
    Relation --> ScriptRelations["Scripts And Script Tags"]
    Polymorphic --> Targets["Device, Ticket, Knowledge-Base Article"]
    Rmm --> Counts["OS Update And Schedule Counts"]
    Notification --> Unread["Unread Counts By Entity"]
    Status --> TicketStatus["Ticket Status Definitions"]
```

## Components And Responsibilities

### Related Object And Collection Loaders

| Loader | Registered Name | Key And Value | Delegate | Behavior |
|---|---|---|---|---|
| `InstalledAgentDataLoader` | `installedAgentDataLoader` | `String` to `List<InstalledAgent>` | `InstalledAgentService` | Loads installed agents for a batch of machine IDs. |
| `KnowledgeBaseAttachmentDataLoader` | `knowledgeBaseAttachmentDataLoader` | `String` to `List<KnowledgeBaseItemAttachment>` | `KnowledgeBaseAttachmentService` | Loads article attachments for a batch of knowledge-base item IDs and emits a debug batch-size log. |
| `KnowledgeBaseTagDataLoader` | `knowledgeBaseTagDataLoader` | `String` to `List<Tag>` | `KnowledgeBaseTagService` | Loads tags associated with knowledge-base items. |
| `MachineTagDataLoader` | `machineTagDataLoader` | `String` to `List<MachineTag>` | `TagService` | Loads tag assignments for machines; the service combines assignment and tag lookup work. |
| `TagDataLoader` | `tagDataLoader` | `String` to `List<Tag>` | `TagService` | Loads tags for machines in one service call. |
| `ToolConnectionDataLoader` | `toolConnectionDataLoader` | `String` to `List<ToolConnection>` | `ToolConnectionService` | Loads tool connections for a batch of machine IDs. |
| `UserDataLoader` | `userDataLoader` | `String` to `UserResponse` | `UserService` | Loads users by ID and retains service-level enrichment such as processor-provided image data. |

Collection-valued loaders return one collection for each input key. Their result type is therefore a list of lists, and the delegated service is responsible for producing the per-key grouping in the same order as the input.

### Polymorphic Assignment Loaders

| Loader | Registered Name | Key And Value | Delegate | Usage |
|---|---|---|---|---|
| `MachineDataLoader` | `machineDataLoader` | `String` to `Machine` | `MachineRepository` | Resolves device assignment targets by machine ID. |
| `KnowledgeBaseItemDataLoader` | `knowledgeBaseItemDataLoader` | `String` to `KnowledgeBaseItem` | `KnowledgeBaseItemRepository` | Resolves knowledge-base article assignment targets. |
| `TicketDataLoader` | `ticketDataLoader` | `String` to `Ticket` | `TicketRepository` | Resolves ticket assignment targets. |

These loaders remove null keys and de-duplicate IDs before querying. They then build an ID-to-object map and reconstruct the original key sequence. A null key or an ID not returned by the repository produces a null result at that position. This behavior is important for polymorphic assignment resolution because the caller can safely correlate each result with its original target reference.

### RMM Derived Value Loaders

| Loader | Registered Name | Key And Value | Delegate | Behavior |
|---|---|---|---|---|
| `ScriptDataLoader` | `scriptDataLoader` | `String` to `ScriptResponse` | `ScriptService` | Resolves script display data by ID through a tenant-scoped service. It intentionally allows soft-deleted scripts so historical execution rows can still display the script name. |
| `ScriptTagDataLoader` | `scriptTagDataLoader` | `String` to `List<Tag>` | `ScriptTagService` | Batches script tag resolution for a page of scripts. |
| `ScriptScheduleDeviceCountDataLoader` | `scriptScheduleDeviceCountDataLoader` | `String` to `Integer` | `ScheduleScriptDeviceService` | Gets machine counts by schedule ID and defaults missing counts to zero. |
| `OsUpdateDeviceCountsDataLoader` | `osUpdateDeviceCountsDataLoader` | `OsUpdateDeviceCountsKey` to `OsUpdateDeviceCounts` | `OsUpdateService` | Groups update IDs by device scope and performs one count operation per scope. It is enabled only when `openframe.rmm.os-update.enabled` is `true`. |
| `OsUpdateDeviceCountsKey` | Value object | `osUpdateId` plus `osUpdateDeviceScope` | None | Identifies an OS update count request without losing the scope dimension. Lombok `@Value` makes it immutable and `@Builder` provides construction support. |

`OsUpdateDeviceCountsDataLoader` is the most specialized batch implementation in the module. It first groups composite keys by `OsUpdateDeviceScope`, asks `OsUpdateService` for counts for each scope, fills absent update IDs with `OsUpdateDeviceCounts.NONE`, and finally restores the exact input order.

### Notification And Status Loaders

| Loader | Registered Name | Loader Type | Delegate | Behavior |
|---|---|---|---|---|
| `UnreadNotificationDataLoader` | `unreadNotificationDataLoader` | `BatchLoader<UnreadNotificationKey, Integer>` | `NotificationReadStateService` | Groups keys by notification entity type, performs one unread-count aggregation per type, and returns zero when an entity is absent from the aggregation. |
| `TicketStatusDefinitionDataLoader` | `ticketStatusDefinitionLoader` | `MappedBatchLoader<String, TicketStatusDefinition>` | `TicketStatusDefinitionRepository` | Loads all status definitions for a set of status IDs and returns a map keyed by status ID. |

`UnreadNotificationDataLoader` also carries recipient identity in each key. For every entity type, it uses the first grouped key's recipient information for the aggregation and applies the resulting entity-ID map to all keys of that type. The final list mirrors the input key list and converts missing or skipped aggregate rows to zero.

## Batch And Ordering Semantics

The module uses two DataLoader contracts:

- `BatchLoader<K, V>` receives an ordered list of keys and returns an ordered list of values. This is used by object, collection, count, and composite-key loaders.
- `MappedBatchLoader<K, V>` receives a set of keys and returns a map. This is used for ticket status definitions, where lookup by status ID is the natural result representation.

```mermaid
sequenceDiagram
    participant Resolver as "GraphQL Resolver"
    participant Loader as "DataLoader"
    participant Backend as "Service Or Repository"

    Resolver->>Loader: Submit keys during field resolution
    Loader->>Loader: Collect and dispatch keys as one batch
    Loader->>Backend: Execute bulk lookup or aggregation
    Backend-->>Loader: Return entities, groups, or counts
    Loader->>Loader: Rebuild input order and defaults
    Loader-->>Resolver: Complete CompletionStage
```

The ordering rules are consistent across the module:

- ID-based object loaders index backend results by the domain ID, then map over the original keys.
- Null input IDs are not sent to repositories or services and produce null output values.
- Duplicate input IDs remain duplicated in the output even when the backend query uses a set.
- Missing entities produce null for object loaders.
- Missing count values produce zero or the domain-specific `NONE` value.
- Collection loaders rely on their service methods to return one collection for each requested key in matching order.

## Asynchronous Execution

Most loaders wrap blocking service or repository work in `CompletableFuture.supplyAsync`. This allows the GraphQL resolver to receive a `CompletionStage` while the lookup executes asynchronously. `ScriptScheduleDeviceCountDataLoader` and `OsUpdateDeviceCountsDataLoader` use already-computed or synchronously assembled values and complete a future directly after the batch operation.

The module does not define a custom executor. Consequently, deployments should evaluate the runtime's default asynchronous executor and the blocking characteristics of the delegated services when tuning throughput. The loader itself should remain a thin batching and ordering layer; transaction, tenant, authorization, and persistence concerns belong in the injected service or repository.

## Configuration And Conditional Registration

`OsUpdateDeviceCountsDataLoader` is registered only when the property `openframe.rmm.os-update.enabled` has the value `true`. Consumers of OS-update GraphQL fields should therefore treat that capability as feature-conditional. The remaining loaders are discovered through their `@DgsDataLoader` annotations when their containing Spring application context is active.

The registered names are API integration points. A data fetcher that requests a loader by name must use the exact name shown in the tables above. The constants exposed by `MachineTagDataLoader`, `OrganizationDataLoader`, `TicketStatusDefinitionDataLoader`, and `UnreadNotificationDataLoader` are intended to reduce name drift in Java consumers.

## Dependency Flow

```mermaid
flowchart TD
    Fetchers["API Data Fetchers And GraphQL Resolvers"] --> Registered["Named DGS Loaders"]
    Registered --> DomainServices["API Domain Services"]
    Registered --> DataRepositories["Mongo Data Repositories"]
    DomainServices --> SharedData["Shared Data And Notification Modules"]
    DataRepositories --> SharedData
    Registered --> GraphQLValues["Nested GraphQL Values"]
```

The module depends on neighboring API service components for business behavior and on shared data modules for documents and repositories. In particular:

- Knowledge-base loaders use knowledge-base services, repositories, and document types.
- Machine, organization, ticket, and status loaders use Mongo repository abstractions and document types.
- RMM loaders use script, schedule, and OS-update services.
- Notification counts use the notification read-state service and notification entity types.
- User resolution goes through `UserService`, preserving the configured user processor chain.

## Operational Considerations

### Avoiding N Plus One Queries

A loader is effective only when nested resolvers submit keys to the same request-scoped loader rather than calling the backend directly. When adding a new nested field, prefer a loader if the field can appear for many parent objects in one GraphQL response.

### Maintaining Positional Alignment

Any new `BatchLoader` implementation must return one value per input key and preserve input order. If the backend returns an unordered set or a partial result, create an ID map and reconstruct the list before completing the future.

### Handling Missing Data

Choose the missing-value behavior based on the field contract:

- Use null for missing related entities such as machines, tickets, users, scripts, or knowledge-base items.
- Use an empty collection when the relationship exists but has no related records; the delegated collection service should establish this behavior.
- Use zero for missing numeric counts.
- Use a domain sentinel such as `OsUpdateDeviceCounts.NONE` when the response type defines one.

### Tenant And Authorization Boundaries

Loaders should continue to call the application service that owns tenant filtering, authorization, enrichment, and soft-delete rules. `ScriptDataLoader` and `UserDataLoader` demonstrate why direct repository access can be incorrect: script history requires soft-deleted names, while users may require processor-provided enrichment.

## Source Files

The implementations are located in the `openframe-api-service-core` module:

- [InstalledAgentDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/InstalledAgentDataLoader.java)
- [KnowledgeBaseAttachmentDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/KnowledgeBaseAttachmentDataLoader.java)
- [KnowledgeBaseItemDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/KnowledgeBaseItemDataLoader.java)
- [KnowledgeBaseTagDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/KnowledgeBaseTagDataLoader.java)
- [MachineDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/MachineDataLoader.java)
- [MachineTagDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/MachineTagDataLoader.java)
- [OrganizationDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/OrganizationDataLoader.java)
- [OsUpdateDeviceCountsDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/OsUpdateDeviceCountsDataLoader.java)
- [OsUpdateDeviceCountsKey](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/OsUpdateDeviceCountsKey.java)
- [ScriptDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/ScriptDataLoader.java)
- [ScriptScheduleDeviceCountDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/ScriptScheduleDeviceCountDataLoader.java)
- [ScriptTagDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/ScriptTagDataLoader.java)
- [TagDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/TagDataLoader.java)
- [TicketDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/TicketDataLoader.java)
- [TicketStatusDefinitionDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/TicketStatusDefinitionDataLoader.java)
- [ToolConnectionDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/ToolConnectionDataLoader.java)
- [UnreadNotificationDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/UnreadNotificationDataLoader.java)
- [UserDataLoader](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader/UserDataLoader.java)

The module has no separately declared child modules in the supplied module tree, so this documentation keeps all Api Dataloaders responsibilities in one file.