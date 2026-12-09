
# Contributing Guidelines

OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is a multi-ecosystem shared library: Java/Maven modules under `com.openframe.oss`, the frontend package `@flamingo-stack/openframe-frontend-core`, and the Rust crates `openframe_agent_lib` (`clients/openframe-client`) and `openframe_common` (`clients/openframe-common`). Downstream services — most notably [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) and [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) — pin specific versions of these artifacts, so every public symbol here is a cross-repository contract. This document explains how to propose, format, and review a change in this repository.

> **No GitHub Issues or Discussions.** This project does not use GitHub Issues or GitHub Discussions. Coordination happens on the OpenMSP Slack community: [openmsp.ai](https://www.openmsp.ai/), invite at [join.slack.com/t/openmsp](https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA). Open a pull request directly rather than filing an issue first.

## Before You Start

Read `../README.md` for the overall development workflow and `../architecture/README.md` for how the modules in this repository fit together. If your change touches the environment or local build, check `../setup/environment.md` and `../setup/local-development.md` first.

Because this repository is a dependency of other services, a change here is rarely isolated:

- A Maven artifact change (e.g., to `openframe-api-lib` or `openframe-security-core`) can affect every tenant service that pins it at `7.0.11` in [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant).
- A change to `openframe-frontend-core`'s public exports can affect [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend), which consumes it through `pkg.pr.new` preview builds.
- A change to `clients/openframe-client` (crate `openframe_agent_lib`) or `clients/openframe-common` can affect the pinned `openframe_agent_lib` dependency used by OpenFrame OSS Tenant.

Before removing or renaming a public method, class, exported component, hook, or crate item, check who else in the organization uses it — do not assume it is private just because it looks internal to this repository.

## Repository Layout At A Glance

| Area | Build | Where |
|---|---|---|
| Java/Maven modules | Maven, parent `pom.xml` | module directories such as `openframe-api-lib/`, `openframe-core/`, `openframe-data-mongo-sync/`, `sdk/fleetmdm/` |
| Frontend library | npm | `openframe-frontend-core/` |
| Embedding reference app | npm/Vite | `react-embedding-example/` |
| Rust agent | Cargo | `clients/openframe-client/` |
| Rust shared crate | Cargo | `clients/openframe-common/` |

The parent `pom.xml` declares every Java module (see its `<modules>` block) and manages shared dependency versions such as Spring Boot 4.1.1, Java 25, Lombok, MapStruct, and the NATS/Kafka/Pinot client versions. Any dependency version bump belongs in that single `<properties>` block, not in an individual module's `pom.xml`.

## Code Style And Conventions

### Java modules

- Each module is a standalone Maven artifact inheriting from the root `pom.xml` (`<parent><artifactId>openframe-oss-lib</artifactId></parent>`). Keep a module's own `pom.xml` limited to its dependencies; shared versions (Lombok, MapStruct, Pinot, NATS, JJWT, etc.) are centralized in the parent's `<properties>` and `<dependencyManagement>`.
- Annotation processors (Lombok, MapStruct, the Lombok–MapStruct binding) must be listed explicitly in `maven-compiler-plugin`'s `annotationProcessorPaths` — JDK 23+ no longer auto-discovers them from the classpath, so a new processor has to be added there, not just to the dependency list.
- Tests follow the `maven-surefire-plugin` include patterns already configured in the parent POM: `**/Test*.java`, `**/*Test.java`, `**/*Tests.java`, `**/*TestCase.java`, `**/*IT.java`. Name new test classes to match one of these patterns or Surefire will silently skip them.
- The `flatten-maven-plugin` resolves the CI-friendly `${revision}` property at build time (`resolveCiFriendliesOnly`) — never hardcode a version number in a module's `pom.xml` where `${revision}` is expected.

### Frontend library (`openframe-frontend-core`)

ESLint configuration lives in `openframe-frontend-core/eslint.config.mjs` and is built from composable presets (`./eslint-config/base.js`, `next.js`, `prettier-compat.js`, `storybook.js`, `tests.js`). Key conventions enforced there:

- **No re-exports outside index barrels.** The `flamingo/no-re-export` rule (scoped to `src/**/*.{js,jsx,mjs,ts,tsx}`) requires a module to export what it declares; only a package's index barrel may re-export another module's symbols.
- **Exhaustive dependency arrays are the default.** `react-hooks/exhaustive-deps` is only turned off for three explicitly named files (`src/components/chat/chat-message-list.tsx`, `src/hooks/ui/use-auto-limit-tags.ts`, `src/contexts/use-outer-or-default.ts`), each with a documented, permanent reason in the config file. Do not add a fourth file to that list without the same level of justification — an unfixed `exhaustive-deps` finding may only live in a named block like these.
- **Namespace imports (`import * as X`) are disallowed by default** (`import/no-namespace`), with two narrow, justified exceptions: the icon registry (`src/components/chat/utils/icon-library.tsx`, because consumers resolve icon components by a runtime string) and Zod schema files (`src/schemas/**/*.ts`, because `import * as z from 'zod'` is Zod's own tree-shakable form). A new namespace import anywhere else will fail lint.
- **SVGR-generated icons are off-limits for hand edits.** `src/components/icons-v2-generated/**` is ignored by lint entirely because it is regenerated by `npm run generate:icons`.
- **Formatting comes from the shared Prettier preset.** `openframe-frontend-core/prettier.config.mjs` re-exports `./eslint-config/prettier.js` and deliberately reproduces the prior Biome formatter's output byte-for-byte; do not add repository-specific overrides without updating that shared preset.
- **Component-under-test exceptions are explicit, not globbed.** A handful of test files in `openframe-frontend-core/eslint.config.mjs` (under the `openframe-frontend-core/dom-is-the-unit-under-test` block) disable `no-node-access`/`no-container` because the DOM structure itself — not just what the user sees — is the contract being tested (markdown parity, XSS sanitization, iframe sandbox attributes, skeleton-loading markers). Follow the same pattern — a named, commented file list, never a broad glob — if you add a similar structural test.
- Husky hooks enforce local checks before a commit lands: `openframe-frontend-core/.husky/pre-commit` runs `lint-staged` on staged files under `openframe-frontend-core` (a no-op if nothing is staged there, or if `node_modules` is missing), and `openframe-frontend-core/.husky/pre-push` runs `npm run type-check` and `npm run lint` for the whole package before a push. Both skip cleanly when the package was never installed — CI is the authoritative gate.

### Rust crates

- `clients/openframe-client/Cargo.toml` configures Clippy lints at the `[lints.clippy]` level: `all` is a warning, but `correctness` and `suspicious` are `deny`. CI additionally passes `-D warnings`, so any warning fails the build there — run `make -C clients/openframe-client lint` (which wraps `cargo fmt --check` and `cargo clippy`) before pushing.
- `clients/openframe-common/Cargo.toml` uses the identical `[lints.clippy]` block. Use `make -C clients/openframe-common lint` and, for cross-feature correctness, `make -C clients/openframe-common hack` (which runs `cargo-hack` across every feature combination) before relying on CI to catch a feature-gating mistake.
- Formatting follows `clients/rustfmt.toml` (`edition = "2021"`).
- Feature flags in `clients/openframe-client/Cargo.toml` are deliberately narrow and named per tool or asset (e.g., `openframe-chat-version`, `meshcentral-agent-version`, `fleetmdm-agent-version`, `osquery-version`), with an `all-tool-versions` umbrella feature. A new per-tool override should follow the same naming pattern and be added to that umbrella list.
- `local-mode` exists only for local development (disables TLS certificate checks) and must never be enabled in a release build.

## Branch Naming And PR Process

This repository does not document a single enforced branch-naming scheme beyond what its automation already reserves. Two prefixes are **reserved by the pipeline** and must not be reused for ordinary feature branches, because the automated documentation and setup workflows treat them specially:

- `code-documentation/` — used by the automated documentation pipeline (`.github/workflows/code-documentation.yml`) for its own generated pull requests.
- `setup/` and `ai-fix/` — excluded from the code-graph trigger logic in the same workflow.

For everything else, choose a short, descriptive branch name that identifies the module and the change (for example, a branch touching `openframe-data-kafka` should make that module obvious from the branch name). Keep changes scoped to the module(s) they affect where possible — the CI change-detection logic in `.github/workflows/changes.yaml` only builds and tests the ecosystems (`java`, `openframe-frontend-core`, `rust`, `cargo`) whose paths your branch actually touches, so a tightly scoped branch gets a faster, more relevant CI run.

### Opening a pull request

1. Branch from `main`.
2. Make your change within the appropriate module directory. If you touch Java module dependencies, verify the change against the root `pom.xml`'s module list and dependency management section.
3. Open the pull request against `main`. CI (`.github/workflows/build.yml`) determines what to build from the paths your PR touches:
   - Java changes trigger `build-java`, which (for a pull request) resolves a PR snapshot version and publishes it so downstream consumers can test against it.
   - `openframe-frontend-core` changes trigger `build-node`, which installs with the committed `package-lock.json`, runs tests, builds, and — for pull requests — packs and publishes a preview build to `pkg.pr.new`. The CI job also runs `node scripts/check-publish-manifest.mjs package.json` to catch any local (`file:`/`link:`/`.yalc`) dependency specs that must never reach the registry.
   - Rust changes under `clients/**` trigger `build-rust` (the `openframe-client` binary, built on both `macos-latest` and `windows-latest`) and `build-rust-common` (the `openframe-common` crate, checked across every feature combination with `cargo-hack` and cross-compiled for `x86_64-apple-darwin` / `aarch64-pc-windows-msvc`).
4. A merge queue (`merge_group`) run validates the final integration state before merge.
5. On close, the `cleanup` job in `.github/workflows/build.yml` deletes any Java SNAPSHOT packages that were published for that PR number.

### Requesting a code review

Code review in this repository is driven by the "🦩 Flamingo Code Review" workflow, not by assigning individual reviewers manually:

- Adding the `flamingo-review` label to an open pull request (one not authored from a fork) requests a review pass; the label is consumed (removed) automatically once the request is picked up, so it can be re-applied to ask again.
- Adding `flamingo-review-always` subscribes a PR to review on every subsequent push.
- Commenting `@flamingo-review` on a pull request asks for an incremental pass since the last reviewed commit; `@flamingo-review full` re-reviews the whole cumulative diff.
- The merge queue always runs a check (skipped unless explicitly requested) so that a ruleset requiring "tests and checks" does not block indefinitely.

A human reviewer's sign-off is still required before merging per your repository's branch protection; the automated review is a supplement, not a replacement.

### CODEOWNERS

`.github/CODEOWNERS` currently assigns ownership of security-sensitive paths to `@flamingo-stack/devops-engineers`:

- `/.trivyignore` and `/trivy.yaml` — either file can silence a vulnerability scan, so changes to them require a DevOps review.
- `/.github/` — workflow and step definitions, so the scan configuration cannot be weakened without a DevOps review.

A pull request touching these paths will need sign-off from that team regardless of what other review passes it receives.

## Commit Message Format

This repository does not enforce a specific commit-message linter or Conventional Commits format in its CI. Write commit messages that:

- Describe **what changed and why**, not just "fix bug" or "update file".
- Reference the affected module when it is not obvious from the diff (for example, a title like "data-kafka: fix retry backoff on publish failure" is more useful than "fix bug").
- Keep the first line short (a conventional subject-line length, e.g., under about 72 characters) with any further explanation in the body.
- Avoid bundling unrelated changes across modules into a single commit — since CI's change-detection (`.github/workflows/changes.yaml`) builds per-ecosystem (`java`, `openframe-frontend-core`, `rust`, `cargo`), a commit that mixes unrelated module changes makes it harder to trace which change caused a CI failure.

If your change affects a published artifact version intentionally (for example, a deliberate API change to `com.openframe.oss:openframe-api-lib`), say so explicitly in the commit body so reviewers and downstream consumers understand the scope of the break.

## Review Checklist

Before requesting review, confirm:

- [ ] **Scope matches the branch.** The change is limited to the module(s) the PR is about; unrelated formatting or dependency churn is not mixed in.
- [ ] **Shared versions stay centralized.** Any new or bumped dependency version for a Java module is reflected in the parent `pom.xml`'s `<properties>` and `<dependencyManagement>`, not hardcoded in a child module.
- [ ] **Annotation processors are registered.** If you introduced a class relying on Lombok or MapStruct in a new module, its `maven-compiler-plugin` `annotationProcessorPaths` includes the right processor (see `openframe-api-lib/pom.xml` and the parent `pom.xml` for the pattern).
- [ ] **Tests follow the Surefire naming convention** (`*Test.java`, `*Tests.java`, `*TestCase.java`, `*IT.java`, or `Test*.java`) so they are actually picked up by `mvn test`/`mvn verify`.
- [ ] **Frontend exports stay barrel-clean.** New frontend modules export only what they declare; re-exporting someone else's symbols happens only from an index barrel.
- [ ] **No new namespace imports** in `openframe-frontend-core` outside the two documented exceptions (`icon-library.tsx`, `src/schemas/**/*.ts`).
- [ ] **No unexplained `exhaustive-deps` or `use-memo` suppressions.** If a hook genuinely cannot satisfy these rules, the suppression is scoped to the specific file in `openframe-frontend-core/eslint.config.mjs` with an inline comment explaining why — not a blanket disable.
- [ ] **Rust changes pass `cargo fmt --check` and `cargo clippy -D warnings`.** Run `make -C clients/openframe-client lint` or `make -C clients/openframe-common lint` locally before pushing; `correctness` and `suspicious` Clippy lints are `deny`-level and will fail CI.
- [ ] **New Cargo feature flags follow the existing per-tool/per-asset naming pattern** in `clients/openframe-client/Cargo.toml` and are added to the `all-tool-versions` umbrella if appropriate.
- [ ] **`local-mode` is never enabled** outside local development.
- [ ] **Publish manifests stay clean.** A frontend dependency change does not introduce a local (`file:`/`link:`/`.yalc`) spec that would reach the npm registry — `node scripts/check-publish-manifest.mjs package.json` should pass.
- [ ] **Cross-repository impact is considered.** If a public Maven, npm, or Cargo symbol changes shape or is removed, you have checked whether [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant) or [OpenFrame OSS Frontend](https://github.com/flamingo-stack/openframe-oss-frontend) pin that artifact, and you have called that out in the PR description.
- [ ] **Security-relevant paths went through DevOps review** if `.github/`, `.trivyignore`, or `trivy.yaml` were touched (enforced by `.github/CODEOWNERS`).
- [ ] **Commit messages are descriptive** and scoped per module, per the format above.

For environment setup and how to run the full build locally before opening a PR, see `../setup/environment.md` and `../setup/local-development.md`. For how the modules in this repository compose into the end-to-end OpenFrame architecture, see `../architecture/README.md` and `../../reference/architecture/README.md`.
