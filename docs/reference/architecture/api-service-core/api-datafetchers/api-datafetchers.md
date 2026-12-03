# Api Datafetchers

The Api Datafetchers module is the GraphQL boundary for the OpenFrame API service. It contains Netflix DGS components that expose tenant-facing queries, mutations, and computed fields for devices, assignments, knowledge-base content, audit logs, notifications, organizations, users, time tracking, tools, tags, and related resources.

The fetchers deliberately keep transport concerns at the GraphQL edge. They validate arguments, translate Relay global IDs into persistence IDs, convert connection arguments into cursor criteria, delegate business operations to services, and use DataLoader for related-object resolution. They do not own persistence logic.

## Module Scope

The module contains 17 Java data-fetcher components in `com.openframe.api.datafetcher`:

- AssignmentDataFetcher
- DeviceDataFetcher
- DeviceLogDataFetcher
- DeviceWipeDataFetcher
- InvitationDataFetcher
- KnowledgeBaseDataFetcher
- LogDataFetcher
- NodeDataFetcher
- NotificationDataFetcher
- NotificationSettingsDataFetcher
- OrganizationDataFetcher
- PackageSearchDataFetcher
- PresenceDataFetcher
- TagDataFetcher
- TimeEntryDataFetcher
- ToolsDataFetcher
- UserDataFetcher

The RMM-specific fetchers under `com.openframe.api.datafetcher.rmm` are a sibling module in the service tree and are not part of this document.

## Architecture Overview

```mermaid
flowchart LR
    Client["GraphQL Client"] --> DGS["DGS Datafetchers"]
    DGS --> Validation["Argument Validation"]
    DGS --> Relay["Relay ID and Cursor Translation"]
    DGS --> Services["Application Services"]
    Services --> Data["Mongo, Pinot, Loki, Redis, NATS, and External APIs"]
    DGS --> Loaders["DataLoaders"]
    Loaders --> Data
    DGS --> Audit["Audit Runner"]
    Audit --> Data
```

### Boundary Responsibilities

1. **GraphQL registration**: `@DgsComponent`, `@DgsQuery`, `@DgsMutation`, and `@DgsData` register root fields and nested-field resolvers.
2. **Input validation**: `@NotBlank`, `@Valid`, `@Size`, and enum constraints reject malformed requests before service calls.
3. **Identity translation**: `RelayIdCodec` converts public global IDs to typed raw IDs and prevents a resource ID from being used as another resource type.
4. **Pagination and sorting**: connection arguments are converted to `CursorPaginationCriteria`; results are mapped to connection and edge DTOs.
5. **Authorization context**: authenticated principals and `@PreAuthorize` protect operations that depend on the current human user or agent role.
6. **N+1 prevention**: nested fields use named DataLoaders to batch organizations, machines, tickets, tags, users, attachments, tool connections, and notifications.
7. **Observability and compliance**: selected operations emit audit records, while fetchers log request-level diagnostics without owning business decisions.

## Request and Response Flow

```mermaid
sequenceDiagram
    participant Client as "GraphQL Client"
    participant Fetcher as "Datafetcher"
    participant Codec as "Relay ID Codec"
    participant Service as "Domain Service"
    participant Loader as "DataLoader"
    participant Store as "Data Store"

    Client->>Fetcher: Query or mutation with inputs
    Fetcher->>Fetcher: Validate arguments and build criteria
    Fetcher->>Codec: Decode typed global IDs
    Codec-->>Fetcher: Raw persistence IDs
    Fetcher->>Service: Invoke application operation
    Service->>Store: Read or write domain data
    Store-->>Service: Domain result
    Service-->>Fetcher: Domain result
    Fetcher->>Loader: Resolve selected nested fields
    Loader->>Store: Batch related keys
    Store-->>Loader: Related objects
    Loader-->>Fetcher: Related objects
    Fetcher-->>Client: GraphQL result and connection metadata
```

## Cross-Cutting Conventions

### Relay IDs

Public IDs are generally opaque Relay IDs. Fetchers decode them with a specific `NodeType`, such as `MACHINE`, `ORGANIZATION`, `USER`, `TAG`, `TIME_ENTRY`, or `KNOWLEDGE_BASE_ITEM`. Assignment operations additionally map item and target enums through `AssignmentNodeTypes`.

This keeps the GraphQL contract stable while services continue to operate on raw identifiers. It also provides type checking at the API boundary.

### Cursor Connections

List queries commonly accept `first`, `after`, `last`, and `before`. The fetchers create `ConnectionArgs`, convert them to `CursorPaginationCriteria`, delegate the query, and map service results to `GenericConnection` or `CountedGenericConnection` values. Search and sort inputs are passed through mapper classes where a GraphQL-specific representation differs from the service representation.

### Selection-Aware Work

Device filters and notification lists inspect the GraphQL selection set. Device filter facets are fetched only when requested, avoiding unnecessary Pinot calls. Notification `filteredCount` is requested from the service only when selected.

### Nested Resolution

Nested fields return `CompletableFuture` values backed by DataLoader where related data may otherwise cause an N+1 query pattern. Null relationships are handled as completed futures containing `null`, preserving GraphQL nullability behavior without unnecessary store calls.

## Fetcher Responsibilities

### AssignmentDataFetcher

AssignmentDataFetcher manages relationships between assignable items and targets.

- Queries assigned item counts by target type.
- Queries assigned items with search, sort, and cursor pagination.
- Assigns, unassigns, or removes all assignments of a target type.
- Decodes item and target IDs using typed assignment node mappings.
- Resolves assignment targets to organizations, devices, tickets, or knowledge-base items through DataLoader.
- Resolves ticket lifecycle fields, including `statusKind` and asynchronously loaded `statusDefinition`.

The assignable item set is restricted to tickets, knowledge-base items, and insights. Assignment business rules remain in `AssignmentService`.

### DeviceDataFetcher

DeviceDataFetcher is the primary device query and computed-field boundary.

- Provides device filter facets and cursor-paginated device search.
- Resolves devices by Relay global ID or raw machine ID.
- Updates device nicknames.
- Resolves tags, tag assignments, tool connections, enrollment, installed agents, and organization.
- Exposes telemetry connectivity, client version freshness, package-manager availability, unsupported tools, and directory metadata.
- Computes device-specific unread notification counts using the current recipient.
- Returns vulnerability-run timestamps only for Fleet MDM tool connections.

Organization results are suppressed when the linked organization is not active. The `unsupportedTools` calculation caches the agent capability set in the GraphQL request context so a page does not recompute it for every device.

### DeviceLogDataFetcher

DeviceLogDataFetcher exposes device logs backed by Loki. It is registered only when `openframe.loki.enabled` is `true`.

The query supports a legacy single `machineId`, a list of `machineIds`, organization filtering, log filters, and forward cursor pagination. A supplied blank legacy machine ID is rejected; when neither machine argument is supplied, the service can perform a tenant-wide query.

### DeviceWipeDataFetcher

DeviceWipeDataFetcher exposes the Windows-device wipe mutation. It requires a human authenticated principal, extracts that user ID with `CurrentPrincipalSupport`, and delegates confirmation and wipe behavior to `DeviceWipeService`.

### InvitationDataFetcher

InvitationDataFetcher provides invitation search and lifecycle mutations.

- Lists invitations with filters, search, and bidirectional cursor pagination.
- Returns invitation filter metadata.
- Invites multiple email addresses and returns both invitation edges and per-user errors.
- Revokes invitations by typed global ID.
- Renews invitations and returns the updated edge.

Search input is capped at 200 characters to keep invitation queries bounded.

### KnowledgeBaseDataFetcher

KnowledgeBaseDataFetcher handles the knowledge-base hierarchy, articles, tags, and attachments.

- Queries items, individual items, archived articles, folder trees, article trees, and contextual tag lists.
- Creates and renames folders.
- Creates, updates, publishes, unpublishes, archives, unarchives, moves, and deletes content.
- Adds and removes tags from articles and folders.
- Creates upload URLs for temporary and article attachments.
- Deletes temporary and permanent attachments and links temporary attachments to articles.
- Resolves parent IDs, parent items, tags, attachments, authors, and temporary-attachment upload URLs.

The fetcher extracts the current user from the authenticated JWT for authoring and attachment operations. Mutations that return structured upload or delete payloads convert expected argument or state failures into payload errors instead of throwing them as transport failures.

### LogDataFetcher

LogDataFetcher exposes audit and tool-event data when `openframe.tool-events.store` is configured.

- Returns audit filter options.
- Lists logs with validated filters, search, sorting, and cursor pagination.
- Retrieves detailed event data using ingest day, tool type, event type, timestamp, and tool event ID.

The log list and detail operations use the audit framework. Detail lookup converts a missing event into a GraphQL `null` result after recording the attempted audit call, while unexpected failures remain service errors.

### NodeDataFetcher

NodeDataFetcher implements Relay-style single and batch node lookup.

- `node` delegates one global ID to `RelayNodeFinder` with the authenticated principal and active schema.
- `nodes` batches user IDs through `UserService`, then resolves remaining IDs through the generic node finder.
- A failure for one ID in a batch is isolated to that slot and returns `null` rather than failing the entire list.

This special handling for users avoids repeated user and avatar lookups while retaining generic schema-driven resolution for other node types.

### NotificationDataFetcher

NotificationDataFetcher provides recipient-scoped notification reads and read-state mutations. All operations require `ADMIN` or `AGENT` authority.

- Lists notifications with entity, category, type, severity, read-state, search, sort, and cursor filters.
- Checks whether the current recipient has unread notifications.
- Returns unread counts grouped by category.
- Marks one entity, one notification, or all notifications as read.
- Deletes one notification or all read notifications.

Notification IDs are decoded as `NOTIFICATION` Relay IDs. The current recipient is resolved once per operation, and filtered counts are requested only when selected by the client.

### NotificationSettingsDataFetcher

NotificationSettingsDataFetcher reads and updates the current human user's notification settings. Updates can change the global enabled state and individual notification type settings.

Changes are wrapped by `AuditedMethodRunner`. The audit record captures requested values when appropriate and compares the saved before-and-after global state and muted groups. Human-user enforcement is shared with the rest of the API through `CurrentPrincipalSupport`.

### OrganizationDataFetcher

OrganizationDataFetcher exposes organization search and lookup.

- Lists organizations with validated filters, search, sort, and cursor pagination.
- Resolves an organization by Relay global ID.
- Resolves an organization by its raw organization ID.
- Computes `lastActivityAt` from `updatedAt`, falling back to `createdAt`.

The same last-activity definition is intentionally used by the organization filter and sort behavior in the service layer, keeping displayed values consistent with query semantics.

### PackageSearchDataFetcher

PackageSearchDataFetcher provides package-manager search and package details. It accepts the package-manager type, search text, package identity, package type where applicable, and cursor arguments, then delegates provider-specific behavior to `PackageSearchService`.

### PresenceDataFetcher

PresenceDataFetcher records the current human user's presence. It extracts the authenticated user ID and calls `UserPresenceService.markPresent`, returning a boolean success result.

### TagDataFetcher

TagDataFetcher serves both device tags and script tags.

- Lists tenant-wide tags and tags by entity type.
- Provides tag-key and tag-value autocomplete.
- Returns value options for a tag key.
- Lists archived or active script tags.
- Creates, updates, and deletes tags.

Tag updates and deletion decode typed Relay IDs. Creation converts the supplied entity-type string to `TagEntityType`; invalid enum values are rejected at the API boundary.

### TimeEntryDataFetcher

TimeEntryDataFetcher exposes current timers, time-entry search, statistics, timer lifecycle mutations, and audited CRUD operations.

- Reads the current timer and an individual time entry.
- Lists the current user's entries for a date period.
- Lists employee entries and returns employee statistics after decoding user and organization filter IDs.
- Starts, pauses, resumes, stops, and cancels timers.
- Creates, updates, unlinks tickets from, and deletes time entries.
- Resolves the derived state, user, ticket, and organization fields.

Create, update, unlink, and delete operations integrate with audit actions. Clearable ticket and organization links use a typed empty Relay ID sentinel so clients can explicitly remove an association without confusing it with a missing argument.

### ToolsDataFetcher

ToolsDataFetcher lists integrated tools and available tool filters. The nested credentials field is selection-aware: only credential parts requested by the client are sent, and credential access is audited with the selected field names. This limits accidental exposure and creates an audit trail for sensitive reads.

### UserDataFetcher

UserDataFetcher manages user search and account mutations.

- Lists users with filters, search, and cursor pagination.
- Returns user filter metadata.
- Decodes excluded user IDs before querying.
- Updates a user's first and last name.
- Deletes the current user's own account through the self-service path and uses the administrative path for other users.
- Transfers ownership to another typed user ID.

Search input is limited to 200 characters. Human-user identity is required for destructive and ownership-changing mutations.

## Dependency Relationships

```mermaid
flowchart TD
    Fetchers["Api Datafetchers"] --> GraphQL["DGS GraphQL Runtime"]
    Fetchers --> Mappers["GraphQL Mappers and DTOs"]
    Fetchers --> Services["API Service Layer"]
    Fetchers --> RelaySupport["Relay and Node Support"]
    Fetchers --> DataLoaders["API Dataloaders"]
    Services --> Foundation["Core and Foundation Modules"]
    Services --> Mongo["Mongo Data Modules"]
    Services --> Analytics["Pinot and Loki Data Modules"]
    Services --> Messaging["NATS and Event Modules"]
    Fetchers --> Security["Security and Audit Modules"]
```

The module therefore sits between the GraphQL schema and the broader OpenFrame service and data modules. It consumes DTOs, mappers, services, Relay support, DataLoaders, authentication, and audit facilities; it does not publish an independent API artifact separate from the containing `openframe-api-service-core` library.

## Error and Security Behavior

- Validation annotations reject blank IDs, malformed input objects, oversized search strings, and invalid required fields.
- Relay decoding rejects IDs of the wrong node type before a service is called.
- Current-user operations use the authenticated `AuthPrincipal`; human-only operations reject service or machine principals through `requireHumanUserId`.
- Notification operations enforce role authorities with `@PreAuthorize`.
- Conditional fetchers are absent when their backing store or feature is disabled.
- Missing resources commonly return `null`, matching GraphQL query semantics; mutation services remain responsible for domain errors.
- Audit wrappers capture sensitive reads and state-changing operations without placing audit persistence logic inside the fetchers.

## Operational Considerations

1. Prefer connection queries and cursor arguments for potentially large collections.
2. Request only required filter facets and counted fields to preserve selection-aware query optimizations.
3. Use Relay global IDs at the GraphQL boundary and do not pass persistence IDs where a typed global ID is required.
4. Keep nested selections compatible with DataLoader-backed fields to avoid client-driven N+1 behavior.
5. Treat Loki-backed device logs and tool-event-backed audit logs as optional capabilities controlled by configuration.
6. Preserve audit annotations and sensitive-field selection logic when changing credentials, time-entry, notification-settings, or audit-log behavior.

## Source Components

The documented components are located in the `openframe-api-service-core` source tree under `src/main/java/com/openframe/api/datafetcher`. The containing library is published by OpenFrame OSS Library as Maven artifact `com.openframe.oss:openframe-api-service-core` version `7.3.41`.
