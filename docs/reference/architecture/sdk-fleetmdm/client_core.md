# Client Core

Client Core is the HTTP client layer of the Fleet MDM SDK. It provides a typed Java facade over Fleet's REST API for host management, osquery execution, scheduled queries, policies, software inventory, vulnerabilities, disk encryption, and Windows MDM profiles. It also centralizes authentication headers, tenant scoping, JSON conversion, response validation, and exception translation.

The module is implemented primarily by `FleetMdmClient` and the startup configuration guard `FleetTenantHeader`. Domain request and response objects are supplied by the SDK model layer.

## Purpose and Scope

Client Core is designed for service code that needs to call Fleet MDM without constructing raw HTTP requests. Its responsibilities are:

- Build Fleet REST paths, query parameters, JSON bodies, and HTTP methods.
- Apply bearer authentication and, when configured, the `X-Tenant-Id` header.
- Deserialize Fleet responses into typed SDK models.
- Normalize missing collection fields to empty collections where appropriate.
- Translate HTTP, transport, interruption, validation, and malformed-response failures into SDK exceptions.
- Offer both blocking methods and `CompletableFuture`-based methods for selected high-latency or collection operations.
- Enforce tenant requirements for Windows MDM profile operations.

The module does not implement Fleet persistence, business workflows, websocket live-query result streaming, or the model classes themselves. A live-query call creates a Fleet campaign; result delivery remains asynchronous through Fleet's live-query infrastructure.

## Architectural Position

Client Core sits between OpenFrame services and Fleet MDM. Callers work with Java methods and SDK model types, while `FleetMdmClient` translates those calls into Fleet API requests.

```mermaid
flowchart LR
    Caller["OpenFrame Service"] --> Client["FleetMdmClient"]
    Guard["FleetTenantHeader"] --> Client
    Client --> Headers["Authorization and Tenant Headers"]
    Client --> Mapper["Shared Jackson ObjectMapper"]
    Client --> Http["Java HttpClient"]
    Http --> Fleet["Fleet MDM REST API"]
    Fleet --> Http
    Http --> Client
    Client --> Models["Typed SDK Models"]
    Models --> Caller
```

`FleetMdmClient` uses Java's standard `HttpClient`; it does not require a framework-specific HTTP abstraction. A reusable, thread-safe Jackson mapper is shared across requests and is configured for compatibility with the SDK's expected Jackson 2 behavior, including lenient primitive null handling and declaration-order serialization.

## Core Components

### Fleet Mdm Client

`FleetMdmClient` is the main public API. It stores four pieces of connection state:

| State | Purpose |
| --- | --- |
| Base URL | Fleet server origin used to prefix every relative API path. |
| API token | Sent as a bearer token in the `Authorization` header. |
| Tenant ID | Optional tenant scope sent as `X-Tenant-Id`. |
| HTTP client | Java `HttpClient` used for blocking and asynchronous requests. |

There are public constructors for normal use and package-private constructors that accept a supplied `HttpClient`, making transport behavior replaceable in unit tests. The two-argument constructor creates a default Java HTTP client. The tenant-aware constructor preserves the tenant ID and adds it only when it is nonblank.

### Fleet Tenant Header

`FleetTenantHeader.validate` is a startup-time configuration guard. When multi-tenancy is enabled, it rejects a missing or blank tenant ID with `IllegalStateException`. When multi-tenancy is disabled, it returns the tenant value unchanged, including `null` or blank values.

The guard is deliberately separate from header construction. `FleetMdmClient` remains safe for single-tenant Fleet deployments, while tenant-pinned operations fail early when the deployment explicitly requires tenant isolation.

### Internal Functional Boundaries

The client uses small internal functional interfaces and records to keep request mechanics consistent:

- `FleetCall<T>` allows checked transport and parsing failures to be wrapped in one place.
- `ResponseParser<T>` parses response bodies for reusable host-assignment operations.
- `DiskEncryptionHosts` reports the number of affected, added, and lifted encryption hosts.
- `WindowsProfile` represents a saved Windows MDM profile.
- `WindowsProfileHostStatus` represents the latest status for a profile recipient.
- `HostAssignmentAction` gives assignment and removal operations consistent action text.

## Request Lifecycle

Most blocking operations follow the same pipeline: validate arguments, construct a relative path, serialize a body if needed, add headers, send the request, validate the HTTP response, and deserialize the response.

```mermaid
flowchart TD
    Start["Public Client Method"] --> Validate["Validate Arguments and Tenant Scope"]
    Validate --> Build["Build Path, Query Parameters, and JSON Body"]
    Build --> Headers["Add Bearer and Optional Tenant Headers"]
    Headers --> Send["Send Request with Java HttpClient"]
    Send --> Status{"HTTP Status Successful?"}
    Status -->|"Yes"| Parse["Parse JSON into SDK Model or Primitive"]
    Status -->|"No"| ApiError["Create FleetMdmApiException"]
    Parse --> Return["Return Typed Result"]
    ApiError --> Wrap["Preserve or Wrap in FleetMdmException"]
    Wrap --> Failure["Propagate Failure"]
    Return --> End["Complete Operation"]
```

The common `call` wrapper preserves `FleetMdmApiException`, re-arms the interrupt flag before wrapping `InterruptedException`, preserves existing `FleetMdmException` instances, and wraps other failures as `FleetMdmException`. Some asynchronous methods perform equivalent wrapping through failed futures and completion-stage parsing handlers.

## API Capability Areas

### Host Discovery and Lifecycle

Host methods cover direct lookup, flexible identifier lookup, search, counting, software inventory, deletion, and host commands.

| Capability | Representative methods | Fleet behavior |
| --- | --- | --- |
| Lookup by numeric ID | `getHostById` | Returns `null` for a missing host. |
| Lookup by identifier | `getHostByIdentifier` | Encodes the identifier and throws `FleetMdmNotFoundException` when no host matches. Fleet may match hostname, osquery host ID, node key, UUID, or serial. |
| Search | `searchHosts` overloads | Supports query, pagination, ordering, software filters, vulnerability filters, and optional software population. A null host list becomes an empty list. |
| Count | `countHosts` | Reads the numeric `count` field from the response. |
| Software inventory | `listHostSoftware` | Supports page and page size; a missing host returns `null`. |
| Delete | `deleteHost` | Returns `false` for a missing host and `true` for a successful deletion. |
| Host commands | `lockHost`, `wipeHost` | Sends a command-specific POST body and reports a missing host as `FleetMdmNotFoundException`. |

Search query values and ordering values are URL-encoded. The builder only emits nonblank optional strings and non-null numeric filters, preventing accidental empty query parameters.

### Osquery Execution and Schema Search

`runQuery` executes an osquery statement against one host with a 90-second request timeout. The query must be nonblank. The synchronous method returns `QueryResult`; if Fleet omits the query from its response, the client restores the submitted query in the result.

`runQueryAsync` uses `HttpClient.sendAsync` and returns a `CompletableFuture<QueryResult>`. Response status validation and parsing failures complete the future exceptionally. The underlying future can be cancelled to attempt cancellation of the in-flight request.

`searchOsquerySchema` builds an encoded schema search request with a required query and optional platform and limit parameters. It returns `OsquerySchemaSearchResponse`.

### Enroll Secret and Fleet Configuration

`getEnrollSecret` reads the first secret from Fleet's `spec.secrets` response structure. A successful HTTP response with no usable secret is treated as a malformed Fleet response rather than silently returning an empty value.

`isWindowsMdmEnabled` reads `mdm.windows_enabled_and_configured` from Fleet configuration and requires the field to be a JSON boolean. `setWindowsMdmServerUrl` rejects a blank URL before issuing a PATCH request to Fleet configuration.

### Scheduled Queries

Scheduled query methods support the complete saved-query lifecycle:

- Create with `createScheduledQuery` and `createScheduledQueryAsync`.
- Read with `getScheduledQuery` and `getScheduledQueryAsync`.
- List with synchronous and asynchronous methods.
- Update with `updateScheduledQuery` and `updateScheduledQueryAsync`.
- Delete with `deleteScheduledQuery` and `deleteScheduledQueryAsync`.
- Assign and remove host targets with synchronous and asynchronous methods.
- Create a distributed live-query campaign with `runLiveQueryAsync`.

The default list operation excludes OpenFrame-managed queries. Callers can request managed queries explicitly with `listScheduledQueries(true)`. Number-based pagination is available through `listScheduledQueriesPageAsync`; the implementation uses ascending ID ordering and page parameters because Fleet's query endpoint does not support the same `after` behavior as the policy endpoint.

Host assignment rejects a null or empty host list locally. The regular assignment operation fails as a whole if Fleet encounters an unknown host. `addQueryHostsSkippingUnknown` requests Fleet's `skip_unknown` behavior and returns Fleet's detailed `AddQueryHostsResult` when supported.

### Policies

Policy methods support retrieval, creation, listing, updating, deletion, host assignment, and asynchronous equivalents:

- `getPolicyById` is a compatibility-style lookup that returns `null` for HTTP 404.
- `getPolicy` performs the standard response validation path.
- `createPolicy`, `updatePolicy`, and their asynchronous variants deserialize the nested `policy` response field.
- `listPolicies` normalizes an absent or null `policies` field to an empty list.
- `deletePolicyAsync` uses Fleet's batch delete endpoint with a single policy ID.
- Host associations are modified through Fleet's policy host endpoint and return the reported added or removed count.

Policy and scheduled-query operations use request DTOs from the model layer, so request validation and serialization remain separate from transport concerns.

### Software and Vulnerability Inventory

The inventory methods expose Fleet's software and vulnerability endpoints:

- `listSoftwareTitles` supports pagination, text search, ordering, vulnerability filtering, and team filtering.
- `getSoftwareTitle` returns `null` when the title is missing.
- `getSoftwareVersion` returns `null` for a missing version.
- `listVulnerabilities` supports pagination, text search, ordering, exploit filtering, and team filtering.
- `getVulnerability` returns `null` for HTTP 404 and HTTP 204. HTTP 204 represents a CVE known to Fleet but present on none of the tenant's hosts.
- `getVulnerability` also enriches the vulnerability object with the response's `software` collection.

Optional filters are only added when present and meaningful, and text parameters are URL-encoded.

### Disk Encryption

The disk-encryption API supports reading a host's encryption key and replacing the set of hosts required to encrypt:

- `getHostEncryptionKey` validates the nested key, timestamp, and optional key protector ID.
- An unreadable JSON body, missing key, missing timestamp, or invalid timestamp produces `FleetMdmException`.
- `replaceHostDiskEncryption` sends host IDs and a generation, optionally including `max_lift`.
- The response is converted into `DiskEncryptionHosts`, containing `hosts`, `added`, and `lifted` counts.

The generation value is passed through to Fleet so the server can apply its concurrency and replacement rules. A null host ID list is rejected before sending a request.

### Windows MDM Profiles

Windows profile methods are tenant-scoped. Every profile operation validates that a nonblank tenant ID is configured, and profile IDs must match the expected `w`-prefixed UUID format.

Supported operations are:

- Create, list, read, and delete profiles.
- Replace profile host assignments with an assignment generation.
- Read per-host profile statuses.
- Retry delivery for one host.
- Count enrolled hosts.
- List enrolled host IDs.

The enrolled-host count endpoint accepts `include_host_ids` for the ID-list operation. Profile responses are represented by the nested `WindowsProfile` and `WindowsProfileHostStatus` records rather than exposing raw JSON nodes to callers.

```mermaid
flowchart TD
    Config["Deployment Configuration"] --> Validate["FleetTenantHeader.validate"]
    Validate --> Client["Tenant-Pinned FleetMdmClient"]
    Client --> ProfileCheck["Require Tenant and Validate Profile ID"]
    ProfileCheck --> ProfileRequest["Windows Profile Request"]
    ProfileRequest --> Fleet["Fleet Windows MDM API"]
    Fleet --> ProfileResponse["Profile or Host Status Response"]
```

## Synchronous and Asynchronous Execution

Blocking methods use `HttpClient.send` and generally apply a 30-second timeout through the shared request builder. Host query execution uses a longer 90-second timeout because Fleet must execute osquery on a target machine.

Asynchronous methods use `HttpClient.sendAsync` and return `CompletableFuture` values. They are available for:

- Host query execution.
- Policy creation, listing, reading, updating, deletion, and host association changes.
- Scheduled query creation, listing, reading, updating, deletion, and host association changes.
- Live-query campaign creation.

Asynchronous parsing happens in `thenApply` stages. Serialization or request-construction failures are represented by already-failed futures rather than thrown synchronously in most asynchronous methods. Argument validation for some operations also produces failed futures, so callers should handle both exceptional completion and normal return values consistently.

## Authentication and Tenant Isolation

Every request built through the shared request path includes:

```text
Authorization: Bearer <API token>
Accept: application/json
```

Requests with a nonblank tenant ID also include:

```text
X-Tenant-Id: <tenant ID>
```

The tenant header is value-driven. A blank tenant ID is not sent. This allows a client to communicate with a single-tenant Fleet deployment without adding an unnecessary header, while tenant-required Windows profile operations explicitly reject the configuration locally.

A 401 response is converted to `FleetMdmApiException`, commonly with an authentication-focused message. The exception retains the HTTP status and response body so callers can distinguish authentication or tenant problems from parsing and transport failures.

## Response and Error Handling

The client uses a small exception family to preserve useful failure categories:

| Exception | Meaning |
| --- | --- |
| `FleetMdmArgumentException` | Caller supplied an invalid or missing argument, such as a blank query, empty host list, invalid profile ID, or missing tenant for a profile operation. |
| `FleetMdmApiException` | Fleet returned a non-success HTTP status. The exception carries status information and, where available, a parsed reason from `errors[0].reason` or `message`. |
| `FleetMdmNotFoundException` | A domain-specific not-found condition, used by operations such as identifier lookup, host commands, and missing encryption keys. |
| `FleetMdmException` | General transport, interruption, serialization, malformed-response, or operation failure. |

Successful responses are defined as HTTP statuses from 200 inclusive through 300 exclusive. JSON helper methods enforce required response fields when the method contract needs them, while collection helpers convert absent or null arrays into empty arrays.

The client intentionally distinguishes not-found behavior by operation. Some read methods return `null`, some return `false` for deletion, and domain-sensitive operations throw a not-found exception. Callers should follow the individual method contract rather than assuming one universal 404 policy.

## Data Flow for a Scheduled Query

The following flow shows how a service can create a query, associate hosts, and later execute or remove it. The client is responsible only for the Fleet calls; scheduling and application-level orchestration remain outside the module.

```mermaid
sequenceDiagram
    participant Service as "OpenFrame Service"
    participant Client as "FleetMdmClient"
    participant Fleet as "Fleet MDM"
    Service->>Client: "createScheduledQuery(request)"
    Client->>Fleet: "POST /api/v1/fleet/queries"
    Fleet-->>Client: "query JSON"
    Client-->>Service: "Query"
    Service->>Client: "addQueryHosts(queryId, hostIds)"
    Client->>Fleet: "POST /api/v1/fleet/queries/{id}/hosts"
    Fleet-->>Client: "added count"
    Client-->>Service: "number of hosts added"
    Service->>Client: "runLiveQueryAsync(request)"
    Client->>Fleet: "POST /api/v1/fleet/queries/run"
    Fleet-->>Client: "campaign descriptor"
    Client-->>Service: "CompletableFuture<LiveQueryCampaign>"
```

## Validation and Encoding Rules

Client Core performs local checks before network calls where the contract is explicit:

- Host identifiers must be nonblank.
- Osquery statements must be nonblank.
- Host assignment lists must be non-null and nonempty.
- Windows MDM server URLs must be nonblank.
- Windows profile IDs must match the expected profile ID pattern.
- Windows profile operations require a tenant-pinned client.
- Live-query requests must specify either an inline query or a saved query ID.

Query-string values are URL-encoded with UTF-8. Identifier lookup additionally replaces the form-encoding plus sign with `%20` so spaces are represented in URI form. JSON payloads are serialized centrally with the shared mapper, avoiding hand-built JSON strings.

## Operational Considerations

### Thread Safety

The client keeps immutable connection configuration and uses Java's thread-safe `HttpClient`. The Jackson mapper is static and reusable. A single client instance can therefore be shared by concurrent callers, provided the configured token and tenant scope are appropriate for all of them.

### Testing

The package-private constructor accepting a custom `HttpClient` is intended for unit tests. Tests can provide a controlled transport implementation and verify request paths, methods, headers, bodies, status handling, and response parsing without requiring a live Fleet server.

### Cancellation and Interrupts

Asynchronous calls expose `CompletableFuture` cancellation semantics inherited from Java's HTTP client. Blocking calls convert interruptions to `FleetMdmException` after restoring the thread's interrupt flag. This preserves shutdown and cancellation signals for higher-level code.

### Fleet Version Differences

The client uses both `/api/v1` and `/api/latest` Fleet paths because the Fleet API surface exposes different capabilities under those versions. It also accounts for endpoint-specific pagination and response conventions, including query pagination by page number and policy pagination by an ordered `after` ID.

## Extension Guidelines

When adding a new Fleet operation to Client Core:

1. Add a named endpoint constant near the related endpoint constants.
2. Validate caller arguments before sending a request.
3. Use `buildRequest` and `sendRequest` for standard operations so authentication, tenant headers, content type, and timeout behavior remain consistent.
4. Route blocking failures through `call` unless the method has a deliberate special contract.
5. Use `checkResponse` for standard status handling and preserve domain-specific 404 behavior where required.
6. Parse required fields with `requireNode` and optional collections with `listNodeOrEmpty`.
7. Add asynchronous variants only when the operation benefits from nonblocking execution, and represent construction or parsing failures as exceptional future completion.
8. Return typed model objects or small domain records rather than exposing raw JSON nodes.
9. Add tests using the injectable `HttpClient` constructor for success, validation, status, malformed JSON, and tenant scenarios.

## Summary

Client Core is the Fleet MDM integration boundary for the SDK. `FleetMdmClient` provides a typed, authenticated, tenant-aware REST API with consistent serialization and failure handling, while `FleetTenantHeader` catches tenant configuration errors during startup. Together they support the main Fleet workflows needed by OpenFrame services, from host operations and osquery to policy management, software and vulnerability inventory, disk encryption, and Windows MDM profile delivery.
