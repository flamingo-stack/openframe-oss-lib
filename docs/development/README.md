
# Development

## Overview

This section of the documentation is the entry point for anyone working on `openframe-oss-lib`, the shared library repository behind the OpenFrame platform. The repository is a **library**, not a standalone application: it publishes Maven artifacts under `com.openframe.oss`, the npm package `@flamingo-stack/openframe-frontend-core`, and the Cargo crates `openframe_agent_lib` and `openframe_common`. Other repositories — notably [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and OpenFrame OSS Frontend — pin these artifacts and build on top of them, so changes here ripple outward across the platform.

Because the repository spans multiple ecosystems (Java/Maven modules, a Rust agent workspace under `clients/`, and a frontend package with a React reference app), "development" here covers several different toolchains. The documents linked below break this down by concern: environment setup, local development workflow, architecture, testing, security, and contribution guidelines.

```mermaid
flowchart LR
  Frontend["OpenFrame OSS Frontend"] -->|"npm @flamingo-stack/openframe-frontend-core"| Lib["openframe-oss-lib"]
  Frontend -->|"cargo async_nats 0.53.1"| Nats["NATS Rust Client"]
  Tenant["OpenFrame OSS Tenant"] -->|"maven com.openframe.oss:*"| Lib
  Lib -->|"cargo async_nats 0.53.1"| Nats
  class Lib roleLibrary
  classDef roleLibrary stroke-width:2px
```

> This repository does not use GitHub Issues or GitHub Discussions for planning. Development questions and coordination happen on the OpenMSP Slack community.

## How This Repository Fits the Ecosystem

`openframe-oss-lib` is consumed by:

- **OpenFrame OSS Tenant** — pins the Maven artifacts (for example `com.openframe.oss:openframe-api-lib`, `openframe-core`, `openframe-security-core`, `fleetmdm`, and many others) at version `7.0.11`, and the Cargo crate `openframe_agent_lib` at `v0.0.5`.
- **OpenFrame OSS Frontend** — pins `@flamingo-stack/openframe-frontend-core` (published from this repo via `pkg.pr.new`) and the `openframe_common` Cargo crate at `v0.0.77`.

`openframe-oss-lib` itself depends on the NATS Rust client (`async_nats`, pinned at `0.53.1`) from the `flamingo-stack/nats.rs` fork, used by the Rust agent client under `clients/openframe-client`.

Because a public symbol in any published artifact may be used by a downstream consumer, treat removing or renaming anything public as a cross-repository change. The full dependency graph, publication versions, and consumer list are documented in [Ecosystem Architecture](../reference/architecture/ecosystem.md), and the repository-wide architecture narrative lives in [Architecture Reference](../reference/architecture/README.md).

## What's in This Section

| Document | What It Covers |
|---|---|
| [Environment Setup](./setup/environment.md) | Toolchains, SDKs, and prerequisites needed to build the Maven modules, the Rust agent workspace, and the frontend package. |
| [Local Development](./setup/local-development.md) | Running services and the reference app locally, including the Docker Compose test dependency and the client setup script. |
| [Architecture](./architecture/README.md) | How the library's modules relate to one another and to the rest of the OpenFrame platform. |
| [Testing](./testing/README.md) | How tests are organized across the Maven modules and the Rust workspace, and how to run them. |
| [Security](./security/README.md) | Security-relevant conventions: crypto boundaries, dependency pinning for CVEs, and secret handling. |
| [Contributing Guidelines](./contributing/guidelines.md) | How to propose and land changes, including how changes are coordinated given there are no GitHub Issues/Discussions. |

For a platform-level introduction before diving into development details, see [Introduction](../getting-started/introduction.md), [Prerequisites](../getting-started/prerequisites.md), [Quick Start](../getting-started/quick-start.md), and [First Steps](../getting-started/first-steps.md).

## Repository Shape

The repository root is a Maven **parent POM** (`pom.xml`, artifact `com.openframe.oss:openframe-oss-lib`, current revision `7.3.41`), declaring over 40 modules such as `openframe-core`, `openframe-security-core`, `openframe-data-mongo-sync`, `openframe-api-service-core`, `openframe-gateway-service-core`, and `sdk/fleetmdm`. Each module has its own `pom.xml` that inherits from the parent and declares inter-module dependencies explicitly (for example, `openframe-access/pom.xml` depends on `openframe-security-core` and `openframe-data-mongo-sync`).

Outside the Maven tree:

- `clients/openframe-client` is a Rust crate (`Cargo.toml`, package `openframe-agent-lib`) building the OpenFrame agent binary and developer/diagnostic helper binaries, all gated behind Cargo features (`bin`, `local-mode`, and per-tool version-override features like `openframe-chat-version`).
- `clients/openframe-common` is a smaller Rust crate (`openframe-common`) with optional feature-gated modules (`shared-token`, `connect`, `notify`) shared between the agent and desktop apps.
- `openframe-frontend-core` is the npm package `@flamingo-stack/openframe-frontend-core`, a shared design system and component library for Flamingo platforms, with many conditional exports (components, hooks, contexts, chat protocol, utilities, styles).
- `react-embedding-example` is a standalone Vite + React reference app (`package.json`) that demonstrates embedding the frontend-core package's chat and content surfaces behind a `/content` reverse proxy, mirroring the production Spring Boot proxy.

A deeper breakdown of each module's internal structure is in [Architecture](./architecture/README.md) and the module-level pages under the architecture reference, such as [API Library](../reference/architecture/api-lib/api-lib.md), [Core](../reference/architecture/core/core.md), and [Frontend Core](../reference/architecture/frontend-core/frontend-core.md).

## Quick Navigation Guide

Use this guide to jump straight to what you need:

- **Setting up your machine for the first time?** Start with [Prerequisites](../getting-started/prerequisites.md), then [Environment Setup](./setup/environment.md).
- **Want to run something locally today?** Go to [Local Development](./setup/local-development.md) — it covers the Docker Compose test stack (`openframe-data-mongo-sync/src/test/docker/docker-compose.yml`) and the client bootstrap script (`clients/openframe-client/scripts/setup_dev_init_config.sh`).
- **Trying to understand how modules fit together before making a change?** Read [Architecture](./architecture/README.md) and the [Ecosystem Architecture](../reference/architecture/ecosystem.md) reference.
- **About to write or modify tests?** See [Testing](./testing/README.md).
- **Touching crypto, auth, or dependency versions?** Check [Security](./security/README.md) first — several dependencies in `pom.xml` are pinned specifically to patch CVEs (for example the `guava`, `bcprov-lts8on`, `tomcat`, and `jackson` overrides).
- **Ready to open a change?** Follow [Contributing Guidelines](./contributing/guidelines.md).
- **Need deep module-level reference docs** (for example, how `openframe-data-mongo-sync` repositories are structured, or how the `security-oauth` BFF flow works)? Browse the architecture reference tree starting at [Architecture Reference](../reference/architecture/README.md).

## Working Across Ecosystems

Because this repository mixes Java, Rust, and TypeScript, keep the following in mind while developing:

- **Java/Maven modules** build with the revision property `7.3.41` flattened via the `flatten-maven-plugin`; module artifacts are published to the GitHub Packages Maven repository configured in `<distributionManagement>` in `pom.xml`.
- **Rust crates** (`clients/openframe-client`, `clients/openframe-common`) use Cargo workspaces with strict Clippy lint levels (`correctness = "deny"`, `suspicious = "deny"`) — keep new code within those lint bounds.
- **Frontend package** (`openframe-frontend-core`) ships as an npm package with many conditional subpath exports (`./components`, `./hooks`, `./nats`, `./utils`, `./styles`, and more); the `react-embedding-example` app consumes it via a local `.yalc` link (`file:.yalc/@flamingo-stack/openframe-frontend-core` in `react-embedding-example/package.json`) for local iteration, with scripts `setup`, `dev`, `build`, `preview`, `preview:proxy`, and `typecheck`.

Each of these workflows is detailed further in [Environment Setup](./setup/environment.md) and [Local Development](./setup/local-development.md).
