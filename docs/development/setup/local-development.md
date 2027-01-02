
# Local Development

OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is a multi-language library repository: Maven modules under `com.openframe.oss` for the Java/Spring Boot platform, the `@flamingo-stack/openframe-frontend-core` npm package, the `react-embedding-example` Vite/React SPA, and the Rust crates under `clients/` (`openframe-agent-lib`, `openframe-common`). There is no single "run the app" command here — instead, each part of the repository is built, tested, and iterated on with its own native toolchain. This guide covers cloning the repository and working on each of those parts locally.

> Because this repository is a **library**, "running locally" mostly means building modules, running their tests, and (for the frontend package) exercising them through the `react-embedding-example` consumer app. Consumers that depend on published artifacts — such as [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) (Maven) and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) (npm and cargo) — are separate repositories with their own local development flows.

## Clone And Setup

Clone the repository:

```bash
git clone https://github.com/flamingo-stack/openframe-oss-lib.git
cd openframe-oss-lib
```

The repository root contains a Maven reactor POM (`pom.xml`) whose `<modules>` list enumerates every Java library module (`openframe-core`, `openframe-security-core`, `openframe-api-service-core`, `sdk/fleetmdm`, and so on), a Rust workspace under `clients/` (`openframe-client`, `openframe-common`), and the frontend packages `openframe-frontend-core` and `react-embedding-example`.

### Prerequisites By Toolchain

| Toolchain | What it builds | Version pin (from source) |
|---|---|---|
| Java + Maven | All `com.openframe.oss:*` modules and `sdk/fleetmdm` | Java `25` (`<java.version>` in `pom.xml`), Spring Boot parent `4.1.1` |
| Node.js + npm | `openframe-frontend-core`, `react-embedding-example` | React `^19`, Vite `^7.3.8`, TypeScript `^5` (`react-embedding-example/package.json`) |
| Rust + Cargo | `clients/openframe-client` (`openframe-agent-lib`), `clients/openframe-common` | Rust edition `2021`; `openframe-common` pins `rust-version = "1.77.2"` |

For general environment variables and cross-cutting configuration shared by these toolchains, see the [Environment Configuration](./environment.md) guide. For the exact versions and OS-level dependencies expected before you start, see [Prerequisites](../../getting-started/prerequisites.md). A first orientation to the repository's purpose is in [Introduction](../../getting-started/introduction.md), and a condensed path to your first successful build is in [Quick Start](../../getting-started/quick-start.md).

## Building The Java Modules (Maven)

The root `pom.xml` is a reactor POM (`<packaging>pom</packaging>`) that pins every module's version through the `${revision}` property (currently `7.3.41`) via the `flatten-maven-plugin`. Each module — `openframe-core`, `openframe-security-core`, `openframe-api-lib`, `openframe-api-service-core`, `openframe-client-core`, `sdk/fleetmdm`, and the rest — is a standalone Maven project with its own `pom.xml` that declares dependencies on its siblings through that shared reactor.

From the repository root, a normal Maven build compiles and tests every module in dependency order:

```bash
mvn install
```

To iterate on one module without rebuilding the whole reactor, build with its module path:

```bash
mvn -pl openframe-api-lib -am install
```

`-am` ("also make") pulls in the modules `openframe-api-lib` depends on (for example `openframe-data-mongo-sync`, `openframe-data-redis`, `openframe-security-core`) so the module under test compiles against current sources rather than whatever was last installed to your local repository.

Annotation processing uses Lombok (`1.18.48`) and MapStruct (`1.6.3`) together, wired through `maven-compiler-plugin`'s `annotationProcessorPaths` in the root POM — this is required because modern JDKs no longer auto-discover annotation processors on the classpath. If you add a new module with Lombok- or MapStruct-annotated code and compilation silently ignores the annotations, check that the module inherits this `pluginManagement` block rather than declaring its own compiler plugin configuration.

### Running Tests For A Module

Surefire is configured in the root `pom.xml` to include `**/Test*.java`, `**/*Test.java`, `**/*Tests.java`, `**/*TestCase.java`, and `**/*IT.java`. Run a single module's tests with:

```bash
mvn -pl openframe-api-service-core test
```

Some modules need infrastructure for integration tests. `openframe-data-mongo-sync` ships a Testcontainers-friendly Docker Compose file at `openframe-data-mongo-sync/src/test/docker/docker-compose.yml`, which starts a `mongo:7` container exposed on host port `27027` with a `mongosh`-based healthcheck:

```bash
docker compose -f openframe-data-mongo-sync/src/test/docker/docker-compose.yml up -d
```

Several modules (`openframe-api-lib`, `openframe-api-service-core`) also pull in `testcontainers`, `testcontainers-junit-jupiter`, and `testcontainers-mongodb` directly as test dependencies, so `mvn test` in those modules can also spin up its own containers without a separate compose file, as long as a Docker daemon is reachable locally.

### ArchUnit Checks

`openframe-access`-adjacent modules (anything touching RBAC) depend on `com.tngtech.archunit:archunit-junit5` (`1.5.1`) for an `AccessArchitectureRules`-style test suite. These run as part of the normal `mvn test` cycle in the modules that declare the dependency; no separate invocation is needed.

## The `fleetmdm` SDK Module

`sdk/fleetmdm` is a Maven module (published as `com.openframe.oss:fleetmdm`) that can be built and tested the same way as any other module:

```bash
mvn -pl sdk/fleetmdm -am test
```

It has no Docker or external service dependency of its own beyond what its own test suite declares; it is a typed HTTP client over Java's `HttpClient`.

## Frontend: `openframe-frontend-core`

`openframe-frontend-core` is the shared design-system/component package published as `@flamingo-stack/openframe-frontend-core` (currently `0.0.108`). It ships a CommonJS bundle, a **module-per-file ESM build** (not a bundle), and declaration files, built by scripts under `openframe-frontend-core/scripts/`:

- `scripts/build-esm-modules.mjs` writes one ESM output module per source module (`src/components/ui/button.tsx` → `dist/components/ui/button.js`), and decides per-module whether to prepend a `"use client"` directive, based on whether the module is reachable from a server entry or is a pure re-export barrel.
- `scripts/build-export-map.mjs` writes `dist/build/export-map.json`, mapping every name a barrel entry re-exports back to the module that actually defines it, so consumers' bundlers can import narrowly instead of pulling in an entire barrel.
- `scripts/check-import-cycles.mjs` fails the build on circular imports inside `src/`; run it directly when debugging an `undefined` that looks like a load-order problem:

```bash
node scripts/check-import-cycles.mjs
```

- `scripts/check-publish-manifest.mjs` runs as part of `prepublishOnly` (and as an explicit workflow step for PR-snapshot publishes) to refuse publishing a package whose manifest points at a local checkout (a leaked `file:`/`.yalc/` dependency) or whose CommonJS `exports` targets fail to `require()`.
- `scripts/generate-icons.mjs` and `scripts/generate-icon-loaders.mjs` regenerate the icon set under `src/components/icons-v2-generated/` from SVGs in `src/components/icons-v2/`, and regenerate the per-icon lazy-loader table (`icon-loaders.ts`) so consuming pages only ship the icons they actually draw.

TypeScript configuration lives in `openframe-frontend-core/tsconfig.json` (bundler resolution, `@/*` path alias to `src/*`) and `openframe-frontend-core/tsconfig.declarations.json` (the declaration-only build, excluding stories, fixtures, and test files).

## Frontend: `react-embedding-example`

`react-embedding-example` is the reference app that embeds `@flamingo-stack/openframe-frontend-core`'s chat and content surfaces in a standalone React SPA behind a `/content` reverse proxy, mirroring the production Spring Boot proxy. This is the fastest way to exercise frontend-core changes end to end.

### Install And Configure

From `react-embedding-example/`, copy the example environment file and fill in what you need:

```bash
cp .env.example .env
```

Per `react-embedding-example/.env.example`:

- `HUB_ORIGIN` (server-only, default `http://localhost:3000`) — where the dev proxy forwards `/content/api/*` requests.
- `VITE_HUB_ORIGIN` (client-bundled, default `http://localhost:3000`) — the public hub origin used for "open full content" links rendered in the browser.
- `ANTHROPIC_API_KEY`, `MINGO_MODEL`, `HUB_MCP_API_KEY` are server-only variables consumed by the proxy's AI agent loop (`proxy/agent.mjs`); leave them unset to fall back to the AI service's production default model and the browser's `/debug`-page key.
- There are deliberately **no** platform/chat-source variables: the proxy's `currentPlatform()` resolves source server-side, and client-side link decisions fall back to an origin comparison.

Credentials for the embedded app itself are **not** environment variables: open the running app's `/debug` page and paste a platform API key (from the hub's `/admin/api-keys`) plus an act-as email. These are stored in the browser's `localStorage` and attached by every surface client-side. Refer to your environment configuration for the actual values — none are hard-coded in this repository.

Install dependencies:

```bash
npm install
```

The `package.json` declares `@flamingo-stack/openframe-frontend-core` as `file:.yalc/@flamingo-stack/openframe-frontend-core`, so the example consumes a **locally linked build** of the frontend-core package rather than the published npm version. Use `yalc` (publish from `openframe-frontend-core`, then `yalc add`/`yalc link` inside `react-embedding-example`) to point the example at your in-progress frontend-core changes; `scripts/check-publish-manifest.mjs` exists precisely to catch this kind of local link leaking into a real published manifest, so never commit a `.yalc/`-pointing dependency change.

### Running Locally

```bash
npm run dev
```

The `dev` script first runs `node scripts/ensure-setup.mjs` (the `setup` script) and then starts Vite with `--force` (`vite --force`), which skips Vite's dependency-cache reuse — useful right after relinking the `.yalc` copy of `openframe-frontend-core`. `npm run build` runs the same setup step before `vite build`.

To exercise the `/content` reverse-proxy behavior (the one that mirrors the production Spring Boot proxy) instead of Vite's own dev server, run:

```bash
npm run preview:proxy
```

This runs `node --env-file=.env proxy/server.mjs`, loading `.env` directly via Node's built-in `--env-file` flag rather than a dotenv dependency.

### Hot Reload / Watch Mode

- **`react-embedding-example`**: `npm run dev` runs Vite, which provides hot module replacement (HMR) out of the box for the React SPA — edits to `src/` are reflected in the browser without a full reload, standard Vite behavior.
- **`openframe-frontend-core` consumed via `.yalc`**: there is no automatic file-watcher wired into `openframe-frontend-core/package.json` in the material available here. The practical hot-reload loop is: edit `openframe-frontend-core/src/**`, rebuild the package, re-push it with `yalc push` (or re-run `yalc add`), and let Vite's `--force` dev server in `react-embedding-example` pick up the refreshed `.yalc` copy. `scripts/check-import-cycles.mjs` is worth running after larger refactors in this loop, since a cycle introduced mid-edit can produce confusing `undefined` values that look like a hot-reload bug instead of an import-order bug.
- **Icon generation**: when iterating on icons under `src/components/icons-v2/`, regenerate a single category (or a single icon) rather than the whole set so unrelated generated files are not churned — `generate-icons.mjs` accepts `<category>` and `<category> <icon> [<icon> ...]` arguments for exactly this purpose, leaving every other already-generated icon file untouched on disk.
- **Maven modules**: Maven has no built-in watch mode in this repository; the typical loop is `mvn -pl <module> -am test` re-run after each edit, or your IDE's own incremental compiler.
- **Rust crates**: no `cargo watch` configuration is declared in the Cargo manifests shown; use your editor's rust-analyzer integration or re-run `cargo build`/`cargo test` manually (see below) after edits.

## Rust Clients

The Rust side of the repository lives under `clients/`, with two crates:

- `clients/openframe-client` — package name `openframe-agent-lib`, edition `2021`, the OpenFrame agent library. Its binaries (`openframe-client` and several `test_*`/`probe_*` diagnostic binaries under `src/bin/`) are **opt-in**: `autobins = false` in `clients/openframe-client/Cargo.toml`, and every `[[bin]]` entry requires the `bin` feature.
- `clients/openframe-common` — package name `openframe-common`, shared code between the agent and desktop apps, with optional feature-gated dependencies (`shared-token`, `connect`, `notify`).

Both crates ship a `Makefile` with the same shape of targets.

### Setup

From `clients/`, install the repository's git hooks once after cloning (pre-commit runs `cargo fmt --check`, pre-push runs `cargo clippy -D warnings`):

```bash
make -C clients setup-hooks
```

This points `core.hooksPath` at `clients/.githooks` for the whole repository clone.

### Building And Testing `openframe-client`

From `clients/openframe-client/`:

```bash
make build
```

This runs `cargo build --release --locked`, honoring an optional `TARGET` variable for cross-compilation and an `OPENFRAME_VERSION` variable (default `0.0.0-dev`). The library itself builds without any feature flags; the `openframe-client` binary is opt-in:

```bash
make build-bin
```

This runs `cargo build --release --locked --features bin --bin openframe-client`. Run the crate's test suite (which first builds via the `build` target) with:

```bash
make test
```

Format and lint locally before pushing, matching what the pre-commit/pre-push hooks run:

```bash
make fmt
make clippy
make lint
```

`make clippy` runs `cargo clippy --all-targets -- -D warnings` twice — once with no features and once with `--features bin,local-mode` — so both the library-only and full binary configurations are checked. The `[lints.clippy]` table in `Cargo.toml` additionally makes `correctness` and `suspicious` lint groups hard errors even outside CI.

> `local-mode` is explicitly a **dev-only** feature (enables `--localMode` and disables TLS certificate checks). Never enable it in a release build.

### Building And Testing `openframe-common`

From `clients/openframe-common/`:

```bash
make fmt
make clippy
make test
```

`make clippy` here runs `cargo clippy --all-targets --all-features --locked -- -D warnings`. `make hack` additionally runs `cargo hack --feature-powerset clippy --all-targets --locked -- -D warnings` to check every combination of the crate's optional features (`shared-token`, `connect`, `notify`) in isolation — useful before changing a `#[cfg(feature = "...")]` boundary. `make cross TARGET=<target-triple>` clippies against a specific cross-compilation target.

### Setup Script For The Client

`clients/openframe-client/scripts/setup_dev_init_config.sh` is a shell script used as part of the client's local development initial-configuration setup; inspect it directly in `clients/openframe-client/scripts/` before running it, since it writes local developer configuration rather than being part of the automated build.

### NATS Dependency

`openframe-agent-lib` pins `async_nats` to `0.53.1` from a fork, `https://github.com/flamingo-stack/nats.rs.git` (branch `main`), as declared in `clients/openframe-client/Cargo.toml`. This upstream dependency's own repository graph is currently stale in the organization's code index, so if you need to change NATS client behavior, check that fork directly rather than assuming crates.io `async-nats`.

## Running Against The Wider Platform

This repository is a library: it does not run as a standalone service. To see your changes exercised end to end against the full OpenFrame platform, two other repositories are relevant:

- **[OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant)** consumes this repository's Maven artifacts (for example `com.openframe.oss:openframe-api-lib`, `openframe-client-core`, `openframe-security-core`, `fleetmdm`) at a pinned version (currently `7.0.11` per the ecosystem graph, separate from this repository's current `7.3.41`). To test a library change against the tenant services, publish or locally install your module with `mvn install`, then point the tenant repository's build at your local Maven repository (its own `docs/README.md` covers that setup).
- **[OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend)** consumes `@flamingo-stack/openframe-frontend-core` (via a `pkg.pr.new` snapshot build) and `openframe_common` (cargo, `v0.0.77`). To test a frontend-core or Rust-common change there, follow that repository's own local development instructions.
- **[OpenFrame CLI](https://github.com/flamingo-stack/openframe-cli)** is the self-hosting deployment tool for the overall platform; it is a separate repository and is not part of this library's local build.

This repository's distribution management publishes Maven artifacts to GitHub Packages (`https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib`, per `pom.xml`'s `<distributionManagement>`), which is how downstream consumers normally receive new versions outside of a local `mvn install` loop.

## Debug Configuration

### Java Modules

No module-specific remote-debug wiring is declared in the reactor POM beyond standard Maven/Surefire behavior. To attach a debugger to a test run, use your IDE's "debug test" action against the module (for example `openframe-client-core` or `openframe-api-service-core`), or pass the standard Surefire debug argument line when running Maven from the command line:

```bash
mvn -pl openframe-api-service-core -Dmaven.surefire.debug test
```

This suspends the forked test JVM and waits for a debugger to attach on the default Surefire debug port. Consult your IDE's Maven run-configuration debug mode for attaching to a specific test class or method.

### Frontend (`react-embedding-example`)

Because Vite serves unbundled ES modules in development, standard browser DevTools source maps work directly against `src/` files with no extra configuration — set breakpoints in the browser's Sources panel while `npm run dev` is running. `npm run typecheck` (`tsc --noEmit`) is useful to run before debugging a runtime issue that might actually be a type error:

```bash
npm run typecheck
```

For proxy-side (Node) debugging of `proxy/server.mjs` or `proxy/agent.mjs`, attach Node's inspector to the `preview:proxy` script, for example by running `node --inspect --env-file=.env proxy/server.mjs` directly instead of through `npm run preview:proxy`, then connecting your editor's Node debugger or `chrome://inspect`.

### Rust Crates

Debug builds (without `--release`) retain full debug symbols for use with `lldb`/`gdb` or an IDE's native debugger. Since the crates' `Makefile` targets default to `--release --locked`, for interactive debugging run `cargo build` (no `--release`) or `cargo test` without the Makefile wrapper directly in `clients/openframe-client/` or `clients/openframe-common/`, then attach your debugger to the resulting binary under `target/debug/`. Remember that the `openframe-client` binary requires the `bin` feature to exist at all (`cargo build --features bin --bin openframe-client`).

## Code Review Expectations While Developing Locally

Before opening a pull request, it is worth checking the active code-review rules for the files you are touching — they reflect constraints the automated reviewer enforces (for example around annotation-processor configuration, Jackson version pinning, or Rust lint levels), and matching them locally avoids review round-trips. The [Contributing Guidelines](../contributing/guidelines.md) cover the broader process once you are ready to submit changes, and the [Architecture Overview](../architecture/README.md) and [Security Overview](../security/README.md) documents are useful background before touching security-core, access, or authorization modules. For test conventions specific to this repository, see the [Testing Overview](../testing/README.md).
