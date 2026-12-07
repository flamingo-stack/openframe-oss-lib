# OpenFrame OSS Library

## Purpose

`openframe-oss-lib` is the shared library foundation for OpenFrame. It publishes reusable Java, Rust, TypeScript, JavaScript, and frontend modules that provide:

- API, GraphQL, REST, authorization, gateway, and security capabilities.
- MongoDB, Redis, Kafka, NATS, Loki, and Pinot integrations.
- Event publishing, event processing, Debezium initialization, and machine delivery.
- Device, ticket, notification, audit, RMM, and time-entry infrastructure.
- Fleet MDM SDK integrations and agent-registration support.
- Frontend components, chat protocols, contexts, hooks, schemas, types, and utilities.

The repository is a multi-ecosystem library rather than a standalone application. Its Java artifacts are published under `com.openframe.oss`, the frontend library is published as `@flamingo-stack/openframe-frontend-core`, and Rust artifacts include `openframe_agent_lib` and `openframe_common`.

## End-to-End Architecture

OpenFrame applications combine the reusable frontend, edge, service, domain, persistence, messaging, and agent-facing modules from this repository.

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
    Client --> Agent["OpenFrame Agent"]
    Agent --> Rust["Rust Agent Libraries"]

    Domain --> Fleet["Fleet MDM SDK"]
    Domain --> Pinot["Pinot Query and Initialization Modules"]
    Domain --> Loki["Loki Data Module"]
```

The architecture separates transport and infrastructure from application behavior. API modules define service-facing contracts, data modules provide persistence and messaging boundaries, event modules maintain asynchronous projections, and client or delivery modules connect backend workflows to OpenFrame agents.

## Runtime Data Flow

```mermaid
sequenceDiagram
    participant User as "User or Agent"
    participant Edge as "Gateway"
    participant Service as "OpenFrame Service"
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

## Core Module Documentation

### API, Edge, and Security

- **API Lib Core** — Shared DTOs, validation, mappers, domain services, ticketing, RMM, knowledge-base, software, vulnerability, and time-tracking contracts. Source path: `openframe-api-lib/src/main/java/com/openframe/api`.
- **API Service Core** — REST controllers, GraphQL datafetchers, dataloaders, API DTOs, tenant context, processors, and application-facing services. Source path: `openframe-api-service-core/src/main/java/com/openframe/api`.
- **External API Service Core** — API-key-authenticated external REST resources and controlled integrated-tool proxying. Source path: `openframe-external-api-service-core/src/main/java/com/openframe/external`.
- **Gateway Service Core** — Reactive routing, JWT and API-key checks, tenant-aware upstream routing, WebSocket proxying, and NATS-over-WebSocket access. Source path: `openframe-gateway-service-core/src/main/java/com/openframe/gateway`.
- **Authorization Service Core** — Multi-tenant OAuth 2.0, OIDC, SSO, registration, invitation, token, session, and tenant-signing-key flows. Source path: `openframe-authorization-service-core/src/main/java/com/openframe/authz`.
- **Security Core** and **Security OAuth** — Shared JWT, RSA, PKCE, OAuth BFF, cookie, callback, refresh, revocation, and native sign-in primitives.
- **GraphQL Node Relay** — Relay global identifiers, node loading, DGS wiring, federation integration, and authorization-aware resolution.

### Data and Infrastructure

- **Data Mongo Common** — Shared MongoDB documents, embedded values, filters, indexes, tenant conventions, and persistence contracts.
- **Data Mongo Sync** — Synchronous repositories, tenant-aware templates, aggregations, lifecycle updates, and MongoDB infrastructure.
- **Data Mongo Reactive** — Reactive repository configuration and non-blocking OAuth and onboarding access.
- **Data Mongo Repository** — Reusable repository contracts and package-catalog search behavior.
- **Data Redis** — Cache configuration, synchronous and reactive Redis templates, repository scanning, and tenant-aware key conventions.
- **Data Kafka** — Kafka producers, consumers, serializers, topic registration, event envelopes, and publishing failure classification.
- **Data Nats** — Java NATS and JetStream integration, durable listeners, machine subjects, delivery contracts, and agent messaging.
- **Data Loki** — Tenant-aware tool-event storage, LogQL safety, Loki HTTP access, and event reconstruction.
- **Data Pinot** and **Pinot Initializer** — Analytical device and log queries plus Pinot schema and table provisioning.
- **Config Core** — Spring Cloud Config integration, approved logging configuration delivery, and Git-cache recovery.
- **Core Foundation** — Shared client compatibility, JSON, pagination, email policy, hashing, REST-client, validation, and operational utilities.
- **Core Crypto** — AES-256-GCM encryption with legacy, local, and Google Cloud KMS-backed modes.

### Events, Delivery, and Agent Integration

- **Event Publishing** — Transactional MongoDB outbox capture, aggregate specifications, event schemas, topic naming, and publication boundaries.
- **Event Processing** — Kafka projection consumers, retries, dead-letter publishing, topic validation, and projection execution.
- **Event Jobs** — Resumable backfills, projection reconciliation, progress tracking, metrics, and distributed scheduling.
- **Stream Service Core** — Kafka and Debezium deserialization, enrichment, normalized event mapping, RMM handling, and software reconciliation.
- **Debezium Initializer** — Connector initialization, reconciliation, health checks, recovery, recreation limits, and continuity repair.
- **Machine Delivery** — Delivery seeds, persistence, sequencing, retries, watchdogs, rollout scheduling, and transport-independent dispatch.
- **Client Core** — Agent registration, machine event ingestion, RMM execution, delivery acknowledgements, recovery jobs, and feature flags.
- **Tool Agent NATS Installation** — Fleet MDM enrollment-secret retrieval for tool-agent registration.
- **SDK FleetMDM** — Typed Fleet MDM REST client and models for inventory, queries, policies, software, vulnerabilities, and enrollment secrets.

### Domain and Cross-Cutting Modules

- **Audit Core** — Method auditing, authorization-denial auditing, metadata evaluation, startup validation, and audit targets.
- **Management Service Core** — Startup synchronization, administrative operations, maintenance jobs, package catalogues, and client-version coordination.
- **Notification Core** and **Notification Mail** — Notification commands, channel extensions, read-state events, NATS relays, SMTP delivery, and HubSpot delivery.
- **Data Device Aspect** — Device and tag projection publication to Kafka after repository changes.
- **Data Timeentry Aspect** — Ticket-title propagation to denormalized time-entry records.
- **FE Feature Flags** — Configuration-based and tenant-specific frontend feature flag evaluation through GraphQL.
- **IdP Configuration** — Startup provisioning and reconciliation of the gateway OAuth client.
- **OpenFrame Audit, Config, Crypto, and Security modules** — Shared Spring Boot auto-configuration libraries used across tenant services.

### Frontend Modules

- **Frontend Core Components** — Reusable UI components for chat, devices, tickets, software, policies, logs, knowledge bases, navigation, authentication, onboarding, media, Markdown, and responsive layouts. Source path: [`openframe-frontend-core/src/components`](https://github.com/flamingo-stack/openframe-oss-lib/tree/main/openframe-frontend-core/src/components).
- **Frontend Core Chat Protocol** — Canonical chat messages, ordered parts, attachments, citations, approvals, progress updates, stream decoding, and reducers.
- **Frontend Core Contexts, Hooks, and NATS** — Host runtime contexts, framework shims, API helpers, accessibility hooks, stateful hooks, and browser-safe NATS integration.
- **Frontend Core Schemas, Types, and Utils** — Shared TypeScript contracts, validation schemas, formatting, URL, storage, Markdown, media, navigation, and platform utilities.
- **React Embedding Example** — A small host integration showing how an embedded application supplies assistant identity, runtime configuration, authentication, and chat-opening behavior.

## Published Artifacts

The repository currently publishes:

- Maven modules under `com.openframe.oss`, including API, security, data, event, delivery, notification, and Fleet MDM artifacts at version `7.3.41`.
- The npm package `@flamingo-stack/openframe-frontend-core` at version `0.0.108`.
- The Cargo packages `openframe_agent_lib` and `openframe_common` at version `0.1.0`.
- The Rust NATS client dependency `async_nats` at pinned version `0.53.1`.

For source-level navigation, use the repository tree and the module paths listed above: [OpenFrame OSS Library](https://github.com/flamingo-stack/openframe-oss-lib/tree/main).