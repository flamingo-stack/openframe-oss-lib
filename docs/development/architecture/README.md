
# Architecture Overview

## Purpose Of This Document

OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is the shared library foundation for the OpenFrame platform. It is not a standalone deployable service; it is a multi-ecosystem library that publishes Java (Maven), frontend (npm), and Rust (Cargo) artifacts consumed by OpenFrame applications. This document explains how the modules inside this repository fit together, how a request or event flows through them, and the key design decisions that shape the codebase.

For the full published-artifact and consumer list, see [`../../reference/architecture/ecosystem.md`](../../reference/architecture/ecosystem.md). For a module-by-module reference, see [`../../reference/architecture/README.md`](../../reference/architecture/README.md).

## Role In The OpenFrame Ecosystem

This repository builds `com.openframe.oss:openframe-oss-lib` as a Maven parent POM (`pom.xml`) with more than 35 modules, plus the `@flamingo-stack/openframe-frontend-core` npm package (`openframe-frontend-core/package.json`) and the `openframe_agent_lib` / `openframe_common` Cargo crates under `clients/`.

According to the repository ecosystem graph:

- **Upstream dependency:** this repository pins `async_nats` at `0.53.1` from the [NATS Rust Client](https://github.com/flamingo-stack/nats.rs) repository, used by the Rust agent in `clients/openframe-client/Cargo.toml`.
- **Downstream consumers:** [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) pins nearly every Maven module published here (at version `7.0.11`) plus `openframe_agent_lib` (at `v0.0.5`), and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) pins `@flamingo-stack/openframe-frontend-core`.

> Coverage of this graph is **partial**: one repository is not indexed, so an empty consumer list elsewhere does not prove a module is unused. Treat every public Maven, npm, or Cargo symbol published here as a potential cross-repository compatibility surface before renaming or removing it.

```mermaid
flowchart LR
    NatsRust["NATS Rust Client"] 
    OssLib["OpenFrame OSS Library"]
    OssTenant["OpenFrame OSS Tenant"]
    OssFrontend["OpenFrame OSS Frontend"]

    OssLib -->|"cargo async_nats 0.53.1"| NatsRust
    OssFrontend -->|"npm openframe-frontend-core"| OssLib
    OssFrontend -->|"cargo async_nats"| NatsRust
    OssTenant -->|"maven, multiple modules 7.0.11"| OssLib
```

The external repositories [`openframe-oss-tenant`](https://github.com/flamingo-stack/openframe-oss-tenant) and [`openframe-cli`](https://github.com/flamingo-stack/openframe-cli) are maintained separately; this document covers only what lives in `flamingo-stack/openframe-oss-lib`.

## High-Level Architecture

The repository groups its modules into layers: frontend components, API/edge/security services, domain and data modules, event and delivery infrastructure, and the Rust-based agent. Each layer is a set of Maven modules (or, for the frontend and agent, npm/Cargo packages) rather than a running process — the actual processes are assembled by consumer repositories such as OpenFrame OSS Tenant.

```mermaid
flowchart LR
    User["Technician or Client"] --> Frontend["Frontend Core Components"]
    Frontend --> Chat["Chat Protocol and Runtime"]
    Frontend --> Gateway["Gateway Service Core"]

    Gateway --> Auth["Authorization and Security"]
    Gateway --> Api["API Service Core"]
    Gateway --> External["External API Service Core"]

    Api --> ApiLib["API Lib Core"]
    External --> ApiLib
    ApiLib --> Domain["Core, Audit, Notification, and Management Libraries"]

    Domain --> Mongo["MongoDB Data Modules"]
    Domain --> Redis["Redis Data Module"]
    Domain --> Kafka["Kafka Data Module"]
    Domain --> Nats["NATS Data Module"]

    Kafka --> Stream["Stream Service Core"]
    Kafka --> Events["Event Publishing and Processing"]
    Events --> Debezium["Debezium Initializer"]

    Nats --> Delivery["Machine Delivery"]
    Delivery --> Client["Client Core"]
    Client --> Agent["OpenFrame Agent (Rust)"]

    Domain --> Fleet["Fleet MDM SDK"]
    Domain --> Pinot["Pinot Query and Initialization Modules"]
    Domain --> Loki["Loki Data Module"]
```

This separates transport from infrastructure: API modules define service-facing contracts, data modules own persistence and messaging boundaries, event modules maintain asynchronous projections, and `openframe-client-core` plus `openframe-machine-delivery` connect backend workflows to the Rust agent running on managed machines.

## Core Components Table

| Module (Maven artifact unless noted) | Source Path | Responsibility |
|---|---|---|
| `openframe-core` | `openframe-core/` | Shared Java foundation: client-version compatibility, email policy, Jackson 2/3 compatibility, pagination, log bucketing, REST client factories, tool-argument validation. |
| `openframe-core-crypto` | `openframe-core-crypto/` | AES-256-GCM encryption service with legacy, local, and Google Cloud KMS-backed modes. |
| `openframe-exception` | `openframe-exception/` | Shared exception and error-code model used across modules. |
| `openframe-audit` | `openframe-audit/` | Method-level audit interception (`AuditAspect`), authorization-denial auditing, startup validation of `@Audited` methods, and the `OssAuditTargets` catalog. |
| `openframe-security-core` / `openframe-security-oauth` | `openframe-security-core/`, `openframe-security-oauth/` | Shared JWT, RSA, PKCE, OAuth BFF, cookie, callback, and native sign-in primitives reused by services. |
| `openframe-authorization-service-core` | `openframe-authorization-service-core/` | Multi-tenant OAuth 2.0 / OIDC authorization server core: tenant resolution, Google/Microsoft/Apple SSO, tenant signing keys, Redis sessions, Mongo-backed OAuth state. |
| `openframe-gateway-service-core` | `openframe-gateway-service-core/` | Reactive routing, JWT/API-key checks, tenant-aware upstream routing, WebSocket and NATS-over-WebSocket proxying. |
| `openframe-idp-configuration` | `openframe-idp-configuration/` | Startup provisioning and reconciliation of the gateway OAuth client. |
| `openframe-api-lib` | `openframe-api-lib/` | Shared API-domain library: DTOs, validation, mappers, ticket/RMM/knowledge-base/software domain services. |
| `openframe-api-service-core` | `openframe-api-service-core/` | REST controllers, GraphQL (Netflix DGS) datafetchers and dataloaders, tenant context, SSO/agent-key/user services. |
| `openframe-external-api-service-core` | `openframe-external-api-service-core/` | API-key-authenticated external REST resources and controlled tool proxying. |
| `openframe-graphql-relay` / `openframe-graphql-node` | `openframe-graphql-relay/`, `openframe-graphql-node/` | Relay global identifiers, node loading, DGS wiring, federation integration. |
| `openframe-data-mongo-common` / `-sync` / `-reactive` | `openframe-data-mongo-*/` | Shared MongoDB documents, tenant-aware repositories (sync and reactive), and conventions. |
| `openframe-data-redis` | `openframe-data-redis/` | Cache configuration and tenant-aware Redis templates (sync and reactive). |
| `openframe-data-kafka` | `openframe-data-kafka/` | Kafka producer/consumer factories, `GenericKafkaProducer`, topic registration, `MachinePinotMessage` / `DebeziumMessage` models. |
| `openframe-data-nats` | `openframe-data-nats/` | Java NATS/JetStream integration, durable listeners, machine subjects, delivery contracts. |
| `openframe-data-loki` | `openframe-data-loki/` | Tenant-aware tool-event storage, LogQL safety, Loki HTTP access. |
| `openframe-data-pinot` / `openframe-pinot-initializer` | `openframe-data-pinot/`, `openframe-pinot-initializer/` | Analytical device/log queries plus Pinot schema and table provisioning. |
| `openframe-data-device-aspect` | `openframe-data-device-aspect/` | AOP interception of machine/tag repository writes; publishes `MachinePinotMessage` snapshots to Kafka. |
| `openframe-data-timeentry-aspect` | `openframe-data-timeentry-aspect/` | Propagates ticket-title changes into denormalized time-entry records. |
| `openframe-event-publishing` | `openframe-event-publishing/` | Transactional MongoDB outbox capture, aggregate specifications, event schemas. |
| `openframe-event-processing` | `openframe-event-processing/` | Kafka projection consumers, retries, dead-letter publishing. |
| `openframe-event-jobs` | `openframe-event-jobs/` | Resumable backfills, projection reconciliation, distributed scheduling. |
| `openframe-stream-service-core` | `openframe-stream-service-core/` | Kafka/Debezium deserialization, enrichment, normalized event mapping for RMM and software data. |
| `openframe-debezium-initializer` | `openframe-debezium-initializer/` | Debezium connector initialization, reconciliation, health checks, recovery. |
| `openframe-machine-delivery` | `openframe-machine-delivery/` | Delivery seeds, persistence, sequencing, retries, watchdogs, transport-independent dispatch to agents. |
| `openframe-client-core` | `openframe-client-core/` | Agent registration/token endpoints, NATS/JetStream machine-event listeners, RMM result processing, delivery dispatch, scheduled recovery jobs. |
| `openframe-agent-key` | `openframe-agent-key/` | Per-tenant agent log key: created by management, read by API and client services. |
| `openframe-tool-agent-nats-installation` | `openframe-tool-agent-nats-installation/` | Fleet MDM enrollment-secret retrieval for tool-agent registration. |
| `sdk/fleetmdm` (`fleetmdm`) | `sdk/fleetmdm/` | Typed Fleet MDM REST client and models for inventory, queries, policies, software, vulnerabilities. |
| `openframe-management-service-core` | `openframe-management-service-core/` | Startup synchronization, administrative operations, maintenance jobs, package catalogues. |
| `openframe-notification-core` / `-mail` | `openframe-notification-core/`, `openframe-notification-mail/` | Notification commands, channel extensions, NATS relays, SMTP/HubSpot delivery. |
| `openframe-config-core` | `openframe-config-core/` | Spring Cloud Config Server activation, approved Logback delivery, Git-cache recovery (`ConfigGitCacheRepair`). |
| `openframe-presence` | `openframe-presence/` | Presence tracking infrastructure shared across services. |
| `openframe-fe-feature-flags` | `openframe-fe-feature-flags/` | Configuration-based, tenant-specific frontend feature flags exposed through GraphQL. |
| `openframe-test-service-core` | `openframe-test-service-core/` | Shared test-support core for OpenFrame services. |
| `@flamingo-stack/openframe-frontend-core` (npm) | `openframe-frontend-core/` | Shared design system, chat protocol/runtime, contexts, hooks, NATS browser integration, schemas, types, and utilities for Flamingo platforms. |
| `react-embedding-example` | `react-embedding-example/` | Reference example embedding `openframe-frontend-core` chat/content surfaces in a standalone React SPA over a `/content` reverse proxy. |
| `openframe_agent_lib` (cargo) | `clients/openframe-client/` | Rust system-management and monitoring agent library; the `openframe-client` binary is an opt-in feature (`--features bin`). |
| `openframe_common` (cargo) | `clients/openframe-common/` | Code shared by the Rust agent and desktop apps: auth/JWT, shared-token crypto, chat channel, notifications. |

## Data Flow Sequence Diagram

The module docs describe a representative end-to-end flow that spans frontend, gateway, API services, data/messaging modules, and the agent or projection workers. The sequence below follows a request or machine event from entry to the point where state becomes visible again.

```mermaid
sequenceDiagram
    participant User as "User or Agent"
    participant Edge as "Gateway Service Core"
    participant Service as "API or Client Service"
    participant Data as "Data and Messaging Modules"
    participant Worker as "Event or Delivery Worker"
    participant Target as "Projection or Agent"

    User->>Edge: Request or machine event
    Edge->>Service: Authenticated, tenant-scoped call
    Service->>Data: Read, write, publish, or schedule work
    Data-->>Service: Domain result or event record
    Data->>Worker: Kafka, NATS, or outbox event
    Worker->>Target: Apply projection or deliver command
    Target-->>Worker: Acknowledgement or result
    Worker->>Data: Persist result and update state
    Data-->>Service: Updated state for subsequent requests
```

A concrete instance of this pattern is agent registration and command delivery, as documented in `openframe-client-core`: an agent calls `POST /api/agents/register` on `AgentController`, which delegates to `AgentRegistrationService`; machine telemetry then arrives over NATS/JetStream subjects such as `machine.*.heartbeat`, is matched to a machine, and is applied by focused services like `MachineStatusService`. Kafka-based delivery hand-offs are consumed by `DeliveryDispatchListener`, submitted through `LocalDeliverySink`, and results come back over NATS to `DeliveryResultListener`, which updates `DeliveryTracker` state (`ACKED`, `DONE`, or `FAILED`).

```mermaid
sequenceDiagram
    participant Agent as "OpenFrame Agent"
    participant API as "Agent Controller"
    participant Registration as "Registration Service"
    participant Store as "Mongo Data Services"
    participant Bus as "NATS or JetStream"
    participant Listener as "Client Core Listener"
    participant Status as "Machine Service"

    Agent->>API: POST /api/agents/register with machine facts
    API->>Registration: register initial key and request
    Registration->>Store: create or update machine state
    Store-->>Registration: persisted machine
    Registration-->>API: registration response
    API-->>Agent: machine credentials and response
    Agent->>Bus: publish heartbeat or machine event
    Bus->>Listener: deliver subject and payload
    Listener->>Status: update machine state
    Listener-->>Bus: acknowledge after successful processing
```

A second representative flow is the device-projection path implemented by `openframe-data-device-aspect`: an AOP aspect (`MachineTagEventAspect`) intercepts `MachineRepository`, `MachineWriter`, `TagAssignmentRepository`, and `TagRepository` writes, resolves the current tag graph through `MachineTagEventServiceImpl`, and publishes a denormalized `MachinePinotMessage` to the configured Kafka devices topic for downstream Pinot-backed consumers.

## Key Design Decisions

### 1. Multi-Module Maven Parent With A Single Revision

`pom.xml` declares a single `${revision}` property (currently `7.3.41`) shared by every one of the more than 35 child modules, flattened at build time by the `flatten-maven-plugin`. This keeps the entire library family versioned together so that a consumer such as OpenFrame OSS Tenant pins one coherent set of artifacts (seen in the ecosystem graph as uniform `7.0.11` pins) rather than reconciling independently versioned libraries.

### 2. Library, Not A Service

The repository builds Maven JARs, an npm package, and Cargo crates — it does not itself run as a deployed application. Spring Boot behavior (auto-configuration classes such as `AuditAutoConfiguration`, `ConfigServerConfiguration`, `OssTenantKafkaAutoConfiguration`) is activated only when a consuming service, such as OpenFrame OSS Tenant, includes the dependency and brings up its own Spring context. This keeps cross-cutting concerns (audit, config delivery, Kafka wiring) reusable instead of duplicated per service.

### 3. Transport/Domain Separation In The API Layer

`openframe-api-lib` intentionally owns DTOs, validation, and domain services (tickets, RMM, knowledge base, software, OS updates) without exposing controllers, while `openframe-api-service-core` and `openframe-external-api-service-core` own the REST/GraphQL transport adapters that call into it. This means the same ticket, RMM, and software rules serve both the dashboard GraphQL API and API-key-authenticated external REST integrations without duplicating business logic.

### 4. Aspect-Oriented Cross-Cutting Concerns

Both auditing (`openframe-audit`) and device-projection publication (`openframe-data-device-aspect`) are implemented as Spring AOP aspects rather than explicit calls scattered through service code. `AuditAspect` intercepts `@Audited` methods at `HIGHEST_PRECEDENCE`, resolves the concrete method through Spring proxy/bridge-method handling, and delegates execution to an `AuditedMethodRunner`. `MachineTagEventAspect` similarly intercepts `MachineRepository`/`TagRepository`/`TagAssignmentRepository` writes to republish device snapshots. Startup validation (`AuditedMethodsCheck`) fails fast on invalid SpEL expressions or unproxyable methods, catching audit misconfiguration before it silently drops records in production.

### 5. Tenant Isolation As A First-Class Concern

Tenant resolution and isolation run through the request lifecycle in `openframe-authorization-service-core`: `TenantContextFilter` resolves a tenant from path, query parameter, or session before Spring Security runs, invalidates sessions on tenant change, and clears the thread-local tenant in a `finally` block so servlet thread reuse never leaks tenant identity across requests. Per-tenant RSA signing keys (`TenantKeyService`) and tenant-scoped Redis/Kafka keys extend the same isolation principle into token issuance and messaging.

### 6. Staged Migration Paths For Encryption And Serialization

`openframe-core-crypto`'s `EncryptionConfiguration` supports three coexisting modes (legacy password/salt, Google Cloud KMS-backed envelope encryption, and an in-memory fake KMS for local/test use) governed by explicit startup validation rules — for example, rejecting `legacy-read.enabled=false` unless `tink-write.enabled=true`. Similarly, `openframe-core`'s `Jackson2Compatibility` preserves selected Jackson 2 serialization behavior while the platform migrates to Jackson 3, applied consistently to both Spring-managed `JsonMapper` beans and manually constructed `WebClient`/`RestClient` instances (including in `openframe-data-kafka`'s `KafkaJsonSerdes`). Both choices let the platform migrate incrementally without a breaking cutover.

### 7. Fail-Open Policies For Non-Critical Checks

Several utilities in `openframe-core` deliberately fail open rather than fail closed: an unrecognized client bundle version is never treated as below the minimum (`BundleVersions.isBelow`), an unknown application origin returns an empty `Optional` rather than a guess, and blocked-email-domain or disposable-domain checks return `false` when the external check is unavailable or disabled (`NoopDisposableDomainChecker`). This reduces the risk of accidentally blocking legitimate users or clients when an auxiliary signal is missing, at the cost of requiring stricter enforcement to be added explicitly where needed.

### 8. Event-Driven Projections Over Synchronous Fan-Out

Rather than having every write path synchronously update every downstream index, the library favors asynchronous projection: `openframe-event-publishing` captures a transactional MongoDB outbox, `openframe-event-processing` consumes Kafka projections with retries and dead-letter handling, and `openframe-data-device-aspect` republishes full device snapshots (not deltas) after relevant writes. Consumers are expected to treat these messages as idempotent projection updates and tolerate retries or repeated snapshots, since publication is not guaranteed to be in the same transaction as the originating write.

### 9. Rust Agent Isolated From The Java/Spring Stack

The device-side agent (`openframe_agent_lib`, under `clients/openframe-client/`) and its shared crate `openframe_common` (`clients/openframe-common/`) are independent Cargo packages with their own dependency graph (notably the forked `async_nats` client pinned to `0.53.1` from `flamingo-stack/nats.rs`), separate from the Java/Maven modules. `autobins = false` in `clients/openframe-client/Cargo.toml` means the `openframe-client` binary and diagnostic helpers are opt-in via the `bin` feature, keeping default builds library-only. This isolation lets the agent be built, tested, and shipped independently of the Spring Boot services that consume the Maven artifacts.

## Where To Go Next

- Module-by-module reference documentation, including source paths and detailed flows for each library, lives under [`../../reference/architecture/README.md`](../../reference/architecture/README.md).
- The generated dependency and consumer graph for this repository is in [`../../reference/architecture/ecosystem.md`](../../reference/architecture/ecosystem.md).
- Deep dives on individual modules referenced above (API Lib Core, Audit Core, Authorization Service Core, Client Core, Config Core, Core Crypto, Core Foundation, Data Device Aspect, Data Kafka, and others) are indexed from the reference architecture README.
