# Contributing To OpenFrame OSS Library

Thank you for your interest in contributing to **OpenFrame OSS Library** (`flamingo-stack/openframe-oss-lib`). This repository publishes the shared Java/Maven modules (`com.openframe.oss:*`), the `@flamingo-stack/openframe-frontend-core` npm package, and the Rust crates `openframe_agent_lib` and `openframe_common` that other OpenFrame repositories build on. This document explains how to set up a development environment, the workflow for proposing a change, the conventions enforced on this codebase, and how to run and write tests.

## Community First

This project does not use GitHub Issues or GitHub Discussions. All coordination — bug reports, feature ideas, questions — happens on the OpenMSP Slack community:

- Website: [openmsp.ai](https://www.openmsp.ai/)
- Invite: [join.slack.com/t/openmsp](https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA)

Open a pull request directly rather than filing an issue first. For non-trivial changes, a quick discussion on Slack beforehand helps avoid duplicate work and keeps a change aligned with the rest of the platform.

## Why Every Change Here Is A Cross-Repository Change

OpenFrame OSS Library is a **library**, not a deployable service. It publishes:

- ~40 Maven artifacts under `com.openframe.oss:*` (version `7.3.41`), such as `openframe-api-lib`, `openframe-security-core`, and `openframe-data-mongo-sync`.
- The npm package `@flamingo-stack/openframe-frontend-core`.
- The Rust crates `openframe_agent_lib` (`clients/openframe-client`) and `openframe_common` (`clients/openframe-common`).

These are consumed by [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant), which pins 24 of this repository's Maven artifacts at `7.0.11` plus `openframe_agent_lib` at `v0.0.5`, and by [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend), which consumes `@flamingo-stack/openframe-frontend-core` through a `pkg.pr.new` preview build. This repository's own index coverage is **partial** — an empty consumer list for a given symbol does not prove nothing uses it elsewhere. Before removing or renaming a public Java class or method, a TypeScript export, or a Rust public item, check who else depends on it rather than assuming it is private just because it looks internal.

## Setting Up A Development Environment

Full, authoritative setup instructions — required toolchain versions (Java 25, Maven, Node.js, the Rust toolchain), IDE configuration, environment variables, and the local shared-library handshake — live in the development docs. Start there rather than duplicating steps here:

- [Environment Setup](./docs/development/setup/environment.md) — prerequisites and toolchain versions for Java, frontend, and Rust development.
- [Local Development](./docs/development/setup/local-development.md) — cloning the repository, building each ecosystem, hot reload/watch tooling, and debugger configuration.
- [Architecture Overview](./docs/development/architecture/README.md) — how the Java, frontend, and Rust modules fit together.

If you are new to the repository altogether, also read the [Introduction](./docs/getting-started/introduction.md), [Prerequisites](./docs/getting-started/prerequisites.md), [Quick Start](./docs/getting-started/quick-start.md), and [First Steps](./docs/getting-started/first-steps.md) guides first.

One workflow worth knowing up front: when you change a module here and need to verify it against a downstream consumer, install it locally as a `999-SNAPSHOT` build rather than cutting a release —

```bash
mvn -pl <modules> -am clean install -DskipTests
```

— and point the downstream repository's `<openframe.libs.version>` at `999-SNAPSHOT`. Do not publish a new snapshot, rewrite a dependency coordinate, or commit a version bump just to test a change locally; local install plus the `999-SNAPSHOT` coordinate is the intended loop (this is the active repository rule `OFJAVA-036`).

## Repository Layout At A Glance

| Area | Build | Where |
|---|---|---|
| Java/Maven modules | Maven, parent `pom.xml` | module directories such as `openframe-api-lib/`, `openframe-core/`, `openframe-data-mongo-sync/`, `sdk/fleetmdm/` |
| Frontend library | npm | `openframe-frontend-core/` |
| Embedding reference app | npm/Vite | `react-embedding-example/` |
| Rust agent | Cargo | `clients/openframe-client/` |
| Rust shared crate | Cargo | `clients/openframe-common/` |

The parent `pom.xml` declares every Java module and manages shared dependency versions (Spring Boot `4.1.1`, Java `25`, Lombok, MapStruct, and the NATS/Kafka/Pinot client versions) in a single `<properties>` block. A dependency version bump belongs there, not in an individual module's `pom.xml`.

## Development Workflow

### Branches

This repository does not document a single enforced branch-naming scheme, but two prefixes are **reserved by the automated pipeline** and must not be reused for ordinary feature branches:

- `code-documentation/` — used by the automated documentation pipeline (`.github/workflows/code-documentation.yml`) for its own generated pull requests.
- `setup/` and `ai-fix/` — excluded from the code-graph trigger logic in the same workflow.

For everything else, choose a short, descriptive branch name that identifies the module and the change — for example, a branch touching `openframe-data-kafka` should make that module obvious from the branch name. Keep a branch scoped to the module(s) it affects: CI's change-detection logic (`.github/workflows/changes.yaml`) only builds and tests the ecosystems (`java`, `openframe-frontend-core`, `rust`, `cargo`) whose paths a branch actually touches, so a tightly scoped branch gets a faster, more relevant CI run.

### Commits

This repository does not enforce a specific commit-message linter or Conventional Commits format in CI. Write commit messages that:

- Describe **what changed and why**, not just "fix bug" or "update file".
- Reference the affected module when it is not obvious from the diff — a title like "data-kafka: fix retry backoff on publish failure" is more useful than "fix bug".
- Keep the first line short, with any further explanation in the body.
- Avoid bundling unrelated changes across modules into a single commit, since CI's per-ecosystem change-detection makes a mixed commit harder to trace back to a CI failure.

If a change affects a published artifact version intentionally — for example, a deliberate API change to `com.openframe.oss:openframe-api-lib` — say so explicitly in the commit body so reviewers and downstream consumers understand the scope of the break.

### Opening A Pull Request

1. Branch from `main`.
2. Make your change within the appropriate module directory. If you touch Java module dependencies, verify the change against the root `pom.xml`'s module list and dependency management section.
3. Open the pull request against `main`. CI (`.github/workflows/build.yml`) determines what to build from the paths your PR touches:
   - Java changes trigger `build-java`, which (for a pull request) resolves a PR snapshot version and publishes it so downstream consumers can test against it.
   - `openframe-frontend-core` changes trigger `build-node`, which installs with the committed `package-lock.json`, runs tests, builds, and — for pull requests — packs and publishes a preview build to `pkg.pr.new`. The job also runs `node scripts/check-publish-manifest.mjs package.json` to catch a local (`file:`/`link:`/`.yalc`) dependency spec that must never reach the registry.
   - Rust changes under `clients/**` trigger `build-rust` (the `openframe-client` binary, built on both `macos-latest` and `windows-latest`) and `build-rust-common` (the `openframe-common` crate, checked across every feature combination with `cargo-hack`).
4. A merge queue (`merge_group`) run validates the final integration state before merge.
5. On close, the `cleanup` job in `.github/workflows/build.yml` deletes any Java `SNAPSHOT` packages that were published for that PR number.

### Requesting A Code Review

Code review in this repository is driven by the "🦩 Flamingo Code Review" workflow, not by assigning individual reviewers manually:

- Adding the `flamingo-review` label to an open pull request (one not authored from a fork) requests a review pass; the label is consumed automatically once picked up, so it can be re-applied to ask again.
- Adding `flamingo-review-always` subscribes a PR to review on every subsequent push.
- Commenting `@flamingo-review` asks for an incremental pass since the last reviewed commit; `@flamingo-review full` re-reviews the whole cumulative diff.
- The merge queue always runs a check (skipped unless explicitly requested) so that a ruleset requiring "tests and checks" does not block indefinitely.

A human reviewer's sign-off is still required before merging per this repository's branch protection; the automated review is a supplement, not a replacement.

`.github/CODEOWNERS` assigns ownership of security-sensitive paths — `/.trivyignore`, `/trivy.yaml`, and `/.github/` — to `@flamingo-stack/devops-engineers`. A pull request touching these paths needs sign-off from that team regardless of what other review passes it receives.

## Code Style And Conventions

### Java Modules

- Each module is a standalone Maven artifact inheriting from the root `pom.xml`. Keep a module's own `pom.xml` limited to its dependencies; shared versions (Lombok, MapStruct, Pinot, NATS, JJWT, etc.) are centralized in the parent's `<properties>` and `<dependencyManagement>`.
- Annotation processors (Lombok, MapStruct, the Lombok–MapStruct binding) must be listed explicitly in `maven-compiler-plugin`'s `annotationProcessorPaths` — modern JDKs no longer auto-discover them from the classpath.
- Test classes must match one of the Surefire include patterns configured in the parent POM (`**/Test*.java`, `**/*Test.java`, `**/*Tests.java`, `**/*TestCase.java`, `**/*IT.java`) or they are silently skipped. See [Testing](#running-and-writing-tests) below.
- The `flatten-maven-plugin` resolves the CI-friendly `${revision}` property at build time — never hardcode a version number in a module's `pom.xml` where `${revision}` is expected.
- **Security-relevant rules actively enforced on this repository:** custom Spring Security `AuthenticationProvider` implementations must not be registered as `@Bean`s (wire them inline inside the `SecurityFilterChain` DSL instead), and every MongoDB `@Document` class under a `document` package that holds per-tenant data must implement the `TenantScoped` marker interface so `TenantAwareMongoTemplate` can enforce isolation. See [Security](./docs/development/security/README.md) for the full rationale.

### Frontend Library (`openframe-frontend-core`)

Lint runs on Oxlint. Its configuration is `openframe-frontend-core/oxlint.config.ts`, built from the shared layers in `oxlint-config/`. Key conventions enforced there:

- **No re-exports outside index barrels** (`flamingo/no-re-export`) — a module exports only what it declares; only a package's index barrel may re-export another module's symbols.
- **Exhaustive dependency arrays are the default.** Three files switch `react/exhaustive-deps` off at their top, each with its permanent reason; a fourth needs as good a one. That is how every exception works: a comment in the file, `oxlint-disable <rule> -- <why>`.
- **Namespace imports (`import * as X`) are disallowed by default**, with two narrow, justified exceptions (the icon registry and Zod schema files). A new namespace import anywhere else fails lint.
- **SVGR-generated icons are off-limits for hand edits** — `src/components/icons-v2-generated/**` is regenerated by `npm run generate:icons`.
- **Formatting comes from the shared Prettier preset** (`openframe-frontend-core/prettier.config.mjs`); do not add repository-specific overrides without updating that shared preset.
- **Every new public entry point needs a matching `exports` map entry** in `openframe-frontend-core/package.json`, with the same four-condition (`types`/`import`/`require`/`default`) pattern already used by existing entries. This is the active repository rule `OPENFRAM-009-3` — an unexported path is unreachable to downstream consumers.
- Husky hooks enforce local checks before a commit lands: `openframe-frontend-core/.husky/pre-commit` runs `lint-staged` on staged files under that package, and `.husky/pre-push` runs `npm run type-check` and `npm run lint` before a push. Both skip cleanly when the package was never installed — CI is the authoritative gate.

### Rust Crates

- `clients/openframe-client/Cargo.toml` and `clients/openframe-common/Cargo.toml` both configure Clippy at the `[lints.clippy]` level: `all` is a warning, but `correctness` and `suspicious` are `deny`. CI additionally passes `-D warnings`, so any warning fails the build there — run `make -C clients/openframe-client lint` or `make -C clients/openframe-common lint` (which wrap `cargo fmt --check` and `cargo clippy`) before pushing.
- For cross-feature correctness in `openframe-common`, run `make -C clients/openframe-common hack` (which runs `cargo-hack` across every feature combination) before relying on CI to catch a feature-gating mistake.
- Formatting follows `clients/rustfmt.toml` (`edition = "2021"`).
- Feature flags in `clients/openframe-client/Cargo.toml` are deliberately narrow and named per tool or asset (e.g., `openframe-chat-version`, `meshcentral-agent-version`, `fleetmdm-agent-version`, `osquery-version`), with an `all-tool-versions` umbrella feature. A new per-tool override should follow the same naming pattern and be added to that umbrella list.
- `local-mode` exists only for local development (disables TLS certificate checks) and must never be enabled in a release build.

## Running And Writing Tests

Full test conventions, runner commands, and coverage expectations per ecosystem are documented in [Testing](./docs/development/testing/README.md). In summary:

- **Java** — tests live under `src/test/java/...` in each module and must match one of the Surefire include patterns (`*Test.java`, `*Tests.java`, `*TestCase.java`, `Test*.java`, `*IT.java`). Run the full suite with `mvn test`, or scope to one module with `mvn test -pl <module> -am`. Modules that need a real datastore declare `org.testcontainers:testcontainers` (and e.g. `testcontainers-mongodb`) as a test-scoped dependency.
- **Frontend** — tests are co-located as `*.test.ts`/`*.test.tsx` beside the code they exercise, or under `openframe-frontend-core/src/__tests__/` for cross-cutting logic. Run them with `npm run test:run` from `openframe-frontend-core/`. The suite runs under Vitest with a `jsdom` environment; DOM-dependent component tests may need to stub browser APIs such as `window.matchMedia` or `ResizeObserver` that `jsdom` does not implement.
- **Rust** — both crates follow a `<module>_tests.rs` naming convention alongside the module they test, registered via `mod <name>_tests;` guarded by `#[cfg(test)]`. Run them through each crate's `Makefile`, e.g. `make -C clients/openframe-client test` or `make -C clients/openframe-common test`. Some `openframe-client` tests require a real local `nats-server` binary (CI sets `REQUIRE_NATS_SERVER=1` for that job).

Because this repository's artifacts are consumed downstream, a public method's behavior change should be covered by a test in the same module before any version is bumped and released — removing or changing a public symbol silently is a cross-repository risk.

## Review Checklist

Before requesting review, confirm:

- [ ] **Scope matches the branch.** The change is limited to the module(s) the PR is about; unrelated formatting or dependency churn is not mixed in.
- [ ] **Shared versions stay centralized.** Any new or bumped dependency version for a Java module is reflected in the parent `pom.xml`'s `<properties>` and `<dependencyManagement>`, not hardcoded in a child module.
- [ ] **Annotation processors are registered** for any new module relying on Lombok or MapStruct.
- [ ] **Tests follow the Surefire naming convention** so they are actually picked up by `mvn test`/`mvn verify`.
- [ ] **Frontend exports stay barrel-clean**, and new frontend entry points have a matching `exports` entry in `openframe-frontend-core/package.json`.
- [ ] **No new namespace imports** in `openframe-frontend-core` outside the two documented exceptions.
- [ ] **No unexplained `exhaustive-deps` suppressions** — a genuine exception is scoped to the specific file with an inline comment explaining why.
- [ ] **Rust changes pass `cargo fmt --check` and `cargo clippy -D warnings`** — run `make -C clients/openframe-client lint` or `make -C clients/openframe-common lint` locally first.
- [ ] **New Cargo feature flags follow the existing per-tool/per-asset naming pattern** and are added to the `all-tool-versions` umbrella if appropriate.
- [ ] **`local-mode` is never enabled** outside local development.
- [ ] **Publish manifests stay clean** — `node scripts/check-publish-manifest.mjs package.json` should pass for a frontend dependency change.
- [ ] **Cross-repository impact is considered.** If a public Maven, npm, or Cargo symbol changes shape or is removed, you have checked whether OpenFrame OSS Tenant or OpenFrame OSS Frontend pin that artifact, and called that out in the PR description.
- [ ] **Security-relevant paths went through DevOps review** if `.github/`, `.trivyignore`, or `trivy.yaml` were touched (enforced by `.github/CODEOWNERS`).
- [ ] **Custom `AuthenticationProvider` implementations are wired inline**, never as a `@Bean`.
- [ ] **New per-tenant Mongo documents implement `TenantScoped`.**
- [ ] **Commit messages are descriptive** and scoped per module.

## Reporting Security Issues

Do not open a public pull request, issue, or Slack post for a security vulnerability. See [SECURITY.md](./SECURITY.md) for the full policy, scope, and response timelines. In short: email **security@flamingo.run** with the affected repository or address, what the issue is, and steps to reproduce it. Do not test against another customer's deployment or data without permission.

## Where To Find More Documentation

- [Documentation Home](./docs/README.md) — the full documentation map for this repository.
- [Development Overview](./docs/development/README.md) — how this repository's ecosystems fit together and a documentation map by task.
- [Architecture Overview](./docs/development/architecture/README.md) — how the Java, frontend, and Rust modules compose.
- [Security](./docs/development/security/README.md) — authentication/authorization patterns, encryption, and the active security-focused review rules.

For CLI-driven deployment tooling that consumes this platform, see the separate [openframe-cli](https://github.com/flamingo-stack/openframe-cli) repository. For the main platform codebase that wires these libraries into running services, see [openframe-oss-tenant](https://github.com/flamingo-stack/openframe-oss-tenant).
