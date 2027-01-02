
# Development Environment Setup

OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is a polyglot library repository: Maven modules in Java, the `@flamingo-stack/openframe-frontend-core` npm package in TypeScript/TSX, and Rust crates (`openframe_agent_lib`, `openframe_common`) for the agent client. This guide sets up a workstation to build and test across all three toolchains, plus the `react-embedding-example` reference app.

> This document covers local tooling only. For how to run the modules together, see [Local Development](./local-development.md). For the repository's module layout and how pieces fit together, see [Reference Architecture](../../reference/architecture/README.md).

## Prerequisites Recap

Before following this guide, make sure you have read [Prerequisites](../../getting-started/prerequisites.md) and [Quick Start](../../getting-started/quick-start.md). This document assumes you can already clone the repository:

```bash
git clone https://github.com/flamingo-stack/openframe-oss-lib.git
cd openframe-oss-lib
```

## Required Development Tools

The repository's `pom.xml` and `Cargo.toml` manifests pin exact toolchain expectations. Install the following before opening the project in an IDE.

### Java and Maven

The root `pom.xml` declares:

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>4.1.1</version>
</parent>
<properties>
    <revision>7.3.41</revision>
    <java.version>25</java.version>
    <lombok.version>1.18.48</lombok.version>
    <mapstruct.version>1.6.3</mapstruct.version>
</properties>
```

| Tool | Version | Why |
|---|---|---|
| JDK | 25 | `java.version` in `pom.xml`; Spring Boot 4.1.1 parent POM |
| Maven | 3.9+ (wrapper-compatible) | Builds the 40+ modules declared under `<modules>` in `pom.xml` |
| Lombok | 1.18.48 | Annotation processing is wired explicitly in `maven-compiler-plugin` configuration |
| MapStruct | 1.6.3 | Mapper generation, also wired as an explicit annotation processor path |

A repository comment in `pom.xml` explains why annotation processors are listed explicitly rather than auto-discovered:

```xml
<!-- JDK 23+ no longer discovers annotation processors on the classpath; each must be listed -->
```

This means your IDE's annotation-processing configuration must mirror the `annotationProcessorPaths` block (Lombok, `mapstruct-processor`, and `lombok-mapstruct-binding`) or generated mapper code and Lombok-generated accessors will not appear.

Because the POM uses `flatten-maven-plugin` with `resolveCiFriendliesOnly` and a `${revision}` property (`7.3.41`), always build from the repository root so the reactor resolves module versions correctly; building a single module in isolation without first installing the parent POM will fail to resolve `${revision}`.

### Rust Toolchain

Two Rust manifests govern the agent and shared client code:

- `clients/openframe-client/Cargo.toml` — the `openframe-agent-lib` crate (edition 2021), with the `openframe-client` binary and several diagnostic binaries gated behind the `bin` feature flag.
- `clients/openframe-common/Cargo.toml` — the `openframe-common` crate (edition 2021, `rust-version = "1.77.2"`), with optional feature groups `shared-token`, `connect`, and `notify`.

Install a stable Rust toolchain at or above `1.77.2` (the `rust-version` floor declared in `openframe-common/Cargo.toml`). The agent crate pulls in a patched `async_nats` client from a Git dependency:

```toml
async-nats = { git = "https://github.com/flamingo-stack/nats.rs.git", branch = "main", version = "0.53.1", ... }
```

so your Rust toolchain must be able to fetch Git dependencies (a working `git` CLI and SSH/HTTPS access to GitHub).

Formatting uses `clients/rustfmt.toml`, which pins `edition = "2021"`. Run `rustfmt` from within `clients/` so it picks up this file.

Lint policy is declared per-crate in `[lints.clippy]`:

```toml
[lints.clippy]
all = { level = "warn", priority = -1 }
correctness = "deny"
suspicious = "deny"
```

The Cargo.toml comment spells out the expectation: `"strict but sane": clippy::all warns; correctness & suspicious are hard errors`, and CI additionally passes `-D warnings`, so any warning fails there. Run `cargo clippy` locally before pushing.

Platform-conditional dependencies exist for Windows (`winreg`, `winapi`, `windows-service`, `windows`), macOS (`core-foundation`, `security-framework`, `objc2*`), and Unix (`libc`, `nix`). Building the full feature set (for example `--features bin`) on a given OS only exercises that OS's `[target.'cfg(...)'.dependencies]` block — expect some binaries to be relevant only on specific platforms.

### Node.js and npm

The frontend packages are plain npm projects, not Yarn or pnpm workspaces judging by the committed manifests:

- `openframe-frontend-core/package.json` — the published `@flamingo-stack/openframe-frontend-core` library (version `0.0.108`), a `type: "module"` package with many subpath exports (`./components`, `./hooks`, `./chat-protocol`, `./nats`, `./utils/*`, `./styles`, and more — see the `exports` map in `openframe-frontend-core/package.json`).
- `react-embedding-example/package.json` — a private reference app (`react-embedding-example`) that consumes the library via a local Yalc link: `"@flamingo-stack/openframe-frontend-core": "file:.yalc/@flamingo-stack/openframe-frontend-core"`.

Install a current Node LTS capable of running Vite 7 and TypeScript 5 (both declared in `react-embedding-example/package.json` devDependencies: `"vite": "^7.3.8"`, `"typescript": "^5"`). `openframe-frontend-core`'s `package.json` also ships a `next-styles` CLI bin (`"next-styles": "./dist/build/next-styles.cjs"`), so Node must be able to execute package-provided binaries.

`react-embedding-example` depends on the library through Yalc rather than a registry version, so local frontend work on `openframe-frontend-core` normally means building it and then `yalc push`-ing (or an equivalent link step) into `react-embedding-example` — see [Local Development](./local-development.md) for the day-to-day workflow; this document only covers the tool installation.

### Other CLI Tools

| Tool | Used for |
|---|---|
| Docker / Docker Compose | `openframe-data-mongo-sync/src/test/docker/docker-compose.yml` spins up test infrastructure for that module's test suite |
| Git | Required by Cargo to fetch the `async-nats` Git dependency, and by `flatten-maven-plugin`'s SCM metadata in `pom.xml` |
| `mkcert` | `clients/openframe-client/src/installation_initial_config_service.rs` shells out to `mkcert -CAROOT` to resolve a local CA certificate path when building agent installs in local mode |

## Project Structure at a Glance

```mermaid
flowchart TD
    Root["pom.xml (parent, revision 7.3.41)"] --> JavaModules["40+ Maven modules (openframe-core, openframe-api-lib, ...)"]
    Root --> Sdk["sdk/fleetmdm"]
    FrontendCore["openframe-frontend-core (npm)"] --> EmbedExample["react-embedding-example (npm, Yalc link)"]
    ClientsDir["clients/"] --> AgentCrate["openframe-client (Cargo: openframe-agent-lib)"]
    ClientsDir --> CommonCrate["openframe-common (Cargo)"]
    AgentCrate --> CommonCrate
```

## IDE Recommendations and Setup

The repository does not commit IDE-specific project files for the Java modules, so any Maven-aware IDE (IntelliJ IDEA, Eclipse, VS Code with a Java extension pack) works as long as it can:

1. Import the reactor POM (`pom.xml`) and resolve all `<module>` entries.
2. Configure the exact annotation-processor chain (Lombok → MapStruct → `lombok-mapstruct-binding`) rather than relying on classpath auto-discovery, per the JDK 23+ comment in `pom.xml`.
3. Target Java 25 as the project SDK.

For the frontend package, `openframe-frontend-core/tsconfig.json` sets `"moduleResolution": "bundler"`, `"jsx": "react-jsx"`, and a path alias `"@/*": ["./src/*"]`. Any TypeScript-aware editor (VS Code, WebStorm) will pick this up automatically once `node_modules` is installed. A second config, `openframe-frontend-core/tsconfig.declarations.json`, extends the base config to emit `.d.ts` declaration output only (`"emitDeclarationOnly": true`) and excludes stories, fixtures, and tests — point your editor at the base `tsconfig.json` for day-to-day editing, not the declarations variant.

`react-embedding-example/tsconfig.json` is a Vite-flavored config (`"moduleResolution": "bundler"`, `"noEmit": true`, `allowJs` enabled specifically so `src/config/content.ts` can import a plain `.mjs` proxy module).

### Editor Baseline: `.editorconfig`

The repository root ships an `.editorconfig` that every editor with EditorConfig support (native in VS Code, IntelliJ, and most modern editors) will honor automatically:

```ini
root = true

[*]
charset = utf-8
end_of_line = lf
insert_final_newline = true
trim_trailing_whitespace = true
indent_style = space
indent_size = 4

[*.{yml,yaml,json}]
indent_size = 2

[*.md]
trim_trailing_whitespace = false

[Makefile]
indent_style = tab
```

Its header comment is explicit about intent: it keeps EOF newlines and line endings from drifting so behavioral diffs stop carrying whitespace-only hunks, and it does not rewrite existing files — it only stops new drift. Install the EditorConfig plugin if your editor does not support it natively (most current IDEs do out of the box).

### Recommended Editor Extensions

Based on the tooling actually configured in the repository:

- **EditorConfig support** — to honor `.editorconfig` (often built in).
- **Lombok plugin** — required in IntelliJ/Eclipse to resolve Lombok-generated getters/setters/builders used throughout the Java modules (version `1.18.48`, see `pom.xml`).
- **MapStruct support** — useful for navigating generated mapper implementations (version `1.6.3`).
- **rust-analyzer** — for the Rust crates under `clients/`; it will pick up `clients/rustfmt.toml` automatically for format-on-save.
- **ESLint/oxlint integration** — `openframe-frontend-core/oxlint.config.ts` defines the project's lint configuration using `oxlint`, not ESLint. Its header comment explains the design: *"The one lint config: the editor, `npm run lint` and the review read it, the rules that need types included."* Configure your editor's oxlint integration (if available) to point at this file so inline diagnostics match CI.
- **Prettier** — `openframe-frontend-core/prettier.config.mjs` re-exports a shared preset from `openframe-frontend-core/prettier-config/index.js`. That preset's comment notes it is tuned to "reproduce the existing `biome.json` formatter byte-for-byte," including a Tailwind-class-sorting plugin (`prettier-plugin-tailwindcss`) applied to the `cn`, `cva`, `clsx`, and `twMerge` helper calls and to a long list of `className`-like JSX props (see `tailwindAttributes` in `openframe-frontend-core/prettier-config/index.js`).
- **Storybook** — `openframe-frontend-core/.storybook/main.ts` configures `@storybook/nextjs-vite` against `../src/**/*.stories.@(js|jsx|mjs|ts|tsx)`, useful if you work on UI components in isolation.

### Git Hooks Are Part of the Editor Workflow

`openframe-frontend-core/.husky/pre-commit` and `openframe-frontend-core/.husky/pre-push` wire linting and type-checking into git itself, which affects what you need installed locally even before you touch an IDE:

- `pre-commit` runs `node_modules/.bin/lint-staged` but **only when something under `openframe-frontend-core` is staged**, and it no-ops gracefully (with a printed reminder to run `npm install`) if that package's `node_modules` is missing. The hook comment is explicit about why this matters: *"the git root is a POLYGLOT monorepo (Java, Rust, Node) and husky sets `core.hooksPath` repo-wide,"* so the hook fires on every commit, including ones that touch no JavaScript/TypeScript at all.
- `pre-push` runs `npm run type-check` and `npm run lint` inside `openframe-frontend-core`, again skipped entirely if `node_modules` was never installed there.

Practical implication for environment setup: run `npm install` inside `openframe-frontend-core` even if your current task is Java- or Rust-only, otherwise these hooks silently skip checks rather than blocking you — which is safe, but means you lose the early feedback they provide.

## Environment Variables for Development

### `react-embedding-example` — `.env.example`

The reference embedding app documents every environment variable it reads in `react-embedding-example/.env.example`. Copy it to a local `.env` before running the app:

```bash
cd react-embedding-example
cp .env.example .env
```

| Variable | Scope | Purpose |
|---|---|---|
| `HUB_ORIGIN` | Server-only (proxy) | Where `/content/api/*` is forwarded, rewritten to `${HUB_ORIGIN}/api/*`. Defaults to `http://localhost:3000` in the example file. |
| `ANTHROPIC_API_KEY` | Server-only | The model key used by Mingo's chat loop (`proxy/agent.mjs`). |
| `MINGO_MODEL` | Server-only | Overrides the default model; unset falls back to the AI service's production default (`claude-opus-5-5` shown as an example in the file). |
| `HUB_MCP_API_KEY` | Server-only | The hub key Mingo calls the hub's MCP server with. Unset falls back to the browser's `/debug`-page key. |
| `VITE_HUB_ORIGIN` | Client (bundled) | Public hub origin used for "open full content in a new tab" links rendered by chat/content surfaces. |

The `.env.example` file itself notes an important design decision: platform credentials are **not** environment variables. Instead, you open the app's `/debug` page and paste a platform API key (from the hub's `/admin/api-keys`) plus an act-as email; both are stored in the browser's `localStorage` and attached client-side by every surface.

It also explains why there is no chat-source or platform-selection variable: *"the client is platform-agnostic — the chat wire resolves source server-side (the hub's `currentPlatform()`)... Point `HUB_ORIGIN` at any platform's hub and it just works."*

> Refer to your environment configuration for the actual secret values (`ANTHROPIC_API_KEY`, `HUB_MCP_API_KEY`, platform API keys) — none are committed to the repository, and no defaults beyond `HUB_ORIGIN`/`VITE_HUB_ORIGIN` are provided.

### Build-Time / Property-Driven Configuration (Java Modules)

Several Maven modules read Spring-style configuration properties rather than OS environment variables directly (Spring resolves these from whichever property source — environment variables, `application.yml`, etc. — the hosting service configures). These are documented here because they directly affect local developer experience when running or testing those modules:

| Property | Module | Effect |
|---|---|---|
| `spring.cloud.config.server.git.basedir` | `openframe-config-core` | Enables `ConfigGitCacheRepair`, which cleans a stale/dirty Git-backed config cache at startup. |
| `openframe.events.enabled` | `openframe-event-jobs` | Gates the entire Event Jobs auto-configuration (`EventJobsAutoConfiguration`). |
| `spring.data.mongodb.enabled` | `openframe-event-jobs`, `openframe-data-mongo-sync` | Narrower condition required (in addition to the module's own flag) for Mongo-backed backfill beans and Mongo infra to activate. |
| `openframe.tenant-isolation.enabled` | `openframe-data-mongo-sync` | Selects standard repositories (`MongoSyncConfig`) vs. tenant-aware repositories with a tenant-aware primary `MongoTemplate` (`TenantAwareSyncConfig`). |
| `openframe.management.idp.init.enabled` | `openframe-idp-configuration` | Opt-in flag for `IdpConfigurationScheduler` to create/reconcile the gateway's default OAuth client. |
| `openframe.gateway.oauth.client-id` / `client-secret` / `redirect-uri` | `openframe-idp-configuration` | Gateway OAuth client identity used during provisioning. |
| `security.oauth2.token.access.expiration-seconds` / `...refresh.expiration-seconds` | `openframe-idp-configuration` | Token lifetimes applied to the created client. |
| `oauth.client.default.id` / `oauth.client.default.secret` | `openframe-api-service-core` (`DataInitializer`) | Synchronizes (creates or rotates) the API service's default OAuth client at startup. |
| `kafka.stream.enabled` | `openframe-stream-service-core` | Defaults to enabled; set to `false` to disable the Kafka Streams runtime (`KafkaStreamsConfig`). |
| `openframe.stream.kafka-streams.bootstrap-servers` / `spring.oss-tenant.kafka.bootstrap-servers` / `spring.saas.kafka.bootstrap-servers` | `openframe-stream-service-core` | Fallback chain for selecting which Kafka cluster the Streams topology targets. |
| `openframe.cluster-id` | `openframe-stream-service-core` | Suffixes the Kafka Streams `application.id` so separate cluster deployments do not collide. |
| `openframe.rmm.execution.script-error-status.enabled` | `openframe-stream-service-core` | Selects between the new script-error-status classifier and the legacy `ExecutionOutcomeClassifier` behavior. |

> Refer to your environment configuration for concrete values of these properties; none carry default secrets in this repository, and this table only documents what each flag controls, not what value to set for your own deployment.

### Rust Build-Time Flags

The Rust agent crate (`clients/openframe-client/Cargo.toml`) exposes Cargo features rather than environment variables for local builds:

```toml
[features]
default = []
bin = []
local-mode = []
openframe-chat-version = []
meshcentral-agent-version = []
fleetmdm-agent-version = []
osquery-version = []
all-tool-versions = ["openframe-chat-version", "meshcentral-agent-version", "fleetmdm-agent-version", "osquery-version"]
```

The crate's `Cargo.toml` comment is explicit that `local-mode` is development-only: *"Dev only: --localMode and TLS without certificate checks. Never enable in release builds."* Build the default (library-only) target unless you specifically need the `openframe-client` binary or its diagnostic helpers, in which case add `--features bin`.

## Build and Verify Locally

Once tools are installed, a minimal sanity check per toolchain:

```bash
# Java — build the full reactor from the repository root
mvn -q -DskipTests install

# Rust — format, lint, and build the default (library) target
cd clients
cargo fmt
cargo clippy
cargo build

# Node — install and type-check the frontend library
cd openframe-frontend-core
npm install
npm run lint

# Node — install and run the embedding example
cd ../react-embedding-example
npm run setup
npm run typecheck
```

`react-embedding-example/package.json` wires `npm run setup` into both `dev` and `build` scripts (`"dev": "npm run setup && vite --force"`, `"build": "npm run setup && vite build"`), running `scripts/ensure-setup.mjs` first — this is the script responsible for preparing the local environment (such as the Yalc link) before Vite starts.

For day-to-day workflows — running services together, iterating on a module, and wiring the frontend package into a consuming app — continue with [Local Development](./local-development.md). For the platform's broader module map, see [Reference Architecture](../../reference/architecture/README.md) and its [ecosystem overview](../../reference/architecture/ecosystem.md).
