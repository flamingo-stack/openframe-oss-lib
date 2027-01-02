



# Introduction

## What Is OpenFrame OSS Library

`openframe-oss-lib` is the shared library repository that underpins the OpenFrame platform, the unified, AI-driven MSP (Managed Service Provider) tooling built by [Flamingo](https://flamingo.run). OpenFrame ([openframe.ai](https://openframe.ai), [flamingo.run/openframe](https://www.flamingo.run/openframe)) integrates multiple MSP tools — RMM, MDM, ticketing, monitoring, and chat — into a single interface automated by Mingo, Flamingo's AI for technicians, and Fae, its AI for clients.

This repository does not ship a deployable application. It is a **library**: a Maven multi-module parent POM, an npm design-system package, and a pair of Rust crates that are published as versioned artifacts and consumed by other OpenFrame services and applications. If you are looking for the deployable OpenFrame platform itself, see the external **OpenFrame OSS Tenant** repository (`flamingo-stack/openframe-oss-tenant`); if you are looking for the CLI used for self-hosted deployment, see the external **OpenFrame CLI** repository (`flamingo-stack/openframe-cli`).

## Elevator Pitch

Think of `openframe-oss-lib` as the common foundation every OpenFrame service and client is built on. Instead of every tenant-facing API, gateway, agent, or frontend reimplementing authentication, tenant-scoped persistence, Kafka/NATS messaging, auditing, GraphQL plumbing, and UI components, they all depend on the same set of versioned modules published from this repository. A change here — say, to how access scopes are resolved, or how audit entries mask sensitive fields — flows consistently into every consumer instead of being duplicated and drifting apart.

## Key Features And Benefits

- **Layered Java/Spring Boot modules** — over 40 Maven artifacts under the `com.openframe.oss` group, from low-level foundations (`openframe-core`, `openframe-core-crypto`, `openframe-exception`) through security (`openframe-security-core`, `openframe-security-oauth`, `openframe-access`, `openframe-authorization-service-core`), persistence (`openframe-data-mongo-sync`, `openframe-data-mongo-reactive`, `openframe-data-redis`, `openframe-data-pinot`, `openframe-data-loki`), messaging (`openframe-data-kafka`, `openframe-data-nats`), events (`openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`), to full service-core boundaries (`openframe-api-service-core`, `openframe-gateway-service-core`, `openframe-management-service-core`).
- **Unified versioning** — every Maven module shares one revision (currently `7.3.41`) via the Maven CI-friendly `${revision}` property and the `flatten-maven-plugin`, so consumers pin one coherent set of library versions rather than juggling independent module versions.
- **Shared frontend design system** — the npm package `@flamingo-stack/openframe-frontend-core` (`0.0.108`) ships React/TypeScript components, chat infrastructure, hooks, contexts, navigation, and design tokens used across Flamingo-family frontends.
- **Rust agent foundations** — the Cargo crates `openframe_agent_lib` (built from `clients/openframe-client`) and `openframe_common` (`clients/openframe-common`) provide the OpenFrame device agent's core library code, including NATS connectivity built on `async_nats` (pinned at `0.53.1` from the external NATS Rust Client fork).
- **Auditing, security, and tenant-isolation by default** — modules like `openframe-audit`, `openframe-audit-reactive`, and `openframe-access` give every consuming service consistent, tenant-aware audit trails and RBAC access resolution out of the box.
- **Fleet MDM SDK** — the `sdk/fleetmdm` module, published as `com.openframe.oss:fleetmdm`, provides a typed client for Fleet MDM device, policy, script, and software operations.
- **One reference integration example** — `react-embedding-example` demonstrates embedding the frontend-core chat and content surfaces inside a standalone React SPA behind a `/content` reverse proxy, mirroring the production Spring Boot proxy setup.

## Target Audience

This repository is primarily for:

- **Engineers building or maintaining OpenFrame services** (API, gateway, management, stream-processing) who need to add or consume shared Java modules such as security, persistence, messaging, or event-processing building blocks.
- **Frontend engineers** building Flamingo-family or OpenFrame-embedded web experiences who consume `@flamingo-stack/openframe-frontend-core` for chat UI, navigation, hooks, and design tokens.
- **Agent/Rust engineers** working on the OpenFrame device agent, who build on `openframe_agent_lib` and `openframe_common`.
- **Contributors** who want to understand, extend, or fix shared platform behavior (for example audit masking rules, access resolution, or GraphQL relay plumbing) in one place rather than in each downstream service.

It is less likely to be the right starting point if you simply want to *run* OpenFrame — for that, start with the OpenFrame OSS Tenant or OpenFrame CLI repositories instead.

## How This Repository Fits The Ecosystem

`openframe-oss-lib` sits at the center of the OpenFrame dependency graph: it publishes artifacts that other repositories pin, and it pins one upstream dependency of its own.

- **OpenFrame OSS Tenant** (`flamingo-stack/openframe-oss-tenant`) is the main OpenFrame platform code repository. It pins this repository's Maven artifacts (for example `openframe-api-lib`, `openframe-api-service-core`, `openframe-security-core`, `openframe-gateway-service-core`, `fleetmdm`, and many others) as well as the Rust `openframe_agent_lib` crate.
- **OpenFrame OSS Frontend** pins both the npm package `@flamingo-stack/openframe-frontend-core` and the `openframe_common` Rust crate published here.
- **NATS Rust Client** (`flamingo-stack/nats.rs`) is the upstream this repository depends on for Rust NATS connectivity (`async_nats` `0.53.1`); note the ecosystem graph currently marks that upstream repository's index as stale.

Index coverage for this ecosystem view is **partial** — several related repositories (including OpenFrame CLI, MeshCentral, MeshAgent, osquery, and the NATS Rust Client) have no fresh graph snapshot, so an absence of a listed consumer there is not evidence that nothing depends on this library; it only means that relationship has not been indexed recently.

```mermaid
flowchart LR
    nats["NATS Rust Client"]
    frontend["OpenFrame OSS Frontend"]
    lib["OpenFrame OSS Library (this repo)"]
    tenant["OpenFrame OSS Tenant"]

    lib -->|"cargo async_nats 0.53.1"| nats
    frontend -->|"npm frontend-core"| lib
    frontend -->|"cargo openframe_common"| nats
    tenant -->|"maven, multiple artifacts"| lib
```

## Repository Layout At A Glance

```mermaid
flowchart TD
    Parent["pom.xml — Maven parent POM, revision 7.3.41"] --> Foundation["Foundation: openframe-core, openframe-core-crypto, openframe-config-core"]
    Parent --> Security["Security: openframe-security-core, openframe-security-oauth, openframe-access, openframe-authorization-service-core"]
    Parent --> Data["Data: openframe-data-mongo-sync, openframe-data-mongo-reactive, openframe-data-redis, openframe-data-pinot, openframe-data-loki"]
    Parent --> Messaging["Messaging: openframe-data-kafka, openframe-data-nats"]
    Parent --> Events["Events: openframe-event-publishing, openframe-event-processing, openframe-event-jobs"]
    Parent --> Api["API: openframe-api-lib, openframe-api-service-core, openframe-external-api-service-core, openframe-gateway-service-core"]
    Parent --> Ops["Operations: openframe-client-core, openframe-machine-delivery, openframe-management-service-core, openframe-debezium-initializer"]
    Parent --> Audit["Audit and Notifications: openframe-audit, openframe-audit-reactive, openframe-notification-core, openframe-notification-mail"]
    Parent --> Sdk["sdk/fleetmdm — Fleet MDM SDK"]

    FrontendCore["openframe-frontend-core — npm @flamingo-stack/openframe-frontend-core"] --> ReactExample["react-embedding-example — reference embedding"]
    RustAgent["clients/openframe-client — Cargo openframe_agent_lib"] --> RustCommon["clients/openframe-common — Cargo openframe_common"]
```

## Technology Stack

- **Java 25** on **Spring Boot 4.1.1** (via `spring-boot-starter-parent`), with Spring Cloud `2025.1.3`, MapStruct, Lombok, and the Netflix DGS GraphQL framework for modules that expose GraphQL.
- **TypeScript/React** for `openframe-frontend-core` and the `react-embedding-example` reference app (React 19, Vite, Tailwind CSS, TanStack Query).
- **Rust** (edition 2021) for the agent libraries in `clients/openframe-client` and `clients/openframe-common`, using `async_nats`, `tokio`, and platform-specific Windows/macOS/Unix dependencies.
- **Messaging and data infrastructure** referenced by library modules: Kafka, NATS/JetStream, MongoDB, Redis, and Apache Pinot.

## Getting Started From Here

This Introduction is the entry point. To actually set up a working copy, check prerequisites, and make your first change, continue with:

- [Prerequisites](./prerequisites.md) — tooling and accounts you need before building this repository.
- [Quick Start](./quick-start.md) — the fastest path to a working build.
- [First Steps](./first-steps.md) — what to try right after setup.

For deeper technical material once you are set up:

- [Development Overview](../development/README.md) and [Environment Setup](../development/setup/environment.md) / [Local Development](../development/setup/local-development.md)
- [Testing](../development/testing/README.md), [Security](../development/security/README.md), and [Contributing Guidelines](../development/contributing/guidelines.md)
- [Architecture Reference](../reference/architecture/README.md) and the generated [Ecosystem Map](../reference/architecture/ecosystem.md), which documents every published artifact and downstream consumer in detail.

## Community And Support

This project does not use GitHub Issues or GitHub Discussions for community support. Discussion, questions, and support happen on the OpenMSP Slack community: see [openmsp.ai](https://www.openmsp.ai/) or [join directly on Slack](https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA).

## License

This repository is distributed under **The Flamingo AI Unified License v1.1**, as defined in `LICENSE.md`. The license covers the Flamingo AI contributions in this repository (Java, TypeScript, and Rust source code) and requires that forks, modifications, and redistributions — including via network use — remain under the same license and be contributed back under its terms. It does not permit offering this software as a competing commercial managed service without a separate commercial license from Flamingo AI, and it does not govern the hosted OpenFrame service, OpenMSP, or the Flamingo website, which are covered by Flamingo's Terms of Service instead.

Some components bundled elsewhere in the broader OpenFrame platform (such as Fleet, Osquery, and the MeshCentral Agent) remain under their own original upstream licenses (MIT, Apache-2.0/GPL-2.0, and Apache-2.0 respectively) as noted in the license's appendix; those terms apply in addition to, not instead of, the Flamingo AI Unified License v1.1 for this repository's own code.
