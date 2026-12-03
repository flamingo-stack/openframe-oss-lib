## Development Environment Setup

This guide covers the local tooling, IDE configuration, and environment variables needed to build and develop against `openframe-oss-lib`, the shared Java, Rust, and frontend library foundation for the OpenFrame platform. It is a multi-module Maven repository with an npm-published frontend package and two Cargo crates, so the setup differs by module family.

> This repository publishes libraries consumed by other repositories (notably [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend)). Most day-to-day iteration here means building a module, installing it locally, and verifying it against a downstream consumer.

### What You Are Setting Up For

| Area | Toolchain | Primary Build File |
|---|---|---|
| Java libraries (`openframe-*` Maven modules) | Java 25, Maven, Spring Boot 4.1.1 parent | `pom.xml` |
| Frontend design system (`openframe-frontend-core`) | Node.js, npm, TypeScript | `openframe-frontend-core/package.json` |
| Frontend embedding example (`react-embedding-example`) | Node.js, Vite, React 19 | `react-embedding-example/package.json` |
| Rust agent libraries (`clients/openframe-client`, `clients/openframe-common`) | Rust, Cargo | `clients/openframe-client/Cargo.toml`, `clients/openframe-common/Cargo.toml` |

## Required Development Tools

### Java and Maven

- **Java 25** — the parent `pom.xml` sets `<java.version>25</java.version>` and extends `org.springframework.boot:spring-boot-starter-parent:4.1.1`. Install a JDK 25 distribution and point your shell and IDE at it.
- **Maven** — the repository is a multi-module reactor rooted at `pom.xml`, with roughly forty modules listed under `<modules>` (for example `openframe-core`, `openframe-api-lib`, `openframe-data-mongo-sync`, `openframe-security-core`, `sdk/fleetmdm`). Use the Maven wrapper or a locally installed Maven compatible with the Spring Boot 4.1 parent.
- **Lombok 1.18.48** and **MapStruct 1.6.3** — both are wired as annotation processors in the root POM's `maven-compiler-plugin` configuration (`lombok`, `mapstruct-processor`, and `lombok-mapstruct-binding`). Because JDK 23+ no longer auto-discovers annotation processors on the classpath, every processor is listed explicitly in `pluginManagement`; make sure your IDE's annotation-processing settings mirror this (see the IDE section below), or generated code and Lombok-expanded methods will not resolve.
- **Docker** (or a compatible container runtime) — `openframe-data-mongo-sync/src/test/docker/docker-compose.yml` backs integration tests that use Testcontainers (`org.testcontainers:testcontainers`, `testcontainers-mongodb`, `testcontainers-junit-jupiter` appear across several module POMs, including `openframe-api-lib` and `openframe-authorization-service-core`).

### Shared-Library Development Handshake

When you change a module in this repository and need to verify it against a downstream service, build and install it locally as a `999-SNAPSHOT` rather than cutting a release:

```bash
mvn -pl <modules> -am clean install -DskipTests
```

The downstream consumer's parent POM should declare `<openframe.libs.version>999-SNAPSHOT</openframe.libs.version>` so it picks up your local build without a published version bump. Do not release a new snapshot, rewrite the dependency coordinate, or commit a version-bump as part of this workflow — local install plus the `999-SNAPSHOT` coordinate is the intended development loop.

### Rust Toolchain

- **Rust** (edition 2021, `rust-version = "1.77.2"` for `openframe-common`) — install via your platform's standard Rust toolchain manager.
- The two Cargo crates are:
  - `clients/openframe-client` — publishes the `openframe_agent_lib` library crate (`src/lib.rs`) and an opt-in `openframe-client` binary (built only with `--features bin`, since `autobins = false`).
  - `clients/openframe-common` — code shared between the agent and desktop apps, with feature-gated modules (`shared-token`, `connect`, `notify`).
- `clients/openframe-client/Cargo.toml` pulls `async_nats` from `https://github.com/flamingo-stack/nats.rs.git` (branch `main`, version `0.53.1`, `websockets` feature) rather than crates.io — this is the upstream dependency recorded in the ecosystem graph. A `git` dependency means your toolchain needs network access to GitHub during `cargo build`, and `Cargo.lock` pins the exact revision resolved from that branch.
- `clients/rustfmt.toml` fixes the formatting edition to `2021`; run `cargo fmt` from within `clients/` so it picks this config up.
- Lints are strict: both crates declare `[lints.clippy]` with `all = "warn"` and `correctness`/`suspicious` promoted to `deny`. CI and the repository's git hooks additionally pass `-D warnings`, so any warning fails there — run `cargo clippy` locally before pushing.
- Platform-specific dependencies are conditionally compiled per target (`cfg(windows)`, `cfg(target_os = "macos")`, `cfg(unix)`) in `clients/openframe-client/Cargo.toml` — expect some code paths to only build on the OS they target.

### Node.js Toolchain

- **Node.js** with npm — needed for both `openframe-frontend-core` (the published `@flamingo-stack/openframe-frontend-core` package) and `react-embedding-example` (a reference host application).
- `openframe-frontend-core/package.json` is a library package: it ships compiled output under `dist/`, keeps source under `src/`, and defines an extensive `exports` map (`.`, `./components`, `./components/chat`, `./hooks`, `./utils`, `./nats`, `./chat-protocol`, and many more). If you add a new public entry point under `src/`, you must add a matching four-condition (`types`, `import`, `require`, `default`) entry to this `exports` map — an unexported path is unreachable to downstream consumers, and there is an active repository rule (`OPENFRAM-009-3`) enforcing this.
- `react-embedding-example/package.json` exercises the library through a local link: its dependency on `@flamingo-stack/openframe-frontend-core` resolves to `file:.yalc/@flamingo-stack/openframe-frontend-core`, i.e. a Yalc-published local copy rather than the npm registry. Install [Yalc](https://github.com/wclr/yalc) if you intend to iterate on `openframe-frontend-core` and see your changes reflected in the example app without a full npm publish.
- The example app's `npm run setup` script (invoked automatically by `npm run dev` and `npm run build`, see `react-embedding-example/package.json`) runs `node scripts/ensure-setup.mjs` before Vite starts — follow whatever it reports if your local checkout is missing a dependency step.
- TypeScript: `openframe-frontend-core/tsconfig.json` targets `ES2020`, uses `"moduleResolution": "bundler"`, and defines a `@/*` path alias to `./src/*`. A separate `tsconfig.declarations.json` is used to emit `.d.ts` files for publishing (`"emitDeclarationOnly": true`, `outDir: ./dist`), excluding stories, fixtures, and test files. `react-embedding-example/tsconfig.json` targets the same `ES2020`/bundler combination but additionally allows `.mjs` imports (`allowJs: true`, `checkJs: false`) so `src/config/content.ts` can import `proxy/content-prefix.mjs` as a single source of truth.

### Git Hooks (Frontend Package)

`openframe-frontend-core/.husky/pre-commit` and `.husky/pre-push` are scoped to that package only, even though Husky's `core.hooksPath` applies repository-wide in this polyglot monorepo:

- **pre-commit** does nothing unless something staged lives under `openframe-frontend-core`, and it skips (with a message) if `node_modules/.bin/lint-staged` is not installed there — run `npm install` inside `openframe-frontend-core` to get pre-commit checks.
- **pre-push** runs `npm run type-check` and `npm run lint` inside `openframe-frontend-core` before allowing a push, failing the push if either script fails (`--no-verify` bypasses it).

Java and Rust changes are not gated by these hooks; rely on your IDE, Maven, and `cargo clippy`/`cargo fmt` for those.

## Environment Variables for Development

### Frontend Embedding Example (`react-embedding-example`)

The example app documents its environment contract in `react-embedding-example/.env.example`. Copy it to a local `.env` and fill in values as needed — never commit real secrets.

| Variable | Scope | Purpose |
|---|---|---|
| `HUB_ORIGIN` | Server-only (proxy) | Where the dev proxy forwards `/content/api/*` to `<HUB_ORIGIN>/api/*`. Defaults to `http://localhost:3000` in the example. |
| `ANTHROPIC_API_KEY` | Server-only (Mingo's chat loop in `proxy/agent.mjs`) | The model key the AI service's chat loop calls Anthropic with. |
| `MINGO_MODEL` | Server-only | The model identifier; falls back to the AI service's production default when unset. |
| `HUB_MCP_API_KEY` | Server-only | The hub key Mingo calls the hub's MCP server with. If unset, the browser's `/debug`-supplied key is used instead. |
| `VITE_HUB_ORIGIN` | Client (bundled) | Public hub origin used for "open the full content" links rendered by the chat and content surfaces. Defaults to `http://localhost:3000`. |

The example deliberately has **no** chat-source or platform-selection variable: the chat wire resolves its source server-side, client-side link decisions fall back to comparing origins, and the chat-history namespace falls back to a library default — pointing `HUB_ORIGIN` at any platform's hub is sufficient.

> Platform API credentials (an API key plus an act-as email) are **not** environment variables for this example app. They are entered through the app's `/debug` page and stored in the browser's `localStorage`, then attached by every surface client-side. Refer to your environment configuration for how your deployment supplies these in non-local setups.

### Java Modules

Java modules read their runtime configuration from Spring properties (`application.yml`/environment variables resolved by Spring Boot), not from a single repository-wide `.env` file. Two configuration surfaces worth knowing while developing against this library:

- **Config Core** (`openframe-config-core`) activates Spring Cloud Config Server via `ConfigServerConfiguration` and reads `spring.cloud.config.server.git.basedir` to drive its startup Git-cache repair (`ConfigGitCacheRepair`). If you run a service that depends on this module locally, point that property at a writable local directory.
- **Data Loki** (`openframe-data-loki`) binds settings under the `openframe.loki` prefix (`LokiProperties`), separate from the `loki` namespace reserved for the Logback Loki push appender. Key properties include `openframe.loki.enabled`, `openframe.loki.url` (required when enabled), `openframe.loki.connect-timeout`, `openframe.loki.read-timeout`, and `openframe.loki.tool-event-read-timeout`.
- **Idp Configuration** (`openframe-idp-configuration`) is gated by `openframe.management.idp.init.enabled` and, when enabled, requires `openframe.gateway.oauth.client-id`, `openframe.gateway.oauth.client-secret`, `openframe.gateway.oauth.redirect-uri`, plus `security.oauth2.token.access.expiration-seconds` and `security.oauth2.token.refresh.expiration-seconds` for first-time client creation.
- **Delivery Configuration** (`openframe-machine-delivery`) binds under `openframe.delivery` (sweep interval/batch size, per-type retry policy, `openframe.delivery.dispatch-topic`) and additionally depends on `spring.oss-tenant.kafka.enabled` to activate its Kafka-backed `DeliverySink`.

Because these are library modules, the authoritative place for concrete default values and required keys when running a full service locally is that service's own configuration (for example, in [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant)). Refer to your environment configuration there for actual local values; do not invent credentials for these properties when writing or reviewing code in this repository.

### Rust Client

`clients/openframe-client` is feature-gated for local development: the `local-mode` Cargo feature enables `--localMode` behavior and disables TLS certificate checks for local testing. **Never enable `local-mode` in a release build.** The shell helper `clients/openframe-client/scripts/setup_dev_init_config.sh` exists specifically to prepare a local development initial configuration for the agent — consult it directly when bootstrapping a local agent run, since its exact flags and defaults live in that script rather than in environment variables documented here.

## IDE Recommendations and Setup

This repository does not prescribe a single IDE, but its toolchain choices imply what each language's tooling needs configured correctly.

### Java (IntelliJ IDEA or Eclipse/STS)

1. **Import as a Maven project** at the repository root (`pom.xml`). Let your IDE resolve the full multi-module reactor — there are roughly forty sibling modules, so initial indexing can take a few minutes.
2. **Set the project SDK to Java 25.** The root POM's `<java.version>` property drives compiler source/target; an older SDK will fail to compile modules using newer language features.
3. **Enable annotation processing** and ensure the IDE picks up the same processor set the Maven build uses: Lombok (`org.projectlombok:lombok:1.18.48`), MapStruct (`org.mapstruct:mapstruct-processor:1.6.3`), and the Lombok–MapStruct binding (`org.projectlombok:lombok-mapstruct-binding:0.2.0`). In IntelliJ IDEA, install the **Lombok plugin** and turn on annotation processing in **Settings → Build, Execution, Deployment → Compiler → Annotation Processors**; without this, Lombok-generated getters/setters/builders and MapStruct-generated mappers will show as unresolved in the editor even though Maven builds successfully.
4. **Match formatting to `.editorconfig`.** The repository-root `.editorconfig` sets `end_of_line = lf`, `insert_final_newline = true`, `trim_trailing_whitespace = true` (except in `*.md` files), `indent_style = space` with `indent_size = 4` generally, `indent_size = 2` for YAML/JSON, and tab indentation for `Makefile`. Most mainstream IDEs read `.editorconfig` natively or via a small plugin — enable that support so new files do not introduce whitespace-only diffs.

### Rust (VS Code with rust-analyzer, or any rust-analyzer-compatible IDE)

1. Open the repository at `clients/` (or point your IDE's Rust workspace root there) so `rust-analyzer` can find both `clients/openframe-client/Cargo.toml` and `clients/openframe-common/Cargo.toml`.
2. Configure your formatter to use `clients/rustfmt.toml` (edition `2021`) rather than rustfmt's defaults.
3. Enable clippy-on-save or run `cargo clippy` regularly — both crates deny `clippy::correctness` and `clippy::suspicious`, and CI additionally treats every warning as an error.
4. Because `clients/openframe-client/Cargo.toml` depends on a `git` source for `async_nats`, make sure your IDE's Cargo integration has network access (or a warmed local registry/git cache) the first time it resolves the workspace.

### TypeScript/React (VS Code or any TypeScript-aware IDE)

1. For `openframe-frontend-core`, open the folder directly so the editor's TypeScript server picks up `openframe-frontend-core/tsconfig.json` (strict mode, `@/*` path alias, `moduleResolution: "bundler"`) rather than a stale root config.
2. For `react-embedding-example`, open that folder separately — its `tsconfig.json` is intentionally distinct (it allows `.mjs` imports via `allowJs`/`checkJs: false` so `proxy/content-prefix.mjs` can be imported from `src/config/content.ts`).
3. If you use Storybook, note that `openframe-frontend-core/.storybook/main.ts` configures the `@storybook/nextjs-vite` framework and only scans `src/**/*.stories.@(js|jsx|mjs|ts|tsx)`.

## Editor Extensions and Plugins

| Tool | Extension/Plugin | Why |
|---|---|---|
| IntelliJ IDEA / Eclipse | **Lombok plugin** (IntelliJ) or Lombok's own agent integration (Eclipse/STS) | Required to resolve Lombok-generated code in the editor; the Maven build already wires Lombok as an annotation processor. |
| IntelliJ IDEA | **MapStruct Support plugin** (optional but recommended) | Surfaces MapStruct mapper warnings/navigation inline; the compiler plugin already generates mapper implementations at build time regardless. |
| Any IDE | **EditorConfig support** | Respects the root `.editorconfig` (LF line endings, 4-space indent for most files, 2-space for YAML/JSON, tabs for `Makefile`, trailing-whitespace trimming except in Markdown). |
| VS Code | **rust-analyzer** | Inline type checking, clippy integration, and go-to-definition across `clients/openframe-client` and `clients/openframe-common`. |
| VS Code | **ESLint** | `openframe-frontend-core/eslint.config.mjs` defines a type-free "fast pass" config (loaded by the editor) layered with a Next-aware preset, a custom `flamingo/no-re-export` rule, and several narrowly-scoped rule exceptions documented inline in that file (for example, deliberately disabled `react-hooks/exhaustive-deps` on three named files). Point the ESLint extension at this config rather than a generic default. |
| VS Code | **Prettier** | `openframe-frontend-core/prettier.config.mjs` re-exports the shared preset from `eslint-config/prettier.js`, reproducing the project's prior Biome formatting byte-for-byte. |
| VS Code | **Tailwind CSS IntelliSense** | `openframe-frontend-core` and `react-embedding-example` both depend on `tailwindcss` (`^3.4`) and `autoprefixer`/`postcss`; class-name IntelliSense is useful across both. |

> A note on the ESLint config: `openframe-frontend-core/eslint.config.mjs` is deliberately split into a fast, type-free pass (what the editor loads) and a separate type-aware layer, because running the full type-aware ruleset with `--fix` on this library has been observed to exceed an 8 GB heap. Keep your editor's ESLint integration pointed at the fast pass for day-to-day editing, and run the type-aware pass as a separate, less frequent step (for example before pushing).

## Verifying Your Setup

A reasonable end-to-end check after installing the tools above:

```bash
# Java: build the full reactor without running tests
mvn clean install -DskipTests

# Rust: check both crates compile and lints pass
cd clients
cargo clippy
cargo fmt --check

# Frontend library: type-check and lint
cd openframe-frontend-core
npm install
npm run type-check
npm run lint

# Frontend example app: install, set up, and type-check
cd react-embedding-example
npm install
npm run typecheck
```

If any of these fail with a toolchain-version mismatch, re-check the Java 25 / Node.js / Rust edition requirements above before investigating further.

For local service-level testing with a running stack, the integration-test Docker Compose file at `openframe-data-mongo-sync/src/test/docker/docker-compose.yml` is a useful reference for the kind of backing services (MongoDB) the Java modules expect during Testcontainers-driven tests. For how this repository's modules fit into the running OpenFrame platform and how its artifacts are consumed downstream, see the [architecture overview](../../reference/architecture/README.md) and the generated [ecosystem reference](../../reference/architecture/ecosystem.md). Continued local-development workflow — including day-to-day iteration loops — is covered in [Local Development](./local-development.md).
