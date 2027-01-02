# External Api Service Core

The External Api Service Core module exposes OpenFrame platform capabilities to API-key integrations through a versioned REST API and a controlled integrated-tool proxy. It packages HTTP controllers, response models, security configuration, OpenAPI metadata, cursor and sort validation, timestamp serialization, and outbound proxy infrastructure.

The module is published as `com.openframe.oss:openframe-external-api-service-core` version `7.3.41`.

## Purpose and Scope

External Api Service Core provides two related entry points:

- A first-class REST API under `/api/v1` for customers, devices, tickets, ticket conversations, ticket attachments, knowledge-base content, logs, and integrated-tool metadata.
- A controlled proxy under `/tools/{toolId}/**` for approved calls to integrated tools. The configured policy currently admits Fleet MDM only.

The module delegates domain behavior to shared OpenFrame services rather than duplicating dashboard rules. Controllers resolve the API-key caller, enforce permissions, translate request data into shared service inputs, and map domain results into stable external response DTOs.

## Architecture Overview

```mermaid
flowchart LR
    Client["External Integration"] --> Gateway["Kubernetes Gateway"]
    Gateway --> Security["API Key Security"]
    Security --> Rest["Versioned REST Controllers"]
    Security --> Proxy["Integration Proxy"]
    Rest --> Domain["Shared OpenFrame Domain Services"]
    Domain --> Data["Mongo and Analytics Data Services"]
    Proxy --> Policy["Tool Proxy Policy and Tenant Guard"]
    Policy --> Http["Pooled Outbound HTTP Client"]
    Http --> Tool["Approved Integrated Tool"]
    Rest --> Dto["External Response DTOs and Mappers"]
    Dto --> Gateway
```

### Request Boundaries

The module does not define a standalone application entry point. It contributes Spring configuration and beans to a host service. When access mode is enabled, `ExternalApiSecurityConfig` installs a stateless security chain and an API-key access filter. In enforce mode, `/api/**` and `/tools/**` require authentication, while OpenAPI documentation remains accessible. In shadow mode, the filter can observe access without refusing requests. With access mode off, this module contributes no security chain.

Method-level annotations provide the operation boundary in enforce mode:

- Customers require customer view access for reads and customer manage access for mutations.
- Devices require device view access for reads and device manage access for mutations.
- Tickets and ticket conversations require ticket view access, with ticket manage access for mutations.
- Knowledge-base reads require knowledge-base view access, with knowledge-base manage access for changes.
- Tools require settings view access.
- Logs require the `API_KEY` authority, matching the system log read rule.
- Tool proxy calls use resource-sensitive permissions selected by `ToolProxyAccess`.

## Component Interaction

```mermaid
sequenceDiagram
    participant Caller as "API Client"
    participant Api as "External Api Service Core"
    participant Auth as "API Key Security"
    participant Controller as "REST Controller"
    participant Service as "Shared Domain Service"
    participant Mapper as "External Mapper"

    Caller->>Api: "HTTP request with X-API-Key"
    Api->>Auth: "Authenticate key and resolve caller"
    Auth-->>Api: "Principal and tenant context"
    Api->>Controller: "Authorize operation"
    Controller->>Service: "Execute domain query or command"
    Service-->>Controller: "Domain result"
    Controller->>Mapper: "Map result to external DTO"
    Mapper-->>Caller: "JSON response"
```

## Configuration Components

### External Api Jackson Configuration

`ExternalApiJacksonConfig` registers a serializer for `Instant`. External responses consistently use ISO-8601 UTC timestamps truncated to milliseconds, with exactly three fractional digits. For example, a whole-second value is represented with `.000Z`. This prevents a newly created in-memory value with nanosecond precision from disagreeing with the millisecond precision used by MongoDB reads.

### Fleet Proxy Properties

`FleetProxyProperties` binds `openframe.fleet.multi-tenancy.allowed-endpoints` to a list of configured Fleet endpoint patterns. The list is consumed by `FleetProxyGuard` and is the allowlist for proxy calls.

### OpenAPI Configuration

`OpenApiConfig` publishes the `external-api` documentation group and describes the external API as an API-key-protected OpenFrame API. The group includes `/tools/**`, `/test/**`, and `/api/v1/**`, while excluding actuator and core API paths.

The OpenAPI definition documents:

- `X-API-Key` authentication.
- The `/external-api` server base path used by the Kubernetes gateway.
- Default minute, hour, and day rate limits.
- Common `400`, `401`, `429`, and `500` responses added to every documented operation.
- Resource areas including devices, customers, tickets, knowledge base, logs, and tools.

### Tool Proxy HTTP Client

`ToolProxyHttpClientConfig` creates a pooled Apache HTTP client for outbound tool calls:

| Setting | Value |
| --- | ---: |
| Connection timeout | 2 seconds |
| Response timeout | 25 seconds |
| Connection lease timeout | 3 seconds |
| Maximum connections per route | 20 |
| Maximum total connections | 50 |

The static factory also allows tests or host services to create a client with different connect and response durations while retaining the pool limits.

### Tool Proxy Policy

`ToolProxyPolicyConfig` installs a Fleet-only policy through `FleetProxyGuard`. The policy is deliberately separate from permission selection: the guard decides whether an endpoint exists in the proxy allowlist and adds tenant pinning, while `ToolProxyAccess` decides whether the API key may invoke the admitted endpoint.

## API Resource Areas

### Customer Operations

`CustomerController` presents the organization domain under the external API's customer terminology. It supports:

- Cursor-paginated customer listing.
- Category, employee-count, contract, status, activity-range, and text-search filters.
- Sorting by `name`, `createdAt`, or `updatedAt`.
- Single-customer lookup using the public business identifier.
- Customer creation and partial updates.
- An archive eligibility check.
- Active and archived status changes, with archiving rejected while active devices remain.

The controller uses `OrganizationQueryService`, `OrganizationCommandService`, and `OrganizationService`, then applies `CustomerMapper`. Internal database identifiers are not exposed as a second customer identifier.

### Device Operations

`DeviceController` supports device discovery and lifecycle management:

- Cursor-paginated device listing with search and sorting.
- Filtering by lifecycle status, connectivity, outdated client state, device type, operating system, customer, and tags.
- Optional tag expansion per device.
- Device filter facets with counts.
- Device lookup by machine ID.
- Updates to lifecycle status and user-defined nickname.

Lifecycle status and connectivity are distinct. Status values describe the device lifecycle, while `ONLINE` and `OFFLINE` describe current agent communication. If tag loading fails during a list request, the controller logs the failure and returns the device response without expanded tags rather than failing the entire page.

### Ticket Operations

`TicketController` exposes ticket reads and mutations while delegating lifecycle behavior to shared ticket services. It supports:

- Cursor-paginated ticket listing with filters for status, customer, assignee, and tag.
- Search and sorting, including customer-name translation to the shared organization field.
- Incremental synchronization with `updatedFrom`.
- Lookup by PSA reference using `externalSystem` and `externalId`.
- Lookup by alert `dedupKey`.
- Ticket filters, statuses, tags, statistics, and single-ticket reads.
- Ticket creation, partial updates, assignment, unassignment, and unlinking of device, requester, or customer.
- Status transitions with lifecycle checks.
- PSA reference assignment and removal.
- Tag and internal-note management.

Ticket creation records `TicketCreationSource.API`. `TicketDedupService` may return either a newly created ticket with `201` or an alert repeat added to an existing open ticket with `200`. The response model includes status transitions, ownership, requester data, attachments, notes, resolution information, external references, and repeat counters.

`TicketConversationController` exposes a separate cursor-paginated timeline. It includes client-visible chat and email messages, Fae messages, technician messages visible to the client, and internal notes. It excludes technician-to-Mingo conversations, AI reasoning, and tool calls.

`TicketAttachmentController` returns a short-lived signed download URL for a ticket attachment. The link expires after 15 minutes and must be requested again for a later download.

### Knowledge-Base Operations

`KnowledgeBaseController` exposes folders, articles, tags, and attachment metadata. It delegates to the shared knowledge-base services so parent validation, archive semantics, assignments, and tag handling match the dashboard.

Read operations include:

- Root or folder-scoped item listing with type, status, tag, and text filters.
- Single-item reads containing article content, tags, and attachment metadata.
- Flat folder listing.
- Archived article listing.
- Tag listing globally, by folder subtree, or for archived articles.

Mutation operations include:

- Folder creation, rename, deletion, and child handling.
- Item moves with descendant-cycle protection.
- Article creation, partial update, publish, unpublish, archive, and restore.
- Tag assignment and removal.
- Attachment registration, signed upload URL creation, signed download URL creation, and deletion.

Knowledge-base mutations perform audit lookups before executing operations. Deleting a non-empty folder requires an explicit move-or-archive policy, and moving a folder into itself or its descendants is rejected.

### Log Operations

`LogController` provides read access to system logs for API-key callers. It supports date and timestamp ranges, tool type, event type, severity, customer, device, text search, cursor pagination, and event-timestamp sorting. It also exposes available filter values and a detail endpoint keyed by ingest day, tool type, event type, timestamp, and tool event ID.

Log detail reads carry audit metadata for the event type, tool type, and ingest day. `LogMapper` converts shared log results to the external log DTOs, whose timestamps are normalized by the module's Jackson configuration.

### Integrated Tool Metadata

`ToolController` lists enabled and disabled integrated tools with filtering by type, category, platform category, and text search. It also returns filter options. Tool credential views are recorded through `ApiAudit` before the response is mapped, so credentials can be represented by the shared tool model without exposing secret values through this API.

### Integration Proxy

`IntegrationController` accepts the supported HTTP methods at `/tools/{toolId}/**` and delegates to `RestProxyService`. The proxy returns the integrated tool response body and content type while translating proxy failures to documented errors.

The documented Fleet MDM surface includes host, policy, query, and label operations. Live-query execution can be started, but live-query results cannot be read through this external proxy.

## Security and Tenant Isolation

### API-Key Authentication

`ExternalApiSecurityConfig` creates a stateless chain with CSRF, CORS, form login, HTTP Basic, logout, and request caching disabled. `ApiKeyAccessFilter` authenticates the `X-API-Key` request through the configured access resolver and tenant provider. `ExternalApiWebConfig` registers `ApiCallerArgumentResolver`, allowing controllers to receive the resolved caller as an `ApiCaller` argument without exposing authentication plumbing in method signatures.

`ExternalApiPaths` limits the key-only URL set to `/api/**` and `/tools/**`; OpenAPI documentation is intentionally outside this matcher.

### Operation Authorization

`ToolProxyAccess` maps Fleet resources to permissions:

| Fleet resource | Read permission | Write permission |
| --- | --- | --- |
| `hosts` | Devices view | Devices manage |
| `policies` | Monitoring view | Monitoring manage |
| `queries` | Monitoring view | Monitoring manage |
| `labels` | Monitoring view | Monitoring manage |
| Unmapped resources or tools | Settings manage | Settings manage |

`GET` and `HEAD` are reads. Other methods, including host refetch, are writes. API keys restricted to selected customers cannot use the tool proxy because the proxied tool runs with tenant-level scope and cannot safely preserve a customer-level restriction.

### Fleet Endpoint Guarding

`FleetProxyGuard` rejects calls that are not in the configured method-and-path allowlist. It also rejects path traversal segments, embedded separators, and path parameters. Every admitted call receives the pod tenant in the `X-Tenant-Id` header. A missing tenant identifier is an internal error rather than an unscoped request.

## Proxy Request Flow

```mermaid
flowchart TD
    Start["Proxy request"] --> Extract["Extract tool id and tool path"]
    Extract --> Select["Select tool policy"]
    Select --> Admit["Run endpoint allowlist and audit admission"]
    Admit --> Exists{{"Tool exists and is enabled?"}}
    Exists -->|"No"| NotFound["Return not found or bad request"]
    Exists -->|"Yes"| Resolve["Resolve configured API URL and preserve path encoding"]
    Resolve --> Headers["Add JSON headers, credentials, and tenant headers"]
    Headers --> Method{{"Read method?"}}
    Method -->|"Yes"| Forward["Forward request through pooled client"]
    Method -->|"No"| Audit["Run audited proxy call"]
    Audit --> Forward
    Forward --> Result["Return status, content type, and body"]
```

`RestProxyService` obtains the integrated tool, verifies that it is enabled, resolves its API URL through `ProxyUrlResolver`, adds credentials as a configured header or bearer token, and forwards the request. Credentials are masked in debug logs. Connection failures become `TOOL_UNREACHABLE`; response timeouts become `TOOL_TIMEOUT`; unsupported or invalid proxy conditions are surfaced as controlled API errors.

## Pagination and Validation

`ExternalCursors` makes invalid cursors fail with `400` rather than silently restarting at page one:

- General list cursors are opaque Base64 values decoded by the shared cursor codec.
- Conversation cursors encode an instant and entry identifier.
- Ticket list cursors must be valid MongoDB ObjectId values.
- Blank cursors mean the first page.

Most list endpoints default to 20 items and cap the page size at 100. `ExternalSorts` applies the same fail-loudly principle to customer sorting and rejects unknown fields instead of silently selecting a different order. Request DTO validation and Spring MVC parameter binding provide additional validation for enumerations, ranges, and required bodies.

## Response Model Conventions

External response DTOs are grouped by resource and intentionally separate from internal documents:

- Customer responses expose business identity, contract data, status, and activity timestamps.
- Device responses distinguish lifecycle status from connectivity and optionally include device tags.
- Ticket responses include lifecycle, assignments, requester and owner data, PSA references, attachments, notes, resolution fields, and alert deduplication state.
- Knowledge-base responses distinguish folders from articles and keep attachment content separate from metadata.
- Log responses expose summary data in lists and detailed event content in the detail response.
- Tool responses describe integration metadata and allowed endpoint information without exposing credentials.

Collection responses consistently carry the resource list, `PageInfo` where pagination applies, and a filtered count where the underlying query supplies one.

## Error and Audit Behavior

The OpenAPI customizer declares common errors for every grouped operation:

- `400` for invalid parameters, request bodies, cursors, or sort fields.
- `401` for missing or invalid API keys.
- `403` for insufficient permissions or a disallowed proxy endpoint.
- `404` for missing resources or resources outside the caller's permitted scope.
- `409` for domain conflicts such as invalid lifecycle transitions or unsafe archive operations.
- `429` when the gateway rate limit is exceeded.
- `500` for unexpected server failures.
- `502` when an integrated tool cannot be reached.
- `504` when an integrated tool times out.

Audit integration is visible throughout mutation and sensitive-read paths. Ticket and knowledge-base mutations perform pre-operation lookups, log detail reads record event context, tool credential views are recorded, and proxied tool calls are admitted and audited before forwarding.

## Dependencies and Runtime Relationships

External Api Service Core assembles functionality from other published OpenFrame artifacts in the same library repository rather than owning all domain persistence itself. The most important runtime relationships are:

- `openframe-api-lib` supplies organization, device, ticket, knowledge-base, log, tag, and tool services plus shared API input types.
- `openframe-core` supplies common exceptions, HTTP constants, cursor support, URL resolution, and utility behavior.
- `openframe-security-core` supplies permissions, access modes, role hierarchy, and security context behavior.
- `openframe-access` supplies API-key access resolution.
- `openframe-data-mongo-common`, `openframe-data-mongo-sync`, and related data artifacts supply domain documents, repositories, and services.
- `openframe-audit` supplies audit annotations and audit processing.
- `openframe-gateway-service-core` supplies gateway-side concepts that align with tenant and Fleet endpoint policy.
- `fleetmdm` supplies the integrated Fleet MDM artifact used by the controlled proxy path.

This module is consumed by the OpenFrame OSS Tenant service at Maven version `7.0.11` according to the repository ecosystem facts. The module itself is published at version `7.3.41`; consumers should align the artifact version with the service release they are building.

## Operational Considerations

- Configure `openframe.access.mode` deliberately. Enforce mode activates authentication and method authorization; shadow mode is observational; off disables this module's security chain.
- Configure the Fleet endpoint allowlist narrowly. The proxy policy is an allowlist, not a general-purpose HTTP tunnel.
- Ensure a tenant identifier is available for every proxied Fleet request.
- Size outbound connection pools and upstream capacity together. The client permits up to 50 total connections and waits up to 25 seconds for a response.
- Treat cursors as opaque. Clients should pass back `pageInfo.endCursor` without decoding or modifying it.
- Request a new signed attachment URL for each download because URLs are short-lived.
- Preserve the distinction between device lifecycle status and connectivity when building integrations.
- Use `updatedFrom` and ticket deduplication fields when synchronizing ticket systems so retries and missed updates can be handled safely.
