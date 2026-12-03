at is a multi-module repository: a Maven multi-module tree of Java libraries, a Cargo workspace (the Rust agent and a shared crate), and an npm package plus a small example app. There is no single "run the whole thing" command because this repository is a **library**, not a standalone application — consumers (`openframe-oss-tenant`, `openframe-oss-frontend`) build against the artifacts it publishes. This document covers how to clone the repository, build each ecosystem locally, iterate with hot reload / watch tooling where it exists, and configure a debugger.

> For published artifact versions, dependency pins, and which repositories consume this one, see the architecture overview (`../architecture/README.md`) and the ecosystem reference (`../../reference/architecture/ecosystem.md`).

## What You Are Building

| Ecosystem | What lives here | Build tool |
|---|---|---|
| Java (Maven multi-module) | 40+ modules under the root `pom.xml` (`openframe-core`, `openframe-api-lib`, `openframe-client-core`, `openframe-data-mongo-sync`, `sdk/fleetmdm`, etc.) | Maven (`org.springframework.boot:spring-boot-starter-parent:4.1.1`, Java `25`) |
| Rust (Cargo workspace) | `clients/openframe-client` (the `openframe_agent_lib` / `openframe-client` agent binary) and `clients/openframe-common` (shared crate, `openframe_common`) | Cargo, driven by `clients/openframe-client/Makefile` and `clients/openframe-common/Makefile` |
| Frontend library (npm) | `openframe-frontend-core` — published as `@flamingo-stack/openframe-frontend-core` | npm, `tsup`/`esbuild` via scripts in `openframe-frontend-core/scripts/` |
| Example app | `react-embedding-example` — a Vite + React SPA that embeds the frontend-core library over a `/content` reverse proxy | npm + Vite |

Each ecosystem is cloned and built independently; there is no top-level script that builds all of them at once.

## Clone And Setup

Clone the repository from its canonical URL:

```bash
git clone https://github.com/flamingo-stack/openframe-oss-lib.git
cd openframe-oss-lib
```

### Java Modules

The root `pom.xml` is a parent POM (`packaging: pom`) with `<revision>7.3.41</revision>` and Java `25`. It declares every module (`openframe-core`, `openframe-core-crypto`, `openframe-data-mongo-common`, `openframe-event-publishing`, `openframe-api-lib`, `openframe-api-service-core`, `openframe-client-core`, `sdk/fleetmdm`, and the rest). Build the whole tree with Maven:

```bash
mvn clean install -DskipTests
```

To build and install only the modules you are changing (and their dependents), use the reactor's `-pl`/`-am` flags, for example:

```bash
mvn -pl openframe-api-lib,openframe-client-core -am clean install -DskipTests
```

> **Local shared-library handshake.** Per the repository's active review rule (OFJAVA-036), changes to this shared library should be exercised locally as a `999-SNAPSHOT` build and consumed downstream through the same coordinate — the downstream parent POM sets `<openframe.libs.version>999-SNAPSHOT</openframe.libs.version>` and nothing else changes. Do **not** cut or publish a new release version, rewrite a dependency coordinate, or commit a version bump just to test a change locally; install locally and point the consumer at `999-SNAPSHOT` instead.

Each module's own `pom.xml` (for example `openframe-api-lib/pom.xml`, `openframe-client-core/pom.xml`, `openframe-audit/pom.xml`) declares its dependencies on sibling modules through the parent's `<dependencyManagement>`, so a module never needs to hardcode another module's version.

The annotation processors used across the tree — Lombok (`1.18.48`) and MapStruct (`1.6.3`, with `lombok-mapstruct-binding`) — are wired explicitly in the parent's `maven-compiler-plugin` configuration, because modern JDKs no longer auto-discover annotation processors on the classpath. If you add a new module that uses Lombok or MapStruct, it inherits this configuration from the parent; you should not need to repeat it.

### Rust Agent And Shared Crate

The Rust workspace lives under `clients/`. `clients/openframe-client/Cargo.toml` defines the `openframe_agent_lib` crate (library name `openframe`), with the `openframe-client` binary and several diagnostic binaries gated behind the `bin` feature (`autobins = false`, so none of them build by default). `clients/openframe-common/Cargo.toml` defines the `openframe_common` crate shared by the agent and desktop apps.

Install the git hooks once after cloning (formats on commit, lints on push):

```bash
make -C clients setup-hooks
```

This sets `core.hooksPath` to `clients/.githooks`, so every commit runs `cargo fmt --check` and every push runs `cargo clippy -D warnings`.

Build the agent library and binary with the client's `Makefile`:

```bash
cd clients/openframe-client
make build        # cargo build --release --locked (library only, no bin)
make build-bin     # cargo build --release --locked --features bin --bin openframe-client
```

`OPENFRAME_VERSION` can be overridden at build time (`OPENFRAME_VERSION=1.2.3 make build-bin`); it defaults to `0.0.0-dev`. Cross-compilation accepts a `TARGET` variable, for example `make build TARGET=x86_64-pc-windows-gnu`.

The shared crate has its own, simpler `Makefile`:

```bash
cd clients/openframe-common
make test   # cargo test --all-features --locked
```

A one-time initial-configuration helper script also exists for the client agent:

```bash
clients/openframe-client/scripts/setup_dev_init_config.sh
```

### Frontend Library (`openframe-frontend-core`)

`openframe-frontend-core/package.json` publishes `@flamingo-stack/openframe-frontend-core`. The build is split in two: an ESM build that emits one output module per source module (`openframe-frontend-core/scripts/build-esm-modules.mjs`) and a CommonJS bundle. Icons are generated from SVGs by `openframe-frontend-core/scripts/generate-icons.mjs`, which also regenerates the per-icon loader table via `openframe-frontend-core/scripts/generate-icon-loaders.mjs`.

Before publishing (or when verifying a local build end to end), `openframe-frontend-core/scripts/check-publish-manifest.mjs` is run from `prepublishOnly`: it rejects a manifest that still points at a local `file:`/`.yalc/` dependency and verifies every CommonJS `exports` target actually loads. Keep this in mind if you are developing against a local checkout of this package from another repository (`npm run build` must complete before the manifest check passes).

> **Export-map rule.** The active repository rule OPENFRAM-009-3 requires every new public entry point under `openframe-frontend-core` to have a matching `exports` entry in `openframe-frontend-core/package.json`, with the same four-condition (`types`/`import`/`require`/`default`) pattern already used by the existing entries (see `./environment.md` for the full picture of this package's surface). Adding a new component or utility folder without updating `exports` makes it unreachable to consumers.

### Example App (`react-embedding-example`)

`react-embedding-example/package.json` is a standalone Vite + React 19 SPA that references the frontend-core library as a local `file:.yalc/@flamingo-stack/openframe-frontend-core` dependency — i.e. it is meant to be developed against a `yalc`-published local build of `openframe-frontend-core`, not the npm registry version. Copy its environment template before first run:

```bash
cd react-embedding-example
cp .env.example .env
```

`react-embedding-example/.env.example` documents the variables: `HUB_ORIGIN` (server-only, where the proxy forwards `/content/api/*`), `ANTHROPIC_API_KEY`/`MINGO_MODEL`/`HUB_MCP_API_KEY` (server-only, for the embedded AI chat loop), and `VITE_HUB_ORIGIN` (the only browser-bundled variable, used for "open in full" links). Credentials for the embedded surfaces are **not** environment variables — the example app's own `/debug` page is where you paste a platform API key and an act-as email, stored in the browser's `localStorage`. Refer to your environment configuration for actual values; none are hardcoded in this repository.

Install dependencies and run the setup script that `npm run dev` and `npm run build` both depend on:

```bash
npm install
npm run setup   # node scripts/ensure-setup.mjs
```

## Running Locally

### Java Services

This repository does not itself ship a runnable Spring Boot application — modules such as `openframe-client-core`, `openframe-api-service-core`, and `openframe-authorization-service-core` are **core** libraries (`-core` in the artifact name) that the downstream `openframe-oss-tenant` repository wires into real services with application classes and properties. To exercise this repository's Java code at runtime, install it locally (see above) and run the consuming service from `openframe-oss-tenant` against your locally built `999-SNAPSHOT` (or pinned `7.3.41`) artifacts.

Some modules do define their own local test infrastructure. `openframe-data-mongo-sync/src/test/docker/docker-compose.yml` starts a disposable MongoDB 7 container on port `27027` for that module's integration tests:

```bash
docker compose -f openframe-data-mongo-sync/src/test/docker/docker-compose.yml up -d
```

The compose file defines a health check (`mongosh --eval "db.adminCommand('ping').ok"`) so test harnesses can wait for readiness before running.

### Rust Agent

The `openframe-client` binary is opt-in behind the `bin` Cargo feature (see `clients/openframe-client/Cargo.toml`, `autobins = false`). Run it locally with:

```bash
cd clients/openframe-client
cargo run --features bin --bin openframe-client
```

For local development against a self-signed or certificate-less backend, the `local-mode` feature enables `--localMode` and disables TLS certificate checks. The crate's own comment is explicit that this feature must never be enabled in release builds:

```bash
cargo run --features bin,local-mode --bin openframe-client
```

Diagnostic binaries (`test_admin_caching`, `test_applescript`, `test_ensure_admin`, `test_root_execution`, `test_run_as_admin`, `probe_os_updates`) are also gated behind `bin` and can be run the same way, for example `cargo run --features bin --bin probe_os_updates`.

### Frontend Library And Example App

`openframe-frontend-core` is a library, not a running app by itself — see Hot Reload below for its watch-and-link workflow. The one thing in this repository you actually "run" end to end in a browser is `react-embedding-example`:

```bash
cd react-embedding-example
npm run dev
```

`npm run dev` first runs `npm run setup` (`node scripts/ensure-setup.mjs`) and then starts Vite with `--force` (to bypass Vite's dependency cache, which matters because the library dependency is a local `yalc` link that can change between runs). The app serves content over a `/content` reverse proxy that mirrors the production Spring Boot proxy; `npm run preview:proxy` runs that proxy standalone with `node --env-file=.env proxy/server.mjs`.

## Hot Reload / Watch Mode

| Ecosystem | Watch mechanism | How to use it |
|---|---|---|
| `react-embedding-example` | Vite dev server (`vite --force`) | `npm run dev` — standard Vite HMR for the SPA |
| `openframe-frontend-core` | No dedicated `watch` script in the published `package.json`; iterate by rebuilding and re-linking with `yalc` | Rebuild the library, `yalc push` (or re-run your local publish step), then let the consumer's `file:.yalc/...` dependency pick up the change |
| Rust crates | No file-watch target in the Makefiles shown here | Re-run `make build` / `cargo build` after each change; `cargo-watch`-style tooling is not configured in this repository |
| Java modules | No Spring Boot DevTools or module-level watch target in this repository | Use your IDE's incremental compile, or re-run `mvn -pl <module> -am install -DskipTests` and restart the consuming service |

Because `openframe-frontend-core` is a published component library consumed by `file:.yalc/...` links rather than a bundler alias, the practical "hot reload" loop for frontend changes is: edit the library source, run its build (`build-esm-modules.mjs` writes one output module per source file, so a bundler in `react-embedding-example` only pulls in what is actually imported), push the updated package with your local `yalc` workflow, and let Vite's dev server in `react-embedding-example` pick up the new `dist/` output. The library's own build comments (see `openframe-frontend-core/scripts/build-esm-modules.mjs`) explain why this module-per-file strategy exists: a bundled chunk used to ship the entire chat panel, markdown editor, and video player to every page that imported a single icon.

If you add a new export while iterating, double check it against `openframe-frontend-core/package.json`'s `exports` map — a missing entry is invisible to any consumer rebuilding against your local link, including `react-embedding-example`.

## Debug Configuration

### Java

Standard JVM remote debugging applies to any module once it is running inside a downstream service (this repository publishes libraries, it does not launch a JVM process on its own). When running tests or a consuming application's `main` locally, attach a debugger with the usual `-agentlib:jdwp` flag on the JVM that loads these artifacts, for example:

```bash
mvn -pl openframe-client-core -am test -Dmaven.surefire.debug
```

`-Dmaven.surefire.debug` pauses Surefire on the default debug port (`5005`) and waits for a remote debugger to attach, which is the most direct way to step through this repository's Java test code without needing a full downstream service running.

### Rust

Debug builds are the Cargo default (`cargo build` / `cargo run` without `--release`); the Makefile targets shown here (`make build`, `make build-bin`, `make crossbuild`) all build in `--release` mode, so for a debuggable binary with symbols, invoke Cargo directly instead of through the Makefile:

```bash
cd clients/openframe-client
cargo build --features bin --bin openframe-client
```

Then attach your debugger of choice (LLDB, GDB, or your IDE's Rust debugger) to the resulting binary under `target/debug/`. The crate's Clippy configuration (`[lints.clippy]` in `clients/openframe-client/Cargo.toml`) treats `correctness` and `suspicious` lints as hard errors, so running `cargo clippy` (or `make clippy`, which runs it both with and without `bin,local-mode` features) before debugging is a fast way to catch obvious issues before reaching for a debugger.

### Frontend / Example App

`react-embedding-example` is plain Vite + React, so browser devtools and React's own dev-mode overlay are the primary debugging surface during `npm run dev`. For server-side proxy debugging (`proxy/server.mjs`, run via `npm run preview:proxy`), attach Node's inspector in the usual way, for example `node --inspect --env-file=.env proxy/server.mjs`, then connect from your browser's `chrome://inspect` page or your IDE's Node debugger.

`react-embedding-example/tsconfig.json` runs with `"noEmit": true` and `"strict": true`; run `npm run typecheck` (`tsc --noEmit`) before debugging a runtime issue to rule out a type error masquerading as a logic bug.

## Notes On Scope

This repository has no CLI of its own for self-hosted deployment — that tooling lives in the external `openframe-cli` repository. If your local-development goal is to stand up a full OpenFrame stack (not just build against this library), see that repository's documentation rather than this one. Likewise, the full tenant application that wires these libraries into running services lives in the external `openframe-oss-tenant` repository.
