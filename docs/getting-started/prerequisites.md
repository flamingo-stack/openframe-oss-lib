## Prerequisites

`openframe-oss-lib` ([flamingo-stack/openframe-oss-lib](https://github.com/flamingo-stack/openframe-oss-lib)) is a multi-ecosystem library repository: a Maven reactor of Spring Boot modules under `com.openframe.oss`, the npm design-system package `@flamingo-stack/openframe-frontend-core`, and two Rust crates (`openframe-agent-lib`, published as the client agent library, and `openframe-common`) under `clients/`. Which toolchains you need depends on which part of the repository you are working on.

This repository is a **library**: it is not run standalone. It is consumed by [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) (Maven artifacts and the `openframe_agent_lib` crate) and by [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) (the `@flamingo-stack/openframe-frontend-core` npm package), per the repository ecosystem graph. If your goal is to run the full OpenFrame platform rather than build this library, see the `openframe-cli` tool and the OpenFrame OSS Tenant repository instead; this page only covers what you need to build, test, and publish from `openframe-oss-lib` itself.

> **Note on scope.** Coverage of this repository's consumer graph is **partial**: an empty consumer list elsewhere in the generated ecosystem docs does not prove a symbol is unused, since one repository in the organization is not currently indexed.

### Required Software And Versions

| Tool | Version | Why You Need It | Applies To |
|---|---|---|---|
| Java (JDK) | 25 | `<java.version>25</java.version>` in the root [`pom.xml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/pom.xml); compiles every Maven module | Java/Maven modules |
| Apache Maven | Compatible with the `spring-boot-starter-parent` 4.1.1 parent POM | Builds the reactor (`pom.xml`, packaging `pom`, with ~40 modules) | Java/Maven modules |
| Node.js | Compatible with the frontend tooling below | Builds `openframe-frontend-core` and the `react-embedding-example` reference app | npm / frontend |
| npm | Matches your Node.js install | Installs and runs the `package.json` scripts in `openframe-frontend-core` and `react-embedding-example` | npm / frontend |
| TypeScript | `^5` (devDependency of `react-embedding-example`) | Type-checks the frontend example (`npm run typecheck`) | npm / frontend |
| Vite | `^7.3.8` (devDependency of `react-embedding-example`) | Dev server and build for the React embedding example | npm / frontend |
| Rust toolchain (`cargo`, `rustc`) | Edition 2021; `openframe-common` pins `rust-version = "1.77.2"` | Builds the `openframe-agent-lib` and `openframe-common` crates under `clients/` | Rust / clients |
| MongoDB | Image `mongo:7` (see [`openframe-data-mongo-sync/src/test/docker/docker-compose.yml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-data-mongo-sync/src/test/docker/docker-compose.yml)) | Integration tests for `openframe-data-mongo-sync` via Testcontainers / Docker Compose | Java/Maven (Mongo-sync tests) |
| Docker (with Docker Compose) | Any version supporting Compose v2 syntax | Runs the Mongo integration test container, and is used by Testcontainers-based modules (`openframe-api-lib`, `openframe-api-service-core`, `openframe-authorization-service-core`) | Java/Maven integration tests |
| Git | Any recent version | Clone the repository; the Rust `clients/Makefile` configures `git config core.hooksPath` for commit hooks | All |

> The root POM also manages dependency versions worth knowing when building locally: Lombok `1.18.48`, MapStruct `1.6.3`, Spring Cloud `2025.1.3`, Apache Pinot client `1.5.1`, NATS Spring Cloud Stream binder `0.6.2+3.5`, JJWT `0.11.5`, and Netflix DGS `12.1.0`. Maven resolves these automatically; you do not install them separately.

### System Requirements

- **OS:** Linux or macOS is recommended for day-to-day development (the Rust crate has Windows-specific, macOS-specific, and Unix-specific target dependencies in [`clients/openframe-client/Cargo.toml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/clients/openframe-client/Cargo.toml) and [`clients/openframe-common/Cargo.toml`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/clients/openframe-common/Cargo.toml), so Windows is a supported build target but cross-compiling from it is less common).
- **Disk space:** A full Maven reactor build (~40 modules) plus Rust crate builds plus a Node.js `node_modules` tree for the frontend library requires several gigabytes of free disk space; leave headroom for Docker images (`mongo:7`) and Cargo/Maven caches.
- **Memory:** A JVM-based multi-module Maven build benefits from at least 8 GB of RAM, particularly when annotation processors (Lombok, MapStruct) run across many modules concurrently.
- **Docker runtime:** Required only if you run the Mongo-backed integration tests or any Testcontainers-based test suite (several modules bring in `org.testcontainers:testcontainers` as a test dependency, e.g. `openframe-api-lib`, `openframe-api-service-core`, `openframe-authorization-service-core`).
- **Network access:** The Rust crate dependency `async_nats` is pulled from a Git source (`https://github.com/flamingo-stack/nats.rs.git`, pinned at `0.53.1`) rather than crates.io, so `cargo build` needs network access to GitHub during dependency resolution.

### Account / Access Requirements

- **GitHub access to `flamingo-stack/openframe-oss-lib`.** The POM's `<distributionManagement>` publishes Maven artifacts to GitHub Packages at `https://maven.pkg.github.com/flamingo-stack/openframe-oss-lib`, so publishing (not just building) requires a GitHub account with push/package-publish rights on this repository.
- **GitHub Packages authentication for consumption.** Services that *consume* the Maven artifacts (for example OpenFrame OSS Tenant) need credentials configured for the `github` repository ID in their own Maven `settings.xml`. Refer to your environment configuration for the token value; no default credentials are defined in this repository.
- **OpenMSP Slack community**, not GitHub Issues or Discussions, is where this project coordinates: [openmsp.ai](https://www.openmsp.ai/) / [Slack invite](https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA). There is no issue tracker workflow to request access to for this repository.
- **No end-user login is defined here.** This repository is a library, not a deployed application; it has no admin console or default credentials to document. Refer to your environment configuration for any secrets used when running the full OpenFrame platform.

### Environment Variables

The environment variables below are sourced directly from files in this repository. Treat anything marked server-only as a secret that must never reach a browser bundle.

**`react-embedding-example` (see [`react-embedding-example/.env.example`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/react-embedding-example/.env.example)):**

| Variable | Scope | Purpose |
|---|---|---|
| `HUB_ORIGIN` | Server-only (proxy) | Where the local proxy forwards `/content/api/*` requests; defaults to `http://localhost:3000` |
| `ANTHROPIC_API_KEY` | Server-only (proxy/agent) | The model key the embedded Mingo chat loop uses to call Anthropic |
| `MINGO_MODEL` | Server-only (proxy/agent) | Overrides the default chat model (for example `claude-opus-5-5`) |
| `HUB_MCP_API_KEY` | Server-only (proxy/agent) | The hub key used when calling the hub's MCP server; if unset, the browser's `/debug`-page key is used instead |
| `VITE_HUB_ORIGIN` | Client-bundled (`VITE_`-prefixed) | Public hub origin used for "open full content" links rendered in the browser; defaults to `http://localhost:3000` |

> Platform API keys and the act-as email used by the example are **not** environment variables — per the `.env.example` file, they are entered on the app's `/debug` page and stored in the browser's `localStorage`. Do not invent default credentials for this flow; configure them interactively as the example app expects.

**Rust client build:**

- `OPENFRAME_VERSION` — read by [`clients/openframe-client/Makefile`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/clients/openframe-client/Makefile) targets (`build`, `build-bin`, `clippy`, `test`, `crossbuild`); defaults to `0.0.0-dev` when unset.

**Spring Boot modules** read configuration through Spring's standard property-binding mechanism rather than raw shell environment variables documented at the repository root (for example `openframe.loki.enabled`, `openframe.management.idp.init.enabled`, `spring.cloud.config.server.git.basedir`). These are consumed as Spring configuration properties by the host application that imports the library modules; refer to your environment configuration (`application.yml`/`application.properties` in the consuming service) rather than exporting them as shell variables here.

### Verification Commands

Run these from the relevant subdirectory to confirm your toolchain is ready before you start developing.

**Java / Maven reactor** (from the repository root, where `pom.xml` lives):

```bash
java -version
mvn -version
mvn -q -pl openframe-exception -am compile
```

A clean compile of the `openframe-exception` module (and its dependencies via `-am`) confirms the JDK 25 toolchain, Maven, and the Spring Boot 4.1.1 parent resolve correctly without building the entire ~40-module reactor.

**Frontend library** (from `openframe-frontend-core/`):

```bash
node -v
npm -v
npm install
```

**React embedding example** (from `react-embedding-example/`, see [`package.json`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/react-embedding-example/package.json)):

```bash
cp .env.example .env
npm run setup
npm run typecheck
```

`npm run setup` runs `scripts/ensure-setup.mjs` to prepare the local `.yalc` dependency on `@flamingo-stack/openframe-frontend-core` before `dev` or `build` can succeed.

**Rust crates** (from `clients/`):

```bash
cargo --version
make -C clients setup-hooks
make -C . -f clients/openframe-client/Makefile fmt-check
```

`make -C clients setup-hooks` (see [`clients/Makefile`](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/clients/Makefile)) wires the repository's git hooks path to `clients/.githooks`, enabling `cargo fmt --check` on pre-commit and `cargo clippy -D warnings` on pre-push. Run it once after cloning.

**Docker / Mongo integration tests** (from `openframe-data-mongo-sync/`):

```bash
docker --version
docker compose -f src/test/docker/docker-compose.yml up -d
```

The compose file starts a `mongo:7` container on host port `27027` with a `mongosh` ping healthcheck; confirm it reports healthy before running the module's integration tests.

### Where to Go Next

Once your toolchain passes the checks above, the [Development](../development/README.md) section and its [Environment Setup](../development/setup/environment.md) and [Local Development](../development/setup/local-development.md) guides walk through building individual modules, wiring the frontend library into a consumer, and running the Rust agent locally. For how each published module fits together, see the [Architecture Overview](../reference/architecture/README.md) and the generated [Ecosystem](../reference/architecture/ecosystem.md) reference.
