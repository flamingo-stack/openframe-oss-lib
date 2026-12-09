# External Api Service Core

The External Api Service Core module exposes the OpenFrame platform through a stable, API-key-authenticated REST surface. It adapts shared OpenFrame domain services into external-facing resources for customers, devices, tickets, knowledge-base content, logs, integrated tools, and tool-specific proxy calls.

The module is published as the Maven artifact `com.openframe.oss:openframe-external-api-service-core:7.3.41`. It is consumed by OpenFrame OSS Tenant, where it is used as part of the tenant-facing service runtime.

## Purpose And Scope

External Api Service Core provides four primary capabilities:

- **Resource APIs** under `/api/v1/**` for tenant-scoped business data and operations.
- **Integration proxying** under `/tools/{toolId}/**` for controlled requests to enabled integrated tools.
- **Contract normalization** through external DTOs, mappers, opaque cursors, validated sort fields, and consistent timestamp serialization.
- **API documentation and shared HTTP behavior** through OpenAPI configuration, common error responses, proxy timeouts, and the API caller argument resolver.

The controllers delegate domain behavior to services from the shared API, data, audit, security, and core libraries. They do not implement persistence directly. This keeps external behavior aligned with dashboard behavior for operations such as ticket lifecycle transitions, knowledge-base validation, customer archiving, and audit recording.

## Architecture Overview

```mermaid
flowchart LR
    Client["External API Client"] --> Auth["API Key Authentication"]
    Auth --> Controllers["REST Controllers"]
    Controllers --> Validation["Cursor, Sort, And Request Validation"]
    Controllers --> Services["Shared Domain Services"]
    Services --> Data["Mongo, Pinot, Redis, And Other Data Services"]
    Controllers --> DTOs["External Response DTOs"]
    DTOs --> Client
    Controllers --> Proxy["Rest Proxy Service"]
    Proxy --> Tool["Enabled Integrated Tool"]
    Config["OpenAPI And HTTP Configuration"] --> Controllers
```

At runtime, the external request is authenticated before the controller method receives an `ApiCaller`. The controller resolves the caller’s user context when a shared domain service requires an `AuthPrincipal`, validates external pagination or sorting inputs, invokes the shared service, and maps the result to an external response DTO.

## Request Processing Model

```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant Gateway as "Gateway Or Spring MVC"
    participant Controller as "External Controller"
    participant Service as "Shared Domain Service"
    participant Mapper as "External Mapper"
    participant Client2 as "API Client"

    Client->>Gateway: Request with X-API-Key
    Gateway->>Controller: Authenticated request and ApiCaller
    Controller->>Controller: Validate request, cursor, and sort inputs
    Controller->>Service: Invoke tenant-scoped domain operation
    Service-->>Controller: Domain result
    Controller->>Mapper: Convert domain result to external DTO
    Mapper-->>Controller: External response
    Controller-->>Client2: JSON response and HTTP status
```

## Public API Surface

The OpenAPI group is named `external-api`. It includes `/tools/**`, `/test/**`, and `/api/v1/**`, while excluding `/actuator/**` and `/api/core/**`. The configured server base path is `/external-api`.

### Authentication And Rate Limits

The OpenAPI contract declares API-key authentication through the `X-API-Key` header. The documented format is:

```text
X-API-Key: ak_your_key_id.sk_your_secret_key
```

The API documentation describes default rate limits of 100 requests per minute, 1,000 per hour, and 10,000 per day. Responses may include the corresponding `X-RateLimit-*` headers. Common OpenAPI responses are added to every grouped operation:

- `400` for invalid parameters, bodies, or cursors.
- `401` for a missing or invalid API key.
- `429` for an exceeded rate limit.
- `500` for an internal server error.

Resource-specific operations add responses such as `403`, `404`, `409`, `502`, and `504` where applicable.

### Customers

`CustomerController` maps `/api/v1/customers` to the organization domain while presenting organizations as customers. The external customer identifier is the business identifier returned in the response; the internal database identifier is not exposed.

Supported operations include:

- `GET /api/v1/customers` for cursor-paginated listing with category, employee-count, contract, status, activity, search, and sorting filters.
- `GET /api/v1/customers/{id}` for one customer.
- `POST /api/v1/customers` to create a customer.
- `PUT /api/v1/customers/{id}` for partial updates.
- `GET /api/v1/customers/{id}/can-archive` to check device-based archive eligibility.
- `PATCH /api/v1/customers/{id}/status` to activate or archive a customer.

Archiving is rejected by the shared organization domain when active devices prevent the transition. Customer list responses include `filteredCount` and `PageInfo`; the documented customer sort fields are `name`, `createdAt`, and `updatedAt`.

### Devices

`DeviceController` maps `/api/v1/devices` to device services and tag services. Device lifecycle status is distinct from connectivity:

- Lifecycle status uses values such as `PENDING`, `MANAGED`, `PENDING_DELETION`, `DELETED`, and `ARCHIVED`.
- Connectivity uses `ONLINE` or `OFFLINE` and represents whether the agent is currently communicating.
- `clientOutdated` identifies clients below the minimum supported version.

Supported operations include:

- `GET /api/v1/devices` with lifecycle, connectivity, client-version, type, operating-system, customer, tag, search, pagination, and sorting filters.
- `GET /api/v1/devices/{machineId}` for detailed device information and tags.
- `GET /api/v1/devices/filters` for available filter facets and counts.
- `PATCH /api/v1/devices/{machineId}` to set `DELETED` or `ARCHIVED` status.
- `PATCH /api/v1/devices/{machineId}/nickname` to set or clear a nickname.

Tag loading is optional for list requests. If `includeTags=true`, tag retrieval is attempted and a mapper response containing tags is returned; a tag-loading failure is logged and the device response is still returned without tags.

### Tickets

`TicketController` maps `/api/v1/tickets` to the shared ticket services. It resolves the API key owner to an `AuthPrincipal`, so ticket numbering, lifecycle rules, notifications, permissions, and tenant scoping remain consistent with the dashboard.

Supported operations include:

- List tickets with status, customer, assignee, tag, search, cursor, and sort filters.
- Retrieve filter options, statuses, tags, and statistics.
- Retrieve, create, and partially update tickets.
- Transition a ticket to an available status.
- Assign or unassign a ticket.
- Unlink its device or customer.
- Add or remove tags.
- Add, update, or delete internal notes.

Single-ticket responses can include available transitions, tags, attachments, notes, assignment, resolution, and AI-assistance state. Ticket list cursors are raw Mongo `ObjectId` values and are validated by `ExternalCursors.requireTicketCursor`.

### Knowledge Base

`KnowledgeBaseController` maps `/api/v1/knowledge-base` to shared knowledge-base services and preserves dashboard rules for parent validation, folder movement, article status, tags, assignments, and attachments.

The API supports:

- Listing root or nested items with type, status, tag, search, and cursor filters.
- Reading a folder or article, including article content, tags, and attachment metadata.
- Moving items between folders.
- Adding and removing item tags.
- Listing folders as a flat, name-ordered collection that clients can assemble into a tree using `parentId`.
- Creating, renaming, and deleting folders.
- Listing archived articles.
- Creating, updating, publishing, unpublishing, archiving, and restoring articles.
- Listing tags globally or within a folder subtree.
- Creating signed attachment upload URLs, generating download URLs, and deleting attachments.

Articles are archived rather than hard-deleted. Active item listings omit archived articles, while `/articles/archived` exposes them explicitly. Attachment creation returns metadata immediately and a short-lived signed upload URL; the client uploads bytes directly to that URL using the same content type.

### Logs

`LogController` maps `/api/v1/logs` to log query and detail services. It supports filtering by date range, timestamp range, tool type, event type, severity, customer, device, and search text. Results are cursor-paginated and include `LogResponse` entries and `PageInfo`.

`GET /api/v1/logs/filters` returns available event types, tool types, severities, and customers. `GET /api/v1/logs/details` retrieves full event content using the ingest day, tool type, event type, timestamp, and tool event ID.

Log list and detail reads use the audit module through `@Audited`, including conditional list auditing and event-level target metadata. Log DTOs expose event identity, source tool, severity, device and customer context, execution provenance, summary, and timestamps.

### Integrated Tools

`ToolController` maps `/api/v1/tools` to the shared `ToolService`. It provides:

- `GET /api/v1/tools` with enabled, type, name/description search, category, platform category, and sorting filters.
- `GET /api/v1/tools/filters` for available tool filter values.

Tool reads record credential-view audit metadata through `AuditRecorder` and `ToolCredentialParts`. Tool responses describe URLs, type classification, categories, enablement, credentials, layer presentation, health checks, timeouts, and allowed proxy endpoints.

### Integration Proxy

`IntegrationController` maps `/tools/{toolId}/**` to `RestProxyService` and accepts GET, HEAD, POST, PUT, PATCH, DELETE, and OPTIONS requests. The proxy:

1. Looks up the integrated tool by key.
2. Rejects missing or disabled tools.
3. Resolves the configured API URL while preserving the incoming path and query string.
4. Builds JSON-oriented headers and injects the configured tool credential.
5. Applies Fleet tenant and endpoint guards when the tool is Fleet MDM.
6. Executes the request through the pooled Apache HTTP client.
7. Returns the upstream status and content type with the upstream response body.

Proxy failures are expressed as `502` for unreachable tools and `504` for response timeouts. Fleet endpoint policy failures return `403` with an endpoint-not-allowed condition. The controller documents the supported Fleet host, policy, query, and label paths; unsupported methods or paths are rejected by the Fleet guard.

## Configuration Components

### External Api Jackson Configuration

`ExternalApiJacksonConfig` registers an `Instant` serializer for the external API. Values are truncated to milliseconds and emitted as UTC ISO-8601 strings with exactly three fractional digits, such as `2024-01-15T10:00:00.000Z`. This prevents a mismatch between nanosecond-precision in-memory values and millisecond-precision Mongo values.

### Fleet Proxy Properties

`FleetProxyProperties` binds `openframe.fleet.multi-tenancy` and exposes:

- `enabled`, defaulting to `false`.
- `allowedEndpoints`, defaulting to an empty list.

These properties support the Fleet-specific proxy guard used by `RestProxyService`.

### OpenAPI Configuration

`OpenApiConfig` defines the API title, description, version `1.3.0`, contact, MIT license metadata, `/external-api` server, API-key security scheme, resource group, and common responses. The description also records the device status/connectivity contract change: connectivity is now filtered separately from lifecycle status.

### Tool Proxy HTTP Client

`ToolProxyHttpClientConfig` creates the pooled HTTP client used for integration proxying. Its defaults are:

| Setting | Value |
|---|---:|
| Connection timeout | 2 seconds |
| Response timeout | 25 seconds |
| Connection lease timeout | 3 seconds |
| Maximum connections per route | 20 |
| Maximum total connections | 50 |

The public `create` method allows tests or specialized callers to construct a client with different connection and response timeouts while retaining the shared pool limits.

### Web MVC Argument Resolution

`ExternalApiWebConfig` registers `ApiCallerArgumentResolver` as a Spring MVC argument resolver. This allows controller methods to receive an `ApiCaller` parameter without exposing authentication plumbing in the external method signature.

## Pagination And Validation

External list APIs use `PageInfo` and opaque cursors. `ExternalCursors.decodeBase64` treats a missing or blank cursor as the first page and rejects undecodable values with a `400` response instead of silently restarting pagination. Ticket cursors are intentionally stricter: they must be valid Mongo `ObjectId` values.

`ExternalSorts.requireCustomerSortField` applies the same fail-loudly principle to customer sorting. Blank values select the default order; unsupported values produce a validation error listing the permitted fields. Other controllers delegate sort validation to the shared `SortInput` and domain services.

Most list endpoints constrain `limit` to a default of 20 and a maximum of 100. External response DTOs generally contain a resource collection, `filteredCount` where supported, and `PageInfo`.

## External DTO Model

The DTO packages define the public response contract independently of internal documents:

- `customer` contains customer records and paginated collections.
- `device` contains device records, tags, filter facets, and paginated collections.
- `ticket` contains tickets, statuses, tags, notes, attachments, statistics, and filters.
- `knowledgebase` contains folders, articles, tags, attachments, and paginated collections.
- `audit` contains log summaries, detailed logs, filters, and pagination.
- `tool` contains integrated tool records, credentials, URLs, and filter collections.

DTOs use Swagger `@Schema` metadata to describe identifiers, lifecycle values, timestamp semantics, and whether fields are list-only or detail-only. Mappers isolate these representations from the shared Mongo documents and service result types.

## Security And Audit Boundaries

The module assumes API-key authentication is established by the surrounding application and receives the authenticated caller through `ApiCaller`. Controllers pass the caller identity to shared services directly or resolve it to an `AuthPrincipal` through `ApiKeyPrincipalResolver`.

Audit-sensitive operations include:

- Log list and detail reads through the audit aspect.
- Integrated tool reads through credential-view audit recording.
- Tool proxy requests through the caller-aware controller logging and downstream tool authorization.

Proxy credential headers are masked in debug logging. Supported credential forms are a named header, a bearer token, or no credential. The proxy never logs the actual credential value.

## Error And Failure Behavior

The module uses shared OpenFrame exception types and controller-level response metadata. Important failure categories are:

- Invalid input, cursor, or sort field: `400`.
- Missing or invalid API key: `401`.
- Insufficient permission or disallowed Fleet endpoint: `403`.
- Missing resource or unavailable tenant-scoped object: `404`.
- Invalid state transition or forbidden relationship: commonly `409`.
- Integrated tool unreachable: `502`.
- Integrated tool response timeout: `504`.
- Unexpected internal failures: `500`.

The exact error body is supplied by the surrounding OpenFrame exception handling layer; controller annotations document the expected status and, where applicable, `ErrorResponse` schema.

## Component Responsibilities

| Area | Components | Responsibility |
|---|---|---|
| Configuration | `ExternalApiJacksonConfig`, `FleetProxyProperties`, `OpenApiConfig`, `ToolProxyHttpClientConfig` | Serialization, Fleet proxy settings, API documentation, and outbound HTTP behavior |
| Resource controllers | `CustomerController`, `DeviceController`, `TicketController`, `KnowledgeBaseController`, `LogController`, `ToolController` | External REST operations and translation into shared service calls |
| Integration controller | `IntegrationController` | Dynamic tool proxy endpoint and proxy error mapping |
| Proxy service | `RestProxyService` | Tool lookup, URL resolution, credential injection, Fleet policy, and outbound calls |
| Pagination and sorting | `ExternalCursors`, `ExternalSorts` | Strict external input validation |
| DTOs | `customer`, `device`, `ticket`, `knowledgebase`, `audit`, and `tool` packages | Stable public response schemas |
| Mapping base | `BaseRestMapper` and concrete mappers | Conversion from internal service results to external DTOs |
| Web integration | `ExternalApiWebConfig` | Registration of the `ApiCaller` MVC argument resolver |

## Dependency Relationships

The module is a façade over shared OpenFrame capabilities rather than an isolated application. Its main dependency relationships are:

```mermaid
flowchart TD
    ExternalApi["External Api Service Core"] --> ApiLib["OpenFrame API Library"]
    ExternalApi --> DataServices["Mongo, Pinot, Redis, And NATS Data Modules"]
    ExternalApi --> Security["Security And API Key Context"]
    ExternalApi --> Audit["Audit Module"]
    ExternalApi --> Core["Core Exceptions, Pagination, And Proxy URL Resolution"]
    ExternalApi --> HttpClient["Apache HTTP Client"]
    ApiLib --> DataServices
    Controllers["Resource Controllers"] --> ApiLib
    ProxyService["Rest Proxy Service"] --> Core
    ProxyService --> HttpClient
    ProxyService --> IntegratedTools["Integrated Tool APIs"]
```

The API, data, audit, and security modules are therefore part of the effective runtime behavior. Changes to shared service contracts, principal resolution, tenant filtering, document status enums, or mapper inputs can change this module’s public behavior even when no external controller changes.

## Operational Considerations

- Keep cursor values opaque to clients. Clients should send back `pageInfo.endCursor` without decoding or modifying it.
- Treat lifecycle status and connectivity as separate device concepts.
- Use the detail endpoints when article content, ticket notes, or full log content is required; list responses intentionally remain lighter.
- Configure Fleet proxy enablement and allowed endpoints explicitly before exposing `/tools/fleetmdm-server/**`.
- Monitor proxy connection-pool utilization, connection timeouts, response timeouts, and upstream `502` or `504` rates.
- Preserve millisecond UTC timestamp formatting when adding new response fields based on `Instant`.
- Preserve API-key and credential-view audit behavior when adding endpoints that expose tools, logs, or other sensitive tenant data.

## Source Locations

The module source is located in the repository at [`openframe-external-api-service-core`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-external-api-service-core/src/main/java/com/openframe/external). The published repository is [flamingo-stack/openframe-oss-lib](https://github.com/flamingo-stack/openframe-oss-lib).
