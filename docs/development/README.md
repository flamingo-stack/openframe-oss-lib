
# Development

## Overview

This section collects everything needed to build, extend, and validate `openframe-oss-lib`: the shared-library foundation that publishes OpenFrame's reusable Maven modules (`com.openframe.oss:*`, version `7.3.41`), the `@flamingo-stack/openframe-frontend-core` npm package, and the `openframe_agent_lib` / `openframe_common` Rust crates used by the OpenFrame client agent.

Because this repository is a **library**, not a deployable service, "development" here means working inside the Maven multi-module build (`pom.xml`), the frontend package under `openframe-frontend-core/`, and the Rust workspace under `clients/`, then validating changes against the downstream repositories that consume these artifacts — primarily [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) (Maven modules and the `openframe_agent_lib` crate) and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) (the npm package).

> **Note:** This repository does not use GitHub Issues or GitHub Discussions. Coordination happens on the OpenMSP Slack community (https://www.openmsp.ai/).

## Why This Matters: Cross-Repository Impact

Every public Java class, TypeScript export, and Rust public item in this repository is part of a contract consumed elsewhere. Before renaming or removing anything public, check who depends on it — the ecosystem facts below are generated from the live repository graph.

```mermaid
flowchart LR
    NatsRs["NATS Rust Client"]
    Lib["OpenFrame OSS Library"]
    Frontend["OpenFrame OSS Frontend"]
    Tenant["OpenFrame OSS Tenant"]

    Lib -->|"cargo async_nats 0.53.1"| NatsRs
    Frontend -->|"npm openframe-frontend-core"| Lib
    Frontend -->|"cargo"| NatsRs
    Tenant -->|"maven, 24 modules at 7.0.11"| Lib
```

- **OpenFrame OSS Tenant** pins 24 Maven artifacts from this repository (for example `openframe-api-lib`, `openframe-security-core`, `openframe-data-mongo-sync`, `fleetmdm`) at version `7.0.11`, plus the `openframe_agent_lib` crate at `v0.0.5`.
- **OpenFrame OSS Frontend** pins `@flamingo-stack/openframe-frontend-core` via a `pkg.pr.new` preview build.
- This repository itself pins `async_nats` `0.53.1` from the [NATS Rust Client](https://github.com/flamingo-stack/nats.rs) fork.

Index coverage for this graph is **partial**: an empty consumer list for any given symbol does not prove nothing uses it. Treat public APIs as used by default, and verify with the code-graph tools before changing a signature.

## What You Are Working With

| Ecosystem | Build Entry Point | What It Produces |
|---|---|---|
| Java / Maven | `pom.xml` (root, parent POM, `packaging: pom`) | ~40 `com.openframe.oss:*` artifacts, version `7.3.41`, pinned by Spring Boot `4.1.1` |
| Frontend / npm | `openframe-frontend-core/package.json` | `@flamingo-stack/openframe-frontend-core`, a design system and shared components package |
| Rust / Cargo | `clients/openframe-client/Cargo.toml`, `clients/openframe-common/Cargo.toml` | `openframe_agent_lib` (agent library + optional `openframe-client` binary) and `openframe_common` |

The root `pom.xml` declares 39 modules, including `openframe-core`, `openframe-security-core`, `openframe-data-mongo-sync`, `openframe-api-lib`, `openframe-api-service-core`, `openframe-authorization-service-core`, `openframe-gateway-service-core`, `sdk/fleetmdm`, and more. Each module has its own `pom.xml` inheriting from the parent and declaring only the dependencies it needs — see `openframe-agent-key/pom.xml`, `openframe-api-lib/pom.xml`, `openframe-api-service-core/pom.xml`, `openframe-audit/pom.xml`, and `openframe-authorization-service-core/pom.xml` as examples of this pattern.

The `clients/` directory holds the Rust side: `clients/openframe-client` (the agent binary and library, gated behind the `bin` Cargo feature) and `clients/openframe-common` (code shared between the agent and desktop apps, with optional features such as `shared-token`, `connect`, and `notify`).

A reference frontend integration lives at `react-embedding-example/package.json`, showing how a standalone React SPA consumes `@flamingo-stack/openframe-frontend-core` alongside React 19, React Query, React Router, and Zod.

## Documentation Map

Use this table to find the right document for the task at hand.

| Document | What It Covers |
|---|---|
| [Environment Setup](./setup/environment.md) | Prerequisites, toolchain versions, and environment configuration for Java, frontend, and Rust development |
| [Local Development](./setup/local-development.md) | Running the build locally, module-by-module workflows, and the available Docker Compose test fixture |
| [Architecture Overview](./architecture/README.md) | How the library's modules fit together — API/edge/security, data/infrastructure, events/delivery/agent, and frontend layers |
| [Testing](./testing/README.md) | Test conventions, Surefire include patterns, and how modules use `spring-boot-starter-test` and Testcontainers |
| [Security](./security/README.md) | Dependency version overrides for CVE remediation, crypto modules, and security-sensitive conventions |
| [Contributing Guidelines](./contributing/guidelines.md) | How to propose changes, module boundaries to respect, and review expectations |

If you are new to the repository altogether, start with [Introduction](../getting-started/introduction.md), [Prerequisites](../getting-started/prerequisites.md), [Quick Start](../getting-started/quick-start.md), and [First Steps](../getting-started/first-steps.md) before returning here.

For a deep, module-by-module reference of what each package contains, see the [Reference Architecture Ecosystem](../reference/architecture/ecosystem.md) document and the [Reference Architecture Overview](../reference/architecture/README.md), which lists every module's source path and responsibilities — including the API/edge/security layer, data and infrastructure modules, events/delivery/agent integration, domain and cross-cutting modules, and the frontend modules.

## Quick Navigation By Task

### "I need to set up my machine"
Go to [Environment Setup](./setup/environment.md) for prerequisites (JDK, Maven, Node.js, Rust toolchain), then [Local Development](./setup/local-development.md) to run a first build.

### "I need to understand how the modules relate"
Go to [Architecture Overview](./architecture/README.md) for the high-level picture, and the [Reference Architecture Overview](../reference/architecture/README.md) for the full module catalogue with source paths. The reference documents also cover individual modules in depth, for example [API Lib Core](../reference/architecture/api-lib-core/api-lib-core.md), [Data Mongo Sync](../reference/architecture/data-mongo-sync/data-mongo-sync.md), [Machine Delivery](../reference/architecture/machine-delivery/machine-delivery.md), and [Frontend Core Components](../reference/architecture/frontend-core-components/frontend-core-components.md).

### "I need to write or run tests"
Go to [Testing](./testing/README.md). The root `pom.xml` configures `maven-surefire-plugin` to include `**/Test*.java`, `**/*Test.java`, `**/*Tests.java`, `**/*TestCase.java`, and `**/*IT.java`. Modules such as `openframe-api-service-core` additionally depend on `testcontainers`, `testcontainers-junit-jupiter`, and `testcontainers-mongodb` for integration-style tests.

### "I need to touch something security- or crypto-related"
Go to [Security](./security/README.md). The parent `pom.xml` pins several dependency versions above the Spring Boot BOM specifically to remediate HIGH/CRITICAL CVEs (for example `bcprov-lts8on`, `tink`, `guava`, `libthrift`, `snappy-java`). The [Core Crypto](../reference/architecture/core-crypto/core-crypto.md) module implements AES-256-GCM encryption with legacy, local, and Google Cloud KMS-backed modes.

### "I want to contribute a change"
Go to [Contributing Guidelines](./contributing/guidelines.md) before opening a change, especially if it touches a published artifact consumed by OpenFrame OSS Tenant or OpenFrame OSS Frontend.

## Module Landscape At A Glance

The reference architecture groups modules into four broad areas. The full detail for each lives under `docs/reference/architecture/`, with highlights below:

**API, edge, and security** — [API Lib Core](../reference/architecture/api-lib-core/api-lib-core.md), [API Service Core](../reference/architecture/api-service-core/api-service-core.md), [External API Service Core](../reference/architecture/external-api-service-core/external-api-service-core.md), [Gateway Service Core](../reference/architecture/gateway-service-core/gateway-service-core.md), [Authorization Service Core](../reference/architecture/authorization-service-core/authorization-service-core.md), [Security Core](../reference/architecture/security-core/security-core.md), [Security OAuth](../reference/architecture/security-oauth/security-oauth.md), and [GraphQL Node Relay](../reference/architecture/graphql-node-relay/graphql-node-relay.md).

**Data and infrastructure** — [Data Mongo Common](../reference/architecture/data-mongo-common/data-mongo-common.md), [Data Mongo Sync](../reference/architecture/data-mongo-sync/data-mongo-sync.md), [Data Mongo Reactive](../reference/architecture/data-mongo-reactive/data-mongo-reactive.md), [Data Mongo Repository](../reference/architecture/data-mongo-repository/data-mongo-repository.md), [Data Redis](../reference/architecture/data-redis/data-redis.md), [Data Kafka](../reference/architecture/data-kafka/data-kafka.md), [Data Nats](../reference/architecture/data-nats/data-nats.md), [Data Loki](../reference/architecture/data-loki/data-loki.md), [Data Pinot](../reference/architecture/data-pinot/data-pinot.md), [Pinot Initializer](../reference/architecture/pinot-initializer/pinot-initializer.md), [Config Core](../reference/architecture/config-core/config-core.md), [Core Foundation](../reference/architecture/core-foundation/core-foundation.md), and [Core Crypto](../reference/architecture/core-crypto/core-crypto.md).

**Events, delivery, and agent integration** — [Event Publishing](../reference/architecture/event-publishing/event-publishing.md), [Event Processing](../reference/architecture/event-processing/event-processing.md), [Event Jobs](../reference/architecture/event-jobs/event-jobs.md), [Stream Service Core](../reference/architecture/stream-service-core/stream-service-core.md), [Debezium Initializer](../reference/architecture/debezium-initializer/debezium-initializer.md), [Machine Delivery](../reference/architecture/machine-delivery/machine-delivery.md), [Client Core](../reference/architecture/client-core/client-core.md), [Tool Agent NATS Installation](../reference/architecture/tool-agent-nats-installation/tool-agent-nats-installation.md), and [SDK FleetMDM](../reference/architecture/sdk-fleetmdm/sdk-fleetmdm.md).

**Domain, cross-cutting, and frontend** — [Audit Core](../reference/architecture/audit-core/audit-core.md), [Management Service Core](../reference/architecture/management-service-core/management-service-core.md), [Notification Core](../reference/architecture/notification-core/notification-core.md), [Notification Mail](../reference/architecture/notification-mail/notification-mail.md), [Data Device Aspect](../reference/architecture/data-device-aspect/data-device-aspect.md), [Data Timeentry Aspect](../reference/architecture/data-timeentry-aspect/data-timeentry-aspect.md), [FE Feature Flags](../reference/architecture/fe-feature-flags/fe-feature-flags.md), [IdP Configuration](../reference/architecture/idp-configuration/idp-configuration.md), [Frontend Core Components](../reference/architecture/frontend-core-components/frontend-core-components.md), [Frontend Core Chat Protocol](../reference/architecture/frontend-core-chat-protocol/frontend-core-chat-protocol.md), [Frontend Core Contexts, Hooks, and NATS](../reference/architecture/frontend-core-contexts-hooks-nats/frontend-core-contexts-hooks-nats.md), [Frontend Core Schemas, Types, and Utils](../reference/architecture/frontend-core-schemas-types-utils/frontend-core-schemas-types-utils.md), and [React Embedding Example](../reference/architecture/react-embedding-example/react-embedding-example.md).

## Downstream Consumer Checklist

Before merging a change to a published artifact, confirm:

1. **Maven artifacts** — Does the change affect a public class or method inside a module pinned by OpenFrame OSS Tenant at `7.0.11` (see the table in [ecosystem.md](../reference/architecture/ecosystem.md))? If so, the tenant repository's next upgrade to `7.3.41` will pick it up; coordinate the bump.
2. **npm package** — Does the change touch an exported path under `openframe-frontend-core/package.json` (`exports` map)? OpenFrame OSS Frontend consumes `@flamingo-stack/openframe-frontend-core` through a `pkg.pr.new` preview build, so a breaking export change needs a corresponding update there.
3. **Rust crates** — Does the change touch a public item in `openframe_agent_lib` (`clients/openframe-client/src/lib.rs`) or `openframe_common` (`clients/openframe-common/src/lib.rs`)? OpenFrame OSS Tenant pins `openframe_agent_lib` at `v0.0.5`.

Given partial graph coverage, treat the absence of a listed consumer as inconclusive rather than confirmation of safety — check with the hub's code-consumer lookup for the specific symbol before removing or renaming it.

## Getting Help

This project does not use GitHub Issues or Discussions for coordination. For development questions, join the OpenMSP Slack community (https://www.openmsp.ai/, invite link: https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA). For CLI-driven deployment tooling that consumes this platform, see the separate [openframe-cli](https://github.com/flamingo-stack/openframe-cli) repository, and for the main platform codebase that pins the Maven and Rust artifacts described above, see [openframe-oss-tenant](https://github.com/flamingo-stack/openframe-oss-tenant).
