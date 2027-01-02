
# Quick Start

## What This Repository Is

`openframe-oss-lib` is a **library repository**, not a standalone application. It is the Maven, npm, and Cargo monorepo that publishes the shared building blocks the OpenFrame platform runs on: Spring Boot libraries under `com.openframe.oss`, the `@flamingo-stack/openframe-frontend-core` npm package, and the `openframe_agent_lib` / `openframe_common` Rust crates.

Because this is a library, "Quick Start" here means **building the library, consuming one of its published artifacts, and running the one runnable example the repository ships** (`react-embedding-example`). There is no server to start and no tenant application to log into from this repository alone — the full OpenFrame platform (gateways, API services, MongoDB, Kafka, NATS, Pinot) lives in [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant), which consumes these artifacts at Maven coordinate version `7.0.11`.

> **Note:** If you want to run the full OpenFrame platform end to end, see the [OpenFrame OSS Tenant documentation](https://github.com/flamingo-stack/openframe-oss-tenant/blob/main/docs/README.md) and the [OpenFrame CLI documentation](https://github.com/flamingo-stack/openframe-cli/blob/main/docs/README.md) for self-hosted deployment. This document covers only `openframe-oss-lib` itself.

## TL;DR: 5-Minute Setup

Pick the path that matches what you are touching: the Java/Maven libraries, the frontend component library, or the Rust agent crates.

### 1. Clone the Repository

```bash
git clone https://github.com/flamingo-stack/openframe-oss-lib.git
cd openframe-oss-lib
```

### 2. Build the Java/Maven Modules

The root [`pom.xml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/pom.xml) is a parent POM (`packaging: pom`) that aggregates over 40 modules — `openframe-core`, `openframe-security-core`, `openframe-api-lib`, `openframe-data-mongo-sync`, `sdk/fleetmdm`, and more. It is built on Java `25` with `spring-boot-starter-parent` `4.1.1` as its parent, and `${revision}` (currently `7.3.41`) as the shared version across every module.

```bash
mvn -version   # confirm a JDK 25-compatible toolchain is on PATH
mvn clean install -DskipTests
```

This compiles every module listed under `<modules>` in the root POM and installs the resulting JARs (for example `com.openframe.oss:openframe-core:7.3.41`, `com.openframe.oss:openframe-security-core:7.3.41`) into your local Maven repository so another project — or another module in this same build — can resolve them.

To build and test a single module instead of the whole tree, run Maven from that module's directory, for example:

```bash
cd openframe-access
mvn clean install
```

`openframe-access` depends on `openframe-security-core` and `openframe-data-mongo-sync` (see [`openframe-access/pom.xml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-access/pom.xml)), so those modules must already be installed locally, or you should build from the repository root first.

### 3. Build the Frontend Library

The npm package lives in `openframe-frontend-core/` and publishes as `@flamingo-stack/openframe-frontend-core`, currently at version `0.0.108` (see [`openframe-frontend-core/package.json`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/package.json)). It ships ESM modules built per-source-file (via `scripts/build-esm-modules.mjs`) plus a CommonJS bundle, so consumers only pull in the components they actually import.

```bash
cd openframe-frontend-core
npm install
npm run build
```

Before this package is published, its own build pipeline runs `scripts/check-publish-manifest.mjs` to refuse publishing a manifest that points at a local `.yalc` checkout, and `scripts/check-import-cycles.mjs` to reject circular imports between its modules.

### 4. Build the Rust Crates

Two Cargo crates live under `clients/`:

- [`clients/openframe-client`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/clients/openframe-client/Cargo.toml) — publishes `openframe-agent-lib` (library crate name `openframe`), the agent library. The `openframe-client` binary itself is **opt-in**: the crate sets `autobins = false`, and the binary requires `--features bin`.
- [`clients/openframe-common`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/clients/openframe-common/Cargo.toml) — publishes `openframe-common`, code shared between the agent and desktop apps.

```bash
cd clients/openframe-client
make build           # cargo build --release --locked
# or, to build the actual agent binary:
make build-bin        # cargo build --release --locked --features bin --bin openframe-client
```

```bash
cd clients/openframe-common
make test             # cargo test --all-features --locked
```

If you plan to contribute to the Rust crates, install the shared git hooks once from the `clients/` directory:

```bash
make -C clients setup-hooks
```

This wires `git config core.hooksPath` to `clients/.githooks`, so `cargo fmt --check` runs on pre-commit and `cargo clippy -D warnings` runs on pre-push.

## Basic "Hello World" Example

Because this repository is a library, the most representative "hello world" is consuming one of its published artifacts, or running the one working reference app it ships.

### Option A: Run the React Embedding Example

The clearest hands-on example in this repository is `react-embedding-example/`, a reference Vite + React application described in its own manifest as:

> "Reference example: embed `@flamingo-stack/openframe-frontend-core` chat + content surfaces in a standalone React SPA over a `/content` reverse proxy (mirrors the production Spring Boot proxy)."

It depends on React `^19`, `@tanstack/react-query`, `react-router-dom`, and `@flamingo-stack/openframe-frontend-core` (linked locally via `file:.yalc/@flamingo-stack/openframe-frontend-core`) — see [`react-embedding-example/package.json`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/react-embedding-example/package.json).

```bash
cd react-embedding-example
cp .env.example .env
```

Edit `.env` and, at minimum, set `HUB_ORIGIN` to the backend origin the proxy should forward `/content/api/*` requests to (see [`react-embedding-example/.env.example`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/react-embedding-example/.env.example) for every variable, including `VITE_HUB_ORIGIN`, `ANTHROPIC_API_KEY`, and `MINGO_MODEL`). Credentials themselves are **not** environment variables — the app's `/debug` page lets you paste a platform API key and an act-as email, stored in the browser's `localStorage`. Refer to your environment configuration for actual key values; none are hard-coded here.

```bash
npm run dev
```

The `dev` script first runs `npm run setup` (`node scripts/ensure-setup.mjs`) and then starts Vite with `--force`. Open the URL Vite prints (typically `http://localhost:5173`) in your browser.

### Option B: Consume a Published Maven Artifact

If you are building an OpenFrame service and just need one of the Java libraries, add the dependency with the version pinned in the root POM's `<revision>` property:

```xml
<dependency>
    <groupId>com.openframe.oss</groupId>
    <artifactId>openframe-core</artifactId>
    <version>7.3.41</version>
</dependency>
```

Artifacts are distributed through GitHub Packages, as declared in the root POM's `<distributionManagement>`:

```text
https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib
```

### Option C: Build a Module Locally and Inspect Its Output

A minimal "it compiles and installs" check for any single module:

```bash
cd openframe-exception
mvn clean install
```

A successful run produces a `target/openframe-exception-7.3.41.jar` in that module's `target/` directory and installs it into `~/.m2/repository/com/openframe/oss/openframe-exception/7.3.41/`.

## Expected Output

### Maven Build

A successful `mvn clean install -DskipTests` from the repository root prints a reactor summary listing every module in build order (`openframe-exception`, `openframe-core`, `openframe-core-crypto`, `openframe-data-mongo-common`, … through `openframe-fe-feature-flags`), each marked `SUCCESS`, followed by:

```text
[INFO] BUILD SUCCESS
```

Each module's compiled classes and JAR land under that module's own `target/` directory, and the `flatten-maven-plugin` configured in the root POM rewrites each module's installed POM so the `${revision}` placeholder resolves to a concrete version (`7.3.41`) for consumers.

### Frontend Build

`npm run build` in `openframe-frontend-core/` writes a `dist/` directory containing:

- One ESM module per source module (for example `dist/components/ui/button.js`), so a consumer's bundler can tree-shake unused components.
- A CommonJS bundle for `require`-based consumers.
- `dist/build/export-map.json`, used by the package's own `optimize-imports-loader` to rewrite barrel imports to the module that actually defines each name.

### React Embedding Example

`npm run dev` in `react-embedding-example/` starts a Vite dev server. The terminal prints something like:

```text
  VITE v7.x.x  ready in xxx ms

  ➜  Local:   http://localhost:5173/
```

Visiting that URL in a browser renders the embedded chat and content surfaces from `@flamingo-stack/openframe-frontend-core`, proxied through `/content` to the `HUB_ORIGIN` you configured.

### Rust Build

`make build` in `clients/openframe-client` runs `cargo build --release --locked` and produces compiled artifacts under `target/release/`. Because `autobins = false` and the `openframe-client` binary requires `required-features = ["bin"]`, a plain `make build` produces the library only; use `make build-bin` to also produce the `openframe-client` executable.

## Next Steps

- Read the [Introduction](./introduction.md) for the platform's purpose and how this library fits into the broader OpenFrame/Flamingo ecosystem.
- Check [Prerequisites](./prerequisites.md) before setting up a full development environment (Java, Node, Rust toolchains, and any required service dependencies).
- Walk through [First Steps](./first-steps.md) for a guided tour of the repository's module layout.
- For local development workflows (running tests, working across modules), see [Local Development](../development/setup/local-development.md) and the general [Development Environment](../development/setup/environment.md) setup guide.
- For a deep dive into how modules relate to each other — the layered platform foundation, the end-to-end request and event flow across gateway, API, data, and messaging modules — see the [Architecture Overview](../development/architecture/README.md) and the generated [Ecosystem Reference](../reference/architecture/ecosystem.md).
- Before contributing code, review the [Contributing Guidelines](../development/contributing/guidelines.md), the [Testing Guide](../development/testing/README.md), and the [Security Guide](../development/security/README.md).
- For module-by-module reference documentation — for example [API Lib](../reference/architecture/api-lib/api-lib.md), [Client Core](../reference/architecture/client-core/client-core.md), or [Frontend Core](../reference/architecture/frontend-core/frontend-core.md) — browse the [Architecture Reference index](../reference/architecture/README.md).

### Where This Library Fits

```mermaid
flowchart LR
    Lib["OpenFrame OSS Library"] -->|"cargo async_nats 0.53.1"| Nats["NATS Rust Client"]
    Frontend["OpenFrame OSS Frontend"] -->|"npm frontend-core"| Lib
    Frontend -->|"cargo async_nats"| Nats
    Tenant["OpenFrame OSS Tenant"] -->|"maven, 40+ artifacts at 7.0.11"| Lib
```

`OpenFrame OSS Tenant` is the platform's main service repository; it pins more than twenty of this library's Maven artifacts (including `fleetmdm`, `openframe-api-lib`, `openframe-client-core`, and `openframe-gateway-service-core`) at version `7.0.11`, and also pins `openframe_agent_lib` at `v0.0.5`. `OpenFrame OSS Frontend` consumes `@flamingo-stack/openframe-frontend-core` and `openframe_common`. If your goal is to deploy the whole platform rather than build against this library, follow the tenant repository's own documentation and the OpenFrame CLI's self-hosting instructions instead.

> Coverage of this dependency graph is **partial**: some repositories (including MeshCentral, osquery, and the NATS Rust Client) have no fresh graph snapshot, so the absence of a listed consumer there does not mean none exists.
