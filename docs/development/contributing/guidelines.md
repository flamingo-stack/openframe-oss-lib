
# Contributing Guidelines

OpenFrame OSS Library (`flamingo-stack/openframe-oss-lib`) is the shared library repository for the OpenFrame platform: it is a polyglot monorepo publishing Maven modules under `com.openframe.oss`, the npm package `@flamingo-stack/openframe-frontend-core`, and the Rust crates `openframe_agent_lib` and `openframe_common`. These guidelines describe how to propose, style, and submit a change here.

> Issues and long-form discussion for this project are not tracked on GitHub. The team and contributors coordinate on the OpenMSP Slack community (https://www.openmsp.ai/, invite: https://join.slack.com/t/openmsp/shared_invite/zt-36bl7mx0h-3~U2nFH6nqHqoTPXMaHEHA). Use GitHub only for pull requests and code.

## Before You Start

This repository is consumed by downstream services, so a change to a public symbol here is a cross-repository change. The Maven artifacts listed in the `pom.xml` (for example `openframe-api-lib`, `openframe-security-core`, `openframe-data-mongo-sync`, `fleetmdm`) are pinned by [OpenFrame OSS Tenant](https://github.com/flamingo-stack/openframe-oss-tenant); the npm package `@flamingo-stack/openframe-frontend-core` and the `openframe_common` crate are pinned by OpenFrame OSS Frontend; and `openframe_agent_lib` is pinned by OpenFrame OSS Tenant as well. Before removing or renaming anything public, check who else depends on it — the ecosystem graph and coverage notes for this repository are recorded in `docs/reference/architecture/ecosystem.md`.

Read `docs/development/README.md` for the broader development index, and `docs/development/setup/environment.md` / `docs/development/setup/local-development.md` before making your first change, so your toolchain matches what CI expects.

## Repository Shape

The repository builds three independent toolchains, each with its own lint/format/test pipeline:

| Area | Build tool | Root |
|---|---|---|
| Java modules (`openframe-core`, `openframe-security-core`, `openframe-api-service-core`, `sdk/fleetmdm`, and the other modules listed in `pom.xml`) | Maven (parent `pom.xml`, Java 25, Spring Boot 4.1.1) | repository root |
| Frontend design system (`@flamingo-stack/openframe-frontend-core`) | npm, oxlint, Prettier | `openframe-frontend-core/` |
| Rust agent libraries (`openframe-agent-lib`, `openframe-common`) | Cargo, `cargo fmt`, `cargo clippy` | `clients/openframe-client/`, `clients/openframe-common/` |

A pull request typically touches only one of these trees; the CI workflow (`.github/workflows/build.yml`) detects which one changed through `.github/workflows/changes.yaml` and runs only the matching jobs (`build-java`, `build-node`, `build-storybook`, `build-rust`, `build-rust-common`).

## Code Style And Conventions

### Java

Java code is built with the parent `pom.xml` under Spring Boot 4.1.1 and Java 25. Lombok and MapStruct annotation processors are wired explicitly in `maven-compiler-plugin` because JDK 23+ no longer auto-discovers them on the classpath — if you add a processor-dependent module, list its processor path there too.

Style rules enforced on Java sources (`**/*.java`) include, among others:
- Prefer existing Spring/JDK utilities over hand-rolled null/empty checks — use `CollectionUtils.isEmpty`, `StringUtils.hasText`/`hasLength`, `Objects.requireNonNull`, `Map.of`/`List.of`/`Set.of` via static imports instead of inline `== null || isEmpty()` checks.
- `Optional` is consumed as a pipeline (`map`/`filter`/`ifPresent`/`orElseThrow`), never via `isPresent()` + `get()`, and is a return type only — never an `Optional` parameter or field.
- Lambdas must fit on one line; a multi-line lambda body is extracted into a named method or method reference.
- No magic numbers or strings in logic — name them as constants (`private static final int MAX_RETRIES = 3;`).
- Classes and Spring beans stay small and single-responsibility: if a class is painful to unit-test with mocks, it is doing too much.
- Compound conditions (`&&`, `||`, ternaries, stream chains) are extracted into named private predicate methods.
- Comments explain *why*, never *what* — Javadoc is welcome on classes, fields and methods, but a comment restating the signature is a defect.
- A class reads top to bottom: the public high-level method first, private helpers below in call order.
- `@Value` properties must have no inline defaults (`@Value("${openframe.timeout}")`, not `:30`); every property is explicit per environment, and prefer `@ConfigurationProperties` for grouped, validated config.
- A switch repeated three or more times across the codebase should become polymorphism (Strategy, Builder, Decorator/Observer as appropriate) rather than copy-pasted branches.

ArchUnit rules (`archunit-junit5`, pinned in the parent POM) enforce the access architecture in modules like `openframe-access` and `openframe-api-service-core`; a change that crosses a layer boundary those tests check will fail the build, not just review.

### TypeScript / Frontend

`openframe-frontend-core/` is linted with oxlint through a single config at `openframe-frontend-core/oxlint.config.ts`, which layers Next-aware rules, Storybook rules, test-specific rules and a type-checked block (see the comments in that file for why import paths inside it are relative rather than package-qualified). Formatting comes from `openframe-frontend-core/prettier.config.mjs`, which wraps a shared preset reproducing the project's former Biome formatter output byte-for-byte — do not hand-tune formatting options there.

Key conventions enforced on `src/**/*.{ts,tsx}`:
- **No needless indirection** — a function that only forwards to another with a fixed argument, or a lookup object whose entries are each read once, is inlined rather than wrapping.
- **One responsibility per unit** — a view renders from props and its own UI state only; a container fetches and maps data; logic lives in a named hook or pure function. No boolean/mode prop that branches a shared component's whole render shape — use composition (children, slots) instead.
- **Single source of truth** — a constant, label, enum, threshold, formatter or parser is defined once; a local copy that happens to agree today is still a defect.
- **Types are derived, not hand-written** — GraphQL- or schema-backed shapes come from generated artifacts or `z.infer`, never a hand-copied interface beside them.
- **File and component size limits** — a source file stays under 300 lines of code (excluding blanks/comments); a component or hook body stays under 150 lines and a component takes at most 10 props. Split by responsibility instead of growing past the limit.
- **Accessibility (WCAG 2.1 AA)** — every control has an accessible name, works from the keyboard, manages focus on open/close, and exposes state through ARIA attributes; this is checked on new and changed UI in `**/*.tsx`.
- **Data fetching stays server-driven** — lists, tables and pickers request only the page or cursor batch they render (no loading a whole collection to filter or count client-side), and search/filter/sort/paging of server data goes through the API, not an in-memory `.filter()`/`.includes()`.
- **Navigation goes through the lib's executor only** — `executeNavigation` / `executeNavigationImperative` / `executeNewTabNavigation` (or the anchors/hooks built on them); no second navigation path or fallback callback beside it.
- **No re-declaring a design-system export** — a new hook, utility or component whose short name matches something `@flamingo-stack/openframe-frontend-core` already exports should import it instead of reimplementing it.
- Performance-sensitive rules for interactive surfaces: derived UI state (not raw measurements) belongs in React state; high-frequency pointer/drag handlers write the DOM directly during the gesture and commit to state once on release; animation-frame loops and polls must have an explicit stop condition and restart on the events that make them necessary again; streamed content defers expensive transforms (syntax highlighting, full re-parsing) until a chunk completes; no registry-wide format auto-detection on render.

Husky hooks enforce a first pass locally: `openframe-frontend-core/.husky/pre-commit` runs `lint-staged` on staged files under `openframe-frontend-core/` (skipping quietly if `node_modules` is not installed there), and `openframe-frontend-core/.husky/pre-push` runs `npm run type-check` and `npm run lint` for the whole package before a push — both can be bypassed with `--no-verify` but CI is the real gate.

### Rust

The Rust crates each carry their own lint policy. `clients/rustfmt.toml` pins `edition = "2021"` for formatting. Both `clients/openframe-client/Cargo.toml` (`openframe-agent-lib`) and `clients/openframe-common/Cargo.toml` (`openframe-common`) set:

```toml
[lints.clippy]
all = { level = "warn", priority = -1 }
correctness = "deny"
suspicious = "deny"
```

CI enforces `cargo fmt --check` and `cargo clippy -D warnings` through `make -C clients/openframe-client lint` and `make -C clients/openframe-common lint` (see the `build-rust` and `build-rust-common` jobs in `.github/workflows/build.yml`). `openframe-common` additionally runs `cargo-hack` to check every feature combination (`make -C clients/openframe-common hack`) and is cross-compiled for `x86_64-apple-darwin` and `aarch64-pc-windows-msvc`.

If your change touches the vendored NATS client consumed as `async_nats` (pinned at `0.53.1` from the separate `flamingo-stack/nats.rs` repository), note that repository's own conventions are out of scope here — it is an external, separately maintained dependency.

## Branch Naming And PR Process

1. **Branch from `main`.** There is no separate develop branch; `main` is the integration branch and the one Maven releases are cut from (`release.yml` requires `GITHUB_REF = refs/heads/main` for a non-snapshot release).
2. **Name your branch by intent**, short and hyphenated (for example `fix/pinot-broker-auth-header`, `feat/audit-reactive-topic-resolution`). Avoid the reserved prefixes the documentation pipeline and CI treat specially: `ai-fix/`, `setup/`, and `code-documentation/` are used by automation and are excluded from some workflow triggers.
3. **Keep a PR scoped to one toolchain where practical.** Because `.github/workflows/changes.yaml` gates jobs by path (`java`, `openframe-frontend-core`, `rust`, `cargo`, `trivy`), a PR that mixes unrelated Java and Rust changes runs — and must pass — every affected job, which slows review and bisection.
4. **Open the pull request against `main`.** `build.yml` builds on `opened`, `synchronize`, `ready_for_review`, `reopened`, `labeled` and `closed` events, but a full PR build additionally requires the `build` label unless the event is a push to `main` or a merge-queue run — add the `build` label when you want CI to build and publish a snapshot for your branch.
5. **Expect a snapshot artifact, not a release, from your PR.** Java changes publish a `<next-patch>-<PR#>-SNAPSHOT` Maven version to the GitHub Packages registry; Node changes publish a preview build to `pkg.pr.new` under `@flamingo-stack/openframe-frontend-core@<version>-<PR#>.<run>.<attempt>`, and the Storybook build is verified but not published anywhere. These are cleaned up automatically once the PR closes (`cleanup` job in `build.yml`).
6. **Code review runs through the Flamingo review bot**, not a manual reviewer assignment. A review starts with the `flamingo-review` label, the `@flamingo-review` comment command (or `@flamingo-review full` to re-read the whole diff), or automatically in the merge queue. `flamingo-review-always` subscribes a PR to review on every push. Address findings by pushing new commits; the review re-reads only the delta since its last pass unless you ask for `full`.
7. **Use the merge queue** for PRs into `main` where your repository enforces it — the merge queue build (`merge_group` trigger) runs `mvn verify` instead of `mvn deploy`, so nothing is published from a queued build.
8. **CODEOWNERS applies to CI and security files.** `.github/CODEOWNERS` requires `@flamingo-stack/devops-engineers` review on any change to `.trivyignore`, `trivy.yaml`, or anything under `.github/` — factor that into your PR's scope and timeline.
9. Do not open a GitHub Issue or Discussion for a bug or a feature idea; raise it on the OpenMSP Slack community instead, and link the relevant Slack thread from your PR description if it helps reviewers.

## Commit Message Format

This repository does not ship a commit-msg hook or a committed commit template, so there is no mechanically enforced format — follow these conventions so history stays readable and bisectable:

- Write commits as short, imperative statements of what the commit does ("Fix Pinot broker auth header forwarding", not "Fixed" or "Fixes"). This matches the voice already used in the repository's own commit-adjacent text (workflow comments, CI messages such as `"release: openframe-frontend-core $NEW_VERSION"`).
- Keep the subject line focused on one change; put the reasoning, trade-offs or links (a ClickUp ticket, a GitHub PR on another repository) in the body, separated by a blank line — the codebase's own review-rule bodies (e.g. `MONGO-001`, `WEBVIEW-002`) model this: a one-line summary, then the evidence and why it matters.
- Reference the module you changed when it helps triage, since this is a multi-module monorepo (`openframe-security-core: reject empty bearer tokens` reads faster than a bare description once grep'd across `git log`).
- Squash fixup and review-feedback commits before merge where your repository settings allow it, so `main` keeps one coherent commit per logical change — the snapshot and `pkg.pr.new` builds are already disposable per-push, so there is no need to preserve WIP history.
- For a version bump made by the release automation, follow the existing pattern instead of inventing your own: the Node release workflow commits version bumps as `release: openframe-frontend-core <version>` with the body `Version bump only, on top of <sha>, for the tag run.` — match this style if you ever need to replicate that step manually.

## Review Checklist

Before requesting review (or before pushing the `flamingo-review` label), check the following, matched to the rules enforced on this repository:

**General**
- [ ] The change stays within its toolchain's boundary (Java vs. `openframe-frontend-core` vs. `clients/`) unless the change genuinely spans them.
- [ ] Any new import resolves — to a local file through the repository's path aliases, a declared dependency, or a symbol another managed repository actually publishes (`IMPORT-001`). An import that resolves nowhere fails the build.
- [ ] If you removed or renamed a public Maven artifact, npm export, or Cargo item, you checked who consumes it — OpenFrame OSS Tenant and OpenFrame OSS Frontend both pin specific versions of this repository's artifacts.
- [ ] Duplication or a missing layer introduced by your change is refactored now, not deferred (`OFJAVA-009` for Java; `SSOT-001` for TypeScript).

**Java**
- [ ] No `isPresent()`/`get()` on `Optional`; no `Optional` parameters or fields.
- [ ] No magic numbers/strings in logic; named constants instead.
- [ ] No multi-line lambda bodies; extracted to a method or method reference.
- [ ] `@Value` injections have no inline default; the property is declared per environment.
- [ ] New or touched classes pass the "mock test" — if mocking it for a unit test is painful, it has too many responsibilities.
- [ ] Comments explain *why*, not *what*; Javadoc is used for class/field/method-level intent.
- [ ] ArchUnit tests for the module (where present, e.g. access architecture rules) still pass.

**TypeScript / Frontend**
- [ ] `npm run type-check` and `npm run lint` pass locally in `openframe-frontend-core/` (what `pre-push` runs).
- [ ] New files/components/hooks respect the size limits (300 LOC per file, 150 LOC per component/hook body, 10 props per component); an over-limit unit was split, not grown.
- [ ] Lists, tables and pickers over server data request only the visible page/cursor and push search/filter/sort to the API.
- [ ] Any in-app link goes through the lib's navigation executor, with no parallel `router.push`/`window.open`/fallback.
- [ ] New UI is keyboard-reachable, carries an accessible name, and manages focus on open/close.
- [ ] No hand-written type duplicating a GraphQL-, schema- or value-derived shape.
- [ ] Nothing re-implements a hook, utility or component the design system already exports under the same name.
- [ ] `node scripts/check-publish-manifest.mjs package.json` would still pass — no `file:`/`link:`/`.yalc` specs reachable from a published manifest (run automatically in `build-node`, but worth a local check when touching `package.json`).

**Rust**
- [ ] `cargo fmt --check` and `cargo clippy -D warnings` both pass for the crate(s) you touched (`make -C clients/openframe-client lint` or `make -C clients/openframe-common lint`).
- [ ] For `openframe-common`, every feature combination still builds (`make -C clients/openframe-common hack`) if you changed `[features]` in its `Cargo.toml`.
- [ ] Platform-gated code (`cfg(windows)`, `cfg(target_os = "macos")`, `cfg(unix)`) in `clients/openframe-client/Cargo.toml`'s dependency tree is scoped correctly and does not leak into the cross-platform build.

**Security and CI**
- [ ] No new HIGH/CRITICAL CVE is introduced by a dependency bump; the parent `pom.xml` already carries several explicit version overrides (Jackson, Tomcat, BouncyCastle, Guava, lz4, snappy) specifically to stay past flagged CVEs — match that pattern rather than reverting a pin.
- [ ] Changes under `.github/` or to `.trivyignore`/`trivy.yaml` are flagged for `@flamingo-stack/devops-engineers` review per `.github/CODEOWNERS`.

Once these pass locally, push and let the `flamingo Code Review` workflow and `flamingo Code Documentation` pipeline run; the documentation pipeline re-derives `docs/reference/architecture/ecosystem.md` and this repository's reference docs automatically on merge to `main`, so there is no need to hand-edit generated documentation alongside your code change.
