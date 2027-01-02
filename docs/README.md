# OpenFrame OSS Library Documentation

Welcome to the documentation for **OpenFrame OSS Library** (`flamingo-stack/openframe-oss-lib`), the shared Maven, npm, and Cargo foundation that powers the OpenFrame platform. This library publishes reusable Java/Spring Boot modules under `com.openframe.oss`, the `@flamingo-stack/openframe-frontend-core` npm package, and the `openframe_agent_lib` / `openframe_common` Rust crates consumed across the OpenFrame ecosystem.

## 📚 Table of Contents

### Getting Started

- [Introduction](./getting-started/introduction.md) - `openframe-oss-lib` is the shared library repository that underpins the OpenFrame platform, the unified, AI-driven MSP (Managed Service Provider) tooling
- [Prerequisites](./getting-started/prerequisites.md) - What you need before working with this multi-language library repository that publishes Maven, npm, and Cargo artifacts
- [Quick Start](./getting-started/quick-start.md) - How to get started with the Maven, npm, and Cargo monorepo that publishes the shared building blocks of OpenFrame
- [First Steps](./getting-started/first-steps.md) - `openframe-oss-lib` is a library repository, not a standalone application; it is the shared foundation consumed by OpenFrame services and frontends

### Development

- [Development Overview](./development/README.md) - The entry point for anyone working on `openframe-oss-lib`, the shared library repository behind the OpenFrame platform
- [Architecture Overview](./development/architecture/README.md) - `openframe-oss-lib` is the shared library repository for the OpenFrame platform
- [Contributing Guidelines](./development/contributing/guidelines.md) - How to contribute to the polyglot monorepo publishing Maven, npm, and Cargo artifacts
- [Security](./development/security/README.md) - Security practices and considerations for this repository
- [Development Environment Setup](./development/setup/environment.md) - Setting up a polyglot development environment spanning Java/Spring Boot, npm, and Rust
- [Local Development](./development/setup/local-development.md) - Working locally across the Maven modules under `com.openframe.oss` and the frontend/Rust packages
- [Testing](./development/testing/README.md) - Testing practices for the library's modules

### Reference

Reference documentation is generated directly from the source code and lives under `./reference/architecture/`. It covers every published module in depth — from API and data-access layers to the frontend component library, security, event processing, and the Rust NATS/JetStream client.

**Core Platform & Ecosystem**
- [OpenFrame OSS Library Overview](./reference/architecture/README.md) - High-level description of the library and the packages it combines
- [Ecosystem](./reference/architecture/ecosystem.md) - How this library fits into the wider OpenFrame platform
- [Core](./reference/architecture/core/core.md) - The shared Java foundation for OpenFrame services
- [Core Crypto](./reference/architecture/core-crypto/core-crypto.md) - AES-256-GCM encryption foundation for OpenFrame services

**API Service Core** (see the full module tree under `./reference/architecture/api-service-core/`)
- [Api Service Core](./reference/architecture/api-service-core/api-service-core.md) - The shared Spring-based REST and GraphQL boundary for tenant administration
- [Api Lib](./reference/architecture/api-lib/api-lib.md) - The shared API-domain library defining DTOs, input contracts, and validation rules
- [Api Controllers](./reference/architecture/api-service-core/api-controllers/api-controllers.md) - The HTTP boundary exposing authenticated REST operations
- [Api Datafetchers](./reference/architecture/api-service-core/api-datafetchers/api-datafetchers.md) - The GraphQL boundary implemented with Netflix DGS
- [Api Datafetchers Mdm](./reference/architecture/api-service-core/api-datafetchers-mdm/api-datafetchers-mdm.md) - GraphQL boundary for Windows MDM capabilities
- [Api Datafetchers Rmm](./reference/architecture/api-service-core/api-datafetchers-rmm/api-datafetchers-rmm.md) - GraphQL boundary for remote monitoring and management
- [Api Dataloaders](./reference/architecture/api-service-core/api-dataloaders/api-dataloaders.md) - Request-scoped batch loaders for the GraphQL API
- [Api Relay](./reference/architecture/api-service-core/api-relay/api-relay.md) - GraphQL Relay integration
- [Api Security](./reference/architecture/api-service-core/api-security/api-security.md) - Authorization boundary for the API service
- [Api Support](./reference/architecture/api-service-core/api-support/api-support.md) - Null-safe authorization helpers
- [Api Tenant](./reference/architecture/api-service-core/api-tenant/api-tenant.md) - Request-scoped tenant-domain resolution
- [Api Service Access](./reference/architecture/api-service-core/api-service-access/api-service-access.md) - Access-catalogue and role-change notifications
- [Api Service Agentkey](./reference/architecture/api-service-core/api-service-agentkey/api-service-agentkey.md) - Credential reading and rotation for OpenFrame agents
- [Api Service Core Services](./reference/architecture/api-service-core/api-service-core-services/api-service-core-services.md) - Domain validation and SSO configuration services
- [Api Service Installer](./reference/architecture/api-service-core/api-service-installer/api-service-installer.md) - Agent installer link creation and delivery
- [Api Service Packagesearch](./reference/architecture/api-service-core/api-service-packagesearch/api-service-packagesearch.md) - Provider-neutral package discovery service
- [Api Service Processor](./reference/architecture/api-service-core/api-service-processor/api-service-processor.md) - Post-processing hooks for user, invitation, and agent-registration flows
- [Api Service User](./reference/architecture/api-service-core/api-service-user/api-service-user.md) - User lookup, listing, filtering, and profile updates
- [Api Config](./reference/architecture/api-service-core/api-config/api-config.md) - Spring and GraphQL configuration bootstrapping the API service

The many `api-dto-*` DTO modules (access, assignment, audit, core, device, device-mdm, force-request, force-response, installer, invitation, knowledgebase, mdm, notification, oauth, oidc, organization, packagesearch, rmm-osupdate, timetracking, tool, update, user) are documented individually under `./reference/architecture/api-service-core/` — each covering one focused set of transport objects.

**Audit**
- [Audit Core](./reference/architecture/audit-core/audit-core.md) - Turns application activity and authorization failures into structured audit events
- [Audit Processing](./reference/architecture/audit-core/audit-processing.md) - Runtime orchestration for recording audit events
- [Audit Targets](./reference/architecture/audit-core/audit-targets.md) - Audit target catalog and supporting transformations
- [Audit Reactive](./reference/architecture/audit-reactive/audit-reactive.md) - Spring Boot integration enabling audit support in reactive web applications

**Authentication, Security & Authorization**
- [Authorization Service Core](./reference/architecture/authorization-service-core/authorization-service-core.md) - Multi-tenant authentication and OAuth 2.0 authorization-server foundation
- [Security Core](./reference/architecture/security-core/security-core.md) - Shared authorization, authentication, JWT, OAuth, and PKCE primitives
- [Security Oauth](./reference/architecture/security-oauth/security-oauth.md) - Reactive OAuth back-channel-for-frontend boundary
- [Development Tickets](./reference/architecture/security-oauth/development_tickets.md) - In-memory, single-use handoff mechanism for OAuth token responses
- [Forwarded Headers](./reference/architecture/security-oauth/forwarded_headers.md) - Extension point for proxy/gateway-derived headers
- [Oauth Bff Flow](./reference/architecture/security-oauth/oauth_bff_flow.md) - The reactive HTTP boundary for browser, mobile, and native Apple authentication
- [Redirect Policy](./reference/architecture/security-oauth/redirect_policy.md) - Default redirect-target resolver for the OAuth security flow
- [Openframe Access](./reference/architecture/openframe-access/openframe-access.md) - Spring Boot access-resolution module for tenant-aware authorization
- [Idp Configuration](./reference/architecture/idp-configuration/idp-configuration.md) - Provisions and reconciles the gateway's OAuth client in MongoDB

**Client, Config, Gateway & Management**
- [Client Core](./reference/architecture/client-core/client-core.md) - Server-side client and device orchestration layer
- [Config Core](./reference/architecture/config-core/config-core.md) - Spring Boot configuration-server integration
- [Gateway Service Core](./reference/architecture/gateway-service-core/gateway-service-core.md) - Reactive edge layer for OpenFrame (Spring Cloud Gateway, WebFlux, Security)
- [Management Service Core](./reference/architecture/management-service-core/management-service-core.md) - Spring Boot management-plane library
- [External Api Service Core](./reference/architecture/external-api-service-core/external-api-service-core.md) - Exposes platform capabilities to API-key integrations via a versioned REST API
- [Machine Delivery](./reference/architecture/machine-delivery/machine-delivery.md) - Coordinates reliable delivery of commands to OpenFrame machines
- [Fe Feature Flags](./reference/architecture/fe-feature-flags/fe-feature-flags.md) - Exposes effective frontend feature flags via GraphQL
- Presence - see ecosystem listing
- [Tool Agent Nats Installation](./reference/architecture/tool-agent-nats-installation/tool-agent-nats-installation.md) - Registration-secret abstraction for enrolling OpenFrame tool agents

**Data Layer** (MongoDB, Kafka, Redis, NATS, Pinot, Loki)
- [Data Device Aspect](./reference/architecture/data-device-aspect/data-device-aspect.md) - Keeps device-oriented analytical views synchronized
- [Data Kafka](./reference/architecture/data-kafka/data-kafka.md) - Shared Kafka integration layer
- [Data Loki](./reference/architecture/data-loki/data-loki.md) - Integration for querying and writing structured log data in Grafana Loki
- [Data Mongo Common](./reference/architecture/data-mongo-common/data-mongo-common.md) - Shared persistence contract for MongoDB-backed services
- [Data Mongo Reactive](./reference/architecture/data-mongo-reactive/data-mongo-reactive.md) - Non-blocking MongoDB persistence for WebFlux and gateway paths
- [Configuration (Reactive Mongo)](./reference/architecture/data-mongo-reactive/configuration.md) - Reactive MongoDB integration configuration
- [Oauth Client Repository](./reference/architecture/data-mongo-reactive/oauth_client_repository.md) - Reactive persistence for OAuth client registrations
- [Onboarding Progress Repositories](./reference/architecture/data-mongo-reactive/onboarding_progress_repositories.md) - Reactive persistence for onboarding progress
- [Data Mongo Sync](./reference/architecture/data-mongo-sync/data-mongo-sync.md) - Synchronous MongoDB persistence module with the largest set of repository sub-modules (access, assignment, auth, device, ticket, user, and more — see `./reference/architecture/data-mongo-sync/`)
- [Data Nats](./reference/architecture/data-nats/data-nats.md) - NATS integration layer for machine messaging
- [Data Pinot](./reference/architecture/data-pinot/data-pinot.md) - Data-access layer for Apache Pinot
- [Data Redis](./reference/architecture/data-redis/data-redis.md) - Shared Redis integration
- [Data Timeentry Aspect](./reference/architecture/data-timeentry-aspect/data-timeentry-aspect.md) - Auto-configuration for cascading time-entry changes
- [Debezium Initializer](./reference/architecture/debezium-initializer/debezium-initializer.md) - Lifecycle and health management for Kafka Connect Debezium connectors
- [Pinot Initializer](./reference/architecture/pinot-initializer/pinot-initializer.md) - Provisions and maintains Apache Pinot schemas and tables
- [Deployment Orchestration](./reference/architecture/pinot-initializer/deployment_orchestration.md) - Initializes and reconciles Pinot schemas on startup
- [Table Declarations](./reference/architecture/pinot-initializer/table_declarations.md) - Apache Pinot table configurations

**Events & Messaging**
- [Event Jobs](./reference/architecture/event-jobs/event-jobs.md) - Scheduled, resumable maintenance jobs for event-publishing infrastructure
- [Backfill](./reference/architecture/event-jobs/backfill.md) - Re-publishes existing aggregate documents
- [Configuration (Event Jobs)](./reference/architecture/event-jobs/configuration.md) - Spring Boot auto-configuration entry point
- [Event Jobs Core](./reference/architecture/event-jobs/event_jobs_core.md) - Contracts and persistence lifecycle support
- [Projection Tasks](./reference/architecture/event-jobs/projection_tasks.md) - Configuration and index initialization for projection updates
- [Reconciliation](./reference/architecture/event-jobs/reconciliation.md) - Scheduled consistency checks for published aggregate projections
- [Event Processing](./reference/architecture/event-processing/event-processing.md) - Consumes published aggregate events from Kafka
- [Event Publishing](./reference/architecture/event-publishing/event-publishing.md) - Transactional boundary between MongoDB writes and downstream consumers

**Notifications**
- [Notification Core](./reference/architecture/notification-core/notification-core.md) - Application-neutral contracts for creating and delivering notifications
- [Notification Mail](./reference/architecture/notification-mail/notification-mail.md) - Email-delivery implementations for notification workflows
- [HubSpot API Provider](./reference/architecture/notification-mail/hubspot-api-provider.md) - `EmailService` implementation using HubSpot's single-send API
- [SMTP Provider](./reference/architecture/notification-mail/smtp-provider.md) - SMTP-backed `EmailService` implementation

**GraphQL Infrastructure**
- [Graphql Node](./reference/architecture/graphql-node/graphql-node.md) - Spring Boot and Netflix DGS integration for resolving Relay-style GraphQL nodes
- [Graphql Relay](./reference/architecture/graphql-relay/graphql-relay.md) - Spring Boot auto-configuration for Relay-style GraphQL node identifiers

**Stream Service Core** (event processing pipeline; see `./reference/architecture/stream-service-core/`)
- [Stream Service Core](./reference/architecture/stream-service-core/stream-service-core.md) - Consumes Kafka and Debezium events, enriches and dispatches them
- [Audit Handling](./reference/architecture/stream-service-core/audit-handling/audit-handling.md) - Audit boundary for integrated-tool events
- [Enrichment Services](./reference/architecture/stream-service-core/enrichment-services/enrichment-services.md) - Adds tenant, organization, and machine context to events
- [Event Deserializers](./reference/architecture/stream-service-core/event-deserializers/event-deserializers.md) - Converts heterogeneous event records to a common representation
- [Event Mapping](./reference/architecture/stream-service-core/event-mapping/event-mapping.md) - Normalization between tool event vocabularies and OpenFrame's unified model
- [Fleet Models](./reference/architecture/stream-service-core/fleet-models/fleet-models.md) - Typed Java data objects for fleet activity events
- [Kafka Config](./reference/architecture/stream-service-core/kafka-config/kafka-config.md) - Kafka header, serialization, and topology configuration
- [Execution Outcome Config](./reference/architecture/stream-service-core/kafka-config/execution_outcome_config.md) - Selects the `ExecutionOutcomeClassifier`
- [Kafka Config (detail)](./reference/architecture/stream-service-core/kafka-config/kafka_config.md) - Converts Kafka header bytes into the domain message type
- [Kafka Streams Config](./reference/architecture/stream-service-core/kafka-config/kafka_streams_config.md) - Runtime configuration and JSON serdes for the topology
- [Kafka Listener](./reference/architecture/stream-service-core/kafka-listener/kafka-listener.md) - Tenant-cluster consumer entry point for Debezium events
- [Message Handlers](./reference/architecture/stream-service-core/message-handlers/message-handlers.md) - Dispatch and delivery boundary for tool events
- [Rmm Enrichment Service](./reference/architecture/stream-service-core/rmm-enrichment-service/rmm-enrichment-service.md) - Enriches RMM execution-result events
- [Rmm Handlers](./reference/architecture/stream-service-core/rmm-handlers/rmm-handlers.md) - Applies device execution results to RMM records
- [Software Handlers](./reference/architecture/stream-service-core/software-handlers/software-handlers.md) - Consumes Fleet MDM software inventory change events
- [Utils (Stream Service Core)](./reference/architecture/stream-service-core/utils/utils.md) - ISO 8601 time conversion and other helpers

**Fleet MDM SDK**
- [Sdk Fleetmdm](./reference/architecture/sdk-fleetmdm/sdk-fleetmdm.md) - Java integration layer between OpenFrame services and a Fleet MDM deployment
- [Client Core (Fleet SDK)](./reference/architecture/sdk-fleetmdm/client_core.md) - Typed Java facade over Fleet's REST API
- [Models (Fleet SDK)](./reference/architecture/sdk-fleetmdm/models.md) - Java DTOs for requests, responses, hosts, and software

**Rust / NATS JetStream** (see `./reference/architecture/jetstream-core/` and `./reference/architecture/nats-core/`)
- [Nats Core](./reference/architecture/nats-core/nats-core.md) - The asynchronous Rust NATS client assembled from `async_nats`
- [Jetstream Core](./reference/architecture/jetstream-core/jetstream-core.md) - Rust JetStream client layer
- [Jetstream Account](./reference/architecture/jetstream-core/jetstream-account/jetstream-account.md) - Account-level usage, quotas, and storage tier models
- [Jetstream Consumer Core](./reference/architecture/jetstream-core/jetstream-consumer-core/jetstream-consumer-core.md) - Configuring, creating, and inspecting JetStream consumers
- [Jetstream Consumer Pull](./reference/architecture/jetstream-core/jetstream-consumer-pull/jetstream-consumer-pull.md) - Pull-based message consumption
- [Jetstream Consumer Push](./reference/architecture/jetstream-core/jetstream-consumer-push/jetstream-consumer-push.md) - Push-consumer side of the JetStream client
- [Jetstream Context](./reference/architecture/jetstream-core/jetstream-context/jetstream-context.md) - Operational gateway for JetStream
- [Jetstream Init](./reference/architecture/jetstream-core/jetstream-init/jetstream-init.md) - Entry point for creating an asynchronous JetStream context
- [Jetstream Kv Bucket](./reference/architecture/jetstream-core/jetstream-kv-bucket/jetstream-kv-bucket.md) - Status view for a key-value bucket
- [Jetstream Kv Core](./reference/architecture/jetstream-core/jetstream-kv-core/jetstream-kv-core.md) - Asynchronous API for a key-value store built on JetStream
- [Jetstream Message](./reference/architecture/jetstream-core/jetstream-message/jetstream-message.md) - Message-modeling and delivery-control layer
- [Jetstream Object Store](./reference/architecture/jetstream-core/jetstream-object-store/jetstream-object-store.md) - Asynchronous API for storing and managing large objects
- [Jetstream Publish](./reference/architecture/jetstream-core/jetstream-publish/jetstream-publish.md) - Acknowledgment returned after a message is published
- [Jetstream Response](./reference/architecture/jetstream-core/jetstream-response/jetstream-response.md) - Low-level response envelope
- [Jetstream Stream](./reference/architecture/jetstream-core/jetstream-stream/jetstream-stream.md) - Stream-level API

**Frontend Core** (`@flamingo-stack/openframe-frontend-core`)

The frontend library is extensive; its reference docs live under `./reference/architecture/frontend-core/`, covering chat components and engine, UI components, hooks, types, and utilities.
- [Frontend Core](./reference/architecture/frontend-core/frontend-core.md) - Shared TypeScript and React library for OpenFrame frontend applications and embedded hosts
- [Chat Components](./reference/architecture/frontend-core/chat-components/chat-components.md) - Reusable presentation layer for OpenFrame chat experiences
- [Chat Protocol Core](./reference/architecture/frontend-core/chat-protocol-core/chat-protocol-core.md) - Transport-neutral contract and state machinery for chat
- [Chat Hooks](./reference/architecture/frontend-core/chat-hooks/chat-hooks.md) - React integration layer for chat experiences
- [Chat Types](./reference/architecture/frontend-core/chat-types/chat-types.md) - Shared TypeScript contract for chat
- [Chat Utils](./reference/architecture/frontend-core/chat-utils/chat-utils.md) - Framework-independent utility layer for chat
- [Ui Components](./reference/architecture/frontend-core/ui-components/ui-components.md) - Shared React and TypeScript UI layer (data tables, forms, dialogs, markdown, navigation, and more)
- [Hooks General](./reference/architecture/frontend-core/hooks-general/hooks-general.md) - Shared React hook layer for cross-cutting frontend behavior
- [Hooks State](./reference/architecture/frontend-core/hooks-state/hooks-state.md) - URL-backed state primitives
- [Hooks Ui](./reference/architecture/frontend-core/hooks-ui/hooks-ui.md) - Browser-facing interaction layer (layout, motion)
- [Hooks Nats Platform](./reference/architecture/frontend-core/hooks-nats-platform/hooks-nats-platform.md) - Hooks connecting frontend components to shared platform capabilities
- [Nats Integration](./reference/architecture/frontend-core/nats-integration/nats-integration.md) - Browser-facing NATS transport
- [Navigation Components](./reference/architecture/frontend-core/navigation-components/navigation-components.md) - Navigation and application-shell layer
- [Platform Components](./reference/architecture/frontend-core/platform-components/platform-components.md) - Reusable building blocks presenting platform data
- [Platform Domains And Schemas](./reference/architecture/frontend-core/platform-domains-and-schemas/platform-domains-and-schemas.md) - Frontend contract layer for platform identity and deployment origins
- [Devices Components](./reference/architecture/frontend-core/devices-components/devices-components.md) - Shared device-management presentation layer
- [Docs And Help Center](./reference/architecture/frontend-core/docs-and-help-center/docs-and-help-center.md) - Reusable documentation and help-center surface
- [Faq Components](./reference/architecture/frontend-core/faq-components/faq-components.md) - Reusable FAQ presentation layer
- [Features Ai Enrich](./reference/architecture/frontend-core/features-ai-enrich/features-ai-enrich.md) - Components for AI-assisted enrichment workflows
- [Features Auth](./reference/architecture/frontend-core/features-auth/features-auth.md) - Reusable authentication experience
- [Features Board](./reference/architecture/frontend-core/features-board/features-board.md) - Reusable client-side ticket board
- [Features Capability And Cards](./reference/architecture/frontend-core/features-capability-and-cards/features-capability-and-cards.md) - Large feature layer of reusable components, hooks, and video/media primitives
- [Contexts And Providers](./reference/architecture/frontend-core/contexts-and-providers/contexts-and-providers.md) - Runtime seams for hub and embedded-host operation
- [Embed Shims](./reference/architecture/frontend-core/embed-shims/embed-shims.md) - Host-independent compatibility layer for Next.js-dependent code
- [General Components](./reference/architecture/frontend-core/general-components/general-components.md) - Shared React and TypeScript components for common presentation
- [Product Demo](./reference/architecture/frontend-core/product-demo/product-demo.md) - Deterministic, host-controlled product screens for demos and marketing pages

The `types-*` modules (access-codes, announcement, auth, blog, case-study, categories, category, content-ref, customer-interview, data-sync, delivery, demo-conversation, department, design-doc, doc-source, downloads, employee, entity-author, entity-list, entity-platform, faq, fix-disruption, icons, logs, luma, marketing, media, navigation, os, permissions, platform, product-release, profile, report, security-story, shell, slack, stack, team, tmcg, trust-center, vendor, vendor-links, video-processing, waitlist) each define one focused TypeScript contract; they are listed individually under `./reference/architecture/frontend-core/`.

The `utils-*` modules (access-code, ai-providers, app-origins, campaign-url, clickup-drop-down, color-analysis, compare-utils, compliance-standards, content-href, content-ref-groups, country-phone, cover-image, csv, demo-clock, dev-sections, embed-authed-fetch, first-touch-attribution, form-rescue, format, fullscreen-switch, hubspot-meetings, local-storage-adapter, markdown-fences, markdown-heading-id, markdown-link, markdown-section-extractor, markdown-to-plain, media-carousel, media-type, model-token-rates, motion-timeline, named-icon, onboarding-storage, os-platforms, page-topics, platform-identity, program-instant, put-file-with-progress, release-cover, same-page-hash-nav, scroll-into-view, search-params, social-embed-cache, social-platforms, source-grouping, sse-subscription, storage-event, suggestion-url, tree-builder, vendor-classification, vendor-media, video-bite-id, visitor-os) provide the frontend's pure helper logic and are also listed individually under `./reference/architecture/frontend-core/`.

**Other**
- [React Embedding Example](./reference/architecture/react-embedding-example/react-embedding-example.md) - Adapts the frontend library's assistant experience for an embedded application

### Diagrams

Visual documentation - View Mermaid diagrams in: `./diagrams/architecture/`

These diagrams illustrate component relationships for the modules documented under Reference above (API service core, data layers, stream processing, frontend core, JetStream, and more).

### CLI Tools

The OpenFrame Main CLI tool for self hosting deployment is maintained in a separate repository:
- **Repository**: [flamingo-stack/openframe-cli](https://github.com/flamingo-stack/openframe-cli)
- **Documentation**: [CLI Documentation](https://github.com/flamingo-stack/openframe-cli/blob/main/docs/README.md)

**Note**: CLI tools are NOT located in this repository. Always refer to the external repository for installation and usage.

### Related Repositories

- **[OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant)** - The main OpenFrame platform repository. It consumes this library's Maven artifacts (`openframe-api-lib`, `openframe-api-service-core`, `openframe-authorization-service-core`, `openframe-client-core`, `openframe-config-core`, `openframe-core`, `openframe-data-device-aspect`, `openframe-data-mongo-common`, `openframe-data-mongo-reactive`, `openframe-data-mongo-sync`, `openframe-data-redis`, `openframe-external-api-service-core`, `openframe-gateway-service-core`, `openframe-idp-configuration`, `openframe-management-service-core`, `openframe-notification-mail`, `openframe-security-core`, `openframe-security-oauth`, `openframe-stream-service-core`, `openframe-test-service-core`, `openframe-tool-agent-nats-installation`, `fleetmdm`) and the `openframe_agent_lib` Cargo crate.
- **OpenFrame OSS Frontend** - Consumes the `@flamingo-stack/openframe-frontend-core` npm package and the `openframe_common` Cargo crate published from this repository.

## 📖 Quick Links
- [Project README](../README.md) - Main project README
- [Contributing](../CONTRIBUTING.md) - How to contribute
- [License](../LICENSE.md) - License information

---
*Documentation generated by [🦩 flamingo Code Documentation](https://flamingo.run)*
