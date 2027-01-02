# Api Dataloaders

The Api Dataloaders module contains the request-scoped batch loaders used by the GraphQL API service. It sits between DGS field resolvers and domain services, repositories, and external integrations. Each loader collects keys requested during one GraphQL execution, performs a bulk lookup or aggregation, and returns results in the same positional order as the input keys.

This design prevents N+1 database and service calls when a query returns a page of machines, tickets, knowledge-base items, updates, users, or other related entities.

The source package is `com.openframe.api.dataloader` in the [OpenFrame OSS Library repository](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader).

## Module Scope

Api Dataloaders is part of the `openframe-api-service-core` Maven artifact, published as `com.openframe.oss:openframe-api-service-core` at version `7.3.41` in the repository ecosystem snapshot. It is consumed by the OpenFrame OSS Tenant service as part of that service's API layer.

The module does not define GraphQL query or mutation endpoints. Instead, it resolves related fields selected by GraphQL clients. The main integration points are:

- Netflix DGS `@DgsDataLoader` registration.
- `BatchLoader<K, V>` for ordered list results.
- `MappedBatchLoader<K, V>` for key-to-value map results.
- Domain services for tenant-aware business lookups and aggregations.
- Mongo repositories for direct entity resolution.
- `SecurityContextExecutors.commonPool()` for asynchronous operations that require the current security context.
- Spring conditional properties for optional Pinot, OS update, and Windows MDM capabilities.

## Architecture Overview

```mermaid
flowchart LR
    GraphQLResolver["GraphQL field resolver"] --> DgsRegistry["DGS DataLoader registry"]
    DgsRegistry --> BatchWindow["Request batch window"]
    BatchWindow --> DomainLoader["Domain and aggregation loaders"]
    BatchWindow --> EntityLoader["Entity and relationship loaders"]
    DomainLoader --> ApiServices["API service layer"]
    EntityLoader --> Repositories["Mongo repositories"]
    DomainLoader --> Pinot["Pinot audit-event queries"]
    DomainLoader --> FleetMdm["Fleet MDM integration"]
    ApiServices --> DataStores["Tenant-scoped data stores"]
    Repositories --> DataStores
    DomainLoader --> OrderedResults["Results aligned to input keys"]
    EntityLoader --> OrderedResults
    OrderedResults --> GraphQLResolver
```

The important invariant is positional alignment: result index `i` corresponds to input key index `i`. Loaders that use `MappedBatchLoader` return a map instead, allowing the DGS runtime to associate each value with its key.

## Loader Categories

### Entity Resolution

These loaders resolve domain entities by identifier and preserve missing values as `null` rather than changing the result length:

- `MachineDataLoader` resolves machines by `machineId` through `MachineRepository`.
- `OrganizationDataLoader` resolves organizations by `organizationId` through `OrganizationRepository`.
- `TicketDataLoader` resolves tickets by identifier through `TicketRepository`.
- `KnowledgeBaseItemDataLoader` resolves knowledge-base items through `KnowledgeBaseItemRepository`.
- `UserDataLoader` resolves enriched `UserResponse` objects through `UserService`.
- `ScriptDataLoader` resolves scripts through `ScriptService`, including soft-deleted scripts so historical execution records can still display a script name.

These loaders remove null keys before querying, deduplicate identifiers with a set, build a lookup map, and reconstruct the original input order. This approach avoids unnecessary duplicate repository calls while preserving GraphQL response semantics.

### Relationship Loading

Relationship loaders return a list for each parent key and consolidate relationship queries across the parent page:

- `MachineTagDataLoader` loads tag assignments for machines.
- `TagDataLoader` loads machine tags.
- `ToolConnectionDataLoader` loads tool connections for machines.
- `InstalledAgentDataLoader` loads installed agents for machines.
- `KnowledgeBaseAttachmentDataLoader` loads attachments for knowledge-base items.
- `KnowledgeBaseTagDataLoader` loads tags for knowledge-base items.
- `ScriptTagDataLoader` loads tags for scripts.

These loaders generally delegate to a service that already knows how to produce one collection per requested parent. Their return type is therefore `List<List<T>>`, where the outer list aligns with the input keys.

### Counts, Flags, and Status Values

Several loaders replace one query per row with a single aggregation over all requested keys:

- `AuditEventChildCountDataLoader` returns child counts for audit events.
- `AuditEventHasFailuresDataLoader` returns whether each audit-event chain has failures.
- `PackageManagerInstallingDataLoader` returns installation-in-progress flags for bootstrap executions.
- `ScriptScheduleDeviceCountDataLoader` returns the number of devices associated with each schedule.
- `UnreadNotificationDataLoader` returns unread notification counts grouped by notification entity type.
- `TicketStatusDefinitionDataLoader` resolves the distinct status definitions requested by a ticket page through `MappedBatchLoader`.
- `RoleDataLoader` resolves role descriptions through `MappedBatchLoader`.
- `RoleHoldersDataLoader` resolves grouped role-holder counts through `MappedBatchLoader`.

Default behavior is explicit: missing count values become `0`, missing boolean membership becomes `false`, and missing aggregate objects use a domain-defined `NONE` value where available.

### OS Update Loading

OS update loaders are enabled only when `openframe.rmm.os-update.enabled=true`:

- `DeviceOsProductTypeDataLoader` maps machines to their current OS product type.
- `DeviceOsUpdatePolicyDataLoader` maps machines to their applicable OS update policy.
- `DeviceOsUpdateStabilityDataLoader` resolves stability by the compound `(machineId, identifier)` key.
- `OsUpdateDeviceCountsDataLoader` returns device counts for updates grouped by device scope.
- `OsUpdateOsProductNamesDataLoader` returns OS product names for updates grouped by device scope.
- `OsUpdateTenantStabilityDataLoader` returns tenant-wide stability by update identifier.

The compound key types `DeviceOsUpdateStabilityKey` and `OsUpdateDeviceCountsKey` are immutable Lombok value objects with builders. They make the lookup dimensions explicit and prevent accidental collisions between the same identifier in different scopes.

```mermaid
flowchart TD
    UpdatePage["OS update page"] --> CompoundKeys["Compound loader keys"]
    CompoundKeys --> GroupByScope["Group keys by device scope"]
    GroupByScope --> BulkService["OS update service aggregation"]
    BulkService --> KeyedMap["Map by update and scope"]
    KeyedMap --> RestoreOrder["Restore original key order"]
    RestoreOrder --> UpdatePage
```

### Audit Event Loading

`AuditEventChildCountDataLoader` and `AuditEventHasFailuresDataLoader` are enabled only when `pinot.tables.audit-events.name` is configured. Both use `AuditEventQueryService` and return immediately completed futures after the service query:

- Child counts use `0` for an event absent from the aggregation.
- Failure flags use set membership, so an event not present in the failure set returns `false`.
- Both preserve the order of the requested event identifiers.

### Windows MDM Loading

`WindowsMdmEnrollmentCountDataLoader` is enabled only when the Windows MDM profiles feature flag is active. It asks `WindowsMdmProfileService` for enrolled-device counts per organization. If Fleet MDM is unavailable and raises `FleetMdmException`, the loader logs at debug level and returns a list of `null` values with the same size as the input. This distinguishes unavailable external data from a numeric count of zero.

## Request And Execution Flow

```mermaid
sequenceDiagram
    participant Resolver as "GraphQL resolver"
    participant Loader as "DGS data loader"
    participant Service as "Domain service or repository"
    participant Store as "Data store or integration"

    Resolver->>Loader: Request related values for page keys
    Loader->>Loader: Deduplicate and group keys
    Loader->>Service: Execute one bulk lookup or aggregation
    Service->>Store: Read tenant-scoped data
    Store-->>Service: Bulk result
    Service-->>Loader: Map, grouped values, or entities
    Loader->>Loader: Restore input order and defaults
    Loader-->>Resolver: CompletionStage of aligned values
```

## Asynchronous And Security Context Behavior

Most repository-backed and service-backed loaders use `CompletableFuture.supplyAsync` with `SecurityContextExecutors.commonPool()`. This keeps blocking or potentially expensive work off the GraphQL request thread while preserving the security context required by tenant and authorization checks.

The role loaders intentionally run on the request thread. Their implementations document that they need only the pod tenant and do not require a propagated security context. OS update and audit-event loaders also return completed futures around service calls because their services expose the required bulk operation directly.

When changing a loader, preserve the executor choice unless the called service's security and blocking behavior have been reviewed. Moving a tenant-aware lookup to an untrusted executor can lose authorization context; moving a blocking lookup onto the request thread can reduce GraphQL throughput.

## Data Alignment And Missing Values

Every `BatchLoader` must return exactly one result for every input key and in the same order. The module uses several consistent strategies:

1. Remove `null` and duplicate identifiers before querying.
2. Build a map keyed by the domain identifier.
3. Walk the original key list to restore order.
4. Return `null` for an unknown entity when absence is meaningful.
5. Return `0`, `false`, an empty list, or a domain `NONE` object when the field represents an aggregate or collection.
6. Keep list sizes stable when an external integration is unavailable.

This alignment is especially important for GraphQL because a resolver may request values in an order different from database return order, and database queries do not generally guarantee preservation of input order.

## Component Reference

| Loader | Key and value shape | Primary dependency | Conditional behavior |
| --- | --- | --- | --- |
| `AuditEventChildCountDataLoader` | `String` to `Integer` | `AuditEventQueryService` | Pinot audit-events property |
| `AuditEventHasFailuresDataLoader` | `String` to `Boolean` | `AuditEventQueryService` | Pinot audit-events property |
| `DeviceOsProductTypeDataLoader` | machine ID to `OsProductType` | `DeviceOsStateService` | OS update enabled |
| `DeviceOsUpdatePolicyDataLoader` | machine ID to `OsUpdatePolicyResponse` | `OsUpdatePolicyService` | OS update enabled |
| `DeviceOsUpdateStabilityDataLoader` | `DeviceOsUpdateStabilityKey` to `OsUpdateStabilityResponse` | `OsUpdateDeviceStabilityService` | OS update enabled |
| `InstalledAgentDataLoader` | machine ID to installed-agent list | `InstalledAgentService` | Always registered |
| `KnowledgeBaseAttachmentDataLoader` | item ID to attachment list | `KnowledgeBaseAttachmentService` | Always registered |
| `KnowledgeBaseItemDataLoader` | item ID to `KnowledgeBaseItem` | `KnowledgeBaseItemRepository` | Always registered |
| `KnowledgeBaseTagDataLoader` | item ID to tag list | `KnowledgeBaseTagService` | Always registered |
| `MachineDataLoader` | machine ID to `Machine` | `MachineRepository` | Always registered |
| `MachineTagDataLoader` | machine ID to `MachineTag` list | `TagService` | Always registered |
| `OrganizationDataLoader` | organization ID to `Organization` | `OrganizationRepository` | Always registered |
| `OsUpdateDeviceCountsDataLoader` | update ID and scope to counts | `OsUpdateService` | OS update enabled |
| `OsUpdateOsProductNamesDataLoader` | update ID and scope to product names | `OsUpdateService` | OS update enabled |
| `OsUpdateTenantStabilityDataLoader` | update identifier to stability | `OsUpdateTenantStabilityService` | OS update enabled |
| `PackageManagerInstallingDataLoader` | bootstrap execution ID to `Boolean` | `MachinePackageManagerService` | Always registered |
| `RoleDataLoader` | role ID to `RoleView` | `RoleService` | Mapped batch loader |
| `RoleHoldersDataLoader` | role ID to `RoleHolders` | `RoleService` | Mapped batch loader |
| `ScriptDataLoader` | script ID to `ScriptResponse` | `ScriptService` | Includes soft-deleted scripts |
| `ScriptScheduleDeviceCountDataLoader` | schedule ID to device count | `ScheduleScriptDeviceService` | Always registered |
| `ScriptTagDataLoader` | script ID to tag list | `ScriptTagService` | Always registered |
| `TagDataLoader` | machine ID to tag list | `TagService` | Always registered |
| `TicketDataLoader` | ticket ID to `Ticket` | `TicketRepository` | Always registered |
| `TicketStatusDefinitionDataLoader` | status ID to status definition | `TicketStatusDefinitionRepository` | Mapped batch loader |
| `ToolConnectionDataLoader` | machine ID to tool-connection list | `ToolConnectionService` | Always registered |
| `UnreadNotificationDataLoader` | recipient, type, and entity ID to count | `NotificationReadStateService` | Groups by entity type |
| `UserDataLoader` | user ID to `UserResponse` | `UserService` | Always registered |
| `WindowsMdmEnrollmentCountDataLoader` | organization ID to count | `WindowsMdmProfileService` | Windows MDM feature flag |

## Operational Considerations

### Configuration

Confirm the relevant properties before relying on optional fields:

- `openframe.rmm.os-update.enabled=true` registers the OS update loaders.
- `pinot.tables.audit-events.name` registers the audit-event loaders.
- The Windows MDM profiles feature flag registers the Windows enrollment loader.

If a conditional loader is absent, its associated GraphQL field must be guarded by the same feature or configuration contract at the schema and resolver layers.

### Performance

The module's performance depends on preserving bulk service methods. Avoid replacing a batch service call with a loop over keys. Keep set-based deduplication for entity loaders and grouping by scope or entity type for aggregate loaders. Be cautious with large pages: batching reduces round trips but can create a larger individual query, so service-level limits and database indexes still matter.

### Observability

Debug logging is used for selected potentially optional or high-volume paths, including knowledge-base attachment batches, unread notification batches, and unavailable Fleet MDM counts. New logging should avoid identifiers or user data unless there is a clear operational need.

## Extension Guidance

When adding a loader:

1. Choose a stable DGS registry name and expose it as a `NAME` constant when the name is reused elsewhere.
2. Use `BatchLoader` for ordered list results or `MappedBatchLoader` when the natural result is a key-to-value map.
3. Delegate authorization, tenant scoping, and domain rules to a service or repository rather than duplicating them in the loader.
4. Preserve input cardinality and ordering.
5. Define behavior for null keys, missing records, empty aggregations, and unavailable integrations.
6. Use `SecurityContextExecutors.commonPool()` for asynchronous work that needs the request security context.
7. Add a conditional property only when the underlying capability is genuinely optional, and keep the condition aligned with the resolver contract.
8. Test duplicate keys, missing records, null keys where supported, reordered repository results, and service failures.

## Source Files

All components described here are located under the verified source directory:

- [Api Dataloaders source package](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core/src/main/java/com/openframe/api/dataloader)
- [OpenFrame API service core module](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-api-service-core)
