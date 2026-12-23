
# Quick Start

OpenFrame OSS Library (`openframe-oss-lib`) is the shared library foundation of the OpenFrame platform. It is not a standalone application: it publishes Maven, npm, and Cargo artifacts that other OpenFrame repositories depend on. This Quick Start gets you to a working local build of the library itself so you can develop, test, and consume those artifacts.

> **Note:** If you only want to run the full OpenFrame platform (services, UI, agents together), use the [OpenFrame CLI](https://github.com/flamingo-stack/openframe-cli) or the [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) repository instead. This repository is a dependency of those, not a replacement for them.

## What You Get From This Repository

| Ecosystem | What is published | Example artifact |
|---|---|---|
| Maven | Java libraries consumed by OpenFrame services | `com.openframe.oss:openframe-api-lib:7.3.41` |
| npm | The shared frontend design system and components | `@flamingo-stack/openframe-frontend-core@0.0.108` |
| Cargo | Rust crates for the OpenFrame agent | `openframe_agent_lib`, `openframe_common` (both `0.1.0`) |

Per the repository ecosystem graph, [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) consumes the Maven artifacts (pinned at `7.0.11`) and the `openframe_agent_lib` crate (pinned at `v0.0.5`), and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) consumes `@flamingo-stack/openframe-frontend-core`. This repository in turn pins `async_nats` `0.53.1` from the [NATS Rust Client](https://github.com/flamingo-stack/nats.rs). See [Ecosystem](../reference/architecture/ecosystem.md) for the full dependency graph.

```mermaid
flowchart LR
    Lib["OpenFrame OSS Library"] -->|"cargo 0.53.1"| Nats["NATS Rust Client"]
    Tenant["OpenFrame OSS Tenant"] -->|"maven 7.0.11"| Lib
    Frontend["OpenFrame OSS Frontend"] -->|"npm pkg.pr.new snapshot"| Lib
    Frontend -->|"cargo"| Nats
```

## TL;DR: 5-Minute Setup

The repository has three independently buildable parts: a Java/Maven multi-module build, a Rust Cargo workspace for the OpenFrame client agent, and a TypeScript/npm package for the frontend design system. Pick the part relevant to what you are changing — you do not need to build all three to work on one.

### 1. Clone the Repository

```bash
git clone https://github.com/flamingo-stack/openframe-oss-lib.git
cd openframe-oss-lib
```

### 2. Build the Java Libraries (Maven)

The root `pom.xml` is a parent POM (`com.openframe.oss:openframe-oss-lib`, `packaging: pom`) with Spring Boot `4.1.1` as its parent and Java `25` as the target language level. It declares around 40 modules, including `openframe-core`, `openframe-api-lib`, `openframe-api-service-core`, `openframe-client-core`, `openframe-security-core`, `openframe-data-mongo-sync`, and `sdk/fleetmdm`.

```bash
mvn -version
mvn clean install -DskipTests
```

This builds every module listed under `<modules>` in `pom.xml` and installs the `7.3.41`-versioned artifacts (the `${revision}` property) into your local Maven repository, where a consuming service such as OpenFrame OSS Tenant can resolve them.

To build and test a single module (faster while iterating):

```bash
mvn -pl openframe-api-lib -am clean install
```

### 3. Build the Rust Agent Crates (Cargo)

The agent code lives under `clients/`: `openframe-agent-lib` (package name in `clients/openframe-client/Cargo.toml`) and `openframe-common` (`clients/openframe-common/Cargo.toml`). The library builds by default; the `openframe-client` binary and diagnostic helpers are opt-in behind the `bin` feature (`autobins = false`).

```bash
cd clients/openframe-client
cargo build --release --locked
```

Or use the provided Makefile targets:

```bash
cd clients/openframe-client
make build        # library only
make build-bin     # also builds the openframe-client binary (--features bin)
make test          # builds, then runs tests
```

One-time setup for contributors on the Rust side — install the git hooks (`fmt` on pre-commit, `clippy` on pre-push):

```bash
make -C clients setup-hooks
```

### 4. Build the Frontend Library (npm)

The design system package `@flamingo-stack/openframe-frontend-core` lives in `openframe-frontend-core/`. Its `package.json` defines dozens of subpath exports (`./components`, `./components/chat`, `./hooks`, `./utils`, `./chat-protocol`, and more), each built by scripts such as `openframe-frontend-core/scripts/build-esm-modules.mjs` into one ES module per source file (so consumers only ship what they import).

```bash
cd openframe-frontend-core
npm install
npm run build   # if present in this package's scripts — otherwise see its own docs
```

### 5. Run the Reference Embedding Example (Optional)

`react-embedding-example/` is a small standalone React SPA that shows how to embed `@flamingo-stack/openframe-frontend-core` chat and content surfaces behind a `/content` reverse proxy, mirroring the production Spring Boot proxy setup. Its `package.json` declares dependencies on React `^19`, `@tanstack/react-query`, `zod`, and the frontend-core package (resolved locally via `.yalc`).

```bash
cd react-embedding-example
cp .env.example .env
npm install
npm run dev
```

The `setup` script (`scripts/ensure-setup.mjs`) runs automatically before `dev` and `build`. Edit `.env` to point `HUB_ORIGIN` at your running OpenFrame hub (defaults to `http://localhost:3000`); `VITE_HUB_ORIGIN` is the public origin used by the browser. Credentials for this example are not environment variables — the app's `/debug` page is where you paste a platform API key and an act-as email, stored in the browser's `localStorage`.

## Basic "Hello World" Example

Because this repository is a library collection rather than a running service, the most representative "Hello World" is building one Java module and confirming that its Maven coordinates resolve, and/or running the Rust agent's healthcheck CLI subcommand.

### Java: Verify a Module Builds and Installs

```bash
mvn -pl openframe-core,openframe-exception -am clean install -DskipTests
```

Expected output ends with Maven's reactor summary showing `BUILD SUCCESS` for each listed module, and the modules' `7.3.41` jars present under `~/.m2/repository/com/openframe/oss/`.

### Rust: Run the Agent's Doctor Command

The CLI entry points live under `clients/openframe-client/src/cli/`, including `healthcheck.rs`, `install.rs`, `permissions.rs`, `restart.rs`, and `uninstall.rs`. After building with the `bin` feature:

```bash
cd clients/openframe-client
cargo build --release --features bin --bin openframe-client
sudo ./target/release/openframe-client doctor
```

`healthcheck.rs` runs `crate::doctor::run(Mode::Doctor)`, prints the report, and exits `1` if a check failed; warnings do not change the exit code. `doctor --json` prints the same report as JSON. When every check passes, the report ends with:

```text
Next step: None, all checks passed.
```

You can also check local permission state without installing anything:

```bash
./target/release/openframe-client permissions
```

`permissions.rs` prints whether the current process has admin privileges and the status of each `Capability` (`ManageServices`, `WriteSystemDirectories`, `ReadSystemLogs`, `WriteSystemLogs`), for example:

```text
Admin privileges: false
ManageServices: false
WriteSystemDirectories: false
ReadSystemLogs: true
WriteSystemLogs: false
```

## Expected Output and Results

| Step | Command | Expected Result |
|---|---|---|
| Maven build | `mvn clean install -DskipTests` | Reactor summary lists every module in `pom.xml` as `SUCCESS`; artifacts installed under `com.openframe.oss` at version `7.3.41` in your local `~/.m2` repository |
| Cargo build | `cargo build --release --locked` (in `clients/openframe-client`) | `target/release/` contains the compiled `openframe` library (and `openframe-client` binary if `--features bin` was used) |
| Cargo tests | `make test` (in `clients/openframe-client`) | All unit and integration tests (the many `*_tests.rs` files alongside each module) pass |
| Agent doctor | `openframe-client doctor` | Lists every check with advice for what it found; exits `1` if a check failed, else `0` |
| Frontend example | `npm run dev` (in `react-embedding-example`) | Vite dev server starts; browser shows the embedded chat/content surfaces proxied through `/content` to `HUB_ORIGIN` |
| Mongo-dependent tests | `docker compose -f openframe-data-mongo-sync/src/test/docker/docker-compose.yml up` | A `mongo:7` container becomes healthy on port `27027`, used by `openframe-data-mongo-sync` integration tests |

> Some Maven modules (for example `openframe-api-service-core`, `openframe-authorization-service-core`) declare Testcontainers dependencies (`org.testcontainers:testcontainers`, `testcontainers-mongodb`) for their test scope. Running their full test suite requires a working Docker daemon.

## Choosing What to Build Next

Because this is a multi-ecosystem library, "what you build" depends on what you are integrating with:

- **Changing a Java module consumed by OpenFrame services** (API contracts, security, data access, events): work inside the relevant Maven module (for example `openframe-api-lib`, `openframe-client-core`, `openframe-security-core`) and `mvn install` it locally so [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) can pick it up via Maven's local repository or a SNAPSHOT-style flow.
- **Changing the agent** that runs on managed machines: work in `clients/openframe-client` (business logic in `src/services`, `src/listener`, `src/platform`) and `clients/openframe-common` (code shared with desktop apps: `auth`, `chat_channel`, `connect`, `notify`, `protocol`).
- **Changing the design system or chat/content components** used by OpenFrame frontends: work in `openframe-frontend-core/src`, then validate with `react-embedding-example` before publishing, since that example exists specifically to exercise the published package's components, hooks, and chat protocol end-to-end.

## Troubleshooting Quick Checks

- **Maven reactor fails early on a module you are not touching:** build only the target module and its dependencies with `mvn -pl <module> -am install`, as shown above, rather than the full reactor.
- **Cargo build fails to find `openframe-common`:** confirm you are building from within `clients/openframe-client`; its `Cargo.toml` references `openframe-common` via the relative path `../openframe-common`, so the two crates must stay side-by-side under `clients/`.
- **`cargo clippy` fails in CI but not locally:** the `Makefile` under `clients/openframe-client` runs `clippy` with `-D warnings` against both the default feature set and `--features bin,local-mode`; run `make lint` locally before pushing.
- **Frontend example cannot reach the hub:** check `HUB_ORIGIN` in your `.env` (server-side proxy target) versus `VITE_HUB_ORIGIN` (browser-visible origin) — both must point at a reachable OpenFrame hub instance for the embedded chat and content proxy to work.
- **Publish manifest check fails for the npm package:** `openframe-frontend-core/scripts/check-publish-manifest.mjs` deliberately refuses to publish if `package.json` still contains a local `file:`/`.yalc/` dependency spec or a `require` target that fails to load — this is the exact failure mode the script exists to catch before a broken package reaches consumers.

## Next Steps

- Read the [Introduction](./introduction.md) for a broader description of how this library fits into the OpenFrame platform.
- Check [Prerequisites](./prerequisites.md) for required tool versions (Java, Maven, Rust, Node.js) before a full build.
- Walk through [First Steps](./first-steps.md) for a guided tour of the module layout.
- See [Environment Setup](../development/setup/environment.md) and [Local Development](../development/setup/local-development.md) for day-to-day development workflows.
- Review [Architecture](../development/architecture/README.md) and the [Ecosystem](../reference/architecture/ecosystem.md) reference for how modules relate to each other and to downstream consumers.
- Before changing a public class, function, or exported component, check [Testing](../development/testing/README.md) and the [Contributing Guidelines](../development/contributing/guidelines.md), since a public symbol here may be in use by OpenFrame OSS Tenant or OpenFrame OSS Frontend.
- For deep dives into individual modules, see the module-level references under `docs/reference/architecture/`, for example [Api Lib Core](../reference/architecture/api-lib-core/api-lib-core.md) and [Client Core](../reference/architecture/client-core/client-core.md).
- For security practices across the library, see [Security](../development/security/README.md).

For questions, deployment help, or community discussion, use the OpenMSP Slack community rather than GitHub Issues or Discussions — this project tracks neither of the latter.
