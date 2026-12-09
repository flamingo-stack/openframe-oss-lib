# Sdk Fleetmdm

## Overview

The Sdk Fleetmdm module is a Java client library for Fleet MDM's REST API. It gives OpenFrame services a typed, reusable integration for host inventory, osquery execution, scheduled queries, live-query campaigns, policies, software inventory, vulnerability data, enrollment secrets, and Windows device wipe operations.

The module is published as the Maven artifact `com.openframe.oss:fleetmdm` at version `7.3.41`. It is consumed by OpenFrame OSS Tenant as version `7.0.11`, according to the repository's generated ecosystem facts.

The public surface has two layers:

- `FleetMdmClient` owns HTTP transport, authentication headers, tenant routing, request construction, response parsing, synchronous operations, and asynchronous operations.
- Model classes in `com.openframe.sdk.fleetmdm.model` represent request bodies, response envelopes, host inventory, software, vulnerabilities, policies, queries, and osquery schema metadata.

`FleetTenantHeader` provides a startup-time configuration guard for deployments that enable Fleet multi-tenancy.

## Architecture Overview

The client is deliberately thin: it maps Java methods to Fleet API paths and translates JSON responses into typed models. It uses Java's `HttpClient` and a reusable Jackson `ObjectMapper`. Most synchronous calls pass through one exception boundary, while asynchronous calls return `CompletableFuture` instances that complete exceptionally on transport, HTTP, validation, or parsing failures.

```mermaid
flowchart LR
    Caller["OpenFrame service"] --> Client["FleetMdmClient"]
    Guard["FleetTenantHeader"] --> Client
    Client --> Headers["Bearer and tenant headers"]
    Client --> Http["Java HttpClient"]
    Http --> Fleet["Fleet MDM REST API"]
    Fleet --> Json["JSON responses"]
    Json --> Mapper["Jackson mapper"]
    Mapper --> Models["Typed SDK models"]
    Fleet -.-> Stream["Live-query websocket"]
    Stream -.-> Campaign["LiveQueryCampaign status"]
```

### Runtime Boundaries

1. A caller constructs `FleetMdmClient` with the Fleet base URL and API token. A tenant identifier can be supplied for shared Fleet deployments.
2. Public methods validate required arguments, build a relative API path, and add `Authorization: Bearer ...` and `Accept: application/json` headers. A nonblank tenant identifier adds `X-Tenant-Id`.
3. Synchronous methods use a 30-second default request timeout. Direct host queries use 30 seconds, and host osquery execution uses a 90-second timeout.
4. HTTP failures become `FleetMdmApiException` instances with the status code, response body, and, when available, an API reason or message.
5. Transport, interruption, and parsing failures become `FleetMdmException` instances. Interrupted threads are re-interrupted before the exception is raised.
6. JSON payloads are deserialized into the module's model classes. Unknown JSON properties are ignored by response models to preserve compatibility with Fleet response extensions.

## Main Client Capabilities

### Host Inventory and Search

`FleetMdmClient` supports several host lookup patterns:

- `getHostById(long)` fetches a host by numeric ID and excludes software from the host response.
- `getHostByIdentifier(String)` searches using Fleet's identifier endpoint. Fleet may match hostname, osquery host ID, node key, UUID, or serial number, so callers should verify the returned field when the identifier type matters.
- `searchHosts(HostSearchRequest)` supports query text, zero-based pagination, page size, ordering, software title and version filters, CVE filtering, and optional software population. Convenience overloads accept only a query or a query with pagination.
- `countHosts(HostSearchRequest)` returns the server-side host count for the same search dimensions.
- `listHostSoftware(long, int, int)` retrieves paged software inventory for one host and returns `null` for a missing host.
- `getHostVulnerabilityInventoryById(long)` retrieves the host representation used for vulnerability inventory.
- `wipeHost(long, WindowsWipeType)` sends a Windows wipe request and reports a missing host as `FleetMdmNotFoundException`.

Host search results use `HostSearchResponse`, which retains the result list and the server's page, page size, ordering, and query metadata. `Host` contains identity, operating-system, agent, hardware, network, team, status, timestamps, capacity, and optional software fields.

### Osquery Execution and Schema Discovery

The module exposes two different query modes:

- `runQuery(long, String)` executes an osquery SQL-like statement against one host and waits for a `QueryResult`.
- `runQueryAsync(long, String)` uses nonblocking HTTP and returns a `CompletableFuture<QueryResult>`. Cancelling the future attempts to cancel the underlying asynchronous request.
- `runLiveQueryAsync(RunLiveQueryRequest)` creates a distributed campaign against selected hosts, labels, or teams. The method returns a `LiveQueryCampaign`; result rows are streamed separately over Fleet's live-query websocket and are not included in the HTTP response.
- `searchOsquerySchema(OsquerySchemaSearchRequest)` searches Fleet's osquery table catalog by query, optional platform, and optional result limit.

A single-host query requires a nonblank query string. A live query requires either an ad-hoc query or a saved query ID. The live-query request's nested `Selected` object expresses the target set with host IDs, label IDs, or team IDs.

`OsquerySchemaSearchResponse` contains the normalized search inputs, result count, and matching `OsqueryTableSchema` objects. Each table can describe supported platforms, columns, examples, notes, documentation URL, evented behavior, and cacheability. `OsqueryColumnSchema` describes column names, types, descriptions, platform support, requiredness, visibility, and indexing.

### Scheduled Queries

Saved queries are represented by `Query` and manipulated through request models:

- `createScheduledQuery` and `createScheduledQueryAsync` create a query with name, SQL, description, interval, platform, and an optional OpenFrame-managed marker.
- `listScheduledQueries` excludes OpenFrame-managed queries by default. Passing `true` includes them.
- `getScheduledQuery` and `updateScheduledQuery` retrieve or patch one query.
- `listScheduledQueriesPageAsync` provides page-number pagination and returns `ScheduledQueriesResponse` with `meta.has_next_results`.
- The asynchronous list operation also supports Fleet's `after` cursor when listing policies, but scheduled query paging intentionally uses page number because Fleet's query endpoint does not support `after` in the same way.
- `addQueryHosts` and `removeQueryHosts` associate host IDs with a saved query. Their asynchronous counterparts return the number added or removed.
- `deleteScheduledQuery` and `deleteScheduledQueryAsync` delete a saved query through Fleet's `/queries/id/{id}` endpoint.

Association methods reject null or empty host ID lists before making an HTTP request.

### Policies

Global policy operations use `Policy`, `CreatePolicyRequest`, and `UpdatePolicyRequest`:

- List policies synchronously or asynchronously.
- Fetch a policy by ID synchronously or asynchronously.
- Create and update policies synchronously or asynchronously.
- Associate or disassociate hosts asynchronously with `addPolicyHostsAsync` and `removePolicyHostsAsync`.
- Delete a policy asynchronously through Fleet's batch-delete endpoint, sending a single policy ID in the request body.

Policy request fields are name, osquery query, description, and platform. Null fields are omitted from JSON, allowing patch-like updates and concise create payloads.

### Software and Vulnerability Inventory

The software API is divided into software titles, installed versions, and vulnerability records:

- `listSoftwareTitles(SoftwareTitleRequest)` supports page, page size, free-text query, ordering, vulnerable-only filtering, and team filtering.
- `getSoftwareTitle(long)` returns a title or `null` for HTTP 404.
- `getSoftwareVersion(long)` returns a `FleetSoftware` record or `null` for HTTP 404. The record includes matched `FleetVulnerability` entries.
- `listVulnerabilities(VulnerabilityRequest)` and its page convenience overload support paging, query, ordering, exploit filtering, and team filtering.
- `getVulnerability(String)` returns a detailed vulnerability, including affected software. HTTP 404 and HTTP 204 both map to `null`; HTTP 204 represents a CVE known to Fleet but absent from the current tenant's hosts.

`AffectedSoftware` captures affected title, source, version, browser, host count, CPE, and resolved version. `FleetVulnerability` captures CVE identifiers, links, publication and creation dates, CVSS and EPSS values, exploit status, and the resolved version.

### Enrollment and Fleet Configuration

`getEnrollSecret()` reads the first secret from Fleet's enrollment specification. If Fleet returns no usable secret, the client raises `FleetMdmException` rather than returning an ambiguous empty value.

`setWindowsMdmServerUrl(String)` updates Fleet configuration with the Windows MDM server URL. Blank values are rejected locally with `FleetMdmArgumentException`.

The module also includes token-shaped response models such as `LoginResponse`, `SetupResponse`, and `CreateUserResponse`. These models are available for Fleet setup and authentication flows represented by the SDK's model package, while the shown `FleetMdmClient` primarily uses an already supplied API token.

## Request and Response Model Families

| Family | Representative models | Responsibility |
| --- | --- | --- |
| Host inventory | `Host`, `HostSearchResponse`, `AssignedHost` | Device identity, hardware, operating system, status, and search metadata |
| Host software | `HostSoftwareResponse`, `HostSoftwareInstalledVersion`, `FleetSoftware` | Installed versions, paths, package metadata, and matched vulnerabilities |
| Queries | `CreateScheduledQueryRequest`, `UpdateScheduledQueryRequest`, `ScheduledQueriesResponse`, `RunLiveQueryRequest`, `LiveQueryCampaign` | Saved queries, pagination metadata, targeting, and distributed campaigns |
| Policies | `CreatePolicyRequest`, `UpdatePolicyRequest` | Global policy creation and patch payloads |
| Osquery schema | `OsquerySchemaSearchRequest`, `OsquerySchemaSearchResponse`, `OsqueryTableSchema`, `OsqueryColumnSchema` | Table and column discovery for query authoring |
| Vulnerabilities | `VulnerabilityRequest`, `AffectedSoftware`, `FleetVulnerability` | Vulnerability filtering, affected software, exploit signals, and remediation versions |
| Authentication and setup | `LoginResponse`, `SetupResponse`, `CreateUserResponse` | Token-bearing Fleet setup or login responses |

Most response types use `@JsonIgnoreProperties(ignoreUnknown = true)`. This is an intentional compatibility boundary: Fleet can add fields without breaking SDK deserialization. JSON names that differ from Java naming conventions are mapped explicitly with `@JsonProperty`, such as `osquery_host_id`, `openframe_managed`, `has_next_results`, and `resolved_in_version`.

## Request Flow and Error Handling

```mermaid
sequenceDiagram
    participant Caller as "Caller"
    participant Client as "FleetMdmClient"
    participant Fleet as "Fleet MDM"
    participant Mapper as "Jackson mapper"

    Caller->>Client: Invoke typed operation
    Client->>Client: Validate arguments and build URL
    Client->>Fleet: HTTP request with bearer and tenant headers
    Fleet-->>Client: Status and JSON body
    alt Successful response
        Client->>Mapper: Deserialize response
        Mapper-->>Client: Typed model
        Client-->>Caller: Value or future result
    else HTTP failure
        Client-->>Caller: FleetMdmApiException
    else Transport or parsing failure
        Client-->>Caller: FleetMdmException
    end
```

The exception hierarchy communicates failure scope:

- `FleetMdmArgumentException` indicates invalid caller input, such as a blank host identifier, blank query, null host search request, or empty association list.
- `FleetMdmApiException` preserves the HTTP status and response body, and may expose a parsed reason. Authentication failures are reported explicitly for status 401.
- `FleetMdmNotFoundException` represents selected not-found cases where the caller benefits from a more specific semantic exception, such as host lookup by identifier or host wipe.
- `FleetMdmException` is the general unchecked wrapper for transport, interruption, JSON, and malformed-response failures.

Synchronous methods generally return `null` for ordinary Fleet 404 lookups where absence is a valid result, such as a missing query, policy, software title, software version, or host. Callers should consult each operation's behavior rather than treating every missing resource uniformly.

## Multi-Tenancy Guard

`FleetTenantHeader.validate(boolean, String)` validates the deployment contract before a client is constructed:

- When multi-tenancy is disabled, a null or blank tenant ID is allowed and no tenant header is sent.
- When multi-tenancy is enabled, a null or blank tenant ID causes `IllegalStateException` with an actionable configuration message.
- When a nonblank tenant ID is provided, it is passed through to `FleetMdmClient`, which sends it as `X-Tenant-Id`.

The guard is an operability check rather than an authorization mechanism. Fleet itself remains responsible for enforcing tenant access, and a missing tenant header must not be treated as permission to access another tenant's data.

## Pagination and Ownership Semantics

The client handles the pagination conventions exposed by individual Fleet endpoints:

- Host search uses `page` and `per_page`, with optional ordering and filters.
- Policy listing can use an `after` ID together with ascending ID ordering and a page size in asynchronous methods.
- Scheduled query listing uses page-number pagination through `ScheduledQueriesResponse`.
- Software title and vulnerability responses expose `meta.has_next_results`; software titles also expose `meta.has_previous_results`.

OpenFrame-managed scheduled queries are excluded from the default list operation. Consumers that reconcile all Fleet queries can request them explicitly and use the `openframeManaged` marker and the surrounding ownership convention to distinguish platform-owned resources from user-owned resources.

## Concurrency and Reuse

`FleetMdmClient` keeps a single `HttpClient` and a static, thread-safe Jackson mapper. The public client is suitable for reuse across calls rather than constructing a new client for every request. Asynchronous methods use Java `CompletableFuture` and do not block the calling thread while the HTTP request is in flight.

The asynchronous API has two failure timing patterns:

- Validation and request-construction failures are represented by an already failed future for methods designed to return futures.
- HTTP and response parsing failures occur during future completion and must be handled through the future's exceptional path.

Callers should preserve the returned future until the operation is consumed, and should use cancellation when an in-flight single-host query is no longer needed.

## Integration Guidance

1. Configure the Fleet base URL and API token using the consuming service's secret-management mechanism rather than embedding credentials in source code.
2. Call `FleetTenantHeader.validate` during startup when the deployment can enable Fleet multi-tenancy.
3. Reuse one `FleetMdmClient` instance for the service lifetime.
4. Treat host identifiers returned by Fleet as untrusted input when constructing follow-up operations; use the typed methods so URL encoding and headers remain centralized.
5. Handle `FleetMdmApiException` separately when status-aware retries, authentication diagnostics, or not-found behavior are required.
6. Use asynchronous methods for potentially slow distributed operations and remember that `runLiveQueryAsync` returns a campaign descriptor, not the streamed result rows.
7. Avoid logging bearer tokens, enrollment secrets, or raw response bodies when those bodies may contain sensitive host data.

## Representative Usage

The following example shows client construction, tenant validation, host lookup, and asynchronous policy creation. It is illustrative of the SDK contract and intentionally leaves credential loading to the host application.

```java
boolean multiTenancyEnabled = true;
String tenantId = FleetTenantHeader.validate(multiTenancyEnabled, configuredTenantId);

FleetMdmClient client = new FleetMdmClient(
        fleetBaseUrl,
        fleetApiToken,
        tenantId
);

Host host = client.getHostByIdentifier("workstation-01");

CompletableFuture<Policy> policyFuture = client.createPolicyAsync(
        new CreatePolicyRequest(
                "Require disk encryption",
                "SELECT 1 FROM disk_encryption WHERE encrypted = 1",
                "Example global policy",
                "darwin"
        )
);
```

## Module Boundaries

The SDK owns Fleet MDM transport and Fleet-shaped data contracts. It does not own:

- OpenFrame service orchestration around host, policy, or query lifecycles.
- Live-query websocket result consumption after a campaign is created.
- Persistence of returned models.
- Secret storage or rotation.
- Fleet server configuration outside the endpoints explicitly wrapped by the client.

These boundaries keep the module reusable by API, management, client, and tenant services while allowing each consumer to apply its own authorization, persistence, retry, and presentation policies.
