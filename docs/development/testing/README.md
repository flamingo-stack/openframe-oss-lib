# Testing

OpenFrame OSS Library is a multi-ecosystem library: Maven modules under `com.openframe.oss` (Java 25, Spring Boot 4.1), the `@flamingo-stack/openframe-frontend-core` npm package (React, TypeScript), and the `openframe-agent-lib` / `openframe-common` Rust crates under `clients/`. Each ecosystem has its own test runner, test layout, and CI gate, but all three share the same expectation: changes land with tests that exercise them, because this repository has real downstream consumers (OpenFrame OSS Tenant for the Maven artifacts, OpenFrame OSS Frontend for the npm package) that pick up what gets published here.

This document covers how tests are organized, how to run them locally and in CI, how to add new ones per ecosystem, and what coverage/quality gates apply.

## Test Structure And Organization

Testing in this repository follows each ecosystem's own convention rather than one shared layout:

| Ecosystem | Location | Convention |
|---|---|---|
| Java (Maven modules) | `src/test/java/...` inside each module | JUnit-style classes matched by the Surefire include patterns in the root `pom.xml` |
| Frontend (`openframe-frontend-core`) | co-located `*.test.ts` / `*.test.tsx` under `src/__tests__/` and alongside components | Vitest with `jsdom` |
| Rust agent (`clients/openframe-client`) | `*_tests.rs` files alongside the module they test | `#[test]` functions, run through `cargo test` via the module's `Makefile` |
| Rust common (`clients/openframe-common`) | same `*_tests.rs` convention | `cargo test`, also checked across every feature combination |

### Java Module Tests

The root `pom.xml` configures `maven-surefire-plugin` with explicit include patterns, applied to every module (`openframe-core`, `openframe-api-lib`, `openframe-api-service-core`, `openframe-audit`, `openframe-authorization-service-core`, and the rest of the 39 modules listed in its `<modules>` block):

```xml
<includes>
    <include>**/Test*.java</include>
    <include>**/*Test.java</include>
    <include>**/*Tests.java</include>
    <include>**/*TestCase.java</include>
    <include>**/*IT.java</include>
</includes>
```

A class only runs under Surefire if its name matches one of these patterns. `*IT.java` is conventionally used for integration-style tests (for example, modules that spin up Testcontainers), while `*Test.java` / `*Tests.java` are the default for unit tests.

Representative test placement, drawn from the module trees:
- `openframe-agent-key/src/test/java/com/openframe/core/agentkey/AgentLogKeyServiceTest.java` — a unit test next to the service it exercises (`AgentLogKeyService`), mirroring the main source package under `src/main/java`.
- Modules that need a real datastore declare `org.testcontainers:testcontainers` (plus `testcontainers-junit-jupiter`, `testcontainers-mongodb` where relevant) as a `test`-scoped dependency — see `openframe-api-lib/pom.xml` and `openframe-api-service-core/pom.xml`.
- `openframe-api-service-core/pom.xml` additionally pulls `spring-boot-starter-webmvc-test` and `spring-boot-starter-security-test` for controller- and security-filter-level tests.
- `openframe-data-mongo-sync` ships a Testcontainers-backed setup under `openframe-data-mongo-sync/src/test/docker/docker-compose.yml`, used by its integration tests to bring up a MongoDB instance.

Every module that declares tests adds `spring-boot-starter-test` with `<scope>test</scope>`, giving JUnit 5, AssertJ, and Mockito by default through the Spring Boot BOM.

### Frontend Tests (`openframe-frontend-core`)

Tests live beside the code: `openframe-frontend-core/src/__tests__/` holds cross-cutting tests (board drag-and-drop logic, pending-move resolution, border-class helpers), and individual components or hooks carry their own `*.test.ts` / `*.test.tsx` files in their own directories. Test files are matched by Vitest's default convention and are always excluded from the published package — the `files` array in `openframe-frontend-core/package.json` explicitly drops `!src/**/*.test.*`, `!src/**/__tests__`, and `!src/**/__fixtures__` from what ships to consumers.

The suite is configured in `openframe-frontend-core/vitest.config.ts`:

```typescript
export default defineConfig({
  test: {
    globals: true,
    environment: 'jsdom',
    setupFiles: ['./vitest.setup.ts'],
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

Key points:
- `environment: 'jsdom'` means tests run against a simulated DOM — this is what lets component tests using `@testing-library/react` call `render()` and query the rendered tree (see `board-touch-mode.test.tsx` and `board-lane-end-inset.test.tsx` for examples that stub `window.matchMedia` and `ResizeObserver`).
- The `.yalc/` exclude matters for local development: when a downstream consumer's worktree is yalc-linked back into this repository during development, that folder contains a compiled snapshot that is not test-runnable, so it is explicitly excluded.
- The `@` import alias resolves to `openframe-frontend-core/src`, matching how application code imports internally.

### Rust Tests

Both Rust crates — `openframe-agent-lib` (`clients/openframe-client/Cargo.toml`) and `openframe-common` (`clients/openframe-common/Cargo.toml`) — follow a `<module>_tests.rs` naming convention rather than inline `#[cfg(test)] mod tests` blocks in most cases. Examples from the source tree:
- `clients/openframe-client/src/clients/registration_client_tests.rs` tests `registration_client.rs`.
- `clients/openframe-client/src/executor/env_tests.rs` tests `env.rs`.
- `clients/openframe-client/src/doctor/healing/healing_tests.rs` tests the healing module.
- `clients/openframe-client/src/platform/os_updates/windows/*_tests.rs` covers the Windows OS-update detection code, including a `fixtures.rs` file for shared test fixtures.

The crate also ships small standalone diagnostic binaries gated behind the `bin` feature (for example `clients/openframe-client/src/bin/test_admin_caching.rs`, `test_ensure_admin.rs`, `test_run_as_admin.rs`, `test_applescript.rs`, `test_root_execution.rs`). These are manual, interactive checks for OS-level privilege elevation — they print status to the console and are not part of the automated `cargo test` suite; run them deliberately when debugging platform permission behavior.

`openframe-agent-lib`'s lint configuration in `clients/openframe-client/Cargo.toml` treats `clippy::correctness` and `clippy::suspicious` as hard errors (`deny`), with the broader `clippy::all` group as `warn`. CI additionally passes `-D warnings`, so any warning fails the build there even though it would not fail a local `cargo clippy` run.

## Running Tests

### Java

From the repository root, Maven's reactor build runs every module's tests:

```bash
mvn test -s .mvn/settings.xml
```

The CI workflow (`.github/workflows/build.yml`, job `build-java`) instead runs a full `clean deploy` (on `merge_group` events it uses `verify` instead, so nothing is published mid-test):

```bash
mvn clean deploy \
  -s .mvn/settings.xml \
  --threads 2C \
  --batch-mode \
  --no-transfer-progress \
  -Dmaven.source.skip=true
```

To run a single module's tests during development, use Maven's `-pl` (project list) flag, for example:

```bash
mvn test -pl openframe-agent-key -am
```

(`-am` also builds the modules it depends on, since this is a multi-module reactor with inter-module dependencies declared in each module's `pom.xml`.)

### Frontend

From `openframe-frontend-core/`, the test scripts are defined in `package.json`:

```bash
npm ci
npm run test:run
```

CI (`build-node` job in `.github/workflows/build.yml`) runs `npm run test:run` after `npm ci`, with two environment variables that control an optional hub-contract check:

```yaml
env:
  FLAMINGO_HUB_BASE_URL: ...   # only set when FLAMINGO_HUB_SECRET is present
  FLAMINGO_HUB_SECRET: ...
  FLAMINGO_HUB_CONTRACTS_REQUIRED: ...
```

These vectors validate the chat wire protocol and record-link contracts against a hub the CI job can reach; a fork's pull request has no secret available, so that check is skipped there rather than failing. Locally, running `npm run test:run` without those variables set exercises everything except the hub-contract fixtures.

Other `npm` scripts relevant to the frontend package that run alongside (but are distinct from) the test suite: `npm run lint`, `npm run lint:types` (type-aware ESLint), `npm run type-check`, and `npm run format`. These are separate CI steps gated by the `FLAMINGO_LEGACY_CHECKS` repository variable — they are mostly superseded by the organization's code-review pipeline and kept only as a fallback.

### Rust

Each Rust crate has its own `Makefile`-driven targets, invoked from the repository root with `-C`:

```bash
make -C clients/openframe-client lint
make -C clients/openframe-client build-bin
make -C clients/openframe-client test
```

`clients/openframe-client`'s CI job additionally installs a pinned `nats-server` binary before running tests, because `REQUIRE_NATS_SERVER=1` is set for that job — some of its tests depend on a real local NATS server rather than a mock.

For `openframe-common`:

```bash
make -C clients/openframe-common lint
make -C clients/openframe-common hack   # cargo-hack: every feature combination
make -C clients/openframe-common cross TARGET=<target-triple>
make -C clients/openframe-common test
```

The `hack` target is significant: `openframe-common` exposes optional features (`shared-token`, `connect`, `notify`), and `cargo-hack` verifies the crate still compiles and lints cleanly under every combination of those features being enabled or disabled — not just the default feature set. This matters because `openframe-agent-lib` only enables `shared-token` (see its `Cargo.toml` dependency line `openframe-common = { path = "../openframe-common", features = ["shared-token"] }`), while other consumers may enable different subsets.

Both Rust jobs in `.github/workflows/build.yml` run on `macos-latest` and `windows-latest` only (the matrix in `build-rust` and `build-rust-common`) — there is no Linux job for the Rust crates in the indexed workflow, reflecting that the agent targets macOS and Windows as its primary deployment platforms.

## Writing New Tests

### Adding A Java Test

1. Place the test class under `src/test/java/<same-package-as-the-class-under-test>/` in the module you are changing, matching the package of the production class.
2. Name it to match one of the Surefire include patterns: `*Test.java`, `*Tests.java`, `*TestCase.java`, `Test*.java`, or `*IT.java` for an integration-style test. A class that does not match one of these patterns will silently not run under `mvn test`.
3. If the module already depends on `spring-boot-starter-test` (check its `pom.xml`), JUnit 5, Mockito, and AssertJ are already on the test classpath — no new dependency is needed for a typical unit test.
4. For a test that needs a real database or broker, check whether the module already declares `org.testcontainers:testcontainers` (and the matching module, e.g. `testcontainers-mongodb`) as seen in `openframe-api-lib/pom.xml` and `openframe-api-service-core/pom.xml`. If not, add it under `<scope>test</scope>` before writing a `*IT.java` test that starts a container.
5. Controller- or security-filter-level tests should follow the pattern in `openframe-api-service-core`, which adds `spring-boot-starter-webmvc-test` and `spring-boot-starter-security-test` specifically for that purpose.

Because this repository's Maven artifacts are consumed downstream (OpenFrame OSS Tenant pins nearly every module at `7.0.11`), a public method's behavior change should be covered by a test in the same module before the version is bumped and released — removing or changing a public symbol silently is a cross-repository risk given the published artifact list in the ecosystem data.

### Adding A Frontend Test

1. Co-locate the test file with the code it exercises, using `.test.ts` or `.test.tsx`, or add it to `openframe-frontend-core/src/__tests__/` if it tests cross-cutting logic rather than one component.
2. Vitest's `globals: true` setting means `describe`, `it`, `expect`, and friends are available without an explicit import.
3. For DOM-dependent components (anything using `@testing-library/react`), remember the `jsdom` environment lacks some browser APIs by default. The existing tests show the pattern for supplying them: `board-touch-mode.test.tsx` and `board-lane-end-inset.test.tsx` both install a custom `window.matchMedia` stub and a `ResizeObserver` stub before rendering, because jsdom does not implement either.
4. Keep pure logic (non-component) testable in isolation — see `board-aim.test.ts`, `board-pending-move.test.ts`, and `board-resolve-drop.test.ts`, which test exported pure functions (`aimFromTarget`, `applyPendingMove`, `resolveBoardDrop`) directly, without rendering any component. This keeps the bulk of the board's drag-and-drop logic covered by fast, environment-independent unit tests, reserving component rendering tests for behavior that only emerges from the rendered tree (ARIA attributes, mode switching, responsive layout).
5. A new test file is automatically picked up by Vitest; there is no manifest to register it in. It is automatically excluded from the published npm package by the `files` array in `package.json`, so no separate step is needed to keep it out of `dist/`.
6. Before adding a dependency used only in tests, check whether it is already a `devDependency` in `openframe-frontend-core/package.json` or `react-embedding-example/package.json` — both already carry `@types/react`, `@types/react-dom`, `@vitejs/plugin-react`, and `typescript`.

### Adding A Rust Test

1. Create `<module_name>_tests.rs` next to the module file it tests (for example, a new `clients/openframe-client/src/services/foo.rs` would get a sibling `clients/openframe-client/src/services/foo_tests.rs`), matching the convention already used throughout `clients/openframe-client/src/` and `clients/openframe-common/src/`.
2. Reference the module under test with `use super::*;`, the pattern every existing `*_tests.rs` file follows (see `clients/openframe-client/src/clients/registration_client_tests.rs` and `clients/openframe-client/src/executor/env_tests.rs`).
3. Register the new test file as a module from its parent (`mod foo_tests;` guarded by `#[cfg(test)]`, following the sibling files already wired into `mod.rs` in that directory) — without this the file is never compiled or run.
4. If the feature under test is gated (`openframe-chat-version`, `fleetmdm-agent-version`, etc., listed in `clients/openframe-client/Cargo.toml`'s `[features]` section), consider whether the test needs that feature enabled — `cargo test --features <name>` — or whether it belongs in `openframe-common`'s `cargo-hack` matrix instead, if it tests `openframe-common` directly.
5. Honor the crate's clippy configuration: `clippy::correctness` and `clippy::suspicious` are `deny`-level in both crates' `[lints.clippy]` tables, so a test (or the code it drives) that trips either lint fails `make lint` outright, not just as a warning.
6. For code requiring a live NATS connection, check whether `REQUIRE_NATS_SERVER=1` is already how CI supplies a server; a local run needs a `nats-server` binary on `$PATH` to exercise that path the same way.

## Coverage Requirements

The frontend's Vitest configuration enables coverage collection through the `@vitest/coverage-v8` provider, configured in `openframe-frontend-core/vitest.config.ts`:

```typescript
coverage: {
  provider: 'v8',
  reporter: ['text', 'json', 'html'],
  exclude: ['node_modules/', 'dist/', '**/*.test.ts', '**/*.test.tsx', 'vitest.setup.ts'],
},
```

This produces a text summary in the console, a `json` report, and an `html` report for local inspection; no minimum coverage threshold is enforced in this configuration, so there is no hard percentage gate failing the build on insufficient coverage. In practice, coverage is enforced through test *presence* rather than a measured percentage: CI runs `npm run test:run` and the Rust `make test` targets as required steps, and a failing or missing test for changed behavior is expected to surface in code review rather than in an automated coverage gate.

For Java modules, no coverage tool (e.g. JaCoCo) is configured in the root `pom.xml`; module test coverage is likewise enforced by code review and by the Testcontainers-backed integration tests already present in modules like `openframe-api-lib` and `openframe-api-service-core`, rather than by an automated coverage threshold.

Across all three ecosystems, the practical requirement is:

- A change to a public Maven module's behavior should be covered by a `*Test.java` or `*IT.java` test in that module before a release version bump, given the module's consumption by OpenFrame OSS Tenant.
- A change to `openframe-frontend-core`'s public exports (anything reachable through its `package.json` `exports` map) should have a corresponding `.test.ts`/`.test.tsx` covering the new or changed behavior, since OpenFrame OSS Frontend consumes this package directly.
- A change to `openframe-agent-lib` or `openframe-common` should keep `make -C <crate> lint` and `make -C <crate> test` passing, and for `openframe-common`, `make -C clients/openframe-common hack` passing across its full feature matrix, since downstream consumers (including OpenFrame OSS Tenant, which pins `openframe_agent_lib`) depend on specific feature combinations compiling correctly.

For topics outside testing itself — setting up a local environment, or the repository's architecture — see the [development overview](../README.md), [environment setup](../setup/environment.md), and the [architecture reference](../../reference/architecture/README.md).
