# OpenFrame OSS Library

## Purpose

`openframe-oss-lib` is the shared library repository for the OpenFrame platform. It combines reusable Java, Rust, TypeScript, and frontend packages that provide common platform capabilities for tenant services, gateways, management services, agents, integrations, and embedded applications.

The repository publishes:

- Maven libraries under `com.openframe.oss`, including security, API, data, messaging, event, notification, gateway, and service-core modules.
- The npm package `@flamingo-stack/openframe-frontend-core` version `0.0.108`.
- The Cargo packages `openframe_agent_lib` and `openframe_common`, both at version `0.1.0`.
- The `fleetmdm` Maven SDK at version `7.3.41`.

The library is consumed by OpenFrame applications such as the frontend and tenant services. Its Rust NATS functionality uses `async_nats` version `0.53.1`.

## Architecture Overview

OpenFrame OSS Library is organized as a layered platform foundation. Application-facing modules compose shared security, API, persistence, messaging, event, and frontend capabilities.

```mermaid
flowchart LR
    Hosts["OpenFrame Applications and Embedded Hosts"] --> Services["Service Core Modules"]
    Hosts --> Frontend["Frontend Core"]
    Hosts --> Rust["Rust Agent Libraries"]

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

## End-to-End Request and Event Flow

The typical platform flow begins at a browser, agent, or external integration. Gateway and security modules authenticate the request, API modules coordinate domain operations, data modules persist or query state, and event and messaging modules distribute changes to other services.

```mermaid
flowchart TD
    Client["Browser, Agent, or External Integration"] --> Gateway["Gateway Service Core"]
    Gateway --> Auth["Security and OAuth"]
    Auth --> Api["API Service Core and External API"]
    Api --> Domain["Shared Domain Services"]
    Domain --> Mongo["Mongo Persistence"]
    Domain --> Redis["Redis State and Cache"]
    Domain --> Pinot["Pinot Analytics"]

    Domain --> Outbox["Event Publishing and Outbox"]
    Outbox --> Kafka["Kafka Topics"]
    Kafka --> Processing["Event Processing and Stream Service"]
    Processing --> Projections["Projections, Audit, Loki, and Domain Updates"]

    Domain --> Delivery["Machine Delivery"]
    Delivery --> NatsJava["Data NATS"]
    NatsJava --> JetStream["NATS JetStream"]
    JetStream --> Agent["OpenFrame Agent"]

    Agent --> JetStream
    Agent --> Kafka
    Kafka --> ClientServices["Client and Device Services"]
```

## Repository Organization

### Platform Foundations

- `openframe-core` — shared policies, utilities, pagination, hashing, client-version handling, and common infrastructure.
- `openframe-core-crypto` — AES-GCM encryption and Cloud KMS integration boundaries.
- `openframe-security-core` — authentication, JWT, access resolution, authorization, customer scopes, and PKCE utilities.
- `openframe-security-oauth` — reactive OAuth BFF flows, login callbacks, cookies, redirects, and mobile handoffs.
- `openframe-config-core` — Spring Cloud Config Server integration and Git-backed configuration recovery.
- `openframe-access` — tenant-aware access resolution for users, API keys, roles, and customer scopes.

### API and Service Boundaries

- `openframe-api-lib` — shared API DTOs, validation, cursor codecs, mappers, and domain helpers.
- `openframe-api-service-core` — REST controllers, GraphQL fetchers, data loaders, API services, and tenant-facing DTOs.
- `openframe-external-api-service-core` — versioned external REST APIs and controlled integrated-tool proxy access.
- `openframe-gateway-service-core` — reactive HTTP and WebSocket edge routing, authentication, rate limiting, NATS mediation, and tool proxying.
- `openframe-graphql-node` and `openframe-graphql-relay` — Relay identifiers, GraphQL node loading, federation, and DGS wiring.
- `openframe-fe-feature-flags` — frontend feature-flag GraphQL access.

### Persistence and Infrastructure

- `openframe-data-mongo-common` — shared MongoDB documents, repository contracts, query filters, and tenant-aware persistence policies.
- `openframe-data-mongo-sync` — synchronous MongoDB configuration, repositories, domain services, retry handling, and lifecycle listeners.
- `openframe-data-mongo-reactive` — reactive MongoDB repositories for OAuth clients and onboarding progress.
- `openframe-data-redis` — imperative and reactive Redis configuration, caching, tenant-aware keys, and atomic counters.
- `openframe-data-pinot` — Apache Pinot connections and repositories for device, log, and audit analytics.
- `openframe-data-loki` — Loki clients, LogQL escaping, and structured tool-event persistence.
- `openframe-data-kafka` — Kafka configuration, producers, consumers, message contracts, headers, and retry classification.
- `openframe-data-nats` — NATS connection setup, subject routing, JetStream consumers, and agent-facing wire models.

### Events, Delivery, and Operations

- `openframe-event-publishing` — transactional MongoDB outbox publication and aggregate event contracts.
- `openframe-event-processing` — Kafka event consumption, projection execution, versioning, retries, and dead-letter handling.
- `openframe-event-jobs` — resumable backfill, reconciliation, projection, locking, and maintenance jobs.
- `openframe-machine-delivery` — retries, watchdogs, rollouts, offline handling, scheduling, and delivery auditing.
- `openframe-client-core` — device enrollment, agent events, remote-management results, updates, and background processing.
- `openframe-management-service-core` — startup initialization, administrative endpoints, scheduled maintenance, NATS setup, and package synchronization.
- `openframe-stream-service-core` — Kafka and Debezium deserialization, enrichment, event mapping, RMM handling, software handling, and audit workflows.
- `openframe-debezium-initializer` — Debezium connector initialization, reconciliation, health checks, and recovery.
- `openframe-data-device-aspect` — device-change observation and Kafka publication of denormalized Pinot device records.
- `openframe-data-timeentry-aspect` — cascading time-entry changes across tickets and published aggregates.

### Identity, Audit, and Notifications

- `openframe-authorization-service-core` — OAuth 2.0 authorization-server flows, tenant-aware OIDC, sessions, registration, and token issuance.
- `openframe-idp-configuration` — gateway OAuth client provisioning and reconciliation.
- `openframe-audit` — annotation-driven auditing, target metadata, failure handling, and Kafka delivery.
- `openframe-audit-reactive` — reactive audit auto-configuration and audit-topic resolution.
- `openframe-notification-core` — notification commands, channel contracts, read-state listeners, and NATS synchronization.
- `openframe-notification-mail` — SMTP and HubSpot API email providers.

### Frontend, Rust, and SDK Packages

- `openframe-frontend-core` — shared TypeScript and React components, chat infrastructure, hooks, contexts, domain types, navigation, UI primitives, and browser utilities.
- `react-embedding-example` — an embedded assistant runtime built on the frontend core package.
- `nats.rs/async-nats/src` — the asynchronous Rust NATS client consumed as `async_nats` version `0.53.1`; it provides transport, authentication, subjects, request/reply, reconnection, Service APIs, and JetStream APIs.
- `openframe_agent_lib` and `openframe_common` — published Rust libraries used by OpenFrame agent and application integrations.
- `sdk/fleetmdm` — typed Fleet MDM client, request models, inventory operations, osquery support, policy operations, software and vulnerability APIs, and Windows MDM operations.
- `openframe-tool-agent-nats-installation` — tool-agent registration-secret retrieval, including Fleet MDM enrollment integration.

## Core Module Documentation References

Detailed module documentation is organized around the repository structure above. The primary references are:

| Area | Core Documentation References |
|---|---|
| Foundation | `openframe-core`, `openframe-core-crypto`, `openframe-config-core` |
| Security | `openframe-security-core`, `openframe-security-oauth`, `openframe-access`, `openframe-authorization-service-core` |
| API | `openframe-api-lib`, `openframe-api-service-core`, `openframe-external-api-service-core` |
| Data | `openframe-data-mongo-common`, `openframe-data-mongo-sync`, `openframe-data-mongo-reactive`, `openframe-data-redis`, `openframe-data-pinot`, `openframe-data-loki` |
| Messaging | `openframe-data-kafka`, `openframe-data-nats`, `nats.rs/async-nats/src` |
| Events | `openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`, `openframe-stream-service-core` |
| Devices and Operations | `openframe-client-core`, `openframe-machine-delivery`, `openframe-management-service-core`, `openframe-debezium-initializer` |
| Audit and Notifications | `openframe-audit`, `openframe-audit-reactive`, `openframe-notification-core`, `openframe-notification-mail` |
| Frontend and SDKs | `openframe-frontend-core`, `react-embedding-example`, `sdk/fleetmdm`, `openframe-tool-agent-nats-installation` |

Together, these modules provide the reusable contracts and infrastructure that OpenFrame services use to authenticate tenants, expose APIs, persist domain state, process events, communicate with agents, deliver notifications, and render shared frontend experiences.