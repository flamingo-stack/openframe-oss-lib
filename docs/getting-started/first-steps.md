
# First Steps

This page covers what to do right after you have `openframe-oss-lib` building locally: how to verify the install, how modules are typically wired into a consuming application, how to explore the library's capabilities, and where to ask when something does not add up. It assumes you have already followed [Introduction](./introduction.md), [Prerequisites](./prerequisites.md), and [Quick Start](./quick-start.md) to get the multi-module Maven build (and, if relevant, the Rust agent crates or the `openframe-frontend-core` npm package) building on your machine.

> **Scope reminder:** `openframe-oss-lib` is a **library**, not a deployable application. There is no server to start here and no login screen to reach. "Using" this repository means depending on one or more of its published artifacts from another Spring Boot service, from a Rust agent binary, or from a frontend application, then building and testing against them.

## First 5 Things To Do After Installation

### 1. Confirm the parent build resolves

The root [`pom.xml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/pom.xml) is a `pom`-packaged parent that declares the `${revision}` property (currently `7.3.41`) and lists every module — from `openframe-exception` and `openframe-core` through `openframe-gateway-service-core` and `sdk/fleetmdm`. Build the whole tree once to confirm your toolchain (Java 25, per the `java.version` property) and Maven settings are correct before touching individual modules. A full reactor build also validates that `flatten-maven-plugin` can resolve the CI-friendly `${revision}` placeholder across every module's POM.

If you only need one or two artifacts (for example `openframe-api-lib` and its transitive `openframe-data-mongo-sync` dependency), build those modules with Maven's reactor module selection rather than the entire tree, to save time on first install.

### 2. Identify which modules your consuming application actually needs

This repository publishes dozens of Maven artifacts under `com.openframe.oss`, plus the `@flamingo-stack/openframe-frontend-core` npm package and the `openframe_agent_lib` / `openframe_common` Cargo crates. Nobody consumes all of them at once. Before wiring anything into your own service, look at how [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) — the main downstream consumer recorded in the repository graph — pins these artifacts (currently at the `7.0.11` line) and use that as a map of "which module pulls in which other module." For instance, `openframe-api-service-core` depends on `openframe-api-lib`, `openframe-graphql-relay`, `openframe-graphql-node`, `openframe-notification-mail`, `openframe-security-core`, and several others — pulling in just the leaf module for your use case can avoid a much larger dependency graph than you need.

### 3. Set the feature-flag properties that gate whole resolver groups

Several substantial parts of the API surface are off until you configure them. Two documented examples:

- `openframe.rmm.os-update.enabled=true` activates the entire OS-update resolver group (`DeviceOsDataFetcher`, `OsUpdateDataFetcher`, `OsVersionDataFetcher`, `OsUpdatePolicyDataFetcher`) in `openframe-api-service-core`.
- `openframe.rmm.software.enabled=true` activates the software inventory, deployment, bundle, schedule, and action resolvers in the same module.
- `openframe.loki.enabled=true` (plus a non-blank `openframe.loki.url`) is required before `openframe-data-loki`'s `LokiConfig` will create the `LokiClient` and `LokiLogEventRepository` beans at all; leaving it `false` (the default) is a valid, deliberate way to skip Loki-backed tool-event storage entirely.

Decide early which of these your deployment needs, since forgetting one of them silently removes a resolver group rather than failing loudly.

### 4. Run the module-level test suites before you depend on anything in production

Several modules carry non-trivial test fixtures — for example `openframe-data-mongo-sync` ships a [`docker-compose.yml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/test/docker/docker-compose.yml) under `src/test/docker` for its integration tests, and the Rust client crate at `clients/openframe-client` carries hundreds of `_tests.rs` files alongside the modules they test (for example `clients/openframe-client/src/services/agent_registration_service_tests.rs`). Running these before your first real integration catches environment mismatches — JDK version, Testcontainers/Docker availability, or Rust toolchain drift — while they are still cheap to fix. See [Testing](../development/testing/README.md) for the full picture.

### 5. If you are integrating the frontend package, set up Yalc or the pinned pkg.pr.new build

The frontend example app at `react-embedding-example/package.json` depends on `@flamingo-stack/openframe-frontend-core` through `file:.yalc/@flamingo-stack/openframe-frontend-core` — meaning local development expects the package to be published into a local Yalc store, not installed straight from an npm registry. If your own frontend instead wants the published artifact as consumed by [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend), that repository currently pins a `pkg.pr.new` preview build (`@flamingo-stack/openframe-frontend-core@0.0.960`) rather than the plain registry version `0.0.108` recorded in this repository's own `package.json`. Confirm which channel your consumer expects before wiring up a lockfile.

## Common Initial Configuration

### Spring Boot properties you are likely to set first

| Property | Module | Effect |
|---|---|---|
| `openframe.audit.enabled` | `openframe-audit` | When `true`, `AuditedMethodsCheck` validates every `@Audited` method at startup and fails fast on bad SpEL, unsupported method shapes, or ambiguous targets. |
| `openframe.loki.enabled` / `openframe.loki.url` | `openframe-data-loki` | Gates creation of the Loki client and tool-event repository; `url` is asserted non-blank once enabled. |
| `openframe.loki.connect-timeout` / `read-timeout` / `tool-event-read-timeout` | `openframe-data-loki` | Defaults are `2s`, `30s`, and `10s` respectively; the tool-event path intentionally uses a shorter timeout than general queries. |
| `openframe.rmm.os-update.enabled` / `openframe.rmm.software.enabled` | `openframe-api-service-core` | Gates whole GraphQL resolver groups, as noted above. |
| `openframe.delivery.sweep.interval` / `batch-size` | `openframe-machine-delivery` | Required, positive values controlling the delivery sweep cadence and batch size. |
| `openframe.delivery.dispatch-topic` plus `spring.oss-tenant.kafka.enabled` | `openframe-machine-delivery` | Together they activate `DeliveryAutoConfiguration`'s `KafkaDeliverySink`, unless the host application has already supplied its own `DeliverySink` bean. |
| `openframe.management.idp.init.enabled` | `openframe-idp-configuration` | Must be `true` for `IdpConfigurationScheduler` to provision or reconcile the gateway's OAuth client in MongoDB at startup. |
| `openframe.gateway.oauth.client-id` / `client-secret` / `redirect-uri` | `openframe-idp-configuration` | Required for first-time client creation; the secret is hashed before it is persisted, never stored in plaintext. |
| `oauth.client.default.id` / `oauth.client.default.secret` | `openframe-api-service-core` | Read by `DataInitializer`'s `CommandLineRunner` to reconcile the default OAuth client at API-service startup. |
| `security.oauth2.token.access.expiration-seconds` / `refresh.expiration-seconds` | `openframe-idp-configuration` | Token lifetimes applied when the gateway OAuth client is first created. |
| `storage.s3.disabled` | `openframe-api-service-core` | Must be `false` for `KnowledgeBaseImageController`'s direct-to-storage upload endpoints to be registered. |

### Delivery policy defaults and overrides

`openframe-machine-delivery`'s `DeliveryProperties` binds everything under `openframe.delivery`: a required `sweep` block (`interval`, `batch-size`), a required `defaults` policy block (`ack-threshold-seconds`, `max-attempts`, `backoff`, `offline-behavior`, `reconnect-window-seconds`, `result-timeout-seconds`, `ttl-seconds`), and sparse per-delivery-type `types` overrides plus an `enabled` map. Two points that catch newcomers:

- Adding a policy override under `types` does **not** enable that delivery type — you must also add it to `enabled`.
- A delivery type only appears in the "fast sweep" set when it is both enabled **and** its resolved policy has `fastSweep: true`; overrides merge only the non-null fields you specify over the `defaults` block.

### Config server and logging delivery (`openframe-config-core`)

If your consuming application imports `openframe-config-core`, it automatically gets `@EnableConfigServer` through `ConfigServerConfiguration` — no separate annotation needed in your own app. If you mount a persistent Git cache directory for Spring Cloud Config, `ConfigGitCacheRepair` will clean stale `.lock` files and reset a dirty working tree on startup (or wipe the cache entirely as a fail-safe if repair itself fails), so make sure that directory supports recursive delete. The companion `/logging/{filename}` endpoint only serves files below the classpath `logging/` directory whose name matches `[a-z0-9-]+\.xml` — keep logging configuration filenames lower-case with hyphens only.

## Exploring Key Features

Rather than reading every module's Javadoc, a good first exploration pass covers the areas most services actually touch:

- **API and domain contracts** — `openframe-api-lib` defines the DTOs, validation, and domain services (tickets, RMM, software, vulnerabilities, knowledge base) shared by every API-facing module. Read [Api Lib Core](../reference/architecture/api-lib-core/api-lib-core.md) first; it explains the DTO packages, the ticket domain's extension points (`TicketEventListener`, `TicketRatingProvider`), and the CVSS-to-severity bucketing used for vulnerabilities.
- **REST and GraphQL surface** — `openframe-api-service-core` assembles controllers, DGS data fetchers, data loaders, and application services around that domain layer. [Api Service Core](../reference/architecture/api-service-core/api-service-core.md), [Api Controllers](../reference/architecture/api-service-core/api-controllers/api-controllers.md), and [Api Datafetchers](../reference/architecture/api-service-core/api-datafetchers/api-datafetchers.md) walk through the REST endpoints and GraphQL resolvers respectively; [Api Datafetchers Rmm](../reference/architecture/api-service-core/api-datafetchers-rmm/api-datafetchers-rmm.md) covers the feature-gated RMM resolvers specifically.
- **Audit trail** — `openframe-audit` turns `@Audited` methods and authorization denials into structured entries. Start with [Audit Core](../reference/architecture/audit-core/audit-core.md) for the big picture, then [Method Interception](../reference/architecture/audit-core/method-interception.md) for how the aspect resolves the actual method behind Spring proxies, and [Target Metadata](../reference/architecture/audit-core/target-metadata.md) for the built-in target catalog (tickets, devices, users, scripts, API keys, and more) including which fields get masked.
- **Identity and tenant security** — `openframe-authorization-service-core`, `openframe-security-core`, `openframe-security-oauth`, and `openframe-idp-configuration` together cover OAuth 2.0/OIDC flows, JWT handling, and the one-time gateway-client bootstrap. [Authorization Service Core](../reference/architecture/authorization-service-core/authorization-service-core.md), [Security Core](../reference/architecture/security-core/security-core.md), [Security Oauth](../reference/architecture/security-oauth/security-oauth.md), and [Idp Configuration](../reference/architecture/idp-configuration/idp-configuration.md) are the places to look.
- **Data access layer** — Mongo (`openframe-data-mongo-common`, `-sync`, `-reactive`), Redis, Kafka, NATS, Pinot, and Loki each have their own module and architecture doc, for example [Data Mongo Sync](../reference/architecture/data-mongo-sync/data-mongo-sync.md), [Data Kafka](../reference/architecture/data-kafka/data-kafka.md), [Data Nats](../reference/architecture/data-nats/data-nats.md), [Data Pinot](../reference/architecture/data-pinot/data-pinot.md), and [Data Loki](../reference/architecture/data-loki/data-loki.md) (plus its [Loki Configuration](../reference/architecture/data-loki/loki-configuration.md) sub-page on the timeout and enablement properties above).
- **Events and delivery to agents** — `openframe-event-publishing`, `openframe-event-processing`, `openframe-event-jobs`, `openframe-stream-service-core`, `openframe-debezium-initializer`, and `openframe-machine-delivery` form the asynchronous backbone that gets changes from MongoDB to Kafka projections and out to agents over NATS. [Machine Delivery](../reference/architecture/machine-delivery/machine-delivery.md) and its [Delivery Configuration](../reference/architecture/machine-delivery/delivery_configuration.md) sub-page are the most practical starting point if you need to understand delivery retries, offline handling, or the Kafka hand-off to client-service.
- **Frontend components** — `@flamingo-stack/openframe-frontend-core` ships chat UI, device/ticket/software/policy views, navigation, and the chat protocol itself. [Frontend Core Components](../reference/architecture/frontend-core-components/frontend-core-components.md), [Frontend Core Chat Protocol](../reference/architecture/frontend-core-chat-protocol/frontend-core-chat-protocol.md), and [React Embedding Example](../reference/architecture/react-embedding-example/react-embedding-example.md) show how a host application embeds the chat and content surfaces — the last of these corresponds directly to the `react-embedding-example/` directory in this repository, which proxies `/content/api/*` to a hub origin as a reference integration.
- **Fleet MDM and the Rust agent** — `sdk/fleetmdm` provides a typed Fleet REST client (see [Sdk Fleetmdm](../reference/architecture/sdk-fleetmdm/sdk-fleetmdm.md)), while `clients/openframe-client` and `clients/openframe-common` are the Rust crates behind the `openframe_agent_lib` and `openframe_common` Cargo packages — the actual OpenFrame agent binary and the code it shares with desktop notification/connect helpers.

For the full module catalog and how everything connects end-to-end, read [Architecture Overview](../reference/architecture/README.md), which includes the complete flowchart from frontend through gateway, API, domain libraries, data modules, Kafka/NATS, and out to the Rust agent.

```mermaid
flowchart LR
    You["Your Application or Service"] --> Lib["openframe-oss-lib Artifacts"]
    Lib --> ApiLib["openframe-api-lib"]
    Lib --> ApiCore["openframe-api-service-core"]
    Lib --> Audit["openframe-audit"]
    Lib --> Data["Mongo, Redis, Kafka, NATS, Pinot, Loki Modules"]
    Lib --> Security["Security, Authorization, Idp Configuration"]
    Lib --> Delivery["openframe-machine-delivery"]
    Lib --> Frontend["openframe-frontend-core (npm)"]
    Lib --> Agent["openframe_agent_lib, openframe_common (cargo)"]
    Tenant["OpenFrame OSS Tenant"] -->|"maven, pinned 7.0.11"| Lib
    FrontendApp["OpenFrame OSS Frontend"] -->|"npm"| Frontend
```

## Where To Get Help

This project does not use GitHub Issues or GitHub Discussions. For questions while getting set up, exploring a module, or debugging a failed build:

- Ask in the **OpenMSP Slack community**: [openmsp.ai](https://www.openmsp.ai/) or join directly via the [Slack invite link](https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA).
- For anything specific to the deployable OpenFrame platform rather than this shared-library repository, the [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) repository and its own `docs/README.md` cover the application that actually consumes these artifacts in production.
- For the self-hosting CLI used to deploy OpenFrame, see the external [`openframe-cli`](https://github.com/flamingo-stack/openframe-cli) repository and its `docs/README.md`.

Before asking, it is worth checking [Architecture Overview](../reference/architecture/README.md) and the module-specific architecture page for the area you are working in — most modules document their configuration properties, extension points, and failure modes in detail, which resolves a large share of "why doesn't this work" questions without needing to ask.

## Continuing From Here

Once you have completed the steps above, [Local Development](../development/setup/local-development.md) and [Environment Setup](../development/setup/environment.md) continue with the day-to-day development loop — running individual module tests, iterating on a module you are contributing to, and keeping your local environment in sync with the parent POM's pinned versions. [Contributing Guidelines](../development/contributing/guidelines.md) covers what to check before opening a pull request, and [Security](../development/security/README.md) covers the security-sensitive areas (audit masking, credential handling, OAuth secret rotation) you should be aware of before changing code in those modules.
