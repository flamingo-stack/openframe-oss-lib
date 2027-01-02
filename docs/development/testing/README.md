*[cn]: n/a
# Testing

OpenFrame OSS Library is a multi-language monorepo — Java/Spring Boot modules under Maven, the `@flamingo-stack/openframe-frontend-core` npm package, and the Rust `openframe-agent-lib` / `openframe-common` crates that make up the OpenFrame client agent. Each ecosystem has its own test runner, its own layout convention, and its own CI job, but all three are gated by the same principle: `build.yml` builds AND tests each changed component, and a change that is untested is a change that has not been verified before it is published to the downstream consumers listed in [the architecture reference](../../reference/architecture/ecosystem.md).

This guide covers how tests are organized, how to run them locally, how to write new ones, and what level of coverage is expected, for each of the three ecosystems.

> This repository is a library, not a deployed application. There is no local-development server to point tests at: you build and test each module directly with its own toolchain (Maven, npm, Cargo). For environment setup, see [`../setup/environment.md`](../setup/environment.md) and [`../setup/local-development.md`](../setup/local-development.md).

## Test Structure and Organization

### Java/Maven Modules

The repository is a single Maven reactor (`pom.xml`) with dozens of modules, each owning its own `src/test/java` tree, for example `openframe-access`, `openframe-agent-key`, `openframe-api-lib`, `openframe-api-service-core`, `openframe-data-mongo-sync`, `openframe-security-core`, and so on — see the full `<modules>` list in `pom.xml`. Tests live beside the production code they exercise, inside each module, following the standard Maven convention (`src/test/java` mirroring `src/main/java`).

The parent POM configures `maven-surefire-plugin` to discover tests by naming convention:

```xml
<includes>
    <include>**/Test*.java</include>
    <include>**/*Test.java</include>
    <include>**/*Tests.java</include>
    <include>**/*TestCase.java</include>
    <include>**/*IT.java</include>
</includes>
```

This means any class named `Test*`, `*Test`, `*Tests`, `*TestCase`, or `*IT` anywhere in a module's test tree is picked up automatically — there is no need to register new test classes anywhere else.

Key test-oriented dependencies declared in `dependencyManagement`:

- `org.springframework.boot:spring-boot-starter-test` — the standard Spring Boot test stack (JUnit 5, Mockito, AssertJ), added as a `test`-scope dependency in most modules (see `openframe-access/pom.xml`, `openframe-agent-key/pom.xml`, `openframe-api-lib/pom.xml`, `openframe-audit-reactive/pom.xml`).
- `com.tngtech.archunit:archunit-junit5` (version `${archunit.version}`, pinned to `1.5.1`) — used for architecture rules such as `AccessArchitectureRules`, which each service's own test suite runs to enforce module boundaries.
- `org.testcontainers:testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-mongodb` — declared as `test`-scope dependencies in `openframe-api-lib/pom.xml` and `openframe-api-service-core/pom.xml` for integration tests that need a real MongoDB instance instead of a mock.
- Test-jar dependencies: `openframe-audit` and `openframe-security-core` each publish a `test-jar` classifier (see the `<type>test-jar</type>` entries in the parent `pom.xml`) so that downstream modules can reuse their test fixtures and helpers instead of duplicating them.

`openframe-data-mongo-sync` additionally ships a Docker Compose file for its integration tests at `openframe-data-mongo-sync/src/test/docker/docker-compose.yml`, used to stand up a local MongoDB for that module's test suite.

### npm / Frontend Core

`openframe-frontend-core` uses **Vitest** with **jsdom**, configured in `openframe-frontend-core/vitest.config.ts`:

```typescript
export default defineConfig({
  test: {
    globals: true,
    environment: 'jsdom',
    setupFiles: ['./vitest.setup.ts'],
    testTimeout: 60_000,
    hookTimeout: 60_000,
    exclude: ['**/node_modules/**', '**/dist/**', '**/.yalc/**'],
    coverage: {
      provider: 'v8',
      reporter: ['text', 'json', 'html'],
      exclude: ['node_modules/', 'dist/', '**/*.test.ts', '**/*.test.tsx', 'vitest.setup.ts'],
    },
  },
  resolve: {
    alias: { '@': path.resolve(__dirname, './src') },
  },
});
```

Tests live under `openframe-frontend-core/src/__tests__/` as `*.test.ts` / `*.test.tsx` files, colocated by feature area — for example `auto-refresh-control.test.tsx`, `benefit-card-border.test.ts`, `board-aim.test.ts`, `board-column-count.test.tsx`, and `board-lane-end-inset.test.tsx`. Tests use `@testing-library/react` (`render`, `screen`, `fireEvent`, `within`, `act`) for component behavior, plus plain Vitest assertions (`describe`, `it`, `expect`, `vi`) for pure logic such as `aimFromTarget`/`aimToChange` in the board drag-and-drop module.

The `exclude` list in `vitest.config.ts` deliberately skips `.yalc/**`: when a downstream consumer's worktree is bind-mounted in during development, a compiled-but-not-test-runnable snapshot of the source tree can appear there, and Vitest's setup-file resolution breaks if that snapshot is scanned.

`testTimeout`/`hookTimeout` are both set to 60 seconds rather than Vitest's defaults (5 s/10 s), specifically because the default limits were observed to fail otherwise-correct tests on a busy machine — the comment in the config calls this out directly.

The `react-embedding-example` sub-project (a reference example embedding `@flamingo-stack/openframe-frontend-core` in a standalone React SPA) defines a `typecheck` script (`tsc --noEmit`) in its `package.json`, but no dedicated test script of its own — it is a consumer/demo app, not a library module with its own test suite.

### Rust / Cargo Crates

The Rust code lives under `clients/`:

- `clients/openframe-common` — the `openframe-common` crate, code shared by the agent and desktop apps (`clients/openframe-common/Cargo.toml`).
- `clients/openframe-client` — the `openframe-agent-lib` crate (package name `openframe-agent-lib`, library name `openframe`), the OpenFrame system-management and monitoring agent (`clients/openframe-client/Cargo.toml`).

Rust test files follow a `_tests.rs` suffix convention and sit beside the module they test, for example:
- `clients/openframe-client/src/cli/auth_tests.rs`
- `clients/openframe-client/src/cli_tests.rs`
- `clients/openframe-client/src/clients/registration_client_tests.rs`
- `clients/openframe-client/src/clients/remote_access_client_tests.rs`
- `clients/openframe-client/src/doctor/certificate_tests.rs`
- `clients/openframe-client/src/executor/unix/process_tests.rs`, `process_tree.rs`
- `clients/openframe-client/src/listener/command/integration_tests.rs`, `handlers_tests.rs`, `os_update_install_tests.rs`
- `clients/openframe-client/src/platform/os_updates/windows/*_tests.rs` — an extensive set of platform-specific Windows Update integration tests (`cim_tests.rs`, `gate_tests.rs`, `group_policy_tests.rs`, `history_walk_tests.rs`, `machine_tests.rs`, `model_tests.rs`, `pause_tests.rs`, `read_tests.rs`, `session_tests.rs`, `wua_tests.rs`)
- `clients/openframe-client/src/services/*_tests.rs` — service-layer tests such as `agent_registration_service_tests.rs`, `execution_service_tests.rs`, `nats_connection_manager_tests.rs`, `github_download_service_tests.rs` (and its `_retry_tests.rs` / `_zip_tests.rs` variants)

A few standalone diagnostic binaries under `clients/openframe-client/src/bin/` (`test_admin_caching.rs`, `test_applescript.rs`, `test_ensure_admin.rs`, `test_root_execution.rs`, `test_run_as_admin.rs`) are manual/interactive privilege-escalation probes rather than part of the automated `cargo test` suite; they are gated behind the crate's `bin` feature and require `required-features = ["bin"]` to build (see the `[[bin]]` sections in `clients/openframe-client/Cargo.toml`).

`clients/openframe-client/src/test_support` (referenced from `auth_tests.rs` and `certificate_tests.rs` as `crate::test_support::directories` and `crate::test_support::SERVER_CERTIFICATE`) holds shared fixtures: temp-directory helpers and a test TLS certificate.

The agent crate depends on `async_nats` via a git dependency on the [NATS Rust Client](https://github.com/flamingo-stack/nats.rs) fork, pinned to `0.53.1` in `clients/openframe-client/Cargo.toml` — this is the one upstream dependency recorded in the ecosystem graph.

## Running Tests

### Java/Maven

Run the full reactor's tests from the repository root:

```bash
mvn test
```

Run tests for a single module (faster feedback while iterating on one library):

```bash
mvn test -pl openframe-api-lib
mvn test -pl openframe-security-core
```

Run a single test class:

```bash
mvn test -pl openframe-api-service-core -Dtest=SomeServiceTest
```

CI runs this through `.github/workflows/build.yml`'s `build-java` job, which executes:

```bash
mvn clean verify -s .mvn/settings.xml --threads 2C --batch-mode --no-transfer-progress -Dmaven.source.skip=true
```

(`verify` for merge-queue runs, `deploy` for pull request runs that also publish a snapshot — both phases run the full test lifecycle first). The job only runs when the `changes` job detects a path matching the `java` filter in `.github/workflows/changes.yaml`, which covers `pom.xml`, every `openframe-*` module directory, `sdk/**`, and `.mvn/**`.

Integration tests that need MongoDB (in `openframe-data-mongo-sync`) use the Docker Compose file at `openframe-data-mongo-sync/src/test/docker/docker-compose.yml`; Testcontainers-based tests in `openframe-api-lib` and `openframe-api-service-core` start their own containers automatically via the `testcontainers` / `testcontainers-mongodb` dependencies, so no manual container setup is normally required before running `mvn test`.

### npm / Frontend Core

From `openframe-frontend-core/`:

```bash
npm ci
```

A dedicated `test` script is not shown in the inlined `package.json` excerpt, but Vitest is the configured runner (`vitest.config.ts`), so tests run with the standard Vitest CLI, for example:

```bash
npx vitest run
npx vitest run --coverage
```

CI builds this component through the `build-node` job in `.github/workflows/build.yml`. That job installs with `npm ci`, optionally runs `npm run type-check` (gated behind the `FLAMINGO_LEGACY_CHECKS` repository variable — the note in the workflow states this check is normally covered by the separate Flamingo Code Review pipeline instead), then `npm run build`. A companion `build-storybook` job builds Storybook as an additional check, on the reasoning that stories sit outside the package's `tsconfig` and therefore outside type-check/lint coverage — only a Storybook build catches a story that imports a removed export. Both jobs are gated on the `openframe-frontend-core` path filter in `.github/workflows/changes.yaml`.

### Rust / Cargo

From the relevant crate directory:

```bash
cd clients/openframe-client
make test
```

```bash
cd clients/openframe-common
make test
```

CI runs these through the `build-rust` and `build-rust-common` jobs in `.github/workflows/build.yml`. Both jobs run on `macos-latest` and `windows-latest` (the agent is a cross-platform desktop tool, not a server component, so it is not tested on Linux in CI). The `build-rust` job additionally:

1. Lints with `make -C clients/openframe-client lint` (`cargo fmt --check` + `cargo clippy -D warnings`).
2. Builds the binary with `make -C clients/openframe-client build-bin`.
3. Installs a pinned `nats-server` release (checked against a SHA256 checksum) and puts it on `$PATH`, because the NATS-dependent tests need a real broker.
4. Runs `make -C clients/openframe-client test` with `REQUIRE_NATS_SERVER: "1"` set, so tests that depend on a live NATS server are not silently skipped.

The `build-rust-common` job additionally runs `cargo-hack` (`make -C clients/openframe-common hack`) to check every feature-flag combination compiles, and cross-compiles/lints for `x86_64-apple-darwin` and `aarch64-pc-windows-msvc` targets, reflecting that `openframe-common` is shared code built for multiple platforms and feature combinations (`shared-token`, `connect`, `notify`) rather than a single binary.

Both Rust jobs are gated on the `rust` filter in `.github/workflows/changes.yaml`, which watches `clients/**`, `.github/steps/rust-setup/**`, and `.github/workflows/build.yml` itself.

> Lint failures are treated as hard errors in this crate's own `Cargo.toml`: `[lints.clippy]` sets `correctness = "deny"` and `suspicious = "deny"` (with `all` at `warn`), and CI additionally passes `-D warnings`, so any clippy warning fails the Rust build jobs — this applies to both `clients/openframe-client/Cargo.toml` and `clients/openframe-common/Cargo.toml`.

## Writing New Tests

### Java

- Name the class so Surefire picks it up automatically: `*Test.java`, `*Tests.java`, `*TestCase.java`, `Test*.java`, or `*IT.java` for integration-style tests (the `IT` suffix is the repository's convention for tests that need real infrastructure, as distinct from a fast unit `*Test`).
- Put the test in the same module as the code under test, under `src/test/java`, mirroring the package of the class being tested.
- Reach for `spring-boot-starter-test` for standard unit and slice tests (already a `test`-scope dependency in most modules' `pom.xml`).
- For a module that enforces package boundaries (for example `openframe-access`, which "resolves a person's or an API key's stored role and customers into the RBAC access of a request"), add or extend an ArchUnit rule class using `archunit-junit5`, following the existing `AccessArchitectureRules` pattern referenced in the parent POM's dependency comment.
- When a test needs MongoDB, either rely on an existing Testcontainers-based base test (in modules that already declare the `testcontainers-mongodb` dependency, such as `openframe-api-service-core`) or use the Docker Compose fixture pattern established in `openframe-data-mongo-sync/src/test/docker/docker-compose.yml`.
- If your test needs fixtures from `openframe-audit` or `openframe-security-core`, depend on their `test-jar` classifier (`<type>test-jar</type><scope>test</scope>`) instead of re-implementing the same helpers — this is already wired in several modules' `pom.xml` files (e.g. `openframe-api-lib/pom.xml`, `openframe-api-service-core/pom.xml`).
- Respect the comment in the parent `pom.xml` about `PinotBrokerConfigurationTest.brokerConnection_withAuthorization_sendsItOnEveryRequest`: if you bump the Pinot client version, that test must still pass, because the broker token only reaches each request because the client's transport keeps the headers map it is given and calls `forEach` on it per request — a regression there is easy to introduce silently when touching HTTP client wiring.

### npm / TypeScript

- Place new test files in `openframe-frontend-core/src/__tests__/`, named `<subject>.test.ts` or `<subject>.test.tsx` — match the existing naming style (`board-aim.test.ts`, `board-column-count.test.tsx`) rather than inventing a new convention.
- Use `@testing-library/react` (`render`, `screen`, `fireEvent`, `within`, `act`) for anything rendering a component, and plain Vitest (`describe`/`it`/`expect`/`vi`) for pure-function logic.
- When simulating focus/hover states that depend on `:focus-visible` (keyboard vs. mouse vs. touch), follow the pattern in `auto-refresh-control.test.tsx`: spy on `Element.prototype.matches` to force the pseudo-class result, since jsdom's real `:focus-visible` behavior is only accurate for the very first focus.
- When a component under test relies on a browser API jsdom does not implement (`ResizeObserver`, `IntersectionObserver`, `matchMedia`), stub it explicitly at the top of the test file — see `board-lane-end-inset.test.tsx`'s `answerMediaQueries` helper and `ResizeObserverStub` class, or the `IdleIntersectionObserver` fixture used by the feature-tables fixtures.
- Prefer deterministic fixtures over live time/data: the product-demo fixture builders (`buildCloudTenantsFixture`, `buildDevicesFixture`, `buildLogsFixture`, `POLICIES_FIXTURE`, etc., documented in [`../../reference/architecture/frontend-core/product-demo/product-demo/fixture_builders/fixture_builders.md`](../../reference/architecture/frontend-core/product-demo/product-demo/fixture_builders/fixture_builders.md)) resolve identities through a shared `DemoCast`, use a fixed demo clock, and keep action callbacks as no-ops — this is the established pattern for any new fixture-backed test.
- New test files must not be picked up as production code: `vitest.config.ts`'s coverage `exclude` list already excludes `**/*.test.ts` and `**/*.test.tsx`, and `package.json`'s `files` array excludes `src/**/*.test.*` from what gets published — keep new test files matching those same globs.
- If the component you are testing accepts callbacks/handlers, prefer a no-op (`vi.fn()` or a literal no-op) unless the test specifically asserts the callback was invoked with particular arguments, matching the style throughout `board-aim.test.ts`.

### Rust

- Name the file `<module>_tests.rs` and place it as a sibling of the module it tests (e.g. `foo.rs` → `foo_tests.rs`), matching the existing convention across `clients/openframe-client/src/**`.
- Declare the test module with `use super::*;` at the top, as every existing `_tests.rs` file does, to bring the parent module's items into scope.
- For async code, use `#[tokio::test]`; where timing matters (retry/backoff logic), use `#[tokio::test(start_paused = true)]` with `tokio::time` advancing manually, as in `registration_client_tests.rs`'s `only_the_server_naming_the_key_refuses_it`.
- For tests needing a network stub, spin up a `tokio::net::TcpListener` bound to `127.0.0.1:0` and hand-write the HTTP response bytes, as `registration_client_tests.rs`'s local `server` helper does — this avoids pulling in a full mock-HTTP-server dependency for simple status-code/retry-classification tests.
- Reuse `crate::test_support` (directories, certificates) for anything needing a temp directory or a TLS fixture rather than duplicating setup.
- New lint-sensitive code must pass `cargo clippy` with `correctness` and `suspicious` denied — run `make -C clients/openframe-client lint` (or the `openframe-common` equivalent) before pushing, since CI enforces `-D warnings` on top of that.
- If your change touches `clients/openframe-common`, verify it compiles under every feature combination with `cargo-hack` (`make -C clients/openframe-common hack`) — the crate's `shared-token`, `connect`, and `notify` features are each optional and must each build independently.
- Tests that require a live NATS server should be written so they can be skipped when `REQUIRE_NATS_SERVER` is unset but run deterministically in CI, where `nats-server` is installed and that environment variable is set to `"1"` before `make test` runs.

## Coverage Requirements

No formal minimum coverage percentage or coverage-enforcing CI gate is present in the material available for this repository. What is verifiably configured:

- **Frontend core**: `vitest.config.ts` configures coverage collection with the `v8` provider and `text`, `json`, and `html` reporters, excluding `node_modules/`, `dist/`, test files themselves, and `vitest.setup.ts`. This produces a coverage report but does not enforce a threshold in the shown configuration.
- **Java**: Surefire's `<includes>` patterns ensure every conventionally-named test class is executed, but no coverage tool (e.g. JaCoCo) or threshold is configured in the parent `pom.xml` shown above.
- **Rust**: no coverage tool configuration is present in either `Cargo.toml`; `cargo-hack` verifies every feature combination *compiles*, which is a build-matrix guarantee, not a coverage guarantee.

In the absence of an enforced numeric threshold, the practical coverage bar in this repository is: **every module's CI build job must pass its test suite before merge**, and the Flamingo Code Review pipeline (`.github/workflows/flamingo-code-review.yml`) reviews pull requests for risk, including whether new or changed code is adequately tested, as part of its general review pass. When adding a new public symbol to a module that other repositories consume — any Maven artifact, the npm package, or either Rust crate listed in the published-artifacts table in [`../../reference/architecture/ecosystem.md`](../../reference/architecture/ecosystem.md) — treat it as a cross-repository contract: OpenFrame OSS Frontend and OpenFrame OSS Tenant both pin versions of this repository's artifacts, so a regression here can surface in either downstream consumer.

For related setup and workflow context, see [`../setup/environment.md`](../setup/environment.md), [`../setup/local-development.md`](../setup/local-development.md), and [`../contributing/guidelines.md`](../contributing/guidelines.md).
