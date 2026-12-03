#  Introduction

## What Is OpenFrame OSS Library

`openframe-oss-lib` is the shared library foundation behind [OpenFrame](https://openframe.ai), the unified, AI-driven MSP platform built by [Flamingo](https://flamingo.run). It is not an application you run on its own: it is a multi-ecosystem collection of libraries — Java/Maven modules, a TypeScript/npm frontend design-system package, and Rust/Cargo agent libraries — that the rest of the OpenFrame stack is built on top of.

Where [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) assembles the running platform (API, gateway, authorization server, and the rest of the backend services) and the [OpenFrame CLI](https://github.com/flamingo-stack/openframe-cli) drives self-hosted deployment, this repository is where the reusable building blocks live: API contracts and domain services, MongoDB/Redis/Kafka/NATS/Loki/Pinot integrations, event publishing and processing, audit, security, notification, machine-delivery, Fleet MDM SDK bindings, the frontend component library, and the Rust agent code that runs on managed endpoints.

If you are integrating OpenFrame, extending a tenant service, building against the frontend design system, or working on the agent client, this is the repository whose published artifacts you are pulling in.

## Key Features And Benefits

- **Shared API and domain contracts** — `openframe-api-lib` and `openframe-api-service-core` define the DTOs, validation, mappers, and services for devices, tickets, RMM, software, knowledge base, and time tracking, used consistently by every consumer of the API.
- **Data and messaging integrations** — dedicated modules for MongoDB (`openframe-data-mongo-common`, `-sync`, `-reactive`), Redis, Kafka, NATS, Loki, and Apache Pinot keep persistence and messaging conventions consistent across services.
- **Security, authorization, and audit** — `openframe-security-core`, `openframe-security-oauth`, `openframe-authorization-service-core`, and `openframe-audit` provide JWT, OAuth2/OIDC, PKCE, and method/authorization auditing shared by every tenant service.
- **Event-driven architecture** — `openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`, and `openframe-debezium-initializer` implement a transactional outbox, Kafka projections, retries, and resumable backfills.
- **Machine delivery and agent integration** — `openframe-machine-delivery`, `openframe-client-core`, and `openframe-tool-agent-nats-installation` connect backend workflows to OpenFrame agents over NATS.
- **Frontend design system** — `@flamingo-stack/openframe-frontend-core` ships chat protocol, UI components, hooks, contexts, and shared types consumed by OpenFrame frontends.
- **Rust agent libraries** — `openframe_agent_lib` and `openframe_common` under `clients/` provide the system-management agent and code shared with desktop apps, including NATS connectivity, notifications, and platform-specific execution.
- **Fleet MDM SDK** — `sdk/fleetmdm` gives typed access to Fleet MDM's REST API for inventory, policies, software, and vulnerabilities.

Because every module is versioned together under one Maven `revision` property (currently `7.3.41`), consuming services upgrade the whole library family in lockstep rather than tracking dozens of independent versions.

## Target Audience

This repository is for:

- **Backend engineers** building or maintaining OpenFrame tenant services (API, gateway, authorization, management, stream processing) who depend on these Maven modules.
- **Frontend engineers** building OpenFrame-based UIs who consume `@flamingo-stack/openframe-frontend-core` for chat, device, ticket, and knowledge-base components.
- **Agent/client developers** working on the Rust-based OpenFrame client (`clients/openframe-client`) and shared client code (`clients/openframe-common`).
- **Platform contributors** adding new shared capabilities (a new data integration, a new audit target, a new DTO) that must be consistent across every OpenFrame service.

It is less relevant to someone only deploying OpenFrame for end use; for that, the [OpenFrame CLI](https://github.com/flamingo-stack/openframe-cli) and [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) repositories are the starting points.

## Quick Overview

The library sits beneath the OpenFrame applications that consume it. Frontend applications pull in the npm package, the tenant platform pulls in the Maven modules, and the Rust client pulls in the agent crates, which in turn depend on an external NATS Rust client fork maintained by Flamingo.

```mermaid
flowchart LR
    Frontend["OpenFrame OSS Frontend"] -->|"npm @flamingo-stack/openframe-frontend-core"| Lib["OpenFrame OSS Library"]
    Tenant["OpenFrame OSS Tenant"] -->|"maven com.openframe.oss:*"| Lib
    Lib -->|"cargo async_nats"| Nats["NATS Rust Client"]
    Frontend -->|"cargo"| Nats
    CLI["OpenFrame CLI"] -.->|"deploys"| Tenant
    Lib --> Agent["Rust Agent Client and Common Libraries"]
```

Inside the library, modules are grouped by concern: API and edge, data and messaging infrastructure, events and delivery, cross-cutting domain concerns (audit, notification, security), and frontend components.

```mermaid
flowchart TD
    Api["API Lib Core and API Service Core"] --> Data["Mongo, Redis, Kafka, NATS, Pinot, Loki Modules"]
    Api --> Security["Security Core, Security OAuth, Authorization Service Core"]
    Api --> Audit["Audit Core"]
    Data --> Events["Event Publishing, Processing, Jobs, Debezium Initializer"]
    Events --> Delivery["Machine Delivery and Client Core"]
    Delivery --> AgentLib["Rust Agent Libraries (clients/)"]
    Api --> Frontend["Frontend Core Components and Chat Protocol"]
    Api --> FleetSdk["Fleet MDM SDK"]
```

## Published Artifacts

The repository publishes artifacts across three ecosystems, listed in full in [the ecosystem reference](../reference/architecture/ecosystem.md):

| Ecosystem | Examples | Version |
|---|---|---|
| Maven (`com.openframe.oss`) | `openframe-api-lib`, `openframe-core`, `openframe-security-core`, `openframe-data-mongo-sync`, `fleetmdm`, and 35+ more modules | `7.3.41` |
| npm | `@flamingo-stack/openframe-frontend-core` | `0.0.108` |
| Cargo | `openframe_agent_lib`, `openframe_common` | `0.1.0` |

The Maven parent POM at `pom.xml` lists every module under `<modules>`, and each module has its own `pom.xml` (for example `openframe-api-lib/pom.xml`, `openframe-audit/pom.xml`, `openframe-api-service-core/pom.xml`). The frontend package manifest is `openframe-frontend-core/package.json`. The Rust crates are defined in `clients/openframe-client/Cargo.toml` (`openframe_agent_lib`, name `openframe` for the library target) and `clients/openframe-common/Cargo.toml` (`openframe_common`).

## Where To Go Next

- [Prerequisites](./prerequisites.md) — what you need installed before building this repository.
- [Quick Start](./quick-start.md) — the fastest path to a working build.
- [First Steps](./first-steps.md) — a guided first task in the codebase.
- [Development Environment Setup](../development/setup/environment.md) and [Local Development](../development/setup/local-development.md) — fuller setup instructions.
- [Architecture Overview](../development/architecture/README.md) and the [Reference Architecture](../reference/architecture/README.md) — a deep dive into every module, including [API Lib Core](../reference/architecture/api-lib-core/api-lib-core.md), [Audit Core](../reference/architecture/audit-core/audit-core.md), and the [frontend chat protocol](../reference/architecture/frontend-core-chat-protocol/frontend-core-chat-protocol.md).
- [Testing](../development/testing/README.md), [Security](../development/security/README.md), and [Contributing Guidelines](../development/contributing/guidelines.md).

## External Repositories

This repository is one part of the broader OpenFrame platform:

- [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) — the main OpenFrame platform repository, which pins and runs the Maven modules and the Rust agent library published here.
- [OpenFrame CLI](https://github.com/flamingo-stack/openframe-cli) — the CLI used for self-hosted OpenFrame deployment.

For community support and discussion, OpenFrame uses the [OpenMSP Slack community](https://www.openmsp.ai/) rather than GitHub Issues or Discussions.

## License

This repository is licensed under **The Flamingo AI Unified License v1.0** (© 2025 Flamingo AI, Inc.), as defined in `LICENSE.md`. The license is a copyleft license covering Flamingo AI's own contributions: it permits use, modification, self-hosting, and redistribution under the same license, requires contribution-back of published modifications, and restricts offering the software as a competing commercial managed service without a separate commercial license from Flamingo AI. Several upstream components referenced by OpenFrame (Fleet, Osquery, MeshCentral Agent) remain under their own original licenses as noted in the license's appendix; those licenses apply only to those upstream components, not to this repository's own code.
