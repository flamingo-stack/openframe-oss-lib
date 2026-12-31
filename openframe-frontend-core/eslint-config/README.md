# Shared ESLint + Prettier config

The lint half of `@flamingo-stack/openframe-frontend-core`. One base rule set for every Flamingo
frontend; each repo adds only what is genuinely local to it.

Plain ESM, shipped as source — tsup never touches this directory, and `tsconfig.json` only includes
`src/**/*`, so nothing here is built or type-checked.

## Install

The toolchain rides along with the core library, which every frontend already depends on. Each repo
needs `eslint` as a devDependency of its own, and `prettier` if it uses the preset:

```bash
npm i -D eslint@^9.39.0 prettier@^3
```

ESLint stays on **9.x deliberately** — see [Why not ESLint 10](#why-not-eslint-10).

## Use

```js
// eslint.config.mjs
import { defineConfig, globalIgnores } from 'eslint/config'
import next from '@flamingo-stack/openframe-frontend-core/eslint-config/next'

export default defineConfig([
  ...next,
  globalIgnores(['my/local/generated/**']),
  {
    name: 'my-app/local',
    files: ['**/*.{ts,tsx}'],
    rules: { /* only what is specific to this repo */ },
  },
])
```

```json
{ "scripts": { "lint": "eslint .", "lint:fix": "eslint . --fix" } }
```

## Layers

| Import | Contents | Use in |
|---|---|---|
| `.../eslint-config` | `base` only | — (the default export) |
| `.../eslint-config/base` | JS + TS recommended, import sorting, unused-import autofix, shared ignores | any JS/TS package |
| `.../eslint-config/next` | `base` + `eslint-config-next` (React, hooks v7, jsx-a11y, import, `@next/next`) | Next apps, and this library |
| `.../eslint-config/react` | `base` + `react-hooks` v7 alone | React without Next (Vite, Tauri) |
| `.../eslint-config/relay` | `eslint-plugin-relay`, additive | repos with `graphql` tagged templates |
| `.../eslint-config/storybook` | `eslint-plugin-storybook`, additive | repos with stories |
| `.../eslint-config/tests` | Vitest and Testing Library rules, additive | repos with tests |
| `.../eslint-config/type-checked` | floating promises, misused await, TS-aware `dot-notation` | every repo, as a separate pass (needs an 8 GB heap), not in the editor |
| `.../eslint-config/cycles` | `import/no-cycle` | a separate, slow pass |
| `.../eslint-config/prettier-compat` | turns off the rules Prettier owns | last, wherever Prettier formats |
| `.../eslint-config/ignores` | the shared ignore globs as a plain array | composing your own `globalIgnores` |
| `.../eslint-config/prettier` | the Prettier preset (Tailwind class sorting included) | `prettier.config.mjs` |

`next` and `react` are alternatives, never both. `relay` and `storybook` are additive — spread them
after whichever base layer you picked.

## Severity policy

A rule is `error` or it is `off`, never `warn`: a warning exits 0, so nobody acts on it. Presets ship rules at
`warn`, and `promoteWarnings` (`base.js`) raises them to `error`.

`base` also sets `noInlineConfig`: an inline `eslint-disable` comment does nothing and is itself reported. A
finding is fixed, or carried by a named `files:` block in the repo's config that states its reason.

Two rules are deliberately **absent** from the base and belong in a repo's local config if wanted:

- `no-console` — the frontends hold ~4 000 `console` call sites and treat them as a logging channel.
- `@typescript-eslint/naming-convention` — Biome's equivalent produced 1 715 findings in
  multi-platform-hub alone and was never enforced.

## WebKit performance rules

`base` carries two rules from `./webview-performance.js` for patterns that are cheap in Chrome and
expensive in WebKit (Safari, and the WKWebView the desktop and iOS shells run in). They are not
applied to tests or stories.

- `flamingo/no-inline-style-element`: no `<style>` element in JSX. React rewrites its text on
  re-render, and each rewrite makes WebKit restyle and relayout the whole document.
- `flamingo/no-whole-store-subscription`: a `use…Store` hook called with no selector, or with
  `s => s`, re-renders on every write to the store. The rule goes by the name, so a `use…Store`
  hook that is not a zustand subscription (a context getter, say) is a false positive: carry it in
  a named `files:` block.

## Layout variant rule

`base` carries `flamingo/no-mixed-layout-variants` from `./layout-variants.js`: one class string may
not hold both a viewport breakpoint (`md:`) and a content-area one (`content-md:`). Tailwind emits
every `content-*` rule before the viewport ones, so where the two set the same property the viewport
class wins at any content width, and nothing says so. A class that stacks them
(`md:content-max-md:`) is the deliberate form and is allowed. The rule reads one string at a time:
classes split across `cn()` arguments are not compared.

## A page has breadcrumbs, never a back button

`base` carries `flamingo/no-page-back` from `./page-back.js`: a page names the levels above it with `breadcrumbs`
(`PageLayout`, `PageTrail`). The rule fails on a `backButton` prop, on `StepBackButton` and on a hand-made back button (a
link or button that points left and says "Back"). A step inside a window (a booking's form to its calendar, a record in
a drawer to its list) has no address and keeps `StepBackButton`: its file turns the rule off in a named block of the
repository's own config, with the reason. A repository that does not load `base` takes the plugin from
`.../eslint-config/page-back`.

## Dead classes

`base` carries `flamingo/no-dead-class` from `./dead-classes.js`: a class in a class string must be one
Tailwind generates with the ODS preset, or one a stylesheet defines. Tailwind drops an unknown class
without a word, so `bg-ods-background` (the token is `bg-ods-bg`), `text-body-sm`, `prose` (there is no
typography plugin), `md:w-full!` (the `!` goes first) and `duration-[180ms]` (ambiguous beside
tailwindcss-animate's `duration-*`; write `[transition-duration:180ms]`) all shipped and styled nothing.

The rule asks Tailwind itself (`getClassOrder` on the preset, the lookup the official Prettier plugin
uses), so it cannot disagree with the build. It reads class strings only (`className`, `class`, the
arguments of `cn` / `clsx` / `cva` / `twMerge`, and bindings named `…Class` / `…_CLASS`) and judges only
tokens shaped like a Tailwind utility, so a hook class or a variant name is left alone. This package's
own stylesheets (`src/styles`) count as defined; an app adds its own:

```js
{ rules: { 'flamingo/no-dead-class': ['error', { css: ['app/globals.css'], allow: ['m-btn'] }] } }
```

`css` are files or directories (relative to where ESLint runs) whose `.class` selectors count as
defined; `allow` names classes defined where no file can be read from (an email's inline `<style>`).

## Why not ESLint 10

ESLint 10 is out, and `eslint@9` is marked deprecated on npm. It still does not work here:

```
TypeError: Error while loading rule 'react/display-name':
  contextOrFilename.getFilename is not a function
    at .../eslint-plugin-react/lib/util/version.js:31
```

`eslint-config-next` depends on `eslint-plugin-react@^7.37.0`, whose latest release (7.37.5)
declares `eslint: ^3 || … || ^9.7` and still calls context methods ESLint 10 removed. The failure is
at rule-load time, so it takes the whole run down rather than degrading. Revisit when
`eslint-plugin-react` ships an ESLint 10-compatible release; the peer range here is the gate.

## Adding a rule

Put it in `base.js` only if it should hold for **every** Flamingo frontend. Anything that is true of
one repo (a `no-restricted-imports` path, a design-system rule, a backlog list) belongs in that
repo's `eslint.config.mjs`.

When adding a rule to a layer that spreads a third-party preset, remember the ordering trap
documented on `flamingo/next/severities` in `next.js`: `eslint-config-next/typescript` re-declares the
`typescript-eslint/recommended` rules, so whatever this package sets differently has to be
re-applied in a correction block *after* the preset.

Run the entry-point check after editing:

```bash
npm run lint:config-smoke
```
