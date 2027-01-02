
# First Steps

`openframe-oss-lib` is a **library** repository, not a standalone application. It is the shared Maven, npm, and Cargo foundation that OpenFrame services and frontends build on: it does not run on its own, is not deployed by itself, and has no admin UI to log into. This page orients you right after you have cloned it, so you can start building, testing, and consuming its artifacts confidently.

If you have not yet cloned the repository or installed its prerequisites, go back to [Prerequisites](./prerequisites.md) and [Quick Start](./quick-start.md) first. This page assumes the repository is on disk and its modules build locally.

> **Note**
> This repository publishes libraries consumed by other OpenFrame repositories. If you are looking to stand up the full OpenFrame platform (tenant services, agents, UI), see the external [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) repository and its documentation at `https://github.com/flamingo-stack/openframe-oss-tenant/blob/main/docs/README.md`. For self-hosted deployment tooling, see the external [OpenFrame CLI](https://github.com/flamingo-stack/openframe-cli) and its documentation at `https://github.com/flamingo-stack/openframe-cli/blob/main/docs/README.md`.

## What This Repository Is

According to the ecosystem facts, OpenFrame OSS Library is a **library** spanning bash, Java, JavaScript, Python, Rust, TSX, and TypeScript. It publishes three kinds of artifacts:

| Ecosystem | Examples | Where defined |
|---|---|---|
| Maven (Java) | `com.openframe.oss:openframe-core`, `openframe-api-lib`, `openframe-security-core`, `openframe-data-mongo-sync`, `fleetmdm`, and dozens more | `pom.xml` (parent POM, revision `7.3.41`) |
| npm (TypeScript/React) | `@flamingo-stack/openframe-frontend-core` | `openframe-frontend-core/package.json` (version `0.0.108`) |
| Cargo (Rust) | `openframe_agent_lib`, `openframe_common` | `clients/openframe-client/Cargo.toml`, `clients/openframe-common/Cargo.toml` |

Downstream, [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) pins most of the Maven artifacts (at `7.0.11` in its own lockstep) and the `openframe_agent_lib` crate, while [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) pins the npm package and `openframe_common`. Anything you change here that is part of a published artifact is a cross-repository change — see [Architecture Overview](../development/architecture/README.md) and the generated [Ecosystem](../reference/architecture/ecosystem.md) reference before renaming or removing a public symbol.

## First 5 Things To Do After Installation

1. **Confirm the full multi-module Maven build compiles.** From the repository root, run a Maven build against the parent `pom.xml`. The parent declares Java `25`, Spring Boot `4.1.1` as its parent POM, and over 40 modules (`openframe-core`, `openframe-security-core`, `openframe-api-service-core`, `sdk/fleetmdm`, and so on) under one `${revision}` of `7.3.41`. A clean build is the fastest way to verify your JDK, Maven, and local toolchain match what the project expects.

2. **Build the Rust client crates.** `clients/openframe-client/Cargo.toml` defines the `openframe-agent-lib` crate (binary name `openframe-client`, gated behind the `bin` Cargo feature) and `clients/openframe-common/Cargo.toml` defines `openframe-common`, the crate shared by the agent and desktop apps. Run a `cargo build` in `clients/openframe-client` to confirm your Rust toolchain (edition `2021`) resolves dependencies, including the pinned `async_nats` fork at `flamingo-stack/nats.rs` version `0.53.1`.

3. **Set up the frontend package if you touch UI code.** `openframe-frontend-core/package.json` is the shared design-system package (`@flamingo-stack/openframe-frontend-core`, version `0.0.108`) consumed by Flamingo platforms. If your work touches it, install its dependencies and review its many subpath exports (`./components`, `./hooks`, `./chat-protocol`, `./nats`, `./utils/*`, `./styles`, and more) in `package.json` before importing from it elsewhere.

4. **Run the react-embedding-example to see the frontend package in context.** `react-embedding-example/package.json` is a reference React SPA (React `19`, Vite `7`) that embeds `@flamingo-stack/openframe-frontend-core` chat and content surfaces behind a `/content` reverse proxy, mirroring the production Spring Boot proxy. Its scripts include `setup`, `dev`, `build`, `preview`, `preview:proxy`, and `typecheck`. Copy `react-embedding-example/.env.example` to a local `.env` and fill in `HUB_ORIGIN`, `VITE_HUB_ORIGIN`, and (if you plan to exercise the Mingo AI chat loop) `ANTHROPIC_API_KEY`, `MINGO_MODEL`, and `HUB_MCP_API_KEY`. Credentials for the example app are **not** environment variables: the `.env.example` comments explain that you open the app's `/debug` page and paste a platform API key plus an act-as email, which the browser stores in `localStorage`.

5. **Read the module map before picking a module to change.** With over 40 Maven modules plus Rust and frontend packages in one repository, orient yourself using [Architecture Overview](../reference/architecture/README.md), which groups modules into platform foundations, API/service boundaries, persistence/infrastructure, events/delivery/operations, identity/audit/notifications, and frontend/Rust/SDK packages. Pick the module whose responsibility matches your change before writing code.

## Common Initial Configuration

### Revision And Versioning

Every Maven module inherits `<version>${revision}</version>` from the parent `pom.xml`, currently `7.3.41`. The `flatten-maven-plugin` resolves this CI-friendly property at build time. If you bump the revision, you are changing the version every published Maven artifact in this repository resolves to; downstream repositories such as OpenFrame OSS Tenant pin specific versions, so coordinate version bumps with consumers rather than assuming they pick up changes automatically.

### Distribution Target

The parent POM's `<distributionManagement>` publishes to GitHub Packages at `https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib`. If you need to build and publish locally for testing against a consumer repository, make sure your Maven settings are configured for that registry. Do not assume a different Maven registry is in use.

### Dependency Version Overrides

The parent `pom.xml` carries several deliberate version overrides above what the Spring Boot `4.1.1` BOM would otherwise select — for example `jackson-bom.version` (`3.1.7`), `tomcat.version` (`11.0.30`), `guava.version` (`33.7.2-jre`), and `bcprov-lts8on.version` (`2.73.13`). These exist to close HIGH/CRITICAL CVEs flagged by security scanning, or because a newer transitive version is required by another dependency (for example, `tink-gcpkms` needs a `google-auth-library-bom` version newer than what `google-cloud-storage` alone would request). Before lowering any of these versions, check the inline comment in `pom.xml` explaining why the pin exists.

### Rust Feature Flags

`clients/openframe-client/Cargo.toml` defines several Cargo features worth knowing before you build or test:

- `bin` — enables building the `openframe-client` executable and developer/diagnostic helper binaries (`test_admin_caching`, `test_applescript`, `probe_os_updates`, and others). Default builds produce only the library.
- `local-mode` — development-only mode with `--localMode` and TLS without certificate checks. Never enable it in release builds.
- Tool-version override features (`openframe-chat-version`, `meshcentral-agent-version`, `fleetmdm-agent-version`, `osquery-version`), each of which pins a specific tool's download link, and the umbrella `all-tool-versions` feature that enables all of them.

The crate also enforces `clippy::correctness` and `clippy::suspicious` as hard errors (`deny`), with `clippy::all` as a warning; CI and local hooks additionally pass `-D warnings`, so any warning fails there too.

### Environment Files For The Embedding Example

If you work on frontend embedding, `react-embedding-example/.env.example` is the template to copy. Its variables fall into two groups: server-only proxy/Mingo variables (never shipped to the browser) such as `HUB_ORIGIN`, `ANTHROPIC_API_KEY`, `MINGO_MODEL`, and `HUB_MCP_API_KEY`; and `VITE_`-prefixed client variables such as `VITE_HUB_ORIGIN` that do get bundled into the browser. Notably there is no chat-source or platform setting — the client is platform-agnostic and resolves its source server-side, so pointing `HUB_ORIGIN` at any platform's hub should just work.

## Exploring Key Features

Once the build is green, explore the repository by responsibility area rather than trying to read every module. The [Architecture Overview](../reference/architecture/README.md) groups modules like this:

- **Platform foundations** — `openframe-core`, `openframe-core-crypto`, `openframe-security-core`, `openframe-security-oauth`, `openframe-config-core`, `openframe-access`. Start here if you need shared utilities, encryption, authentication, or access resolution. See [Core](../reference/architecture/core/core.md), [Core Crypto](../reference/architecture/core-crypto/core-crypto.md), [Security Core](../reference/architecture/security-core/security-core.md), [Security OAuth](../reference/architecture/security-oauth/security-oauth.md), [Config Core](../reference/architecture/config-core/config-core.md), and [OpenFrame Access](../reference/architecture/openframe-access/openframe-access.md).
- **API and service boundaries** — `openframe-api-lib`, `openframe-api-service-core`, `openframe-external-api-service-core`, `openframe-gateway-service-core`, `openframe-graphql-node`/`openframe-graphql-relay`, `openframe-fe-feature-flags`. See [Api Lib](../reference/architecture/api-lib/api-lib.md), [Api Service Core](../reference/architecture/api-service-core/api-service-core.md), [External Api Service Core](../reference/architecture/external-api-service-core/external-api-service-core.md), [Gateway Service Core](../reference/architecture/gateway-service-core/gateway-service-core.md), [Graphql Node](../reference/architecture/graphql-node/graphql-node.md), and [Graphql Relay](../reference/architecture/graphql-relay/graphql-relay.md).
- **Persistence and infrastructure** — the `openframe-data-*` modules (Mongo, Redis, Pinot, Loki, Kafka, NATS). See [Data Mongo Common](../reference/architecture/data-mongo-common/data-mongo-common.md), [Data Mongo Sync](../reference/architecture/data-mongo-sync/data-mongo-sync.md), [Data Mongo Reactive](../reference/architecture/data-mongo-reactive/data-mongo-reactive.md), [Data Redis](../reference/architecture/data-redis/data-redis.md), [Data Pinot](../reference/architecture/data-pinot/data-pinot.md), [Data Loki](../reference/architecture/data-loki/data-loki.md), [Data Kafka](../reference/architecture/data-kafka/data-kafka.md), and [Data Nats](../reference/architecture/data-nats/data-nats.md).
- **Events, delivery, and operations** — `openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`, `openframe-machine-delivery`, `openframe-client-core`, `openframe-management-service-core`, `openframe-stream-service-core`, `openframe-debezium-initializer`. See [Event Publishing](../reference/architecture/event-publishing/event-publishing.md), [Event Processing](../reference/architecture/event-processing/event-processing.md), [Event Jobs](../reference/architecture/event-jobs/event-jobs.md), [Machine Delivery](../reference/architecture/machine-delivery/machine-delivery.md), [Client Core](../reference/architecture/client-core/client-core.md), [Management Service Core](../reference/architecture/management-service-core/management-service-core.md), [Stream Service Core](../reference/architecture/stream-service-core/stream-service-core.md), and [Debezium Initializer](../reference/architecture/debezium-initializer/debezium-initializer.md).
- **Identity, audit, and notifications** — `openframe-authorization-service-core`, `openframe-idp-configuration`, `openframe-audit`/`openframe-audit-reactive`, `openframe-notification-core`, `openframe-notification-mail`. See [Authorization Service Core](../reference/architecture/authorization-service-core/authorization-service-core.md), [Idp Configuration](../reference/architecture/idp-configuration/idp-configuration.md), [Audit Core](../reference/architecture/audit-core/audit-core.md), [Audit Reactive](../reference/architecture/audit-reactive/audit-reactive.md), [Notification Core](../reference/architecture/notification-core/notification-core.md), and [Notification Mail](../reference/architecture/notification-mail/notification-mail.md) (plus its [SMTP Provider](../reference/architecture/notification-mail/smtp-provider.md) and [HubSpot API Provider](../reference/architecture/notification-mail/hubspot-api-provider.md)).
- **Frontend, Rust, and SDK packages** — `openframe-frontend-core`, `react-embedding-example`, `sdk/fleetmdm`, `openframe-tool-agent-nats-installation`, plus the `openframe_agent_lib`/`openframe_common` crates. See [Frontend Core](../reference/architecture/frontend-core/frontend-core.md), [React Embedding Example](../reference/architecture/react-embedding-example/react-embedding-example.md), [Sdk Fleetmdm](../reference/architecture/sdk-fleetmdm/sdk-fleetmdm.md), and [Tool Agent Nats Installation](../reference/architecture/tool-agent-nats-installation/tool-agent-nats-installation.md).

### A Few Concrete Places To Start Reading

- **If you are adding an API endpoint or GraphQL field:** read [Api Service Core](../reference/architecture/api-service-core/api-service-core.md) and its sub-areas [Api Config](../reference/architecture/api-service-core/api-config/api-config.md), [Api Controllers](../reference/architecture/api-service-core/api-controllers/api-controllers.md), [Api Datafetchers](../reference/architecture/api-service-core/api-datafetchers/api-datafetchers.md), [Api Datafetchers Rmm](../reference/architecture/api-service-core/api-datafetchers-rmm/api-datafetchers-rmm.md), and [Api Datafetchers Mdm](../reference/architecture/api-service-core/api-datafetchers-mdm/api-datafetchers-mdm.md). Notice how permission annotations (`@RequiresPermission`), tenant scope guards, and DataLoaders are layered consistently across controllers and fetchers — follow that pattern rather than inventing a new one.
- **If you are working on audit behavior:** read [Audit Core](../reference/architecture/audit-core/audit-core.md) together with [Audit Processing](../reference/architecture/audit-core/audit-processing.md) and [Audit Targets](../reference/architecture/audit-core/audit-targets.md). The `@Audited` annotation, `AuditAspect`, and `AuditedMethodsCheck` startup validation are central to how OpenFrame records security- and business-sensitive changes.
- **If you are working on email notifications:** compare [SMTP Provider](../reference/architecture/notification-mail/smtp-provider.md) and [HubSpot API Provider](../reference/architecture/notification-mail/hubspot-api-provider.md) — both implement the same `EmailService` contract but are selected by the `openframe.mail.provider` property (`hubspot-api` activates the HubSpot provider).
- **If you are working on event-driven jobs:** [Event Jobs](../reference/architecture/event-jobs/event-jobs.md) and its [Configuration](../reference/architecture/event-jobs/configuration.md) page describe how `EventJobsAutoConfiguration` wires together backfill, reconciliation, and projection-task processing behind `openframe.events.enabled`, with a distributed `EventJobLock` built on a host-supplied ShedLock `LockProvider`.
- **If you are configuring centralized logging or Spring Cloud Config:** [Config Core](../reference/architecture/config-core/config-core.md) documents `ConfigServerConfiguration`, the defensive `ConfigGitCacheRepair` startup routine, and the `/logging` endpoint served by `LoggingConfigController`.
- **If you are provisioning the gateway's OAuth client:** [Idp Configuration](../reference/architecture/idp-configuration/idp-configuration.md) documents `IdpConfigurationScheduler`, which is opt-in via `openframe.management.idp.init.enabled` and reconciles grants, authentication method, and client-secret rotation for the gateway's registered OAuth client.

### Architecture At A Glance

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

This repository's role in the wider OpenFrame ecosystem: it is the shared library layer. The actual running tenant services, agents, and deployment tooling live in the separate [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and [OpenFrame CLI](https://github.com/flamingo-stack/openframe-cli) repositories, both of which pin artifacts published from here.

## Testing What You Changed

`openframe-data-mongo-sync` ships a test-only Docker Compose file at `openframe-data-mongo-sync/src/test/docker/docker-compose.yml`, used to bring up MongoDB for integration tests in that module. If your change touches Mongo-backed repositories, check whether the affected module's tests expect that compose environment, or a Testcontainers-based setup (several `pom.xml` files, such as `openframe-api-lib/pom.xml` and `openframe-api-service-core/pom.xml`, depend on `org.testcontainers:testcontainers` and `archunit-junit5` for test scope). For the full testing approach across this repository, see [Testing](../development/testing/README.md).

## Where To Get Help

This project does not use GitHub Issues or GitHub Discussions. For questions, troubleshooting, and community support, use the **OpenMSP Slack community**:

- Join at `https://www.openmsp.ai/` or directly via the invite link: `https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA`

If you believe you have found a genuine bug in this repository's code and want to propose a fix, open a pull request against `https://github.com/flamingo-stack/openframe-oss-lib/pulls` — but raise the discussion in Slack first.

For contribution standards, coding conventions, and review expectations specific to this repository, see [Contributing Guidelines](../development/contributing/guidelines.md). For setting up your local development environment in more depth than the steps above, see [Environment Setup](../development/setup/environment.md) and [Local Development](../development/setup/local-development.md). For security practices and how to report a vulnerability responsibly, see [Security](../development/security/README.md).

## Continuing From Here

| You want to... | Go to |
|---|---|
| Understand what this repository is and why it exists | [Introduction](./introduction.md) |
| Check required tools and accounts before cloning | [Prerequisites](./prerequisites.md) |
| Get a build running for the first time | [Quick Start](./quick-start.md) |
| Set up a full local development loop | [Local Development](../development/setup/local-development.md) |
| Understand the module layout in depth | [Architecture Overview](../development/architecture/README.md) and [Ecosystem](../reference/architecture/ecosystem.md) |
| Learn the repository's test strategy | [Testing](../development/testing/README.md) |
| Learn how to contribute a change | [Contributing Guidelines](../development/contributing/guidelines.md) |
