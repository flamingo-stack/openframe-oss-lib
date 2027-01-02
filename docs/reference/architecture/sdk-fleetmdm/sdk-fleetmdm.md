# Sdk Fleetmdm

The Sdk Fleetmdm module is the Java integration layer between OpenFrame services and a Fleet MDM deployment. It provides a typed, reusable client for host inventory, osquery execution, scheduled queries, policies, software and vulnerability data, disk encryption, and Windows MDM profile operations.

The module publishes the Maven artifact `com.openframe.oss:fleetmdm` at version `7.3.41`. It is consumed by OpenFrame services that need to coordinate Fleet operations while preserving tenant context and consistent error handling.

## Architecture Overview

The module has two cooperating areas:

- [Client Core](client_core.md) contains `FleetMdmClient`, request construction, authentication headers, endpoint mapping, response parsing, synchronous and asynchronous execution, and validation.
- [Models](models.md) contains Jackson-compatible request, response, inventory, query, policy, software, vulnerability, and osquery schema types.

```mermaid
flowchart LR
    Service["OpenFrame Service"] --> Client["FleetMdmClient"]
    Client --> Headers["Bearer and tenant headers"]
    Client --> Fleet["Fleet MDM REST API"]
    Fleet --> Client
    Client --> Models["Typed model objects"]
    Client --> Errors["Fleet MDM exceptions"]
    Tenant["FleetTenantHeader"] --> Client
```

## Responsibilities

### Fleet API Access

`FleetMdmClient` wraps Fleet REST endpoints behind Java methods. It supports host lookup by numeric ID or identifier, host search and counts, host software, host deletion, Windows wipe and lock actions, enrollment-secret retrieval, and configuration checks.

### Query Execution and Scheduling

The client executes a query synchronously with `runQuery` or asynchronously with `runQueryAsync`. It also manages saved scheduled queries, including creation, retrieval, update, deletion, pagination, and host assignment. Distributed live queries return a campaign descriptor; their result stream is handled outside this REST client over Fleet's live-query channel.

### Policy Management

Global policies can be listed, retrieved, created, updated, deleted asynchronously, and associated with hosts. Request objects omit null fields so partial updates remain suitable for Fleet's API semantics.

### Software and Vulnerability Inventory

The client exposes paged software-title and vulnerability searches, individual software-title and software-version lookup, vulnerability details, and host-level software and vulnerability inventory. Models preserve Fleet's snake-case JSON fields through Jackson property mappings.

### Disk Encryption and Windows MDM

Disk-encryption methods read a host's encryption key and replace the set of hosts required to encrypt, returning applied, added, and lifted counts. Windows MDM methods inspect and patch Fleet configuration, and manage tenant-pinned Windows profiles, host assignments, enrollment counts, statuses, deletion, and retry operations.

### Osquery Schema Discovery

`searchOsquerySchema` builds an encoded search request for table and column metadata. The response models describe supported platforms, columns, examples, eventing, cacheability, and schema notes.

## Request Lifecycle

```mermaid
sequenceDiagram
    participant Caller as "OpenFrame Caller"
    participant Client as "FleetMdmClient"
    participant Fleet as "Fleet MDM"
    Caller->>Client: Invoke typed operation
    Client->>Client: Validate arguments and build URL
    Client->>Fleet: HTTP request with bearer and optional tenant header
    Fleet-->>Client: JSON response and status
    Client->>Client: Check status and parse response
    Client-->>Caller: Model, result, or FleetMdmException
```

## Authentication and Tenant Isolation

Each request sends `Authorization: Bearer <token>` and `Accept: application/json`. When a tenant ID is configured, the client additionally sends `X-Tenant-Id`. `FleetTenantHeader.validate` provides a startup guard: deployments declaring `openframe.fleet.multi-tenancy.enabled=true` must provide a non-blank tenant ID. Windows MDM profile operations always require a tenant-pinned client because profiles belong to a Fleet team.

A blank tenant ID is not silently invented or derived. When multi-tenancy is enabled, construction-time validation fails with an `IllegalStateException`; when it is disabled, the client omits the header.

## Error Handling

The client centralizes synchronous failures through its internal call wrapper. HTTP failures become `FleetMdmApiException` with status, response body, and, where available, a parsed Fleet error reason. Missing resources are represented as `null` for selected lookup methods or as `FleetMdmNotFoundException` for operations that require the resource. Invalid caller input raises `FleetMdmArgumentException`.

Interrupted synchronous calls restore the thread interrupt flag before being wrapped in `FleetMdmException`. Asynchronous methods return exceptionally completed `CompletableFuture` instances when request construction or parsing fails, allowing callers to compose failures without blocking.

## Data and Compatibility Conventions

- Unknown Fleet JSON properties are ignored by model classes to tolerate server-side additions.
- Java fields use camelCase while `@JsonProperty` maps Fleet names such as `hosts_count`, `query_id`, and `openframe_managed`.
- Response envelopes are validated for required fields such as `host`, `query`, `policy`, `software`, and `campaign`.
- Collection responses normalize absent list fields to empty lists in the client where appropriate.
- Query and search parameters are URL-encoded before transmission.
- The reusable Jackson mapper is configured for lenient primitive null handling and declaration-order serialization.

## Integration Boundaries

The module is a low-level Fleet REST adapter. It does not own persistence, authorization policy, event publication, websocket result consumption, or service-level orchestration. Those concerns belong to the OpenFrame services that consume the client and to the Fleet deployment itself.

For the broader platform, the client commonly complements OpenFrame's API, data, security, NATS, and management libraries. Those relationships are integration boundaries rather than additional source files in this module.

## Operational Considerations

Use a long-lived `FleetMdmClient`; its `HttpClient` and static mapper are reusable and thread-safe. Supply a tenant ID whenever operations must be scoped to a shared Fleet deployment. Treat enrollment secrets and disk-encryption keys as sensitive data, and avoid logging request tokens or response bodies containing secrets.

The client uses 30-second request timeouts for ordinary calls and a 90-second timeout for host query execution. Live-query campaign creation is asynchronous, but campaign results are not returned by the REST response and must be correlated using the returned campaign ID through the surrounding Fleet integration.

## Published and Consumed Artifacts

According to the repository ecosystem metadata, this repository publishes `com.openframe.oss:fleetmdm` version `7.3.41`. The repository also consumes the NATS Rust client's `async_nats` artifact at version `0.53.1` elsewhere in the overall library distribution. The Fleet MDM client itself communicates with Fleet over HTTP and does not directly depend on that Rust artifact.
