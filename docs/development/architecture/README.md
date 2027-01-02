
# Architecture Overview

## Purpose

`openframe-oss-lib` (repository: [flamingo-stack/openframe-oss-lib](https://github.com/flamingo-stack/openframe-oss-lib)) is the shared library repository for the OpenFrame platform. It is not a deployable service: it is a Maven multi-module parent (`pom.xml`, `openframe-oss-lib`, Spring Boot 4.1.1 parent, Java 25) plus a set of independently published npm and Cargo packages. Downstream services and applications — most importantly [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and OpenFrame OSS Frontend — pull these artifacts in at pinned versions rather than embedding this repository's source.

This document describes how the repository is organized, how a request or event moves through the modules it publishes, and the key decisions that shape the library's boundaries.

## High-Level Architecture

The repository publishes over 40 Maven artifacts under `com.openframe.oss`, one npm package (`@flamingo-stack/openframe-frontend-core`), and two Cargo crates (`openframe_agent_lib`, `openframe_common`). These are organized in layers: foundation libraries at the bottom, data and messaging infrastructure in the middle, and API/service-core and frontend/agent modules at the top that application repositories actually depend on.

```mermaid
flowchart LR
    Hosts["OpenFrame Applications and Embedded Hosts"] --> Services["Service Core Modules"]
    Hosts --> Frontend["Frontend Core (npm)"]
    Hosts --> Rust["Rust Agent Libraries (cargo)"]

    Services --> Api["API and GraphQL"]
    Services --> Security["Security and Authorization"]
    Services --> Data["Persistence and Analytics"]
    Services --> Messaging["Kafka and NATS Integration"]
    Services --> Events["Event Publishing and Processing"]
    Services --> Operations["Management and Device Delivery"]

    Api --> Security
    Api --> Data
    Api --> Events
    Security --> Data
    Operations --> Messaging
    Operations --> Data
    Events --> Data
    Events --> Messaging

    Data --> Mongo["MongoDB"]
    Data --> Redis["Redis or Valkey"]
    Data --> Pinot["Apache Pinot"]
    Messaging --> Kafka["Kafka"]
    Messaging --> Nats["NATS and JetStream"]

    Rust --> NatsClient["async_nats Rust Client"]
    NatsClient --> Nats
    Frontend --> Api
    Frontend --> Nats
```

### Repository Ecosystem

The Maven modules listed in `pom.xml` are consumed by one confirmed downstream repository, [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant), which pins artifacts such as `com.openframe.oss:openframe-api-service-core`, `com.openframe.oss:openframe-client-core`, `com.openframe.oss:openframe-gateway-service-core`, and `com.openframe.oss:fleetmdm` at version `7.0.11` (this repository currently builds `7.3.41`, so OpenFrame OSS Tenant is a few releases behind `HEAD`). The npm package `@flamingo-stack/openframe-frontend-core` and the cargo crate `openframe_common` are pinned by OpenFrame OSS Frontend. The Rust client crates in `clients/openframe-client` and `clients/openframe-common` depend, in turn, on `async_nats` 0.53.1 from the external NATS Rust Client fork (`flamingo-stack/nats.rs`).

```mermaid
flowchart LR
    r_lib["OpenFrame OSS Library (this repo)"]
    r_tenant["OpenFrame OSS Tenant"]
    r_frontend["OpenFrame OSS Frontend"]
    r_nats["NATS Rust Client"]

    r_lib -->|"cargo async_nats 0.53.1"| r_nats
    r_frontend -->|"npm @flamingo-stack/openframe-frontend-core"| r_lib
    r_frontend -->|"cargo openframe_common"| r_lib
    r_frontend -->|"cargo async_nats 0.53.1"| r_nats
    r_tenant -->|"maven, 41 artifacts pinned at 7.0.11"| r_lib
```

> Index coverage for this ecosystem is **partial**: some repositories (including OpenFrame CLI, MeshAgent, MeshCentral, osquery, and the NATS Rust Client fork) have no fresh graph snapshot, so an empty consumer list for a given symbol does not prove nobody else depends on it. Before removing or renaming a public Maven, npm, or Cargo symbol, check `find_code_consumers` against the exact symbol key rather than relying on this diagram alone.

## Core Components

The table below groups the repository's modules by responsibility. Each module is its own Maven artifact (or, for the frontend/Rust pieces, its own package), so a consuming repository can choose exactly which layers it needs.

| Area | Representative Modules | Responsibility |
|---|---|---|
| Foundation | `openframe-core`, `openframe-core-crypto`, `openframe-exception`, `openframe-config-core` | Shared policies (email canonicalization, client-identity parsing, pagination, plain-text sanitization), AES-256-GCM/Cloud KMS encryption, and Spring Cloud Config Server integration. |
| Security and Access | `openframe-security-core`, `openframe-security-oauth`, `openframe-access`, `openframe-authorization-service-core`, `openframe-idp-configuration` | JWT issuance and validation, PKCE, reactive OAuth BFF flows, tenant-aware RBAC access resolution, and the full OAuth 2.0/OIDC authorization server. |
| API and GraphQL | `openframe-api-lib`, `openframe-api-service-core`, `openframe-external-api-service-core`, `openframe-graphql-node`, `openframe-graphql-relay`, `openframe-fe-feature-flags` | Shared DTOs, validation, REST controllers, DGS-based GraphQL data fetchers/data loaders, Relay node resolution, and versioned external REST APIs. |
| Gateway | `openframe-gateway-service-core` | Reactive HTTP/WebSocket edge routing, authentication, rate limiting, NATS mediation, and tool proxying. |
| Persistence | `openframe-data-mongo-common`, `openframe-data-mongo-sync`, `openframe-data-mongo-reactive`, `openframe-data-redis`, `openframe-data-pinot`, `openframe-data-loki` | MongoDB documents/repositories (sync and reactive), Redis caching and atomic counters, Apache Pinot analytics repositories, and Loki log clients. |
| Messaging | `openframe-data-kafka`, `openframe-data-nats` | Kafka producer/consumer configuration, JSON compatibility, message contracts (`MachinePinotMessage`, `IntegratedToolEvent`, `DebeziumMessage`), and NATS/JetStream subject routing. |
| Events and Jobs | `openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`, `openframe-stream-service-core`, `openframe-debezium-initializer` | Transactional Mongo outbox publication, Kafka event consumption/projection, resumable backfill/reconciliation jobs, and Debezium connector initialization. |
| Device and Operations | `openframe-client-core`, `openframe-machine-delivery`, `openframe-management-service-core`, `openframe-data-device-aspect`, `openframe-data-timeentry-aspect`, `openframe-tool-agent-nats-installation` | Agent enrollment/auth HTTP endpoints, NATS JetStream listeners for heartbeats and RMM results, delivery retries and watchdogs, and AOP-driven denormalized device/time-entry projections to Kafka. |
| Audit and Notifications | `openframe-audit`, `openframe-audit-reactive`, `openframe-notification-core`, `openframe-notification-mail` | `@Audited` annotation interception, target-type catalog and field masking, Kafka-backed audit delivery with resend, and SMTP/HubSpot email providers. |
| Frontend and SDKs | `openframe-frontend-core` (npm), `react-embedding-example`, `sdk/fleetmdm`, `clients/openframe-agent-lib`, `clients/openframe-common` (cargo) | Shared React/TypeScript components and chat infrastructure, a reference SPA embedding example, the typed Fleet MDM client SDK, and the Rust agent/shared libraries used by OpenFrame clients. |

## Data Flow

The sequence below traces a representative end-to-end path: a browser, agent, or external integration reaches the gateway, is authenticated, is served by API/service-core modules, and triggers both persistence and an asynchronous event that eventually reaches an agent over NATS JetStream.

```mermaid
sequenceDiagram
    participant Client as "Browser, Agent, or External Integration"
    participant Gateway as "Gateway Service Core"
    participant Auth as "Security and OAuth"
    participant Api as "API Service Core"
    participant Domain as "Shared Domain Services"
    participant Mongo as "Mongo Persistence"
    participant Outbox as "Event Publishing (Outbox)"
    participant Kafka as "Kafka Topics"
    participant Processing as "Event Processing / Stream Service"
    participant Nats as "Data NATS / JetStream"
    participant Agent as "OpenFrame Agent"

    Client->>Gateway: Authenticated request
    Gateway->>Auth: Resolve tenant, validate token
    Auth-->>Gateway: Principal and tenant context
    Gateway->>Api: Forward request
    Api->>Domain: Validate and coordinate domain operation
    Domain->>Mongo: Read or write tenant-scoped state
    Mongo-->>Domain: Result
    Domain->>Outbox: Record change as outbox event
    Outbox->>Kafka: Publish domain event
    Kafka->>Processing: Consume and project event
    Processing->>Mongo: Apply projection or audit record
    Domain->>Nats: Publish machine command (e.g. RMM dispatch)
    Nats->>Agent: Deliver command over JetStream
    Agent->>Nats: Publish execution result
    Nats->>Api: Result listener updates execution state
    Api-->>Client: Response (REST or GraphQL)
```

Two further flows recur throughout the module set and are worth calling out explicitly:

- **Audit flow**: methods annotated `@Audited` are intercepted by `AuditAspect` (in `openframe-audit`), which evaluates SpEL target/tenant/detail expressions, compares before/after state while masking sensitive fields, and publishes through `AuditKafkaProducer`. Delivery failures are retained as `UnsentAuditEvent` for resend rather than being dropped.
- **Device projection flow**: `openframe-data-device-aspect` uses Spring AOP around machine, tag, and tag-assignment repository writes to rebuild a complete `MachinePinotMessage` and publish it to the tenant devices Kafka topic — every change (even a tag rename) re-emits the full device projection rather than a partial delta, by design.

## Module Organization

The parent `pom.xml` declares one `revision` (`7.3.41`) shared by every module through the `flatten-maven-plugin`, so all Maven artifacts in a given commit are released in lockstep. The module list (in build order) spans foundation modules (`openframe-exception`, `openframe-core`, `openframe-core-crypto`), data modules (`openframe-data-mongo-common`, `openframe-data-mongo-sync`, `openframe-data-mongo-reactive`, `openframe-data-redis`, `openframe-data-pinot`, `openframe-data-loki`, `openframe-data-nats`, `openframe-data-kafka`), event modules (`openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`), security and access modules (`openframe-security-core`, `openframe-access`, `openframe-authorization-service-core`, `openframe-security-oauth`, `openframe-idp-configuration`), API modules (`openframe-api-lib`, `openframe-api-service-core`, `openframe-external-api-service-core`, `openframe-graphql-relay`, `openframe-graphql-node`), and operational modules (`openframe-client-core`, `openframe-management-service-core`, `openframe-machine-delivery`, `openframe-pinot-initializer`, `openframe-debezium-initializer`, `openframe-tool-agent-nats-installation`). The Fleet MDM SDK lives at `sdk/fleetmdm` and is published as the `fleetmdm` artifact.

Outside the Maven tree, `openframe-frontend-core/package.json` defines the npm package with extensive subpath exports (`./components`, `./hooks`, `./nats`, `./chat-protocol`, `./utils/*`, and more), and `react-embedding-example/package.json` is a reference Vite/React 19 SPA that consumes it over a local `.yalc` link during development. The Rust side lives under `clients/`: `clients/openframe-client/Cargo.toml` builds the `openframe-agent-lib` library crate (plus an opt-in `bin` feature for the `openframe-client` executable and developer diagnostic binaries), and `clients/openframe-common/Cargo.toml` builds the `openframe-common` crate shared between the agent and desktop apps, with feature-gated modules for `shared-token`, `connect`, and OS-level `notify` support.

## Key Design Decisions

### Single Revision, Many Artifacts

Every Maven module shares the `${revision}` property and is flattened at build time. This keeps the roughly 40 published libraries in version lockstep, so a consuming service pinning `7.0.11` knows every `com.openframe.oss:*` artifact at that version was built from the same commit — at the cost of needing to bump many dependency lines in `docs/reference/architecture/ecosystem.md`-tracked consumers whenever any module changes.

### Layered, Optional Dependency Graph

Modules depend on each other through Maven `dependencyManagement` rather than a monolithic "core" module pulling in everything. `openframe-api-lib`, for example, depends on `openframe-data-mongo-sync`, `openframe-data-redis`, `openframe-data-pinot`, `openframe-data-loki`, `openframe-security-core`, `openframe-audit`, and `fleetmdm`, while leaving HTTP/GraphQL transport to `openframe-api-service-core`. This lets a consuming service take only the persistence or security layer it needs without the full API surface.

### Security-Pinned Transitive Overrides

The parent POM deliberately overrides several transitive dependency versions ahead of what the Spring Boot BOM or direct dependencies would otherwise select — for example `guava` (pulled up past a CVE in the version Tink brings), `bcprov-lts8on`, `libthrift`, `async-http-client`, `lz4-java`, and `snappy-java`. Comments in `pom.xml` explain each override is there to close a specific HIGH/CRITICAL CVE flagged by Trivy, and that Jackson is deliberately held on the `3.1.x`/`2.21.x` line because a newer minor rejects the chat `MessageData` type-id/type-property overlap.

### Envelope Encryption With a Legacy Fallback

`openframe-core-crypto`'s `EncryptionConfiguration` chooses between legacy password/salt encryption and Cloud KMS-backed envelope encryption based on whether `security.encryption.kms-key-template` is set, and refuses unsafe combinations at startup (for example, requiring KMS while also enabling the in-memory fake KMS). This lets services migrate from legacy to KMS-backed encryption gradually, controlled by `security.encryption.legacy-read.enabled` and `security.encryption.tink-write.enabled`, without a hard cutover.

### Annotation-Driven, Fail-Fast Auditing

Rather than scattering manual audit-log calls through service code, `openframe-audit` centralizes auditing behind the `@Audited` annotation and validates every annotated method at startup (`AuditedMethodsCheck`) — catching private/final/static methods AOP cannot proxy, missing target types, and invalid SpEL expressions before they can silently produce incomplete audit trails in production.

### Fail-Open Policy Checks, Fail-Closed Access Checks

`openframe-core`'s email and domain-blocking integrations (`BlockedEmailAddressSource`, `BlockedEmailDomainSource`, the disposable-domain checker) are deliberately fail-open: an unavailable external dependency must not block registration. `SystemJob`, by contrast, is a fail-closed escape hatch — it must only wrap genuinely caller-independent system work (schedulers, consumers, startup tasks), never used to elevate a person's or API key's access.

### Complete Projections Over Partial Deltas

`openframe-data-device-aspect` and the broader event-publishing/outbox pattern favor re-publishing a complete, denormalized record (the full `MachinePinotMessage`) on every relevant change rather than emitting minimal deltas. This simplifies downstream Pinot indexing and consumer logic at the cost of higher message volume when a shared tag affecting many machines changes.

### Rust Crates Mirror the Java Module Boundary

The Cargo workspace keeps `openframe-common` (code shared by the agent and desktop apps, feature-gated into `shared-token`, `connect`, and `notify`) separate from `openframe-agent-lib` (the full agent runtime, built from `clients/openframe-client`). The agent crate depends on a fork of the NATS Rust client (`async_nats` from `flamingo-stack/nats.rs`, pinned at 0.53.1) rather than upstream, reflecting the same "pin an explicit, audited dependency" approach used for the Java side's transitive CVE overrides.

## Further Reading

Module-level detail for every component referenced above — including request/response flows, configuration properties, and extension points — lives under the reference architecture documentation, starting from the [reference architecture index](../../reference/architecture/README.md) and the [ecosystem facts](../../reference/architecture/ecosystem.md). For environment setup, see the [development environment guide](../setup/environment.md) and [local development guide](../setup/local-development.md).
