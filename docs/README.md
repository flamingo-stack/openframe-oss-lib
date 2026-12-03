# OpenFrame OSS Library Documentation

Welcome to the documentation for **OpenFrame OSS Library** (`openframe-oss-lib`), the shared library foundation behind [OpenFrame](https://openframe.ai), the unified, AI-driven MSP platform built by [Flamingo](https://flamingo.run).

## 📚 Table of Contents

### Getting Started

- [Introduction](./getting-started/introduction.md) — `openframe-oss-lib` is the shared library foundation behind [OpenFrame](https://openframe.ai), the unified, AI-driven MSP platform built by [Flamingo](https://flamingo.run)
- [Prerequisites](./getting-started/prerequisites.md) — `openframe-oss-lib` ([flamingo-stack/openframe-oss-lib](https://github.com/flamingo-stack/openframe-oss-lib)) is a multi-ecosystem library repository: a Maven root
- [Quick Start](./getting-started/quick-start.md) — OpenFrame OSS Library (`openframe-oss-lib`) is the shared library foundation of the OpenFrame platform, publishing Maven, npm, and Cargo packages
- [First Steps](./getting-started/first-steps.md) — Covers what to do right after you have `openframe-oss-lib` building locally: how to verify the install and how modules are typically wired into a consuming service

### Development

- [Development Overview](./development/README.md) — This section collects everything needed to build, extend, and validate `openframe-oss-lib`: the shared-library foundation that publishes OpenFrame's reusable Maven, npm, and Cargo packages
- [Architecture Overview](./development/architecture/README.md) — OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is the shared library foundation for the OpenFrame platform, and is not a standalone deployable service
- [Contributing Guidelines](./development/contributing/guidelines.md) — OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is a multi-ecosystem shared library: Java/Maven modules under `com.openframe.oss`, the frontend package, and more
- [Security](./development/security/README.md) — OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is the shared library foundation that most OpenFrame Java services, the frontend core package, and the agent depend on
- [Environment Setup](./development/setup/environment.md) — Covers the local tooling, IDE configuration, and environment variables needed to build and develop against `openframe-oss-lib`, the shared Java, Rust, and TypeScript codebase
- [Local Development](./development/setup/local-development.md) — This is a multi-module repository: a Maven multi-module tree of Java libraries, a Cargo workspace (the Rust agent and a shared crate), and an npm package plus a sample app
- [Testing](./development/testing/README.md) — OpenFrame OSS Library is a multi-ecosystem library: Maven modules under `com.openframe.oss` (Java 25, Spring Boot 4.1), the `@flamingo-stack/openframe-frontend-core` npm package, and Cargo crates

### Reference

Reference docs are generated from the source code and live under `./reference/architecture/`. The index below groups them by module family. Each link goes to the module's own page, which has a short description of its purpose.

**Top level**

- [Architecture Overview](./reference/architecture/README.md) — `openframe-oss-lib` is the shared library foundation for OpenFrame; it publishes reusable Java, Rust, TypeScript, JavaScript, and frontend modules
- [Ecosystem](./reference/architecture/ecosystem.md) — OpenFrame OSS Library is a **library** (bash, java, javascript, python, rust, tsx, typescript)

**Core Java foundation**

- [Core Foundation](./reference/architecture/core-foundation/core-foundation.md) — The shared Java foundation published as `com.openframe.oss:openframe-core`
- [Api Lib Core](./reference/architecture/api-lib-core/api-lib-core.md) — The reusable API-domain library for OpenFrame's Java services: contracts, DTOs, validation rules, mappers, and utility functions
- [Config Core](./reference/architecture/config-core/config-core.md) — The Spring-based configuration-server integration for OpenFrame services
- [Core Crypto](./reference/architecture/core-crypto/core-crypto.md) — Application-level encryption for tenant secrets and other sensitive values
- [Security Core](./reference/architecture/security-core/security-core.md) — Shared security primitives: RSA key loading, JWT encoder and decoder creation
- [Security Oauth](./reference/architecture/security-oauth/security-oauth.md) — The reactive OAuth back-end-for-frontend boundary for OpenFrame authentication
- [Client Core](./reference/architecture/client-core/client-core.md) — The Spring-based runtime module for managing OpenFrame machines and their installed agents
- [Audit Core](./reference/architecture/audit-core/audit-core.md) — Cross-cutting audit infrastructure for OpenFrame's servlet-based Spring applications
  - [Authorization And Configuration](./reference/architecture/audit-core/authorization-and-configuration.md)
  - [Method Interception](./reference/architecture/audit-core/method-interception.md)
  - [Target Metadata](./reference/architecture/audit-core/target-metadata.md)
- [Authorization Service Core](./reference/architecture/authorization-service-core/authorization-service-core.md) — Multi-tenant authentication and OAuth 2.0 authorization layer for OpenFrame
- [Idp Configuration](./reference/architecture/idp-configuration/idp-configuration.md) — Provisions and reconciles the gateway's OAuth client in MongoDB
- [Gateway Service Core](./reference/architecture/gateway-service-core/gateway-service-core.md) — The reactive edge layer for OpenFrame: Spring Cloud Gateway configuration, WebFlux security, HTTP and WebSocket proxying
- [Graphql Node Relay](./reference/architecture/graphql-node-relay/graphql-node-relay.md) — Reusable GraphQL infrastructure for Relay-style global node identifiers and DGS entity resolution
- [Notification Core](./reference/architecture/notification-core/notification-core.md) — The policy and delivery boundary for application notifications
- [Notification Mail](./reference/architecture/notification-mail/notification-mail.md) — Outbound email implementations used by OpenFrame
- [Sdk Fleetmdm](./reference/architecture/sdk-fleetmdm/sdk-fleetmdm.md) — A Java client library for Fleet MDM's REST API
- [Machine Delivery](./reference/architecture/machine-delivery/machine-delivery.md) — Coordinates reliable delivery of machine-scoped work to OpenFrame clients
  - [Delivery Configuration](./reference/architecture/machine-delivery/delivery_configuration.md)
  - [Delivery Contracts](./reference/architecture/machine-delivery/delivery_contracts.md)
  - [Delivery Scheduling](./reference/architecture/machine-delivery/delivery_scheduling.md)
  - [Delivery Configuration (sub-module)](./reference/architecture/machine-delivery/machine-delivery/delivery_configuration/delivery_configuration.md)
  - [Delivery Contracts (sub-module)](./reference/architecture/machine-delivery/machine-delivery/delivery_contracts/delivery_contracts.md)
  - [Delivery Scheduling (sub-module)](./reference/architecture/machine-delivery/machine-delivery/delivery_scheduling/delivery_scheduling.md)
- [Management Service Core](./reference/architecture/management-service-core/management-service-core.md) — Startup, administration, synchronization, and maintenance layer for an OpenFrame tenant-management deployment
- [Pinot Initializer](./reference/architecture/pinot-initializer/pinot-initializer.md) — Provisions and reconciles Apache Pinot schemas and table configurations
- [Debezium Initializer](./reference/architecture/debezium-initializer/debezium-initializer.md) — Manages the lifecycle and health of Kafka Connect Debezium connectors
- [Tool Agent Nats Installation](./reference/architecture/tool-agent-nats-installation/tool-agent-nats-installation.md) — Secret-retrieval boundary used when an OpenFrame tool agent must be registered with Fleet MDM
- [External Api Service Core](./reference/architecture/external-api-service-core/external-api-service-core.md) — Exposes the OpenFrame platform through a stable, API-key-authenticated REST surface
- [Fe Feature Flags](./reference/architecture/fe-feature-flags/fe-feature-flags.md) — Tenant-aware feature flag evaluation for the OpenFrame frontend

**Api Service Core modules**

- [Api Service Core](./reference/architecture/api-service-core/api-service-core.md) — The Spring-based application layer for the OpenFrame API, published as `com.openframe.oss:openframe-api-service-core`
- [Api Config](./reference/architecture/api-service-core/api-config/api-config.md) — Spring Boot and Netflix DGS configuration for the OpenFrame API service
- [Api Controllers](./reference/architecture/api-service-core/api-controllers/api-controllers.md) — The HTTP boundary for the OpenFrame API service
- [Api Datafetchers](./reference/architecture/api-service-core/api-datafetchers/api-datafetchers.md) — The GraphQL boundary for the OpenFrame API service
- [Api Datafetchers Rmm](./reference/architecture/api-service-core/api-datafetchers-rmm/api-datafetchers-rmm.md) — The GraphQL resolver layer for remote monitoring and management (RMM) capabilities
- [Api Dataloaders](./reference/architecture/api-service-core/api-dataloaders/api-dataloaders.md) — GraphQL DGS DataLoader implementations used by the OpenFrame API service
- [Api Relay](./reference/architecture/api-service-core/api-relay/api-relay.md) — GraphQL Relay integration points for the API service
- [Api Service Agentkey](./reference/architecture/api-service-core/api-service-agentkey/api-service-agentkey.md) — A uniform service boundary for reading and rotating credentials used by agents
- [Api Service Core Services](./reference/architecture/api-service-core/api-service-core-services/api-service-core-services.md) — Application services that coordinate tenant-aware API behavior
- [Api Service Packagesearch](./reference/architecture/api-service-core/api-service-packagesearch/api-service-packagesearch.md) — Common package-search abstraction across Homebrew, Chocolatey, and winget
- [Api Service Processor](./reference/architecture/api-service-core/api-service-processor/api-service-processor.md) — Default lifecycle hooks used after selected domain operations complete
- [Api Service User](./reference/architecture/api-service-core/api-service-user/api-service-user.md) — Application service for reading and managing tenant users
- [Api Support](./reference/architecture/api-service-core/api-support/api-support.md) — Null-safe, reusable accessors for the authenticated principal
- [Api Tenant](./reference/architecture/api-service-core/api-tenant/api-tenant.md) — The HTTP-request boundary for tenant resolution

**Api Service Core DTO modules**

- [Api Dto](./reference/architecture/api-service-core/api-dto/api-dto.md) and sub-modules: [Assignment](./reference/architecture/api-service-core/api-dto/api_dto_assignment.md), [Audit](./reference/architecture/api-service-core/api-dto/api_dto_audit.md), [Device](./reference/architecture/api-service-core/api-dto/api_dto_device.md), [Force Request](./reference/architecture/api-service-core/api-dto/api_dto_force_request.md), [Force Response](./reference/architecture/api-service-core/api-dto/api_dto_force_response.md), [Invitation](./reference/architecture/api-service-core/api-dto/api_dto_invitation.md), [Knowledgebase](./reference/architecture/api-service-core/api-dto/api_dto_knowledgebase.md), [Notification](./reference/architecture/api-service-core/api-dto/api_dto_notification.md), [Oauth](./reference/architecture/api-service-core/api-dto/api_dto_oauth.md), [Oidc](./reference/architecture/api-service-core/api-dto/api_dto_oidc.md), [Organization](./reference/architecture/api-service-core/api-dto/api_dto_organization.md), [Packagesearch](./reference/architecture/api-service-core/api-dto/api_dto_packagesearch.md), [Rmm Osupdate](./reference/architecture/api-service-core/api-dto/api_dto_rmm_osupdate.md), [Timetracking](./reference/architecture/api-service-core/api-dto/api_dto_timetracking.md), [Tool](./reference/architecture/api-service-core/api-dto/api_dto_tool.md), [Update](./reference/architecture/api-service-core/api-dto/api_dto_update.md), [User](./reference/architecture/api-service-core/api-dto/api_dto_user.md)
- Dedicated DTO modules (one Maven-style module per domain): [Api Dto Assignment](./reference/architecture/api-service-core/api-dto-assignment/api-dto-assignment.md), [Api Dto Audit](./reference/architecture/api-service-core/api-dto-audit/api-dto-audit.md), [Api Dto Device](./reference/architecture/api-service-core/api-dto-device/api-dto-device.md), [Api Dto Force Request](./reference/architecture/api-service-core/api-dto-force-request/api-dto-force-request.md), [Api Dto Force Response](./reference/architecture/api-service-core/api-dto-force-response/api-dto-force-response.md), [Api Dto Invitation](./reference/architecture/api-service-core/api-dto-invitation/api-dto-invitation.md), [Api Dto Knowledgebase](./reference/architecture/api-service-core/api-dto-knowledgebase/api-dto-knowledgebase.md), [Api Dto Notification](./reference/architecture/api-service-core/api-dto-notification/api-dto-notification.md), [Api Dto Oauth](./reference/architecture/api-service-core/api-dto-oauth/api-dto-oauth.md), [Api Dto Oidc](./reference/architecture/api-service-core/api-dto-oidc/api-dto-oidc.md), [Api Dto Organization](./reference/architecture/api-service-core/api-dto-organization/api-dto-organization.md), [Api Dto Packagesearch](./reference/architecture/api-service-core/api-dto-packagesearch/api-dto-packagesearch.md), [Api Dto Rmm Osupdate](./reference/architecture/api-service-core/api-dto-rmm-osupdate/api-dto-rmm-osupdate.md), [Api Dto Timetracking](./reference/architecture/api-service-core/api-dto-timetracking/api-dto-timetracking.md), [Api Dto Tool](./reference/architecture/api-service-core/api-dto-tool/api-dto-tool.md), [Api Dto Update](./reference/architecture/api-service-core/api-dto-update/api-dto-update.md), [Api Dto User](./reference/architecture/api-service-core/api-dto-user/api-dto-user.md)

**Data access modules**

- [Data Mongo Common](./reference/architecture/data-mongo-common/data-mongo-common.md) — Shared persistence model and data-layer contract for MongoDB-backed services
- [Data Mongo Reactive](./reference/architecture/data-mongo-reactive/data-mongo-reactive.md) — Non-blocking MongoDB repository boundary used by WebFlux-based components
- [Data Mongo Repository](./reference/architecture/data-mongo-repository/data-mongo-repository.md) — Technology-agnostic repository contracts and MongoDB-backed search behavior
- [Data Mongo Sync](./reference/architecture/data-mongo-sync/data-mongo-sync.md) — Synchronous MongoDB persistence module, with many focused sub-modules:
  - [Assignment Repository](./reference/architecture/data-mongo-sync/assignment-repository/assignment-repository.md)
  - [Audit Dto](./reference/architecture/data-mongo-sync/audit-dto/audit-dto.md)
  - [Auth User Repository](./reference/architecture/data-mongo-sync/auth-user-repository/auth-user-repository.md)
  - [Delivery Contract](./reference/architecture/data-mongo-sync/delivery-repository/delivery-contract.md), [Delivery Persistence](./reference/architecture/data-mongo-sync/delivery-repository/delivery-persistence.md), [Delivery Repository](./reference/architecture/data-mongo-sync/delivery-repository/delivery-repository.md), [Delivery Sequencing](./reference/architecture/data-mongo-sync/delivery-repository/delivery-sequencing.md)
  - [Device Repository](./reference/architecture/data-mongo-sync/device-repository/device-repository.md)
  - [Email Repository](./reference/architecture/data-mongo-sync/email-repository/email-repository.md)
  - [Event Repository](./reference/architecture/data-mongo-sync/event-repository/event-repository.md)
  - [Knowledgebase Repository](./reference/architecture/data-mongo-sync/knowledgebase-repository/knowledgebase-repository.md)
  - [Machine Service](./reference/architecture/data-mongo-sync/machine-service/machine-service.md)
  - [Mongo Config](./reference/architecture/data-mongo-sync/mongo-config/mongo-config.md)
  - [Notification Repository](./reference/architecture/data-mongo-sync/notification-repository/notification-repository.md), with sub-modules [Notification Query](./reference/architecture/data-mongo-sync/notification-repository/notification-repository/notification-query/notification-query.md), [Notification Read State](./reference/architecture/data-mongo-sync/notification-repository/notification-repository/notification-read-state/notification-read-state.md), [Notification Settings](./reference/architecture/data-mongo-sync/notification-repository/notification-repository/notification-settings/notification-settings.md)
  - [Oauth Repository](./reference/architecture/data-mongo-sync/oauth-repository/oauth-repository.md)
  - [Onboarding Repository](./reference/architecture/data-mongo-sync/onboarding-repository/onboarding-repository.md), [Tenant Progress](./reference/architecture/data-mongo-sync/onboarding-repository/tenant-progress.md), [User Progress](./reference/architecture/data-mongo-sync/onboarding-repository/user-progress.md)
  - [Organization Repository](./reference/architecture/data-mongo-sync/organization-repository/organization-repository.md)
  - [Osupdate Repository](./reference/architecture/data-mongo-sync/osupdate-repository/osupdate-repository.md), [Projection Models](./reference/architecture/data-mongo-sync/osupdate-repository/projection-models.md), [Repository Implementations](./reference/architecture/data-mongo-sync/osupdate-repository/repository-implementations.md), [Repository Interfaces](./reference/architecture/data-mongo-sync/osupdate-repository/repository-interfaces.md)
  - [Push Device Repository](./reference/architecture/data-mongo-sync/push-device-repository/push-device-repository.md) and its [component page](./reference/architecture/data-mongo-sync/push-device-repository/push-device-repository/push-device-repository.md)
  - [Repository Support](./reference/architecture/data-mongo-sync/repository-support/repository-support.md)
  - [Retry Support](./reference/architecture/data-mongo-sync/retry-support/retry-support.md)
  - [Rmm Policy Repository](./reference/architecture/data-mongo-sync/rmm-policy-repository/rmm-policy-repository.md)
  - [Rmm Service](./reference/architecture/data-mongo-sync/rmm-service/rmm-service.md)
  - [Sequence Repository](./reference/architecture/data-mongo-sync/sequence-repository/sequence-repository.md), [Default Sequence Repository](./reference/architecture/data-mongo-sync/sequence-repository/default-sequence-repository.md), [Tenant Scoped Sequence Repository](./reference/architecture/data-mongo-sync/sequence-repository/tenant-scoped-sequence-repository.md)
  - [Software Matching Helpers](./reference/architecture/data-mongo-sync/software-matching-helpers/software-matching-helpers.md), [Software Matching Service](./reference/architecture/data-mongo-sync/software-matching-service/software-matching-service.md)
  - [Software Repository](./reference/architecture/data-mongo-sync/software-repository/software-repository.md)
  - [Tenant Repository](./reference/architecture/data-mongo-sync/tenant-repository/tenant-repository.md)
  - [Ticket Repository](./reference/architecture/data-mongo-sync/ticket-repository/ticket-repository.md)
  - [Timetracking Repository](./reference/architecture/data-mongo-sync/timetracking-repository/timetracking-repository.md)
  - [Tool Repository](./reference/architecture/data-mongo-sync/tool-repository/tool-repository.md)
  - [User Repository](./reference/architecture/data-mongo-sync/user-repository/user-repository.md), [Invitation Query Repository](./reference/architecture/data-mongo-sync/user-repository/invitation-query-repository.md), [User Publication](./reference/architecture/data-mongo-sync/user-repository/user-publication.md), [User Query Repository](./reference/architecture/data-mongo-sync/user-repository/user-query-repository.md)
- [Data Kafka](./reference/architecture/data-kafka/data-kafka.md) — The OpenFrame Kafka integration layer for Spring applications
- [Data Loki](./reference/architecture/data-loki/data-loki.md) — OpenFrame's integration with Grafana Loki, with [Logql Safety](./reference/architecture/data-loki/logql-safety.md), [Loki Configuration](./reference/architecture/data-loki/loki-configuration.md), and [Tool Event Storage](./reference/architecture/data-loki/tool-event-storage.md)
- [Data Nats](./reference/architecture/data-nats/data-nats.md) — OpenFrame's messaging adapter for NATS and NATS JetStream
- [Data Pinot](./reference/architecture/data-pinot/data-pinot.md) — Pinot-backed query layer for high-volume device and client-log data
- [Data Redis](./reference/architecture/data-redis/data-redis.md) — Spring Boot integration for Redis-backed caching and reactive access
- [Data Device Aspect](./reference/architecture/data-device-aspect/data-device-aspect.md) — Keeps device projections synchronized with device and tag data
- [Data Timeentry Aspect](./reference/architecture/data-timeentry-aspect/data-timeentry-aspect.md) — Keeps denormalized ticket titles on time-entry records synchronized

**Event processing modules**

- [Event Jobs](./reference/architecture/event-jobs/event-jobs.md) — Scheduled, resumable maintenance workflows for event-driven projections
- [Event Processing](./reference/architecture/event-processing/event-processing.md) — Spring Boot infrastructure that consumes published aggregate events from Kafka
- [Event Publishing](./reference/architecture/event-publishing/event-publishing.md) — Transactional bridge between MongoDB aggregate writes and downstream event consumers

**Stream Service Core modules**

- [Stream Service Core](./reference/architecture/stream-service-core/stream-service-core.md) — OpenFrame's event-processing pipeline for Kafka and Debezium data, with sub-modules:
  - [Enrichment Services](./reference/architecture/stream-service-core/enrichment-services/enrichment-services.md)
  - [Event Deserializers](./reference/architecture/stream-service-core/event-deserializers/event-deserializers.md)
  - [Event Mapping](./reference/architecture/stream-service-core/event-mapping/event-mapping.md)
  - [Fleet Models](./reference/architecture/stream-service-core/fleet-models/fleet-models.md)
  - [Kafka Config](./reference/architecture/stream-service-core/kafka-config/kafka-config.md)
  - [Kafka Listener](./reference/architecture/stream-service-core/kafka-listener/kafka-listener.md)
  - [Message Handlers](./reference/architecture/stream-service-core/message-handlers/message-handlers.md)
  - [Rmm Enrichment Service](./reference/architecture/stream-service-core/rmm-enrichment-service/rmm-enrichment-service.md)
  - [Rmm Handlers](./reference/architecture/stream-service-core/rmm-handlers/rmm-handlers.md)
  - [Software Handlers](./reference/architecture/stream-service-core/software-handlers/software-handlers.md)
  - [Util](./reference/architecture/stream-service-core/util/util.md)

**Rust / JetStream / NATS modules**

- [Nats Core](./reference/architecture/nats-core/nats-core.md) — The asynchronous NATS client surface assembled from the `async_nats` artifact
- [Jetstream Core](./reference/architecture/jetstream-core/jetstream-core.md) — Shared Rust implementation layer for JetStream, with sub-modules:
  - [Account Management](./reference/architecture/jetstream-core/account-management/account-management.md)
  - [Consumer Core](./reference/architecture/jetstream-core/consumer-core/consumer-core.md), [Consumer Pull](./reference/architecture/jetstream-core/consumer-pull/consumer-pull.md), [Consumer Push](./reference/architecture/jetstream-core/consumer-push/consumer-push.md)
  - [Jetstream Context](./reference/architecture/jetstream-core/jetstream-context/jetstream-context.md), [Jetstream Init](./reference/architecture/jetstream-core/jetstream-init/jetstream-init.md)
  - [Kv Bucket](./reference/architecture/jetstream-core/kv-bucket/kv-bucket.md), [Kv Core](./reference/architecture/jetstream-core/kv-core/kv-core.md)
  - [Message Core](./reference/architecture/jetstream-core/message-core/message-core.md)
  - [Object Store Core](./reference/architecture/jetstream-core/object-store-core/object-store-core.md)
  - [Publish Core](./reference/architecture/jetstream-core/publish-core/publish-core.md)
  - [Response Core](./reference/architecture/jetstream-core/response-core/response-core.md)
  - [Stream Core](./reference/architecture/jetstream-core/stream-core/stream-core.md)

**Frontend core modules (`@flamingo-stack/openframe-frontend-core`)**

The frontend package groups a large number of presentation, type, and utility modules under `reference/architecture/frontend-core-*`. Notable top-level entry points:

- [Frontend Core Components](./reference/architecture/frontend-core-components/frontend-core-components.md) — The primary reusable UI module, containing dozens of feature and UI sub-modules (chat, devices, tickets, scripts, software, navigation, onboarding, and more — browse the directory tree under `reference/architecture/frontend-core-components/` for each feature)
- [Frontend Core Chat Protocol](./reference/architecture/frontend-core-chat-protocol/frontend-core-chat-protocol.md) — The server-safe TypeScript contract for OpenFrame conversations, with sub-modules on [Attachments](./reference/architecture/frontend-core-chat-protocol/frontend_core_chat_protocol/attachments/attachments.md), [Citations and Records](./reference/architecture/frontend-core-chat-protocol/frontend_core_chat_protocol/citations_and_records/citations_and_records.md), [GraphQL and Participants](./reference/architecture/frontend-core-chat-protocol/frontend_core_chat_protocol/graphql_and_participants/graphql_and_participants.md), [Message and Approvals](./reference/architecture/frontend-core-chat-protocol/frontend_core_chat_protocol/message_and_approvals/message_and_approvals.md), [Wire and Reduction](./reference/architecture/frontend-core-chat-protocol/frontend_core_chat_protocol/wire_and_reduction/wire_and_reduction.md)
- [Frontend Core Contexts Hooks Nats](./reference/architecture/frontend-core-contexts-hooks-nats/frontend-core-contexts-hooks-nats.md) — Runtime integration layer combining host-provided React contexts with NATS-backed hooks
- [Frontend Core Schemas Types Utils](./reference/architecture/frontend-core-schemas-types-utils/frontend-core-schemas-types-utils.md) — The shared contract and utility layer for the OpenFrame frontend (dozens of `types-*` and `utils-*` sub-modules covering auth, blog, vendors, media, navigation, and more — browse the directory under `reference/architecture/frontend-core-schemas-types-utils/`)

**Other repository utilities**

- [React Embedding Example](./reference/architecture/react-embedding-example/react-embedding-example.md) — Adapts the shared OpenFrame frontend library for an embedded chat experience
- [Presence](./reference/architecture/README.md) — See the top-level architecture overview for how presence and other smaller published modules fit together

### Diagrams

Visual documentation - View Mermaid diagrams in: `./diagrams/architecture/`

The diagrams directory contains per-module architecture diagrams (class, sequence, and flow diagrams) generated alongside the reference docs above — for example `api-service-core.mmd`, `data-mongo-sync.mmd`, `jetstream-core.mmd`, and `chat-engine-and-transport.mmd` mirror their corresponding reference pages.

### CLI Tools

The OpenFrame Main CLI tool for self hosting deployment is maintained in a separate repository:
- **Repository**: [flamingo-stack/openframe-cli](https://github.com/flamingo-stack/openframe-cli)
- **Documentation**: [CLI Documentation](https://github.com/flamingo-stack/openframe-cli/blob/main/docs/README.md)

**Note**: CLI tools are NOT located in this repository. Always refer to the external repository for installation and usage.

## 🧭 How This Repository Fits the OpenFrame Ecosystem

`openframe-oss-lib` publishes over 40 Maven artifacts under `com.openframe.oss`, the `@flamingo-stack/openframe-frontend-core` npm package, and the `openframe_agent_lib` / `openframe_common` Cargo crates. It depends on the [NATS Rust Client](https://github.com/flamingo-stack/nats.rs) (`async_nats`) for its Rust JetStream integration.

Downstream, [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) pins nearly every Maven artifact and the `openframe_agent_lib` crate published here, and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) pins the `@flamingo-stack/openframe-frontend-core` npm package. Because public symbols in this repository are consumed across those repositories, removing or renaming one is a cross-repository change — see the [Ecosystem](./reference/architecture/ecosystem.md) page for the full dependency graph.

## 📖 Quick Links
- [Project README](../README.md) - Main project README
- [Contributing](../CONTRIBUTING.md) - How to contribute
- [License](../LICENSE.md) - License information

---
*Documentation generated by [🦩 Flamingo Code Documentation](https://flamingo.run)*
