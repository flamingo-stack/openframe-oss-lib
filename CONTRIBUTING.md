# Contributing To OpenFrame OSS Library

Thank you for your interest in contributing to **OpenFrame OSS Library** (`flamingo-stack/openframe-oss-lib`). This repository publishes the shared Java/Maven modules (`com.openframe.oss:*`), the `@flamingo-stack/openframe-frontend-core` npm package, and the Rust crates `openframe_agent_lib` and `openframe_common` that other OpenFrame repositories build on. This document explains how to set up a development environment, the workflow for proposing a change, the conventions enforced on this codebase, and how to run and write tests.

## Community First

This project does not use GitHub Issues or GitHub Discussions. All coordination — bug reports, feature ideas, questions — happens on the OpenMSP Slack community:

- Website: [openmsp.ai](https://www.openmsp.ai/)
- Invite: [join.slack.com/t/openmsp](https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA)

Open a pull request directly against `flamingo-stack/openframe-oss-lib` rather than filing an issue first. For non-trivial changes, a quick discussion on Slack beforehand helps avoid duplicate work and keeps a change aligned with the rest of the platform.

## Why Every Change Here Is A Cross-Repository Change

OpenFrame OSS Library is a **library**, not a deployable service. It publishes:

- Over 40 Maven artifacts under `com.openframe.oss:*` (currently version `7.3.41`), such as `openframe-api-lib`, `openframe-security-core`, `openframe-data-mongo-sync`, and `fleetmdm`.
- The npm package `@flamingo-stack/openframe-frontend-core` (currently `0.0.108`).
- The Rust crates `openframe_agent_lib` (built from `clients/openframe-client`) and `openframe_common` (built from `clients/openframe-common`).

These are consumed by known downstream repositories:

- **[OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant)** pins 24 of this repository's Maven artifacts (including `fleetmdm`, `openframe-api-lib`, `openframe-api-service-core`, `openframe-authorization-service-core`, `openframe-client-core`, `openframe-config-core`, `openframe-core`, `openframe-data-device-aspect`, `openframe-data-mongo-common`, `openframe-data-mongo-reactive`, `openframe-data-mongo-sync`, `openframe-data-redis`, `openframe-external-api-service-core`, `openframe-gateway-service-core`, `openframe-idp-configuration`, `openframe-management-service-core`, `openframe-notification-mail`, `openframe-security-core`, `openframe-security-oauth`, `openframe-stream-service-core`, `openframe-test-service-core`, and `openframe-tool-agent-nats-installation`) at `7.0.11`, and `openframe_agent_lib` at `v0.0.5`.
- **[OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend)** consumes `@flamingo-stack/openframe-frontend-core` through a `pkg.pr.new` preview build, and pins the `openframe_common` Rust crate at `v0.0.77`.

This repository's own index coverage is **partial** — an empty consumer list for a given symbol does not prove nothing uses it elsewhere, since several repositories (for example OpenFrame CLI, MeshCentral, MeshAgent, osquery, and the NATS Rust Client fork) have no fresh graph snapshot. Before removing or renaming a public Java class or method, a TypeScript export, or a Rust public item, check who else depends on it rather than assuming it is private just because it looks internal.

## Setting Up A Development Environment

Full, authoritative setup instructions — required toolchain versions (Java 25, Maven, Node.js, the Rust toolchain), IDE configuration, environment variables, and the local shared-library handshake — live in the development docs. Start there rather than duplicating steps here:

- [Environment Setup](./docs/development/setup/environment.md) — prerequisites and toolchain versions for Java, frontend, and Rust development.
- [Local Development](./docs/development/setup/local-development.md) — cloning the repository, building each ecosystem, hot reload/watch tooling, and debugger configuration.
- [Architecture Overview](./docs/development/architecture/README.md) — how the Java, frontend, and Rust modules fit together, and how they fit the wider OpenFrame ecosystem.

If you are new to the repository altogether, also read the [Introduction](./docs/getting-started/introduction.md), [Prerequisites](./docs/getting-started/prerequisites.md), [Quick Start](./docs/getting-started/quick-start.md), and [First Steps](./docs/getting-started/first-steps.md) guides first.

## Repository Layout At A Glance

| Area | Build | Where |
|---|---|---|
| Java/Maven modules | Maven, parent `pom.xml` | module directories such as `openframe-api-lib/`, `openframe-core/`, `openframe-data-mongo-sync/`, `sdk/fleetmdm/` |
| Frontend library | npm | `openframe-frontend-core/` |
| Embedding reference app | npm/Vite | `react-embedding-example/` |
| Rust agent | Cargo | `clients/openframe-client/` |
| Rust shared crate | Cargo | `clients/openframe-common/` |

The parent `pom.xml` declares every Java module and manages shared dependency versions (Spring Boot `4.1.1`, Java `25`, Lombok `1.18.48`, MapStruct `1.6.3`, and NATS/Kafka/Pinot client versions) in a single `<properties>` block and `<dependencyManagement>` section. A dependency version bump belongs there, not in an individual module's `pom.xml`. Every Java module shares one `${revision}` property (`7.3.41`), flattened at build time by `flatten-maven-plugin` — never hardcode a version number in a module's `pom.xml` where `${revision}` is expected.

## Development Workflow

### Branches

1. **Branch from `main`.** There is no separate develop branch; `main` is the integration branch and the one Maven releases are cut from.
2. **Name your branch by intent**, short and hyphenated — for example `fix/pinot-broker-auth-header` or `feat/audit-reactive-topic-resolution`. Avoid the reserved prefixes the documentation pipeline and CI treat specially: `ai-fix/`, `setup/`, and `code-documentation/` are used by automation and are excluded from some workflow triggers.
3. **Keep a PR scoped to one toolchain where practical.** CI's change-detection logic (`.github/workflows/changes.yaml`) gates jobs by path (`java`, `openframe-frontend-core`, `rust`, `cargo`, `trivy`), so a branch that mixes unrelated Java and Rust changes runs — and must pass — every affected job, which slows review and bisection.

### Commits

This repository does not ship a commit-msg hook or a committed commit template, so there is no mechanically enforced commit format — follow these conventions so history stays readable and bisectable:

- Write commits as short, imperative statements of what the commit does ("Fix Pinot broker auth header forwarding", not "Fixed" or "Fixes").
- Keep the subject line focused on one change; put the reasoning, trade-offs, or links (a Slack thread, a related PR on another repository) in the body, separated by a blank line.
- Reference the module you changed when it helps triage, since this is a multi-module monorepo — "openframe-security-core: reject empty bearer tokens" reads faster than a bare description once grepped across `git log`.
- Avoid bundling unrelated changes across modules into a single commit, since CI's per-ecosystem change detection makes a mixed commit harder to trace back to a CI failure.
- Squash fixup and review-feedback commits before merge where your repository settings allow it, so `main` keeps one coherent commit per logical change.
- If a change affects a published artifact version intentionally — for example, a deliberate API change to `com.openframe.oss:openframe-api-lib` — say so explicitly in the commit body so reviewers and downstream consumers understand the scope of the break.

### Opening A Pull Request

1. Open the pull request against `main`. CI (`.github/workflows/build.yml`) determines what to build from the paths your PR touches:
   - Java changes trigger `build-java`.
   - `openframe-frontend-core` changes trigger `build-node`.
   - Rust changes under `clients/**` trigger `build-rust` (the `openframe-client` binary, built on both `macos-latest` and `windows-latest`) and `build-rust-common` (the `openframe-common` crate, checked across every feature combination with `cargo-hack`).
   - A companion `build-storybook` job builds Storybook as an additional check for `openframe-frontend-core` changes.
2. **Expect a snapshot artifact, not a release, from your PR.** Java changes publish a `<next-patch>-<PR#>-SNAPSHOT` Maven version to the GitHub Packages registry; Node changes publish a preview build to `pkg.pr.new` under `@flamingo-stack/openframe-frontend-core@<version>-<PR#>.<run>.<attempt>`. These are cleaned up automatically once the PR closes (the `cleanup` job in `.github/workflows/build.yml`).
3. **Use the merge queue** for PRs into `main` where your repository enforces it — the merge queue build (`merge_group` trigger) runs `mvn verify` instead of `mvn deploy`, so nothing is published from a queued build.
4. Do not open a GitHub Issue or Discussion for a bug or a feature idea; raise it on the OpenMSP Slack community instead, and link the relevant Slack thread from your PR description if it helps reviewers.

### Requesting A Code Review

Code review in this repository is driven by the "Flamingo Code Review" workflow, not by assigning individual reviewers manually:

- Adding the `flamingo-review` label to an open pull request requests a review pass.
- Adding `flamingo-review-always` subscribes a PR to review on every subsequent push.
- Commenting `@flamingo-review` asks for an incremental pass since the last reviewed commit; `@flamingo-review full` re-reads the whole cumulative diff.
- Address findings by pushing new commits; the review re-reads only the delta since its last pass unless you ask for `full`.

`.github/CODEOWNERS` assigns ownership of security-sensitive paths — `.trivyignore`, `trivy.yaml`, and everything under `.github/` — to `@flamingo-stack/devops-engineers`. A pull request touching these paths needs sign-off from that team regardless of what other review passes it receives.

## Code Style And Conventions

### Java Modules

Java code is built with the parent `pom.xml` under Spring Boot 4.1.1 and Java 25. Representative rules enforced on Java sources (`**/*.java`):

- Prefer existing Spring/JDK utilities over hand-rolled null/empty checks — use `CollectionUtils.isEmpty`, `StringUtils.hasText`/`hasLength`, `Objects.requireNonNull`, `Map.of`/`List.of`/`Set.of` instead of inline `== null || isEmpty()` checks.
- `Optional` is consumed as a pipeline (`map`/`filter`/`ifPresent`/`orElseThrow`), never via `isPresent()` + `get()`, and is a return type only — never an `Optional` parameter or field.
- Lambdas must fit on one line; a multi-line lambda body is extracted into a named method or method reference.
- No magic numbers or strings in logic — name them as constants.
- Classes and Spring beans stay small and single-responsibility: if a class is painful to unit-test with mocks, it is doing too much.
- Compound conditions (`&&`, `||`, ternaries, stream chains) are extracted into named private predicate methods.
- Comments explain *why*, never *what*; Javadoc is welcome on classes, fields, and methods.
- `@Value` properties must have no inline defaults (`@Value("${openframe.timeout}")`, not `:30`); every property is explicit per environment, and prefer `@ConfigurationProperties` for grouped, validated config.
- Annotation processors (Lombok, MapStruct, the Lombok–MapStruct binding) must be listed explicitly in `maven-compiler-plugin`'s `annotationProcessorPaths` — modern JDKs no longer auto-discover them on the classpath.
- ArchUnit rules (`archunit-junit5`, pinned in the parent POM) enforce the access architecture in modules like `openframe-access` and `openframe-api-service-core`; a change that crosses a layer boundary those tests check will fail the build, not just review.

### TypeScript / Frontend

`openframe-frontend-core/` is linted with oxlint through `openframe-frontend-core/oxlint.config.ts`. Formatting comes from `openframe-frontend-core/prettier.config.mjs`. Key conventions enforced on `src/**/*.{ts,tsx}`:

- **No needless indirection** — a function that only forwards to another with a fixed argument is inlined rather than wrapping.
- **One responsibility per unit** — a view renders from props and its own UI state only; a container fetches and maps data; logic lives in a named hook or pure function.
- **Single source of truth** — a constant, label, enum, threshold, formatter, or parser is defined once.
- **Types are derived, not hand-written** — GraphQL- or schema-backed shapes come from generated artifacts or `z.infer`, never a hand-copied interface beside them.
- **File and component size limits** — a source file stays under 300 lines of code; a component or hook body stays under 150 lines and a component takes at most 10 props.
- **Accessibility (WCAG 2.1 AA)** — every control has an accessible name, works from the keyboard, manages focus on open/close, and exposes state through ARIA attributes.
- **Data fetching stays server-driven** — lists, tables, and pickers request only the page or cursor batch they render; search/filter/sort/paging of server data goes through the API, not an in-memory `.filter()`/`.includes()`.
- **Navigation goes through the lib's executor only** — `executeNavigation` / `executeNavigationImperative` / `executeNewTabNavigation` (or the anchors/hooks built on them); no second navigation path or fallback callback beside it.
- **No re-declaring a design-system export** — a new hook, utility, or component whose short name matches something `@flamingo-stack/openframe-frontend-core` already exports should import it instead of reimplementing it.

Husky hooks enforce a first pass locally: `openframe-frontend-core/.husky/pre-commit` runs `lint-staged` on staged files under `openframe-frontend-core/`, and `openframe-frontend-core/.husky/pre-push` runs `npm run type-check` and `npm run lint` for the whole package before a push — both can be bypassed with `--no-verify` but CI is the real gate.

### Rust

Both `clients/openframe-client/Cargo.toml` (`openframe-agent-lib`) and `clients/openframe-common/Cargo.toml` (`openframe-common`) set:

```toml
[lints.clippy]
all = { level = "warn", priority = -1 }
correctness = "deny"
suspicious = "deny"
```

CI enforces `cargo fmt --check` and `cargo clippy -D warnings` through `make -C clients/openframe-client lint` and `make -C clients/openframe-common lint`. `openframe-common` additionally runs `cargo-hack` to check every feature combination (`make -C clients/openframe-common hack`) and is cross-compiled for `x86_64-apple-darwin` and `aarch64-pc-windows-msvc`. Formatting follows `clients/rustfmt.toml` (`edition = "2021"`).

`local-mode` is explicitly a dev-only feature (enables `--localMode` and disables TLS certificate checks) and must never be enabled in a release build.

If your change touches the vendored NATS client consumed as `async_nats` (pinned at `0.53.1` from the separate `flamingo-stack/nats.rs` repository), note that repository's own conventions are out of scope here — it is an external, separately maintained dependency.

## Running And Writing Tests

Full test conventions, runner commands, and coverage expectations per ecosystem are documented in [Testing](./docs/development/testing/README.md). In summary:

### Java

Test classes must match one of the Surefire include patterns configured in the parent POM (`**/Test*.java`, `**/*Test.java`, `**/*Tests.java`, `**/*TestCase.java`, `**/*IT.java`) or they are silently skipped. Run the full reactor's tests from the repository root:

```bash
mvn test
```

Run a single module's tests:

```bash
mvn test -pl openframe-api-service-core
```

Modules that need a real datastore declare `org.testcontainers:testcontainers` (and, for example, `testcontainers-mongodb`) as a test-scoped dependency — `openframe-api-lib` and `openframe-api-service-core` spin up their own containers automatically as long as a Docker daemon is reachable. `openframe-data-mongo-sync` additionally ships a Docker Compose fixture at `openframe-data-mongo-sync/src/test/docker/docker-compose.yml` for its own integration tests. ArchUnit-based architecture tests (for example `AccessArchitectureRules` in modules touching RBAC) run as part of the normal `mvn test` cycle; no separate invocation is needed.

### Frontend

`openframe-frontend-core` uses Vitest with a `jsdom` environment (`openframe-frontend-core/vitest.config.ts`). Tests live under `openframe-frontend-core/src/__tests__/` as `*.test.ts` / `*.test.tsx` files, colocated by feature area. Run them with:

```bash
npx vitest run
```

When a component under test relies on a browser API `jsdom` does not implement (`ResizeObserver`, `IntersectionObserver`, `matchMedia`), stub it explicitly at the top of the test file, following the existing pattern in the test suite. `react-embedding-example` has a `typecheck` script (`tsc --noEmit`) but no dedicated test script of its own — it is a consumer/demo app, not a library module with its own test suite.

### Rust

From the relevant crate directory:

```bash
cd clients/openframe-client
make test
```

```bash
cd clients/openframe-common
make test
```

Name new test files `<module>_tests.rs`, placed as a sibling of the module they test, and declare `use super::*;` at the top, matching the existing convention across `clients/openframe-client/src/**`. For async code, use `#[tokio::test]`; where timing matters, use `#[tokio::test(start_paused = true)]` with manual `tokio::time` advancing. Reuse `crate::test_support` for temp-directory or TLS fixtures rather than duplicating setup. Tests that require a live NATS server should be written so they can be skipped when `REQUIRE_NATS_SERVER` is unset but run deterministically in CI, where `nats-server` is installed and that environment variable is set to `"1"`.

### Coverage Expectations

No formal minimum coverage percentage or coverage-enforcing CI gate exists in this repository. The practical bar is that every module's CI build job must pass its test suite before merge, and the Flamingo Code Review pipeline reviews pull requests for whether new or changed code is adequately tested. When adding a new public symbol to a module that other repositories consume — any Maven artifact, the npm package, or either Rust crate — treat it as a cross-repository contract: OpenFrame OSS Frontend and OpenFrame OSS Tenant both pin versions of this repository's artifacts, so a regression here can surface in either downstream consumer.

## Security

Security-relevant engineering practice for this repository — authentication/authorization patterns, encryption and secrets handling, input validation, and known vulnerability mitigations — is documented in [Security](./docs/development/security/README.md).

To report a security vulnerability, do **not** open a GitHub issue, pull request, or discussion. Follow the process in [SECURITY.md](./SECURITY.md), which covers scope, supported versions, and response timelines for the organization.

## Where To Find More Documentation

The full documentation set for this repository, including getting-started guides and reference architecture for individual modules, is indexed at [docs/README.md](./docs/README.md).
