# Api Datafetchers

The **Api Datafetchers** module is the GraphQL boundary for the OpenFrame API service. It is implemented with Netflix DGS components and translates GraphQL queries, mutations, and nested field selections into calls to application services. The fetchers apply authorization and validation, decode Relay global identifiers, normalize cursor pagination, and use DataLoader for relationships that would otherwise create N+1 query patterns.

The module belongs to `openframe-api-service-core` and publishes the API-facing behavior consumed by OpenFrame clients. It does not own persistence or most domain rules. Instead, it coordinates API DTOs and mappers with services from the API service layer and data modules.

## Module Position

```mermaid
flowchart LR
    Client["GraphQL Client"] --> Schema["GraphQL Schema"]
    Schema --> Fetchers["Api Datafetchers"]
    Fetchers --> Security["Spring Security and Access Rules"]
    Fetchers --> Mappers["GraphQL Mappers"]
    Fetchers --> Services["Application Services"]
    Fetchers --> Loaders["DataLoaders"]
    Services --> Data["OpenFrame Data and Repository Modules"]
    Loaders --> Data
```

The sibling API configuration, controller, DataLoader, DTO, security, and service areas provide the surrounding runtime infrastructure. The fetchers are the request-oriented orchestration layer between those areas.

## Architecture Overview

Each fetcher follows a common pipeline:

1. DGS discovers the class through `@DgsComponent` and exposes methods annotated with `@DgsQuery`, `@DgsMutation`, or `@DgsData`.
2. Spring validation checks method arguments and input DTOs where `@Valid`, `@NotBlank`, `@Size`, or related constraints are present.
3. Permission annotations such as `@RequiresPermission`, `@PreAuthorize`, `@StaffOnly`, and `@StaffOrDevice` reject unauthorized requests before domain work begins.
4. Relay IDs are decoded to raw domain identifiers at the boundary and encoded again when a response exposes a global identifier.
5. Input DTOs are converted into service criteria or commands by a GraphQL mapper or a small fetcher-local conversion method.
6. Services query or mutate domain data, while DataLoader resolves repeated nested relationships in batches.
7. Service results are mapped to GraphQL connection, payload, or view types.

```mermaid
flowchart TD
    Request["GraphQL Request"] --> Guard["Validation and Authorization"]
    Guard --> Decode["Decode Relay IDs and Normalize Inputs"]
    Decode --> Dispatch["Dispatch to Application Service"]
    Dispatch --> Query["Query or Mutation"]
    Query --> Nested["Resolve Nested Fields"]
    Nested --> Batch["Batch Through DataLoader When Needed"]
    Batch --> Response["Mapped GraphQL Response"]
```

## Query And Mutation Conventions

### Cursor Connections

List fetchers accept combinations of `first`, `after`, `last`, and `before`. They construct `ConnectionArgs`, convert those arguments to `CursorPaginationCriteria`, and return either `GenericConnection` or `CountedGenericConnection`. The counted form additionally exposes a filtered count when the client requests it or when the implementation must preserve a complete result.

### Relay Global Identifiers

The fetchers use `RelayIdCodec` to enforce node types at the API boundary. Examples include machine, organization, user, invitation, tag, knowledge-base item, notification, ticket, and time-entry identifiers. Assignment operations additionally use `AssignmentNodeTypes` to validate both assignable items and assignment targets.

### Nested Resolution

Nested `@DgsData` methods expose calculated fields and relationships on domain objects. Common patterns include:

- Returning a scalar derived from the source object, such as device connectivity or a time-entry state.
- Returning `CompletableFuture` values from a named DataLoader.
- Returning `null` without loading when the source has no relationship identifier.
- Restricting nested values based on the current caller, such as user access details or active organizations.

## Fetcher Responsibilities

### AccessDataFetcher

`AccessDataFetcher` exposes the permission catalogue and role queries, including role lookup and the roles and customers a caller may grant. Role creation, update, and deletion are protected by grant-rule checks that compare the requested access with the caller's authority. The `levels` field expands a role to every catalogue area, including areas with no explicit level. The `holders` field is batched through `RoleHoldersDataLoader`.

Source: [AccessDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/AccessDataFetcher.java)

### AssignmentDataFetcher

`AssignmentDataFetcher` handles assignment counts, paginated assigned-item queries, assignment mutations, and removal by target type. It decodes item and target IDs according to their Relay node types before calling `AssignmentService`. Ticket status fields are resolved from the ticket source and `TicketStatusDefinitionDataLoader`. Polymorphic assignment targets are loaded through organization, machine, ticket, and knowledge-base DataLoaders.

Source: [AssignmentDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/AssignmentDataFetcher.java)

### AuditEventDataFetcher

`AuditEventDataFetcher` provides permission-protected audit-event search, event detail lookup, and facet filters. It is conditional on the configured Pinot audit-events table. The filter resolver inspects the GraphQL selection set so only requested facets are calculated. Child counts, failure indicators, organizations, and devices are resolved in batches for both summary and detail event types.

Source: [AuditEventDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/AuditEventDataFetcher.java)

### DeviceDataFetcher

`DeviceDataFetcher` is the main device query and field-resolution boundary. It exposes device filtering, cursor-paginated device search, lookup by global or raw machine ID, and nickname updates. Nested fields cover tags, tag assignments, tools, enrollment, installed agents, organization, connectivity, client age, package-manager state, software-management support, unsupported tools, directory data, and unread notification counts.

Device filter facets are selected from the GraphQL selection set to avoid unnecessary Pinot round trips. The Windows MDM facet is removed when its feature flag is disabled. Organization results are hidden when the organization is not active, and per-request tool OS support data is cached in the GraphQL context.

Source: [DeviceDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/DeviceDataFetcher.java)

### DeviceLogDataFetcher

`DeviceLogDataFetcher` exposes Loki-backed device logs when `openframe.loki.enabled` is true. It supports the current single-device argument for compatibility as well as multiple devices and organizations. A blank deprecated single-device argument is rejected rather than being interpreted as a tenant-wide query. The entire fetcher is protected by the device-view permission.

Source: [DeviceLogDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/DeviceLogDataFetcher.java)

### InvitationDataFetcher

`InvitationDataFetcher` lists and filters invitations and provides invite, revoke, and resend mutations. Search input is limited to 200 characters. Invite and resend operations use grant rules so a caller cannot issue access above their own scope. Invitation IDs are decoded as invitation nodes before revocation or renewal, and access assignments are converted into role and customer scope objects.

Source: [InvitationDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/InvitationDataFetcher.java)

### KnowledgeBaseDataFetcher

`KnowledgeBaseDataFetcher` manages knowledge-base folders, articles, tags, archive state, and attachments. Queries include filtered item connections, individual item lookup, tag and folder/article pickers, and archived article search. Mutations cover folder and article lifecycle, moving and deleting folders, tag association, temporary attachment upload and deletion, attachment linking, permanent attachment upload, download URL generation, and attachment deletion.

The fetcher decodes knowledge-base and tag Relay IDs, obtains the current human user from the authenticated JWT for ownership-sensitive operations, and converts selected domain exceptions into mutation error payloads. Parent, tags, attachments, and author fields use DataLoader-backed resolution.

Source: [KnowledgeBaseDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/KnowledgeBaseDataFetcher.java)

### LogDataFetcher

`LogDataFetcher` is a staff-only, conditionally enabled boundary for stored tool-event logs. It provides filters, cursor-paginated log search, and detailed event lookup using ingest day, tool type, event type, timestamp, and tool-event ID. The detail path is wrapped by `ApiServiceAudit` and returns `null` for a missing log rather than exposing a not-found exception to the GraphQL caller.

Source: [LogDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/LogDataFetcher.java)

### NodeDataFetcher

`NodeDataFetcher` implements Relay-style single and batch node lookup. It delegates schema-aware resolution to `RelayNodeFinder` and protects lookup with node access checks. Batch lookup preloads users in one service call, preserves the input order, and returns `null` in an individual slot when a non-user node cannot be resolved instead of failing the entire list.

Source: [NodeDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/NodeDataFetcher.java)

### NotificationDataFetcher

`NotificationDataFetcher` lists notifications for the current staff or device recipient, reports unread state and unread counts by category, and supports marking or deleting notifications. Caller-customer restrictions are passed to read-state operations when present. The filtered count is calculated only when selected, and notification IDs are validated and decoded as notification nodes. Entity filters reject blank entity IDs.

Source: [NotificationDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/NotificationDataFetcher.java)

### NotificationSettingsDataFetcher

`NotificationSettingsDataFetcher` reads and updates settings for the current human user. It uses `CurrentPrincipalSupport` to reject non-human principals and wraps updates and reads with `ApiServiceAudit` so notification-setting changes are recorded consistently.

Source: [NotificationSettingsDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/NotificationSettingsDataFetcher.java)

### OrganizationDataFetcher

`OrganizationDataFetcher` exposes permission-protected organization connections and lookups by global or raw organization ID. Filter and sort DTOs are mapped into service criteria, and results use counted cursor connections. The `lastActivityAt` field consistently derives from `updatedAt`, falling back to `createdAt`, matching the organization filter and sort semantics.

Source: [OrganizationDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/OrganizationDataFetcher.java)

### PackageSearchDataFetcher

`PackageSearchDataFetcher` provides permission-protected package-manager search and package details. It passes package-manager and package-type selections to `PackageSearchService` and exposes cursor-paginated counted connections for search results.

Source: [PackageSearchDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/PackageSearchDataFetcher.java)

### PresenceDataFetcher

`PresenceDataFetcher` records the current human user's presence. It is staff-only, obtains the authenticated user ID through the shared principal helper, delegates to `UserPresenceService`, and returns a boolean success value.

Source: [PresenceDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/PresenceDataFetcher.java)

### TagDataFetcher

`TagDataFetcher` exposes device tag lists, key and value suggestions, tag values, entity-type filtering, and script tags. It supports tag creation, update, and deletion with tag-specific authorization. Entity-type strings are converted to `TagEntityType`; unknown values become a `BadRequestException`. Global tag IDs are decoded before mutation service calls.

Source: [TagDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/TagDataFetcher.java)

### TimeEntryDataFetcher

`TimeEntryDataFetcher` manages current timers and time-entry history. Queries cover the current timer, individual entries, the caller's entries, employee-filtered entries, and employee statistics. Mutations start, pause, resume, stop, cancel, create, update, unlink, and delete entries. Access checks distinguish a user's own entries from entries managed by an owner or administrator.

The fetcher decodes user, ticket, organization, and time-entry Relay IDs. It supports a typed empty-ID sentinel for clearing optional links, derives the `RUNNING`, `PAUSED`, or `COMPLETED` state, and batches user, ticket, and organization fields.

Source: [TimeEntryDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/TimeEntryDataFetcher.java)

### ToolsDataFetcher

`ToolsDataFetcher` lists integrated tools and available tool filters for settings-authorized callers. Tool credentials are resolved only through `ApiServiceAudit`, which receives the nested selection set and can apply field-level audit behavior.

Source: [ToolsDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/ToolsDataFetcher.java)

### UserAccessDataFetcher

`UserAccessDataFetcher` exposes and changes role, customer scope, and default access. It applies grant rules to access mutations and resolves role and customer fields with DataLoader. User access fields are intentionally hidden unless the caller has users-and-roles view permission or is viewing their own record. Per-row edit, remove, and refusal values are calculated from the same grant rules used by mutations, keeping UI affordances consistent with server authorization.

Source: [UserAccessDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/UserAccessDataFetcher.java)

### UserDataFetcher

`UserDataFetcher` lists and filters users and supports profile updates, account deletion, and ownership transfer. User search is limited to 200 characters. Excluded user IDs are decoded from Relay IDs before service queries. Deletion distinguishes self-deletion from administrative deletion, while ownership transfer requires the dedicated ownership permission.

Source: [UserDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/UserDataFetcher.java)

### WindowsMdmProfileDataFetcher

`WindowsMdmProfileDataFetcher` is enabled only when the Windows MDM profiles feature flag is active. It exposes profile lists, filtered profile connections, profile details, incident defaults, enrolled-device counts, and profile-device connections. Mutations create, update, delete, retry, and change incident defaults for profiles. Device connection counts reuse the connection's local filter context so the count matches the displayed page.

Source: [WindowsMdmProfileDataFetcher.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-api-service-core/src/main/java/com/openframe/api/datafetcher/WindowsMdmProfileDataFetcher.java)

## Cross-Cutting Security Model

Authorization is deliberately layered:

- **Permission checks** protect broad capabilities such as viewing devices, customers, audit logs, software, settings, knowledge base content, and time entries.
- **Grant rules** constrain role, invitation, default-access, and user-access changes to the caller's own authority.
- **Node access checks** protect Relay node lookup and assignment operations.
- **Entity access checks** protect tags and time entries according to entity or ownership scope.
- **Principal restrictions** distinguish human staff users from device or service principals.
- **Feature and property conditions** prevent fetchers from being registered when their backing system is unavailable or disabled.

```mermaid
flowchart TD
    Principal["Authenticated Principal"] --> Permission["Permission Annotation"]
    Permission --> Scope["Caller or Tenant Scope"]
    Scope --> Grant["Grant or Entity Rule"]
    Grant --> ServiceCall["Service Call"]
    Permission -->|"Denied"| Error["Authorization Error"]
    Grant -->|"Denied"| Error
```

## Performance And Consistency Considerations

The module uses several safeguards against avoidable work:

- DataLoader batches repeated organization, machine, ticket, role, tag, attachment, notification, and user lookups.
- Selection-set inspection avoids computing unrequested audit facets, device facets, filtered counts, and similar expensive fields.
- GraphQL context caching avoids repeating request-wide tool OS support discovery.
- Cursor pagination avoids offset-based scans and is shared across list fetchers.
- Conditional registration keeps Pinot, Loki, stored tool-event, and Windows MDM fetchers out of deployments that do not configure those capabilities.
- Mappers centralize conversion between GraphQL DTOs and service criteria, reducing drift between fetchers.

## Operational Failure Behavior

Invalid input is rejected through Jakarta validation or explicit `BadRequestException` checks. Relay IDs with the wrong node type fail at decode time. Domain operations may return GraphQL payload errors where the schema models an expected mutation failure, as in knowledge-base attachment operations. Optional relationships generally resolve to `null` when their source identifier is absent. Batch node lookup isolates an unresolvable ID to its own result slot, while authorization failures remain request-level failures.

## Maintenance Guidance

When adding or changing a fetcher:

1. Keep authorization on the fetcher boundary and use the narrowest rule available.
2. Decode external IDs before calling services and preserve the expected node type.
3. Reuse `ConnectionArgs`, `CursorPaginationCriteria`, and existing GraphQL mappers for list operations.
4. Use a DataLoader for repeated nested lookups rather than querying from each field resolver.
5. Inspect the selection set before triggering expensive aggregate or facet work.
6. Preserve feature-property conditions when a fetcher depends on an optional backend.
7. Keep audit wrappers around sensitive reads and mutations.
8. Preserve payload and nullability behavior expected by existing GraphQL clients.

The public GraphQL behavior represented here is delivered as part of the `com.openframe.oss:openframe-api-service-core` Maven artifact. Changes to field names, node types, permissions, payload shapes, or identifier handling can therefore affect downstream OpenFrame services and clients.
