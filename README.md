
<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://shdrojejslhgnojzkzak.supabase.co/storage/v1/object/public/public/doc-orchestrator/logos/1771371901777-lc3cse-logo-openframe-full-dark-bg.png">
    <source media="(prefers-color-scheme: light)" srcset="https://shdrojejslhgnojzkzak.supabase.co/storage/v1/object/public/public/doc-orchestrator/logos/1771372526604-k3y1w-logo-openframe-full-light-bg.png">
    <img alt="OpenFrame" src="https://shdrojejslhgnojzkzak.supabase.co/storage/v1/object/public/public/doc-orchestrator/logos/1771372526604-k3y1w-logo-openframe-full-light-bg.png" width="400">
  </picture>
</div>

<p align="center">
  <a href="LICENSE.md"><img alt="License" src="https://img.shields.io/badge/LICENSE-FLAMINGO%20AI%20Unified%20v1.0-%23FFC109?style=for-the-badge&labelColor=white"></a>
</p>

# OpenFrame OSS Library

`openframe-oss-lib` is the shared library repository that underpins [OpenFrame](https://openframe.ai), the unified, AI-driven MSP platform built by [Flamingo](https://flamingo.run). It is not a deployable application: it is a Maven, npm, and Cargo monorepo that publishes the reusable Java, Rust, and TypeScript/React building blocks that OpenFrame services and frontends are built on — security, persistence, messaging, events, GraphQL plumbing, auditing, and shared UI components.

If you are looking for the deployable OpenFrame platform itself, see the external **OpenFrame OSS Tenant** repository. If you are looking for the CLI used for self-hosted deployment, see the external **OpenFrame CLI** repository.

## Features

- **Layered Java/Spring Boot modules** — over 40 Maven artifacts under the `com.openframe.oss` group, spanning low-level foundations (`openframe-core`, `openframe-core-crypto`, `openframe-exception`), security (`openframe-security-core`, `openframe-security-oauth`, `openframe-access`, `openframe-authorization-service-core`), persistence (`openframe-data-mongo-sync`, `openframe-data-mongo-reactive`, `openframe-data-redis`, `openframe-data-pinot`, `openframe-data-loki`), messaging (`openframe-data-kafka`, `openframe-data-nats`), events (`openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`), and full service-core boundaries (`openframe-api-service-core`, `openframe-gateway-service-core`, `openframe-management-service-core`).
- **Unified versioning** — every Maven module shares one revision (currently `7.3.41`) through the Maven CI-friendly `${revision}` property and the `flatten-maven-plugin`, so consumers pin one coherent set of library versions.
- **Shared frontend design system** — the npm package `@flamingo-stack/openframe-frontend-core` (`0.0.108`) ships React/TypeScript components, chat infrastructure, hooks, contexts, navigation, and design tokens used across Flamingo-family frontends.
- **Rust agent foundations** — the Cargo crates `openframe_agent_lib` and `openframe_common` provide the OpenFrame device agent's core library code, including NATS connectivity built on `async_nats` (pinned at `0.53.1` from the Flamingo fork of the NATS Rust client).
- **Auditing, security, and tenant isolation by default** — modules such as `openframe-audit`, `openframe-audit-reactive`, and `openframe-access` give every consuming service consistent, tenant-aware audit trails and RBAC access resolution out of the box.
- **Fleet MDM SDK** — the `sdk/fleetmdm` module, published as `com.openframe.oss:fleetmdm`, provides a typed client for Fleet MDM device, policy, script, and software operations.
- **Multi-tenant OAuth authorization server** — `openframe-authorization-service-core` combines Spring Authorization Server, password and OIDC login (Google, Microsoft, Apple), Redis-backed sessions, and Mongo-backed OAuth state.
- **Reference embedding example** — `react-embedding-example` demonstrates embedding the frontend-core chat and content surfaces inside a standalone React SPA behind a `/content` reverse proxy, mirroring the production Spring Boot proxy setup.

## Architecture Overview

OpenFrame OSS Library is organized as a layered platform foundation: application-facing modules compose shared security, API, persistence, messaging, event, and frontend capabilities. OpenFrame applications (the tenant service and the frontend) depend on these modules as versioned Maven, npm, and Cargo artifacts rather than embedding this code directly.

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

    Api --> Security
    Api --> Data
    Security --> Data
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

### Where This Library Fits

This repository publishes the artifacts that other OpenFrame repositories consume, and pins one upstream dependency of its own. Index coverage for this ecosystem view is **partial** — some related repositories have no fresh graph snapshot, so the absence of a consumer there is not evidence that none exists.

```mermaid
flowchart LR
    Lib["OpenFrame OSS Library (this repo)"] -->|"cargo async_nats 0.53.1"| Nats["NATS Rust Client"]
    Frontend["OpenFrame OSS Frontend"] -->|"npm frontend-core"| Lib
    Frontend -->|"cargo openframe_common"| Nats
    Tenant["OpenFrame OSS Tenant"] -->|"maven, 25+ artifacts pinned at 7.0.11"| Lib
```

- **OpenFrame OSS Tenant** pins more than twenty Maven artifacts published here (including `openframe-api-lib`, `openframe-client-core`, `openframe-gateway-service-core`, and `fleetmdm`) at version `7.0.11`, plus `openframe_agent_lib` at `v0.0.5`.
- **OpenFrame OSS Frontend** pins `@flamingo-stack/openframe-frontend-core` and the `openframe_common` Rust crate published here.
- **NATS Rust Client** is the upstream this repository depends on for Rust NATS connectivity (`async_nats` `0.53.1`).

## Technology Stack

- **Java 25** on **Spring Boot 4.1.1**, with Spring Cloud `2025.1.3`, MapStruct, Lombok, and the Netflix DGS GraphQL framework for modules exposing GraphQL.
- **TypeScript/React** for `openframe-frontend-core` and the `react-embedding-example` reference app (React 19, Vite, Tailwind CSS, TanStack Query).
- **Rust** (edition 2021) for the agent libraries under `clients/openframe-client` and `clients/openframe-common`, built on `async_nats` and `tokio`.
- **Messaging and data infrastructure** referenced by library modules: Kafka, NATS/JetStream, MongoDB, Redis, and Apache Pinot.

## Quick Start

This repository is a **library**, not a standalone application: there is no server to start here. "Quick start" means building the libraries, consuming a published artifact, or running the one runnable example the repository ships.

### Clone the Repository

```bash
git clone https://github.com/flamingo-stack/openframe-oss-lib.git
cd openframe-oss-lib
```

### Build the Java/Maven Modules

The root `pom.xml` is a parent POM that aggregates over 40 modules on Java `25`, with `spring-boot-starter-parent` `4.1.1` as its parent and `${revision}` (`7.3.41`) as the shared version across every module.

```bash
mvn -version   # confirm a JDK 25-compatible toolchain is on PATH
mvn clean install -DskipTests
```

To build a single module instead of the whole tree, run Maven from that module's directory, for example `cd openframe-access && mvn clean install` (its dependencies such as `openframe-security-core` must already be installed locally, or build from the repository root first).

### Build the Frontend Library

The npm package lives in `openframe-frontend-core/` and publishes as `@flamingo-stack/openframe-frontend-core`, currently at version `0.0.108`.

```bash
cd openframe-frontend-core
npm install
npm run build
```

### Build the Rust Crates

Two Cargo crates live under `clients/`: `clients/openframe-client` publishes `openframe-agent-lib` (the agent library; the `openframe-client` binary is opt-in behind the `bin` feature), and `clients/openframe-common` publishes `openframe-common`, code shared between the agent and desktop apps.

```bash
cd clients/openframe-client
make build           # cargo build --release --locked
# or, to build the actual agent binary:
make build-bin       # cargo build --release --locked --features bin --bin openframe-client
```

### Run the Reference Embedding Example

`react-embedding-example/` is a reference Vite + React application that embeds `@flamingo-stack/openframe-frontend-core` chat and content surfaces in a standalone SPA behind a `/content` reverse proxy.

```bash
cd react-embedding-example
cp .env.example .env
npm run dev
```

Edit `.env` and set at minimum `HUB_ORIGIN` to the backend origin the proxy should forward `/content/api/*` requests to. Credentials are not environment variables here — the app's `/debug` page lets you paste a platform API key and an act-as email, stored in the browser's `localStorage`. Refer to your environment configuration for actual key values.

### Consume a Published Maven Artifact

If you are building an OpenFrame service and just need one of the Java libraries:

```xml
<dependency>
    <groupId>com.openframe.oss</groupId>
    <artifactId>openframe-core</artifactId>
    <version>7.3.41</version>
</dependency>
```

Artifacts are distributed through GitHub Packages at `https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib`.

For the full walkthrough — including required toolchain versions, Rust feature flags, and verification commands — see the [Prerequisites](./docs/getting-started/prerequisites.md), [Quick Start](./docs/getting-started/quick-start.md), and [First Steps](./docs/getting-started/first-steps.md) guides.

## Repository Organization

The library groups modules by responsibility:

- **Platform foundations** — `openframe-core`, `openframe-core-crypto`, `openframe-security-core`, `openframe-security-oauth`, `openframe-config-core`, `openframe-access`.
- **API and service boundaries** — `openframe-api-lib`, `openframe-api-service-core`, `openframe-external-api-service-core`, `openframe-gateway-service-core`, `openframe-graphql-node`, `openframe-graphql-relay`, `openframe-fe-feature-flags`.
- **Persistence and infrastructure** — `openframe-data-mongo-common`, `openframe-data-mongo-sync`, `openframe-data-mongo-reactive`, `openframe-data-redis`, `openframe-data-pinot`, `openframe-data-loki`, `openframe-data-kafka`, `openframe-data-nats`.
- **Events, delivery, and operations** — `openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`, `openframe-machine-delivery`, `openframe-client-core`, `openframe-management-service-core`, `openframe-stream-service-core`, `openframe-debezium-initializer`.
- **Identity, audit, and notifications** — `openframe-authorization-service-core`, `openframe-idp-configuration`, `openframe-audit`, `openframe-audit-reactive`, `openframe-notification-core`, `openframe-notification-mail`.
- **Frontend, Rust, and SDK packages** — `openframe-frontend-core`, `react-embedding-example`, `sdk/fleetmdm`, `openframe-tool-agent-nats-installation`, and the `openframe_agent_lib` / `openframe_common` Rust crates.

See the [Architecture Reference](./docs/reference/architecture/README.md) for the full module map and the generated [Ecosystem Reference](./docs/reference/architecture/ecosystem.md) for every published artifact and downstream consumer.

## Documentation

📚 See the [Documentation](./docs/README.md) for comprehensive guides.

- [Introduction](./docs/getting-started/introduction.md) · [Prerequisites](./docs/getting-started/prerequisites.md) · [Quick Start](./docs/getting-started/quick-start.md) · [First Steps](./docs/getting-started/first-steps.md)
- [Development Overview](./docs/development/README.md) · [Architecture Overview](./docs/development/architecture/README.md)
- [Environment Setup](./docs/development/setup/environment.md) · [Local Development](./docs/development/setup/local-development.md)
- [Testing](./docs/development/testing/README.md) · [Security](./docs/development/security/README.md) · [Contributing Guidelines](./docs/development/contributing/guidelines.md)

## Community

This project does not use GitHub Issues or GitHub Discussions. Questions and coordination happen on the [OpenMSP Slack community](https://www.openmsp.ai/) — [join directly on Slack](https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA).

---
<div align="center">
  Built with 💛 by the <a href="https://www.flamingo.run/about"><b>flamingo</b></a> team
</div>
