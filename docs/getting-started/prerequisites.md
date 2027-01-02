
# Prerequisites

`openframe-oss-lib` ([flamingo-stack/openframe-oss-lib](https://github.com/flamingo-stack/openframe-oss-lib)) is a multi-language library repository: it publishes Maven libraries under `com.openframe.oss`, the npm package `@flamingo-stack/openframe-frontend-core`, and the Cargo crates `openframe_agent_lib` (built from the `clients/openframe-client` workspace member, published as the `openframe` library) and `openframe_common`. Before building, testing, or consuming any of these artifacts locally you need the toolchains below installed and configured.

This page lists what to install, what the machine needs, what accounts or access you need, which environment variables matter, and commands to confirm everything is ready before you open [Quick Start](./quick-start.md) or [First Steps](./first-steps.md).

> This repository is a set of **libraries**. It does not run as a standalone service — there is no application to "start up" here. The consumers of these artifacts are external repositories: [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) (Maven libraries), [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) (the npm package and `openframe_common` crate), and the `react-embedding-example/` package inside this repository (a reference consumer of the frontend package).

## Required Software And Versions

The repository mixes a Java/Maven multi-module build, a Rust Cargo workspace (the OpenFrame client agent and shared crate), and a TypeScript/npm frontend package with a Vite example app.

| Tool | Required Version | Why | Verify |
|---|---|---|---|
| Java (JDK) | 25 | `pom.xml` sets `<java.version>25</java.version>`; the parent POM is Spring Boot `4.1.1` which requires a modern JDK | `java -version` |
| Maven | Compatible with the `spring-boot-starter-parent:4.1.1` parent and `flatten-maven-plugin` 1.5.0 | Builds every `openframe-*` Maven module from the root `pom.xml` | `mvn -version` |
| Rust toolchain (`rustup`, `cargo`) | Edition 2021, minimum `1.77.2` (from `clients/openframe-common/Cargo.toml`'s `rust-version`) | Builds `openframe-agent-lib` (`clients/openframe-client`) and `openframe_common` (`clients/openframe-common`) | `cargo --version` and `rustc --version` |
| Node.js | Compatible with `typescript ^5`, `vite ^7.3.8`, and React 19 type packages | Builds `@flamingo-stack/openframe-frontend-core` and the `react-embedding-example` Vite app | `node --version` |
| npm | Matching your Node.js install | Package manager for `openframe-frontend-core/package.json` and `react-embedding-example/package.json` | `npm --version` |
| Docker (with Docker Compose) | Any recent engine supporting Compose v2 syntax | Runs the MongoDB test container defined in `openframe-data-mongo-sync/src/test/docker/docker-compose.yml` | `docker --version` and `docker compose version` |
| Git | Any recent version | Clone the repository; the Cargo workspace also pulls `async_nats` from a Git dependency | `git --version` |
| `make` | Any recent version (GNU Make) | Drives the Rust workflows in `clients/Makefile`, `clients/openframe-client/Makefile`, and `clients/openframe-common/Makefile` | `make --version` |

> The `pom.xml` also pins several dependency versions directly relevant to local builds: Lombok `1.18.48`, MapStruct `1.6.3`, Spring Cloud `2025.1.3`, Pinot client `1.5.1`, NATS Spring binder `0.6.2+3.5` / jnats `2.21.5`, and ArchUnit `1.5.1`. You do not install these yourself — Maven resolves them — but version mismatches in a local `~/.m2` cache can cause confusing build failures, so prefer a clean local repository if a build behaves unexpectedly.

### Rust Feature Flags To Know

The Cargo workspace member `clients/openframe-client` (crate name `openframe-agent-lib`) builds **no binaries by default** (`autobins = false`). To build the `openframe-client` binary or the diagnostic `test_*` binaries, you must opt in with the `bin` feature, as the `Makefile` targets do (`cargo build --release --locked --features bin --bin openframe-client`). A `local-mode` feature also exists for development-only behavior (no TLS certificate checks) and must never be enabled in release builds.

### Frontend Package Manager Note

`openframe-frontend-core/package.json` and `react-embedding-example/package.json` both list `@flamingo-stack/openframe-frontend-core` as a `file:.yalc/@flamingo-stack/openframe-frontend-core` dependency inside the example app. This means local frontend development expects a `yalc`-based link workflow (publishing the built package into `.yalc/` and linking it into the consuming app) rather than a plain npm registry install for that one dependency. See [Frontend Core architecture](../reference/architecture/frontend-core/frontend-core.md) and [React Embedding Example architecture](../reference/architecture/react-embedding-example/react-embedding-example.md) for how that package is structured before you attempt this.

## System Requirements

This is a library repository with no always-on runtime process, so requirements are driven by what you intend to build:

- **Disk space:** A full local build touches 40+ Maven modules, a Rust workspace with a large dependency graph (NATS client, Windows/macOS platform crates, TLS stacks), and a frontend package with a large generated icon set (`openframe-frontend-core/src/components/icons-v2-generated`). Budget several gigabytes for `~/.m2`, `target/`, and `node_modules/` combined.
- **Memory:** Maven multi-module reactor builds and a Rust release build (`cargo build --release`) are both memory- and CPU-intensive; a multi-core machine with at least 8 GB RAM is recommended for a comfortable full build.
- **Operating system:** The Rust crate `clients/openframe-client` has platform-conditional dependencies for Windows (`windows-service`, `winreg`, `winapi`), macOS (`core-foundation`, `security-framework`, `objc2*`), and Unix (`libc`, `nix`). You can develop on any of the three, but cross-platform code paths (e.g. `src/platform/os_updates/windows/*`) only compile and exercise fully on their target OS; cross-compilation is supported through `cross` (see `crossinstall`/`crossbuild` targets in `clients/openframe-client/Makefile`).
- **Network access:** Maven must reach GitHub Packages (`https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib`, the repository's `distributionManagement` target) to publish, and Cargo must reach `https://github.com/flamingo-stack/nats.rs.git` to fetch the `async_nats` Git dependency.
- **Container runtime:** Docker is required only when running the MongoDB-backed integration tests in `openframe-data-mongo-sync` (its test `docker-compose.yml` starts a `mongo:7` container on host port `27027`, mapped from the container's `27017`).

## Account And Access Requirements

- **GitHub access to `flamingo-stack/openframe-oss-lib`:** Required to clone the repository and, if you plan to publish, to push to the Maven package registry at `https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib` (the `<distributionManagement>` repository ID is `github`). Publishing requires a GitHub token with package-write scope, configured in your local Maven `settings.xml` for the `github` server ID — refer to your environment configuration for the exact token and placement, as no default credentials are defined in this repository.
- **No application login is required** to build or test this repository locally, because it does not run an end-user-facing service. Runtime credentials (tenant OAuth client secrets, agent registration keys, etc.) belong to the consuming repositories — [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) — not to this library repository.
- **Community support:** This project does not use GitHub Issues or GitHub Discussions. Questions and coordination happen on the [OpenMSP Slack community](https://www.openmsp.ai/) (invite: `https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA`).
- **CLI deployment tooling:** If your goal is to stand up the broader OpenFrame platform (rather than build this library), that is done through the separate [`openframe-cli`](https://github.com/flamingo-stack/openframe-cli) tool, documented at [its own docs/README.md](https://github.com/flamingo-stack/openframe-cli/blob/main/docs/README.md). This repository's prerequisites do not cover that tool's requirements.

## Environment Variables

Most environment variables relevant to this repository are scoped to specific builds or example apps rather than the whole repository.

### Rust Client Build

| Variable | Used By | Purpose |
|---|---|---|
| `OPENFRAME_VERSION` | `clients/openframe-client/Makefile` targets (`build`, `build-bin`, `test`, `clippy`, `crossbuild`) | Version string baked into the client build; defaults to `0.0.0-dev` if unset |
| `TARGET` | `clients/openframe-client/Makefile` (`crossbuild`, `cross` in `clients/openframe-common/Makefile`) | Cross-compilation target triple, e.g. for `cross build` |

### React Embedding Example (`react-embedding-example/.env.example`)

The example app documents its variables in `react-embedding-example/.env.example`. Copy it to `.env` and fill in values before running the example:

| Variable | Scope | Purpose |
|---|---|---|
| `HUB_ORIGIN` | Server-only (proxy) | Where the local reverse proxy forwards `/content/api/*` requests; defaults to `http://localhost:3000` |
| `ANTHROPIC_API_KEY` | Server-only (Mingo AI loop) | Model key used by the example's AI chat loop |
| `MINGO_MODEL` | Server-only | Model name override; otherwise the AI service's production default is used |
| `HUB_MCP_API_KEY` | Server-only | Hub key for MCP server calls; falls back to the browser `/debug` key if unset |
| `VITE_HUB_ORIGIN` | Client-bundled (`VITE_`-prefixed) | Public hub origin used for "open in full" links rendered in the browser |

> Per the example's own `.env.example` comments, platform API keys and "act-as" email are **not** environment variables — they are entered through the app's `/debug` page and stored in the browser's `localStorage`. Refer to your environment configuration for any values not listed here; do not invent credentials.

### Maven Publishing

Maven publishing credentials for the `github` repository ID (`https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib`) are supplied through your local Maven `settings.xml`, not through a repository-tracked environment variable. Refer to your environment configuration for the correct server credentials.

## Verification Commands

Run these after installing the tools above to confirm your machine is ready, working from the root of a clone of `https://github.com/flamingo-stack/openframe-oss-lib.git`.

### 1. Confirm Toolchain Versions

```bash
java -version
mvn -version
cargo --version
rustc --version
node --version
npm --version
docker --version
docker compose version
git --version
make --version
```

### 2. Validate The Maven Reactor Build

From the repository root (where `pom.xml` lives):

```bash
mvn -q -DskipTests validate
```

A clean exit confirms the parent POM resolves, all 40+ `<module>` entries in `pom.xml` are discoverable, and the `flatten-maven-plugin` / annotation-processor configuration (Lombok, MapStruct, `lombok-mapstruct-binding`) is wired correctly for JDK 25.

### 3. Compile The Rust Workspace Members

```bash
cd clients/openframe-client
make fmt-check
make clippy
```

```bash
cd clients/openframe-common
make fmt-check
make clippy
```

Both `Makefile`s run `cargo fmt --all -- --check` followed by `cargo clippy` with `-D warnings`, matching what CI enforces (`clippy::correctness` and `clippy::suspicious` are hard errors per the `[lints.clippy]` tables in both `Cargo.toml` files).

### 4. Install Git Hooks For The Rust Client

```bash
make -C clients setup-hooks
```

This points `core.hooksPath` at `clients/.githooks`, enabling `cargo fmt --check` on pre-commit and `cargo clippy -D warnings` on pre-push — run once after cloning.

### 5. Bring Up The MongoDB Test Dependency

```bash
docker compose -f openframe-data-mongo-sync/src/test/docker/docker-compose.yml up -d
```

Confirm the container is healthy (the compose file defines a `mongosh` ping healthcheck on port `27027`):

```bash
docker compose -f openframe-data-mongo-sync/src/test/docker/docker-compose.yml ps
```

### 6. Install Frontend Dependencies

```bash
cd react-embedding-example
npm run setup
```

`npm run setup` runs `scripts/ensure-setup.mjs`, the script referenced by both the `dev` and `build` npm scripts in `react-embedding-example/package.json`, before Vite starts.

### 7. Type-Check The Frontend Example

```bash
cd react-embedding-example
npm run typecheck
```

This runs `tsc --noEmit` and confirms the TypeScript toolchain (and the linked `@flamingo-stack/openframe-frontend-core` package) resolve correctly.

## Where To Go Next

Once every verification command above succeeds, continue to [Quick Start](./quick-start.md) for the shortest path to a working local build, or [First Steps](./first-steps.md) for a guided walkthrough. For a deeper look at how this repository's modules relate to each other and to the downstream [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) repositories, see the [ecosystem reference](../reference/architecture/ecosystem.md) and the [architecture overview](../reference/architecture/README.md). Development-environment details beyond initial setup are covered in [Environment Setup](../development/setup/environment.md) and [Local Development](../development/setup/local-development.md).
